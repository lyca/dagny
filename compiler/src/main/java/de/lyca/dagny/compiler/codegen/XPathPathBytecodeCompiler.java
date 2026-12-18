// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.KindTest;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.NodeTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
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
 * Bytecode compiler for XPath path expressions ({@link PathExpr}, {@link StepExpr})
 * and step predicates across all 13 axes and node tests.
 */
final class XPathPathBytecodeCompiler {

    static final ClassDesc CD_PATH_HELPER = ClassDesc.of("de.lyca.dagny.runtime.transform.PathRuntimeHelper");
    static final ClassDesc CD_STEP_STATE = ClassDesc.of("de.lyca.dagny.runtime.transform.PathRuntimeHelper$StepState");
    static final ClassDesc CD_FILTER_STATE = ClassDesc.of("de.lyca.dagny.runtime.transform.PathRuntimeHelper$FilterState");
    private static final ClassDesc CD_THROWABLE = ClassDesc.of("java.lang.Throwable");

    private static final MethodTypeDesc MTD_RESOLVE_CTX = MethodTypeDesc.of(
            XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
            XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_SEQ_TO_SEQ = MethodTypeDesc.of(
            XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE);
    private static final MethodTypeDesc MTD_STEP_NAME = MethodTypeDesc.of(
            XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE,
            ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_boolean);
    private static final MethodTypeDesc MTD_STEP_NAME_FP = MethodTypeDesc.of(
            XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_SEQUENCE,
            ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_boolean,
            ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_BEGIN_STEP_NAME = MethodTypeDesc.of(
            CD_STEP_STATE, XPathBytecodeCompiler.CD_SEQUENCE,
            ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_boolean);
    private static final MethodTypeDesc MTD_STEP_WILDCARD = MethodTypeDesc.of(
            XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE,
            ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_BEGIN_STEP_WILDCARD = MethodTypeDesc.of(
            CD_STEP_STATE, XPathBytecodeCompiler.CD_SEQUENCE,
            ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_STEP_KIND = MethodTypeDesc.of(
            XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE,
            ConstantDescs.CD_int, ConstantDescs.CD_byte, ConstantDescs.CD_String,
            ConstantDescs.CD_byte, ConstantDescs.CD_String, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_BEGIN_STEP_KIND = MethodTypeDesc.of(
            CD_STEP_STATE, XPathBytecodeCompiler.CD_SEQUENCE,
            ConstantDescs.CD_int, ConstantDescs.CD_byte, ConstantDescs.CD_String,
            ConstantDescs.CD_byte, ConstantDescs.CD_String, ConstantDescs.CD_String);

    private XPathPathBytecodeCompiler() {}

    static boolean isSupportedStep(StepExpr step, boolean requireDirectPreds) {
        if (!isSupportedNodeTest(step)) {
            return false;
        }
        if (requireDirectPreds && step.predicates() != null) {
            for (XPathNode pred : step.predicates()) {
                if (!XPathAstAnalysis.isLastCall(pred) && !XPathBytecodeCompiler.canEmitDirectInternal(pred)) {
                    return false;
                }
            }
        }
        return true;
    }

    static boolean isSupportedPath(PathExpr path, boolean requireDirect) {
        if (path.steps() == null) {
            return false;
        }
        if (path.steps().isEmpty()) {
            return (path.isAbsolute() && path.initialExpr() == null)
                    || (path.initialExpr() != null && (!requireDirect || XPathBytecodeCompiler.canEmitDirectInternal(path.initialExpr())));
        }
        if (path.initialExpr() != null && requireDirect && !XPathBytecodeCompiler.canEmitDirectInternal(path.initialExpr())) {
            return false;
        }
        for (StepExpr step : path.steps()) {
            if (!isSupportedStep(step, requireDirect)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSupportedNodeTest(StepExpr step) {
        NodeTest test = step.nodeTest();
        if (test instanceof NameTest nt) {
            if (step.resolvedName() != null || nt.uri() != null) {
                return true;
            }
            return nt.prefix() == null || nt.prefix().isEmpty() || "xml".equals(nt.prefix());
        }
        if (test instanceof WildcardTest wt) {
            return wt.localName() != null || wt.uri() != null || wt.prefix() == null || "xml".equals(wt.prefix());
        }
        if (test instanceof KindTest kt) {
            return isSupportedKindTest(kt);
        }
        return false;
    }

    static boolean isSupportedKindTest(KindTest kt) {
        if (kt.isSchema()) {
            return false;
        }
        if (kt.kind() == NodeKind.DOCUMENT) {
            return kt.elementTest() == null || isSupportedKindTest(kt.elementTest());
        }
        if (kt.name() != null && !kt.name().equals("*")
                && kt.kind() != NodeKind.PROCESSING_INSTRUCTION
                && hasUnresolvedPrefix(kt.name())) {
            return false;
        }
        if (kt.typeName() != null && !isSupportedTypeName(kt.typeName())) {
            return false;
        }
        return true;
    }

    private static boolean hasUnresolvedPrefix(String qname) {
        return !qname.startsWith("Q{") && !qname.startsWith("xml:") && qname.indexOf(':') >= 0;
    }

    private static boolean isSupportedTypeName(String typeName) {
        return typeName.startsWith("Q{") || typeName.startsWith("xs:") || typeName.startsWith("xsd:") || typeName.indexOf(':') < 0;
    }

    static void emitStep(CodeBuilder cob, StepExpr step, StylesheetConstantPool pool,
                         int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (step.predicates().isEmpty() && step.axis() == Axis.CHILD) {
            if (step.nodeTest() instanceof WildcardTest wt && wt.localName() == null && wt.prefix() == null && wt.uri() == null) {
                emitSimpleFastStep(cob, controllerSlot, storeSlot, contextNodeSlot, "selectChildElements", null, null, pool);
                return;
            }
            if (step.nodeTest() instanceof NameTest nt && (nt.uri() != null || nt.prefix() == null || nt.prefix().isEmpty())) {
                String uri = step.resolvedName() != null ? step.resolvedName().uri() : nt.uri();
                String local = step.resolvedName() != null ? step.resolvedName().localName() : nt.localName();
                if (uri != null && !uri.isEmpty()) {
                    emitSimpleFastStep(cob, controllerSlot, storeSlot, contextNodeSlot, "selectChildByUriAndLocalName", uri, local, pool);
                } else {
                    emitSimpleFastStep(cob, controllerSlot, storeSlot, contextNodeSlot, "selectChildByName", null, local, pool);
                }
                return;
            }
        }
        if (step.predicates().isEmpty() && step.axis() == Axis.ATTRIBUTE) {
            if (step.nodeTest() instanceof WildcardTest wt && wt.localName() == null && wt.prefix() == null && wt.uri() == null) {
                emitSimpleFastStep(cob, controllerSlot, storeSlot, contextNodeSlot, "selectAllAttributes", null, null, pool);
                return;
            }
            if (step.nodeTest() instanceof NameTest nt && (nt.uri() != null || nt.prefix() == null || nt.prefix().isEmpty())) {
                String uri = step.resolvedName() != null ? step.resolvedName().uri() : nt.uri();
                String local = step.resolvedName() != null ? step.resolvedName().localName() : nt.localName();
                if (uri != null && !uri.isEmpty()) {
                    emitSimpleFastStep(cob, controllerSlot, storeSlot, contextNodeSlot, "selectAttributeByUriAndLocalName", uri, local, pool);
                } else {
                    emitSimpleFastStep(cob, controllerSlot, storeSlot, contextNodeSlot, "selectAttribute", null, local, pool);
                }
                return;
            }
        }

        cob.aload(controllerSlot);
        cob.aload(storeSlot);
        cob.iload(contextNodeSlot);
        cob.invokestatic(CD_PATH_HELPER, "resolveRelativeSequence", MTD_RESOLVE_CTX);
        int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.astore(seqSlot);
        emitStepOnSequence(cob, step, seqSlot, pool, controllerSlot, varCtx);
        cob.aload(seqSlot);
    }

    private static void emitSimpleFastStep(CodeBuilder cob, int controllerSlot, int storeSlot, int contextNodeSlot,
                                           String methodName, String uri, String local, StylesheetConstantPool pool) {
        cob.aload(controllerSlot);
        cob.aload(storeSlot);
        cob.iload(contextNodeSlot);
        if (uri != null && local != null) {
            cob.loadConstant(uri);
            cob.loadConstant(local);
            int preResolvedFp = pool != null ? pool.resolveFingerprint(uri, local) : -1;
            if (preResolvedFp >= 0) {
                cob.loadConstant(preResolvedFp);
                cob.invokestatic(XPathBytecodeCompiler.CD_TRANSFORM_RUNTIME, methodName,
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                                XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int));
            } else {
                cob.invokestatic(XPathBytecodeCompiler.CD_TRANSFORM_RUNTIME, methodName,
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                                XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
            }
        } else if (local != null) {
            cob.loadConstant(local);
            int preResolvedFp = pool != null ? pool.resolveFingerprint("", local) : -1;
            if (preResolvedFp >= 0) {
                cob.loadConstant(preResolvedFp);
                cob.invokestatic(XPathBytecodeCompiler.CD_TRANSFORM_RUNTIME, methodName,
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                                XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_int));
            } else {
                cob.invokestatic(XPathBytecodeCompiler.CD_TRANSFORM_RUNTIME, methodName,
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                                XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_String));
            }
        } else {
            cob.invokestatic(XPathBytecodeCompiler.CD_TRANSFORM_RUNTIME, methodName, MTD_RESOLVE_CTX);
        }
    }

    static void emitPath(CodeBuilder cob, PathExpr path, StylesheetConstantPool pool,
                         int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        List<StepExpr> steps = path.steps();
        if (path.initialExpr() != null && steps.isEmpty()) {
            XPathBytecodeCompiler.emitSubExpr(cob, path.initialExpr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (path.initialExpr() == null && !path.isAbsolute() && steps.size() == 1) {
            emitStep(cob, steps.get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
        if (path.initialExpr() != null) {
            XPathBytecodeCompiler.emitSubExpr(cob, path.initialExpr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.invokestatic(CD_PATH_HELPER, "toInitialNodeSequence", MTD_SEQ_TO_SEQ);
            cob.astore(seqSlot);
        } else {
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.iload(contextNodeSlot);
            cob.invokestatic(CD_PATH_HELPER, path.isAbsolute() ? "resolveRootSequence" : "resolveRelativeSequence", MTD_RESOLVE_CTX);
            cob.astore(seqSlot);
        }

        Label donePath = cob.newLabel();
        for (int i = 0; i < steps.size(); i++) {
            cob.aload(seqSlot);
            cob.invokeinterface(XPathBytecodeCompiler.CD_SEQUENCE, "isEmpty", MethodTypeDesc.of(ConstantDescs.CD_boolean));
            cob.ifne(donePath);
            emitStepOnSequence(cob, steps.get(i), seqSlot, pool, controllerSlot, varCtx);
        }
        cob.labelBinding(donePath);
        cob.aload(seqSlot);
    }

    private static void emitStepOnSequence(CodeBuilder cob, StepExpr step, int seqSlot,
                                           StylesheetConstantPool pool, int controllerSlot, PrimitiveVarContext varCtx) {
        if (step.predicates().isEmpty()) {
            if (step.nodeTest() instanceof NameTest nt && pool != null) {
                String uri = step.resolvedName() != null ? step.resolvedName().uri() : nt.uri();
                String local = step.resolvedName() != null ? step.resolvedName().localName() : nt.localName();
                if (uri == null && "xml".equals(nt.prefix())) {
                    uri = "http://www.w3.org/XML/1998/namespace";
                }
                int preFp = pool.resolveFingerprint(uri != null ? uri : "", local);
                if (preFp >= 0) {
                    cob.aload(controllerSlot);
                    cob.aload(seqSlot);
                    emitNodeTestArgs(cob, step);
                    cob.loadConstant(preFp);
                    cob.invokestatic(CD_PATH_HELPER, "stepName", MTD_STEP_NAME_FP);
                    cob.astore(seqSlot);
                    return;
                }
            }
            cob.aload(seqSlot);
            emitNodeTestArgs(cob, step);
            String mName = switch (step.nodeTest()) {
                case NameTest _ -> "stepName";
                case WildcardTest _ -> "stepWildcard";
                case KindTest _ -> "stepKind";
            };
            MethodTypeDesc mtd = switch (step.nodeTest()) {
                case NameTest _ -> MTD_STEP_NAME;
                case WildcardTest _ -> MTD_STEP_WILDCARD;
                case KindTest _ -> MTD_STEP_KIND;
            };
            cob.invokestatic(CD_PATH_HELPER, mName, mtd);
            cob.astore(seqSlot);
            return;
        }

        int stateSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.aload(seqSlot);
        emitNodeTestArgs(cob, step);
        String beginName = switch (step.nodeTest()) {
            case NameTest _ -> "beginStepName";
            case WildcardTest _ -> "beginStepWildcard";
            case KindTest _ -> "beginStepKind";
        };
        MethodTypeDesc beginMtd = switch (step.nodeTest()) {
            case NameTest _ -> MTD_BEGIN_STEP_NAME;
            case WildcardTest _ -> MTD_BEGIN_STEP_WILDCARD;
            case KindTest _ -> MTD_BEGIN_STEP_KIND;
        };
        cob.invokestatic(CD_PATH_HELPER, beginName, beginMtd);
        cob.astore(stateSlot);

        Label stateNull = cob.newLabel();
        Label stepDone = cob.newLabel();
        cob.aload(stateSlot);
        cob.ifnull(stateNull);

        Label ctxLoop = cob.newLabel();
        Label ctxEnd = cob.newLabel();
        int activeStoreSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.labelBinding(ctxLoop);
        cob.aload(stateSlot);
        cob.invokevirtual(CD_STEP_STATE, "nextContext", MethodTypeDesc.of(ConstantDescs.CD_boolean));
        cob.ifeq(ctxEnd);

        cob.aload(stateSlot);
        cob.invokevirtual(CD_STEP_STATE, "currentStore", MethodTypeDesc.of(XPathBytecodeCompiler.CD_NODE_STORE));
        cob.astore(activeStoreSlot);

        Label nextCtx = cob.newLabel();
        for (XPathNode pred : step.predicates()) {
            emitStepPredicate(cob, pred, stateSlot, activeStoreSlot, nextCtx, pool, controllerSlot, varCtx);
        }
        cob.aload(stateSlot);
        cob.invokevirtual(CD_STEP_STATE, "commitContextSurvivors", ConstantDescs.MTD_void);
        cob.labelBinding(nextCtx);
        cob.goto_(ctxLoop);

        cob.labelBinding(ctxEnd);
        cob.aload(stateSlot);
        cob.invokevirtual(CD_STEP_STATE, "finishStep", MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE));
        cob.astore(seqSlot);
        cob.goto_(stepDone);

        cob.labelBinding(stateNull);
        cob.invokestatic(XPathBytecodeCompiler.CD_SEQUENCE, "empty", MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE), true);
        cob.astore(seqSlot);
        cob.labelBinding(stepDone);
    }

    private static void emitStepPredicate(CodeBuilder cob, XPathNode pred, int stateSlot, int activeStoreSlot,
                                          Label nextCtx, StylesheetConstantPool pool, int controllerSlot, PrimitiveVarContext varCtx) {
        if (XPathAstAnalysis.isLastCall(pred)) {
            cob.aload(stateSlot);
            cob.invokevirtual(CD_STEP_STATE, "applyLast", MethodTypeDesc.of(ConstantDescs.CD_boolean));
            cob.ifeq(nextCtx);
            return;
        }
        Long constPos = XPathAstAnalysis.extractConstantPosition(pred);
        if (constPos != null) {
            cob.aload(stateSlot);
            cob.loadConstant(constPos.longValue());
            cob.invokevirtual(CD_STEP_STATE, "applyPosition", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_long));
            cob.ifeq(nextCtx);
            return;
        }

        boolean needsPush = XPathAstAnalysis.needsIterationPush(pred, pool != null);
        boolean useBoolFastPath = !needsPush && PatternPredicateBytecodeCompiler.isStaticallyNonNumeric(pred);
        int iSlot = cob.allocateLocal(TypeKind.INT);
        int countSlot = cob.allocateLocal(TypeKind.INT);
        int candNodeSlot = cob.allocateLocal(TypeKind.INT);
        int resSlot = useBoolFastPath ? -1 : cob.allocateLocal(TypeKind.REFERENCE);
        int boolResSlot = useBoolFastPath ? cob.allocateLocal(TypeKind.INT) : -1;

        cob.aload(stateSlot);
        cob.invokevirtual(CD_STEP_STATE, "beginPredicate", ConstantDescs.MTD_void);
        cob.aload(stateSlot);
        cob.invokevirtual(CD_STEP_STATE, "currentCount", MethodTypeDesc.of(ConstantDescs.CD_int));
        cob.istore(countSlot);
        cob.iconst_0();
        cob.istore(iSlot);

        Label candLoop = cob.newLabel();
        Label candEnd = cob.newLabel();
        cob.labelBinding(candLoop);
        cob.iload(iSlot);
        cob.iload(countSlot);
        cob.if_icmpge(candEnd);

        cob.aload(stateSlot);
        cob.iload(iSlot);
        cob.invokevirtual(CD_STEP_STATE, "candidateNodeId", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
        cob.istore(candNodeSlot);

        if (useBoolFastPath) {
            XPathBytecodeCompiler.emitTest(cob, pred, pool, controllerSlot, activeStoreSlot, candNodeSlot, varCtx);
            cob.istore(boolResSlot);
            cob.aload(stateSlot);
            cob.iload(boolResSlot);
            cob.iload(iSlot);
            cob.invokevirtual(CD_STEP_STATE, "acceptIfTrue",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean, ConstantDescs.CD_int));
        } else {
            if (needsPush) {
                cob.aload(stateSlot);
                cob.aload(controllerSlot);
                cob.iload(iSlot);
                cob.invokevirtual(CD_STEP_STATE, "pushCandidateIteration",
                        MethodTypeDesc.of(ConstantDescs.CD_void, XPathBytecodeCompiler.CD_CONTROLLER, ConstantDescs.CD_int));
                cob.trying(tryCob -> {
                    XPathBytecodeCompiler.emitSubExpr(tryCob, pred, pool, controllerSlot, activeStoreSlot, candNodeSlot, varCtx);
                    tryCob.astore(resSlot);
                    tryCob.aload(controllerSlot);
                    tryCob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "popIteration", ConstantDescs.MTD_void);
                }, catches -> catches.catching(CD_THROWABLE, catchCob -> {
                    int exSlot = catchCob.allocateLocal(TypeKind.REFERENCE);
                    catchCob.astore(exSlot);
                    catchCob.aload(controllerSlot);
                    catchCob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "popIteration", ConstantDescs.MTD_void);
                    catchCob.aload(exSlot);
                    catchCob.athrow();
                }));
            } else {
                XPathBytecodeCompiler.emitSubExpr(cob, pred, pool, controllerSlot, activeStoreSlot, candNodeSlot, varCtx);
                cob.astore(resSlot);
            }

            cob.aload(stateSlot);
            cob.aload(resSlot);
            cob.iload(iSlot);
            cob.invokevirtual(CD_STEP_STATE, "acceptIfMatches",
                    MethodTypeDesc.of(ConstantDescs.CD_void, XPathBytecodeCompiler.CD_SEQUENCE, ConstantDescs.CD_int));
        }
        cob.iinc(iSlot, 1);
        cob.goto_(candLoop);

        cob.labelBinding(candEnd);
        cob.aload(stateSlot);
        cob.invokevirtual(CD_STEP_STATE, "endPredicate", MethodTypeDesc.of(ConstantDescs.CD_boolean));
        cob.ifeq(nextCtx);
    }

    private static void emitNodeTestArgs(CodeBuilder cob, StepExpr step) {
        cob.loadConstant(step.axis().ordinal());
        switch (step.nodeTest()) {
            case NameTest nt -> {
                String uri = step.resolvedName() != null ? step.resolvedName().uri() : nt.uri();
                String local = step.resolvedName() != null ? step.resolvedName().localName() : nt.localName();
                if (uri == null && "xml".equals(nt.prefix())) {
                    uri = "http://www.w3.org/XML/1998/namespace";
                }
                boolean disallowNsPrefix = (step.resolvedName() != null && !step.resolvedName().prefix().isEmpty())
                        || (nt.prefix() != null && !nt.prefix().isEmpty())
                        || (uri != null && !uri.isEmpty());
                cob.loadConstant(uri != null ? uri : "");
                cob.loadConstant(local);
                cob.loadConstant(disallowNsPrefix ? 1 : 0);
            }
            case WildcardTest wt -> {
                if (wt.localName() != null) {
                    cob.iconst_1();
                    cob.loadConstant(wt.localName());
                } else if (wt.uri() != null || "xml".equals(wt.prefix())) {
                    cob.iconst_2();
                    cob.loadConstant(wt.uri() != null ? wt.uri() : "http://www.w3.org/XML/1998/namespace");
                } else {
                    cob.iconst_0();
                    cob.aconst_null();
                }
            }
            case KindTest kt -> PatternBytecodeCompiler.emitKindTestArgs(cob, kt);
        }
    }
}
