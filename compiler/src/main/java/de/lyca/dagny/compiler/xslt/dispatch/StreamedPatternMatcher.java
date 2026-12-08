// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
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
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.streaming.StaxStreamCursor;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.PatternRuntimeHelper;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class StreamedPatternMatcher {

    private StreamedPatternMatcher() {}

    static boolean matchesStreamedPattern(XPathNode patternAst, Controller controller, StreamedNodeItem sni, Map<String, Sequence> vars) {
        if (patternAst == null) return false;
        if (patternAst instanceof BinaryExpr bin) {
            if (bin.op() == BinaryOp.UNION) {
                return matchesStreamedPattern(bin.left(), controller, sni, vars) || matchesStreamedPattern(bin.right(), controller, sni, vars);
            }
            if (bin.op() == BinaryOp.INTERSECT) {
                return matchesStreamedPattern(bin.left(), controller, sni, vars) && matchesStreamedPattern(bin.right(), controller, sni, vars);
            }
            if (bin.op() == BinaryOp.EXCEPT) {
                return matchesStreamedPattern(bin.left(), controller, sni, vars) && !matchesStreamedPattern(bin.right(), controller, sni, vars);
            }
        }
        if (patternAst instanceof ContextItemExpr) {
            return true;
        }
        if (patternAst instanceof WildcardExpr) {
            return sni.nodeKind() == NodeKind.ELEMENT;
        }
        if (patternAst instanceof FilterExpr filter) {
            if (!matchesStreamedPattern(filter.expr(), controller, sni, vars)) {
                return false;
            }
            for (XPathNode pred : filter.predicates()) {
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, sni, 1, 1, vars);
                Sequence res;
                try {
                    res = XPathEvaluator.eval(pred, ctx);
                } catch (StaticError se) {
                    throw se;
                } catch (DynamicError de) {
                    if ("XTDE0640".equals(de.errorCode())) {
                        throw de;
                    }
                    return false;
                } catch (Exception e) {
                    return false;
                }
                Item head = res != null ? res.head() : null;
                if (res != null && res.size() == 1 && head instanceof AtomicItem ai && PatternMatcher.isNumeric(ai.atomicType())) {
                    if (!XPathEvaluator.matchesPosition(ai, 1)) {
                        return false;
                    }
                } else {
                    boolean ebv;
                    try {
                        ebv = XdmCoercion.effectiveBooleanValue(res);
                    } catch (Exception e) {
                        return false;
                    }
                    if (!ebv) {
                        return false;
                    }
                }
            }
            return true;
        }
        if (patternAst instanceof StepExpr step) {
            return matchesStreamedStep(step, controller, sni, vars);
        }
        if (patternAst instanceof PathExpr path) {
            if (path.steps().isEmpty()) {
                return path.isAbsolute() && sni.nodeKind() == NodeKind.DOCUMENT;
            }
            int stepCount = path.steps().size();
            StepExpr lastStep = path.steps().get(stepCount - 1);
            if (!matchesStreamedStep(lastStep, controller, sni, vars)) {
                return false;
            }
            if (stepCount == 1) {
                if (path.isAbsolute()) {
                    if (sni.nodeKind() == NodeKind.ELEMENT) {
                        return sni.depth() == 1;
                    }
                    return false;
                }
                return true;
            }
            StreamContext sc = sni.streamContext();
            if (sc == null || sc.cursor() == null) {
                return false;
            }
            List<StaxStreamCursor.AncestorElement> stack = sc.cursor().getAncestorStack();
            List<StaxStreamCursor.AncestorElement> ancestors;
            if (sni.nodeKind() == NodeKind.ELEMENT) {
                if (stack.size() <= 1) {
                    ancestors = Collections.emptyList();
                } else {
                    ancestors = stack.subList(0, stack.size() - 1);
                }
            } else {
                ancestors = stack;
            }
            return matchStreamedPathSteps(path.steps(), stepCount - 2, ancestors, ancestors.size() - 1, sc, controller, path.isAbsolute(), vars);
        }
        return false;
    }

    private static boolean matchStreamedPathSteps(
            List<StepExpr> steps, int stepIdx,
            List<StaxStreamCursor.AncestorElement> ancestors, int ancestorIdx,
            StreamContext sc, Controller controller,
            boolean isAbsolute, Map<String, Sequence> vars) {

        if (stepIdx < 0) {
            if (isAbsolute) {
                return ancestorIdx == -1;
            }
            return true;
        }

        if (ancestorIdx < 0) {
            return false;
        }

        StepExpr step = steps.get(stepIdx);
        StepExpr nextStep = steps.get(stepIdx + 1);

        if (step.axis() == Axis.DESCENDANT || step.axis() == Axis.DESCENDANT_OR_SELF) {
            if (stepIdx == 0) {
                return true;
            }
            StepExpr prevStep = steps.get(stepIdx - 1);
            for (int a = ancestorIdx; a >= 0; a--) {
                StreamedNodeItem aNode = StreamedNodeItem.forAncestor(sc, ancestors.get(a), a + 1);
                if (matchesStreamedStep(prevStep, controller, aNode, vars)) {
                    if (matchStreamedPathSteps(steps, stepIdx - 2, ancestors, a - 1, sc, controller, isAbsolute, vars)) {
                        return true;
                    }
                }
            }
            return false;
        } else if (nextStep.axis() == Axis.DESCENDANT) {
            for (int a = ancestorIdx; a >= 0; a--) {
                StreamedNodeItem aNode = StreamedNodeItem.forAncestor(sc, ancestors.get(a), a + 1);
                if (matchesStreamedStep(step, controller, aNode, vars)) {
                    if (matchStreamedPathSteps(steps, stepIdx - 1, ancestors, a - 1, sc, controller, isAbsolute, vars)) {
                        return true;
                    }
                }
            }
            return false;
        } else {
            StreamedNodeItem aNode = StreamedNodeItem.forAncestor(sc, ancestors.get(ancestorIdx), ancestorIdx + 1);
            if (!matchesStreamedStep(step, controller, aNode, vars)) {
                return false;
            }
            return matchStreamedPathSteps(steps, stepIdx - 1, ancestors, ancestorIdx - 1, sc, controller, isAbsolute, vars);
        }
    }

    static boolean matchesStreamedStep(StepExpr step, Controller controller, StreamedNodeItem sni, Map<String, Sequence> vars) {
        return matchesStreamedStep(step, controller, sni, vars, 1);
    }

    static boolean matchesStreamedStep(StepExpr step, Controller controller, StreamedNodeItem sni, Map<String, Sequence> vars, int position) {
        byte kind = sni.nodeKind();
        if (step.axis() == Axis.ATTRIBUTE) {
            if (kind != NodeKind.ATTRIBUTE) return false;
        } else if (step.axis() == Axis.SELF) {
            // self matches any kind
        } else {
            if (kind == NodeKind.ATTRIBUTE) return false;
            if (kind == NodeKind.DOCUMENT && !(step.nodeTest() instanceof KindTest kt && kt.kind() == NodeKind.DOCUMENT)) return false;
        }
        if (!matchesNodeTest(step.nodeTest(), sni, step.axis())) {
            return false;
        }
        if (!step.predicates().isEmpty()) {
            for (XPathNode pred : step.predicates()) {
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, sni, position, -1, vars);
                Sequence res;
                try {
                    res = XPathEvaluator.eval(pred, ctx);
                } catch (StaticError se) {
                    throw se;
                } catch (DynamicError de) {
                    if ("XTDE0640".equals(de.errorCode())) {
                        throw de;
                    }
                    return false;
                } catch (Exception e) {
                    return false;
                }
                Item head = res != null ? res.head() : null;
                if (res != null && res.size() == 1 && head instanceof AtomicItem ai && PatternMatcher.isNumeric(ai.atomicType())) {
                    if (!XPathEvaluator.matchesPosition(ai, position)) {
                        return false;
                    }
                } else {
                    boolean ebv;
                    try {
                        ebv = XdmCoercion.effectiveBooleanValue(res);
                    } catch (Exception e) {
                        return false;
                    }
                    if (!ebv) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    static boolean matchesNodeTest(NodeTest test, XdmNode node, Axis axis) {
        byte kind = node.nodeKind();
        if (test instanceof NameTest nt) {
            if (axis == Axis.ATTRIBUTE) {
                if (kind != NodeKind.ATTRIBUTE) return false;
            } else if (axis != Axis.SELF) {
                if (kind != NodeKind.ELEMENT) return false;
            }
            if (!Objects.equals(nt.localName(), node.localName())) {
                return false;
            }
            String nodeUri = node.uri();
            if (nt.uri() != null) {
                return Objects.equals(nt.uri(), nodeUri);
            } else {
                return nodeUri == null || nodeUri.isEmpty();
            }
        } else if (test instanceof KindTest kt) {
            if (kt.kind() != NodeKind.ANY && kt.kind() != kind) {
                return false;
            }
            if (kt.kind() == NodeKind.DOCUMENT) {
                if (kt.elementTest() != null && node instanceof NodeItem ni) {
                    return PatternMatcher.matchesNodeTest(kt, ni.nodeStore(), ni.nodeId(), axis);
                }
                return true;
            }
            if (kt.name() != null && !kt.name().equals("*") && !PatternRuntimeHelper.matchesKindName(node.localName(), node.uri(), kt.kind(), kt.name())) {
                return false;
            }
            return kt.typeName() == null || PatternRuntimeHelper.matchesKindType(kind, kt.typeName());
        } else if (test instanceof WildcardTest wt) {
            if (axis == Axis.ATTRIBUTE) {
                if (kind != NodeKind.ATTRIBUTE) return false;
            } else if (axis != Axis.SELF) {
                if (kind != NodeKind.ELEMENT) return false;
            }
            if (wt.localName() != null) {
                return Objects.equals(wt.localName(), node.localName());
            }
            if (wt.uri() != null) {
                return Objects.equals(wt.uri(), node.uri());
            }
            if (wt.prefix() != null) {
                return Objects.equals(wt.prefix(), node.prefix());
            }
            return true;
        }
        return false;
    }
}
