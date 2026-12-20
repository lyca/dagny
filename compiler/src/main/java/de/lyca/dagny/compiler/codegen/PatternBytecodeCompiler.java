// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.KindTest;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.NodeTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardTest;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.nodestore.NodeKind;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;

/**
 * Compile-time analyzer and bytecode compiler for XSLT template match patterns.
 */
final class PatternBytecodeCompiler {

    private static final ClassDesc CD_PATTERN_HELPER =
            ClassDesc.of("de.lyca.dagny.runtime.transform.PatternRuntimeHelper");
    private static final ClassDesc CD_NODE_STORE =
            ClassDesc.of("de.lyca.dagny.runtime.nodestore.NodeStore");

    private static final MethodTypeDesc MTD_GET_NODE_KIND =
            MethodTypeDesc.of(ConstantDescs.CD_byte, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_GET_PARENT =
            MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_STORE_NODE_BOOL =
            MethodTypeDesc.of(ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_MATCH_NAME = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_byte);
    private static final MethodTypeDesc MTD_MATCH_WILDCARD = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_byte, ConstantDescs.CD_int, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_MATCH_KIND = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_int, ConstantDescs.CD_byte, ConstantDescs.CD_String,
            ConstantDescs.CD_byte, ConstantDescs.CD_String, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_MATCH_ANCESTOR = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_boolean);

    private static final int AXIS_MODE_CHILD = 0;
    private static final int AXIS_MODE_SELF = 1;
    private static final int AXIS_MODE_ATTRIBUTE = 2;
    private static final int AXIS_MODE_NAMESPACE = 3;

    private static final int WILDCARD_ANY = 0;
    private static final int WILDCARD_LOCAL = 1;
    private static final int WILDCARD_URI = 2;
    private static final int WILDCARD_PREFIX = 3;

    private PatternBytecodeCompiler() {}

    static boolean isGuaranteedMatch(XPathNode patternAst, byte expectedKind, boolean inFingerprintBucket) {
        return (inFingerprintBucket && isGuaranteedByFingerprintBucket(patternAst, expectedKind))
                || isGuaranteedByNodeKind(patternAst, expectedKind);
    }

    static boolean isGuaranteedByFingerprintBucket(XPathNode patternAst, byte expectedKind) {
        if (expectedKind != NodeKind.ELEMENT && expectedKind != NodeKind.ATTRIBUTE) {
            return false;
        }
        StepExpr step = extractSingleRelativeStep(patternAst);
        return step != null && step.predicates().isEmpty() && isStepGuaranteedByBucketOnly(step, expectedKind);
    }

    private static boolean isStepGuaranteedByBucketOnly(StepExpr step, byte expectedKind) {
        if (expectedKind != NodeKind.ELEMENT && expectedKind != NodeKind.ATTRIBUTE) {
            return false;
        }
        boolean axisMatches = expectedKind == NodeKind.ELEMENT
                ? (step.axis() == Axis.CHILD || step.axis() == Axis.SELF)
                : step.axis() == Axis.ATTRIBUTE;
        if (!axisMatches) {
            return false;
        }
        NodeTest test = step.nodeTest();
        if (test instanceof NameTest) {
            return true;
        }
        if (test instanceof KindTest kt) {
            return kt.kind() == expectedKind
                    && kt.elementTest() == null && kt.typeName() == null && !kt.isSchema()
                    && kt.name() != null && !kt.name().isEmpty() && !kt.name().equals("*")
                    && (kt.name().startsWith("Q{") || kt.name().startsWith("xml:") || kt.name().indexOf(':') < 0);
        }
        return false;
    }

    static boolean isGuaranteedByNodeKind(XPathNode patternAst, byte expectedKind) {
        XPathNode unwrapped = unwrapEmptyFilters(patternAst);
        if (unwrapped == null) return false;
        if (unwrapped instanceof ContextItemExpr) return true;
        if (unwrapped instanceof WildcardExpr) return expectedKind == NodeKind.ELEMENT;
        if (unwrapped instanceof PathExpr path && path.isAbsolute() && path.steps().isEmpty() && path.initialExpr() == null) {
            return expectedKind == NodeKind.DOCUMENT;
        }
        StepExpr step = extractSingleRelativeStep(unwrapped);
        return step != null && step.predicates().isEmpty() && isStepGuaranteedByKindOnly(step, expectedKind);
    }

    private static boolean isStepGuaranteedByKindOnly(StepExpr step, byte expectedKind) {
        Axis axis = step.axis();
        NodeTest test = step.nodeTest();
        if (test instanceof WildcardTest wt) {
            return wt.prefix() == null && wt.localName() == null && wt.uri() == null
                    && ((expectedKind == NodeKind.ELEMENT && (axis == Axis.CHILD || axis == Axis.SELF))
                    || (expectedKind == NodeKind.ATTRIBUTE && axis == Axis.ATTRIBUTE));
        }
        if (!(test instanceof KindTest kt) || kt.elementTest() != null || kt.typeName() != null || kt.isSchema()) {
            return false;
        }
        if (kt.name() != null && !kt.name().isEmpty() && !kt.name().equals("*")) {
            return false;
        }
        return switch (expectedKind) {
            case NodeKind.DOCUMENT -> axis == Axis.SELF
                    && (kt.kind() == NodeKind.DOCUMENT || kt.kind() == NodeKind.ANY) && kt.name() == null;
            case NodeKind.ELEMENT -> (axis == Axis.CHILD || axis == Axis.SELF)
                    && (kt.kind() == NodeKind.ELEMENT || (kt.kind() == NodeKind.ANY && kt.name() == null));
            case NodeKind.ATTRIBUTE -> axis == Axis.ATTRIBUTE
                    && (kt.kind() == NodeKind.ATTRIBUTE || (kt.kind() == NodeKind.ANY && kt.name() == null));
            case NodeKind.TEXT, NodeKind.COMMENT, NodeKind.PROCESSING_INSTRUCTION -> (axis == Axis.CHILD || axis == Axis.SELF)
                    && (kt.kind() == expectedKind || kt.kind() == NodeKind.ANY) && kt.name() == null;
            case NodeKind.NAMESPACE -> (axis == Axis.NAMESPACE || axis == Axis.SELF)
                    && (kt.kind() == NodeKind.NAMESPACE || kt.kind() == NodeKind.ANY) && kt.name() == null;
            default -> false;
        };
    }

    static boolean canEmitDirectPatternMatch(XPathNode patternAst, boolean hasConstantPool) {
        XPathNode unwrapped = unwrapEmptyFilters(patternAst);
        return switch (unwrapped) {
            case null -> false;
            case WildcardExpr _ -> true;
            case StepExpr step -> isSupportedStepChain(List.of(step), hasConstantPool, false);
            case PathExpr path -> {
                XPathNode init = unwrapEmptyFilters(path.initialExpr());
                if (path.steps().isEmpty()) {
                    yield (init == null && path.isAbsolute())
                            || (!path.isAbsolute() && PatternCompositeBytecodeCompiler.canEmitRootExpr(init, hasConstantPool));
                }
                yield (init == null || (!path.isAbsolute() && PatternCompositeBytecodeCompiler.canEmitRootExpr(init, hasConstantPool)))
                        && isSupportedStepChain(path.steps(), hasConstantPool, init != null);
            }
            default -> PatternCompositeBytecodeCompiler.canEmitCompositePatternMatch(unwrapped, hasConstantPool);
        };
    }

    static void emitPatternCheck(
            CodeBuilder cob, XPathNode patternAst, byte dispatchKind, boolean inFingerprintBucket,
            boolean streamableMode, Label nextRuleLabel, ClassDesc cdNodeStore, ClassDesc cdHelper,
            ClassDesc cdXPathNode, StylesheetConstantPool constantPool
    ) {
        if (!streamableMode && tryEmitDirectPatternMatch(
                cob, patternAst, dispatchKind, inFingerprintBucket, nextRuleLabel, cdNodeStore, constantPool)) {
            return;
        }
        cob.aload(2); // store
        cob.iload(3); // contextNode
        BytecodeCompiler.emitPatternNode(cob, constantPool, patternAst, cdXPathNode);
        cob.invokestatic(cdHelper, "matchesPattern",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
        cob.ifeq(nextRuleLabel);
    }

    static boolean tryEmitDirectPatternMatch(
            CodeBuilder cob, XPathNode patternAst, byte dispatchKind, boolean inFingerprintBucket,
            Label nextRuleLabel, ClassDesc cdNodeStore, StylesheetConstantPool constantPool
    ) {
        XPathNode unwrapped = unwrapEmptyFilters(patternAst);
        if (unwrapped == null) return false;
        if (unwrapped instanceof WildcardExpr) {
            if (dispatchKind != NodeKind.ELEMENT) {
                guardStoreAndNode(cob, dispatchKind, nextRuleLabel);
                cob.aload(2);
                cob.iload(3);
                cob.invokeinterface(cdNodeStore, "getNodeKind", MTD_GET_NODE_KIND);
                cob.loadConstant((int) NodeKind.ELEMENT);
                cob.if_icmpne(nextRuleLabel);
            }
            return true;
        }

        boolean isAbsolute;
        XPathNode initialExpr = null;
        List<StepExpr> steps;
        if (unwrapped instanceof StepExpr step) {
            isAbsolute = false;
            steps = List.of(step);
        } else if (unwrapped instanceof PathExpr path) {
            isAbsolute = path.isAbsolute();
            initialExpr = unwrapEmptyFilters(path.initialExpr());
            steps = path.steps();
            if (steps.isEmpty()) {
                if (initialExpr != null && !isAbsolute) {
                    return PatternCompositeBytecodeCompiler.tryEmitCompositePatternMatch(
                            cob, initialExpr, dispatchKind, inFingerprintBucket, nextRuleLabel, cdNodeStore, constantPool);
                }
                if (!isAbsolute || initialExpr != null) return false;
                if (dispatchKind != NodeKind.DOCUMENT) {
                    guardStoreAndNode(cob, dispatchKind, nextRuleLabel);
                    cob.aload(2);
                    cob.iload(3);
                    cob.invokeinterface(cdNodeStore, "getNodeKind", MTD_GET_NODE_KIND);
                    cob.ifne(nextRuleLabel); // NodeKind.DOCUMENT == 0
                }
                return true;
            }
            if (initialExpr != null && (isAbsolute || !PatternCompositeBytecodeCompiler.canEmitRootExpr(initialExpr, constantPool != null))) {
                return false;
            }
        } else {
            return PatternCompositeBytecodeCompiler.tryEmitCompositePatternMatch(
                    cob, unwrapped, dispatchKind, inFingerprintBucket, nextRuleLabel, cdNodeStore, constantPool);
        }

        if (!isSupportedStepChain(steps, constantPool != null, initialExpr != null)) {
            return false;
        }

        guardStoreAndNode(cob, dispatchKind, nextRuleLabel, constantPool);

        StepExpr lastStep = steps.get(steps.size() - 1);
        boolean lastStepTestGuaranteed = (inFingerprintBucket && isStepGuaranteedByBucketOnly(lastStep, dispatchKind))
                || isStepGuaranteedByKindOnly(lastStep, dispatchKind);
        if (!lastStepTestGuaranteed) {
            emitStepNodeTestCheck(cob, 3, lastStep, nextRuleLabel, cdNodeStore, constantPool);
        }
        PatternPredicateBytecodeCompiler.emitStepPredicates(cob, 3, lastStep, nextRuleLabel, constantPool);

        if (steps.size() == 1 && !isAbsolute && initialExpr == null) {
            return true;
        }

        emitPrefixChain(cob, 3, steps, steps.size() - 2, isAbsolute, initialExpr, nextRuleLabel, cdNodeStore, constantPool);
        return true;
    }

    static void guardStoreAndNode(CodeBuilder cob, byte dispatchKind, Label nextRuleLabel) {
        guardStoreAndNode(cob, dispatchKind, nextRuleLabel, null);
    }

    static void guardStoreAndNode(CodeBuilder cob, byte dispatchKind, Label nextRuleLabel, StylesheetConstantPool constantPool) {
        if (dispatchKind == NodeKind.ANY) {
            cob.aload(2);
            cob.iload(3);
            CodegenPoolCache.invokeStatic(cob, constantPool, CodegenPoolCache.PAT_IS_VALID_NODE);
            cob.ifeq(nextRuleLabel);
        }
    }

    private static boolean isSupportedStepChain(List<StepExpr> steps, boolean hasConstantPool, boolean hasInitialExpr) {
        int size = steps.size();
        for (int i = 0; i < size; i++) {
            StepExpr s = steps.get(i);
            if (!isSupportedNodeTest(s.nodeTest())
                    || !PatternPredicateBytecodeCompiler.isSupportedStepPredicates(s, hasConstantPool)) {
                return false;
            }
            Axis axis = s.axis();
            if (i < size - 1) {
                if (axis != Axis.CHILD && axis != Axis.FOLLOWING_SIBLING
                        && axis != Axis.PRECEDING_SIBLING && !isDescendantOrSelfAnyMarker(s)) {
                    return false;
                }
            } else {
                boolean validLastAxis = axis == Axis.CHILD || axis == Axis.ATTRIBUTE
                        || axis == Axis.NAMESPACE || axis == Axis.SELF
                        || ((size > 1 || hasInitialExpr)
                        && (axis == Axis.DESCENDANT || axis == Axis.FOLLOWING_SIBLING
                        || axis == Axis.PRECEDING_SIBLING));
                if (!validLastAxis) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isSupportedNodeTest(NodeTest test) {
        if (test instanceof NameTest || test instanceof WildcardTest) {
            return true;
        }
        return test instanceof KindTest kt && XPathPathBytecodeCompiler.isSupportedKindTest(kt);
    }

    private static boolean isDescendantOrSelfAnyMarker(StepExpr step) {
        return step.axis() == Axis.DESCENDANT_OR_SELF
                && step.predicates().isEmpty()
                && step.nodeTest() instanceof KindTest kt
                && kt.kind() == NodeKind.ANY && kt.name() == null
                && kt.elementTest() == null && kt.typeName() == null && !kt.isSchema();
    }

    private static void emitPrefixChain(CodeBuilder cob, int curNodeSlot, List<StepExpr> steps, int stepIdx,
                                        boolean isAbsolute, XPathNode initialExpr, Label failLabel,
                                        ClassDesc cdNodeStore, StylesheetConstantPool constantPool) {
        if (stepIdx < 0) {
            if (isAbsolute) {
                cob.aload(2);
                cob.iload(curNodeSlot);
                cob.invokestatic(CD_PATTERN_HELPER, "isDocumentChild", MTD_STORE_NODE_BOOL);
                cob.ifeq(failLabel);
            } else if (initialExpr != null) {
                StepExpr firstStep = steps.get(0);
                if (firstStep.axis() == Axis.DESCENDANT) {
                    PatternCompositeBytecodeCompiler.emitDescendantRootMatch(
                            cob, curNodeSlot, initialExpr, failLabel, cdNodeStore, constantPool);
                } else if (firstStep.axis() == Axis.FOLLOWING_SIBLING || firstStep.axis() == Axis.PRECEDING_SIBLING) {
                    PatternCompositeBytecodeCompiler.emitSiblingRootMatch(
                            cob, curNodeSlot, initialExpr, firstStep.axis() == Axis.FOLLOWING_SIBLING, failLabel, cdNodeStore, constantPool);
                } else {
                    PatternCompositeBytecodeCompiler.emitRootNodeMatch(
                            cob, curNodeSlot, initialExpr, firstStep.axis() != Axis.SELF, failLabel, cdNodeStore, constantPool);
                }
            }
            return;
        }

        StepExpr step = steps.get(stepIdx);
        StepExpr nextStep = steps.get(stepIdx + 1);

        if (isDescendantOrSelfAnyMarker(step)) {
            if (stepIdx == 0) {
                if (isAbsolute) {
                    cob.aload(2);
                    cob.iload(curNodeSlot);
                    cob.invokestatic(CD_PATTERN_HELPER, "hasDocumentRoot", MTD_STORE_NODE_BOOL);
                    cob.ifeq(failLabel);
                } else if (initialExpr != null) {
                    PatternCompositeBytecodeCompiler.emitDescendantRootMatch(
                            cob, curNodeSlot, initialExpr, failLabel, cdNodeStore, constantPool);
                }
                return;
            }
            emitAncestorSearch(cob, curNodeSlot, steps, steps.get(stepIdx - 1), stepIdx - 2,
                    isAbsolute, initialExpr, failLabel, cdNodeStore, constantPool);
            return;
        }

        if (nextStep.axis() == Axis.DESCENDANT) {
            emitAncestorSearch(cob, curNodeSlot, steps, step, stepIdx - 1,
                    isAbsolute, initialExpr, failLabel, cdNodeStore, constantPool);
            return;
        }
        if (nextStep.axis() == Axis.FOLLOWING_SIBLING || nextStep.axis() == Axis.PRECEDING_SIBLING) {
            emitSiblingSearch(cob, curNodeSlot, steps, step, stepIdx - 1,
                    nextStep.axis() == Axis.FOLLOWING_SIBLING, isAbsolute, initialExpr, failLabel, cdNodeStore, constantPool);
            return;
        }

        int parentSlot = cob.allocateLocal(TypeKind.INT);
        cob.aload(2);
        cob.iload(curNodeSlot);
        cob.invokeinterface(cdNodeStore, "getParent", MTD_GET_PARENT);
        cob.dup();
        cob.istore(parentSlot);
        cob.iflt(failLabel);

        emitStepNodeTestCheck(cob, parentSlot, step, failLabel, cdNodeStore, constantPool);
        PatternPredicateBytecodeCompiler.emitStepPredicates(cob, parentSlot, step, failLabel, constantPool);
        emitPrefixChain(cob, parentSlot, steps, stepIdx - 1, isAbsolute, initialExpr, failLabel, cdNodeStore, constantPool);
    }

    private static void emitAncestorSearch(CodeBuilder cob, int curNodeSlot, List<StepExpr> steps, StepExpr ancStep,
                                           int nextIdx, boolean isAbsolute, XPathNode initialExpr, Label failLabel,
                                           ClassDesc cdNodeStore, StylesheetConstantPool constantPool) {
        if (initialExpr == null && nextIdx < 0 && ancStep.axis() == Axis.CHILD && ancStep.predicates().isEmpty()
                && ancStep.nodeTest() instanceof NameTest nt) {
            cob.aload(2);
            cob.iload(curNodeSlot);
            cob.loadConstant(nt.uri() != null ? nt.uri() : "");
            cob.loadConstant(nt.localName() != null ? nt.localName() : "");
            cob.loadConstant(isAbsolute ? 1 : 0);
            cob.invokestatic(CD_PATTERN_HELPER, "matchAncestorStep", MTD_MATCH_ANCESTOR);
            cob.ifeq(failLabel);
            return;
        }

        int ancSlot = cob.allocateLocal(TypeKind.INT);
        Label loopCheck = cob.newLabel();
        Label tryNextAnc = cob.newLabel();
        Label matched = cob.newLabel();

        cob.aload(2);
        cob.iload(curNodeSlot);
        cob.invokeinterface(cdNodeStore, "getParent", MTD_GET_PARENT);
        cob.istore(ancSlot);

        cob.labelBinding(loopCheck);
        cob.iload(ancSlot);
        cob.iflt(failLabel);

        emitStepNodeTestCheck(cob, ancSlot, ancStep, tryNextAnc, cdNodeStore, constantPool);
        PatternPredicateBytecodeCompiler.emitStepPredicates(cob, ancSlot, ancStep, tryNextAnc, constantPool);
        emitPrefixChain(cob, ancSlot, steps, nextIdx, isAbsolute, initialExpr, tryNextAnc, cdNodeStore, constantPool);
        cob.goto_(matched);

        cob.labelBinding(tryNextAnc);
        cob.aload(2);
        cob.iload(ancSlot);
        cob.invokeinterface(cdNodeStore, "getParent", MTD_GET_PARENT);
        cob.istore(ancSlot);
        cob.goto_(loopCheck);

        cob.labelBinding(matched);
    }

    private static void emitSiblingSearch(CodeBuilder cob, int curNodeSlot, List<StepExpr> steps, StepExpr sibStep,
                                          int nextIdx, boolean following, boolean isAbsolute, XPathNode initialExpr,
                                          Label failLabel, ClassDesc cdNodeStore, StylesheetConstantPool constantPool) {
        int sibSlot = cob.allocateLocal(TypeKind.INT);
        String sibMethod = following ? "getPrevSibling" : "getNextSibling";
        Label loopCheck = cob.newLabel();
        Label tryNextSib = cob.newLabel();
        Label matched = cob.newLabel();

        cob.aload(2);
        cob.iload(curNodeSlot);
        cob.invokeinterface(cdNodeStore, sibMethod, MTD_GET_PARENT);
        cob.istore(sibSlot);

        cob.labelBinding(loopCheck);
        cob.iload(sibSlot);
        cob.iflt(failLabel);

        emitStepNodeTestCheck(cob, sibSlot, sibStep, tryNextSib, cdNodeStore, constantPool);
        PatternPredicateBytecodeCompiler.emitStepPredicates(cob, sibSlot, sibStep, tryNextSib, constantPool);
        emitPrefixChain(cob, sibSlot, steps, nextIdx, isAbsolute, initialExpr, tryNextSib, cdNodeStore, constantPool);
        cob.goto_(matched);

        cob.labelBinding(tryNextSib);
        cob.aload(2);
        cob.iload(sibSlot);
        cob.invokeinterface(cdNodeStore, sibMethod, MTD_GET_PARENT);
        cob.istore(sibSlot);
        cob.goto_(loopCheck);

        cob.labelBinding(matched);
    }

    private static void emitStepNodeTestCheck(CodeBuilder cob, int nodeSlot, StepExpr step, Label failLabel,
                                              ClassDesc cdNodeStore, StylesheetConstantPool constantPool) {
        NodeTest test = step.nodeTest();
        Axis axis = step.axis();
        if (test instanceof NameTest nt) {
            cob.aload(2);
            cob.iload(nodeSlot);
            CodegenPoolCache.loadString(cob, constantPool, nt.uri() != null ? nt.uri() : "");
            CodegenPoolCache.loadString(cob, constantPool, nt.localName() != null ? nt.localName() : "");
            cob.loadConstant((int) requiredKindForAxis(axis));
            CodegenPoolCache.invokeStatic(cob, constantPool, CodegenPoolCache.PAT_MATCHES_NAME);
            cob.ifeq(failLabel);
        } else if (test instanceof WildcardTest wt) {
            int mode = wildcardMode(wt);
            String matchStr = wildcardMatchStr(wt);
            cob.aload(2);
            cob.iload(nodeSlot);
            cob.loadConstant((int) requiredKindForAxis(axis));
            cob.loadConstant(mode);
            if (matchStr != null) {
                cob.loadConstant(matchStr);
            } else {
                cob.aconst_null();
            }
            cob.invokestatic(CD_PATTERN_HELPER, "matchesWildcard", MTD_MATCH_WILDCARD);
            cob.ifeq(failLabel);
        } else if (test instanceof KindTest kt) {
            int axisMode = switch (axis) {
                case ATTRIBUTE -> AXIS_MODE_ATTRIBUTE;
                case NAMESPACE -> AXIS_MODE_NAMESPACE;
                case SELF, DESCENDANT_OR_SELF -> AXIS_MODE_SELF;
                default -> AXIS_MODE_CHILD;
            };
            cob.aload(2);
            cob.iload(nodeSlot);
            cob.loadConstant(axisMode);
            emitKindTestArgs(cob, kt);
            cob.invokestatic(CD_PATTERN_HELPER, "matchesKind", MTD_MATCH_KIND);
            cob.ifeq(failLabel);
        }
    }

    static int wildcardMode(WildcardTest wt) {
        if (wt.localName() != null) return WILDCARD_LOCAL;
        if (wt.uri() != null) return WILDCARD_URI;
        if (wt.prefix() != null) return WILDCARD_PREFIX;
        return WILDCARD_ANY;
    }

    static String wildcardMatchStr(WildcardTest wt) {
        if (wt.localName() != null) return wt.localName();
        if (wt.uri() != null) return wt.uri();
        if (wt.prefix() != null) return wt.prefix();
        return null;
    }

    static void emitKindTestArgs(CodeBuilder cob, KindTest kt) {
        cob.loadConstant((int) kt.kind());
        if (kt.name() != null) cob.loadConstant(kt.name());
        else cob.aconst_null();
        if (kt.kind() == NodeKind.DOCUMENT && kt.elementTest() != null) {
            KindTest et = kt.elementTest();
            cob.loadConstant((int) et.kind());
            if (et.name() != null) cob.loadConstant(et.name());
            else cob.aconst_null();
            if (et.typeName() != null) cob.loadConstant(et.typeName());
            else cob.aconst_null();
        } else {
            cob.loadConstant(-1);
            cob.aconst_null();
            if (kt.typeName() != null) cob.loadConstant(kt.typeName());
            else cob.aconst_null();
        }
    }

    private static byte requiredKindForAxis(Axis axis) {
        return switch (axis) {
            case ATTRIBUTE -> NodeKind.ATTRIBUTE;
            case NAMESPACE -> NodeKind.NAMESPACE;
            case SELF -> (byte) -1;
            default -> NodeKind.ELEMENT;
        };
    }

    private static XPathNode unwrapEmptyFilters(XPathNode node) {
        while (node instanceof FilterExpr filter) {
            if (!filter.predicates().isEmpty()) {
                return node;
            }
            node = filter.expr();
        }
        return node;
    }

    private static StepExpr extractSingleRelativeStep(XPathNode node) {
        XPathNode unwrapped = unwrapEmptyFilters(node);
        if (unwrapped instanceof StepExpr step) return step;
        if (unwrapped instanceof PathExpr path && !path.isAbsolute() && path.initialExpr() == null && path.steps().size() == 1) {
            return path.steps().get(0);
        }
        return null;
    }
}
