package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilter;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.fn.XPathFunction;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.*;

import java.util.*;

/**
 * Primitive AST evaluator for XPath 3.1 expressions over {@link NodeStore}.
 */
public final class XPathEvaluator {

    private static final FunctionRegistry FUNCTIONS = FunctionRegistry.standard();

    private XPathEvaluator() {}

    public static Sequence eval(XPathNode node, NodeStore store, int contextNode, Map<String, Sequence> vars) {
        if (node == null) {
            return Sequence.empty();
        }

        if (node instanceof PathExpr path) {
            return evalPath(path, store, contextNode, vars);
        }

        if (node instanceof StepExpr step) {
            return evalStep(List.of(contextNode), step, store, vars);
        }

        if (node instanceof ContextItemExpr) {
            return NodeItem.of(store, contextNode);
        }

        if (node instanceof LiteralExpr lit) {
            return lit.value();
        }

        if (node instanceof VariableRefExpr var) {
            Sequence val = vars.get(var.localName());
            return val != null ? val : Sequence.empty();
        }

        if (node instanceof BinaryExpr bin) {
            return evalBinary(bin, store, contextNode, vars);
        }

        if (node instanceof FunctionCallExpr fn) {
            return evalFunction(fn, store, contextNode, vars);
        }

        return Sequence.empty();
    }

    private static Sequence evalPath(PathExpr path, NodeStore store, int contextNode, Map<String, Sequence> vars) {
        List<Integer> current;
        if (path.isAbsolute()) {
            current = List.of(store.getDocumentNode());
        } else {
            current = List.of(contextNode);
        }

        for (StepExpr step : path.steps()) {
            Sequence nextSeq = evalStep(current, step, store, vars);
            if (nextSeq.isEmpty()) {
                return Sequence.empty();
            }
            if (nextSeq instanceof NodeSequence ns) {
                List<Integer> nextList = new ArrayList<>(ns.size());
                ns.forEachNodeId(nextList::add);
                current = nextList;
            } else {
                return nextSeq;
            }
        }

        int[] nodeIds = current.stream().mapToInt(Integer::intValue).toArray();
        return NodeSequence.of(store, nodeIds, nodeIds.length);
    }

    private static Sequence evalStep(List<Integer> contextNodes, StepExpr step, NodeStore store, Map<String, Sequence> vars) {
        AxisKind axis = toRuntimeAxis(step.axis());
        NodeFilter filter = toRuntimeFilter(step.nodeTest(), step.axis());

        List<Integer> result = new ArrayList<>();
        for (int ctx : contextNodes) {
            NodeSequence matches = AxisNavigator.select(axis, store, ctx, filter);
            matches.forEachNodeId(nodeId -> {
                if (step.predicates().isEmpty() || testPredicates(step.predicates(), store, nodeId, vars)) {
                    result.add(nodeId);
                }
            });
        }

        int[] nodeIds = result.stream().mapToInt(Integer::intValue).toArray();
        return NodeSequence.of(store, nodeIds, nodeIds.length);
    }

    private static boolean testPredicates(List<XPathNode> predicates, NodeStore store, int nodeId, Map<String, Sequence> vars) {
        for (XPathNode pred : predicates) {
            Sequence res = eval(pred, store, nodeId, vars);
            if (!XdmCoercion.effectiveBooleanValue(res)) {
                return false;
            }
        }
        return true;
    }

    private static Sequence evalBinary(BinaryExpr bin, NodeStore store, int contextNode, Map<String, Sequence> vars) {
        Sequence left = eval(bin.left(), store, contextNode, vars);
        Sequence right = eval(bin.right(), store, contextNode, vars);

        return switch (bin.op()) {
            case OR -> BooleanValue.of(XdmCoercion.effectiveBooleanValue(left) || XdmCoercion.effectiveBooleanValue(right));
            case AND -> BooleanValue.of(XdmCoercion.effectiveBooleanValue(left) && XdmCoercion.effectiveBooleanValue(right));
            case EQ, EQ_V -> compare(left, right, (a, b) -> a == b, (a, b) -> a.equals(b));
            case NE, NE_V -> compare(left, right, (a, b) -> a != b, (a, b) -> !a.equals(b));
            case LT, LT_V -> compare(left, right, (a, b) -> a < b, (a, b) -> a.compareTo(b) < 0);
            case LE, LE_V -> compare(left, right, (a, b) -> a <= b, (a, b) -> a.compareTo(b) <= 0);
            case GT, GT_V -> compare(left, right, (a, b) -> a > b, (a, b) -> a.compareTo(b) > 0);
            case GE, GE_V -> compare(left, right, (a, b) -> a >= b, (a, b) -> a.compareTo(b) >= 0);
            case PLUS -> arithmetic(left, right, Double::sum);
            case MINUS -> arithmetic(left, right, (a, b) -> a - b);
            default -> Sequence.empty();
        };
    }

    private static Sequence compare(Sequence left, Sequence right, DoublePredicate numPred, StringPredicate strPred) {
        if (left.isEmpty() || right.isEmpty()) return BooleanValue.FALSE;
        String s1 = left.head().stringValue();
        String s2 = right.head().stringValue();

        try {
            double d1 = Double.parseDouble(s1);
            double d2 = Double.parseDouble(s2);
            return BooleanValue.of(numPred.test(d1, d2));
        } catch (NumberFormatException ignored) {
            return BooleanValue.of(strPred.test(s1, s2));
        }
    }

    private static Sequence arithmetic(Sequence left, Sequence right, DoubleBinaryOp op) {
        if (left.isEmpty() || right.isEmpty()) return Sequence.empty();
        double d1 = Double.parseDouble(left.head().stringValue());
        double d2 = Double.parseDouble(right.head().stringValue());
        return DoubleValue.of(op.apply(d1, d2));
    }

    private static Sequence evalFunction(FunctionCallExpr fn, NodeStore store, int contextNode, Map<String, Sequence> vars) {
        List<Sequence> argValues = new ArrayList<>();
        for (XPathNode arg : fn.arguments()) {
            argValues.add(eval(arg, store, contextNode, vars));
        }
        XPathFunction func = FUNCTIONS.lookup(FunctionRegistry.FN_URI, fn.localName(), argValues.size());
        if (func != null) {
            return func.call(argValues.toArray(new Sequence[0]));
        }
        return Sequence.empty();
    }

    private static AxisKind toRuntimeAxis(Axis axis) {
        return switch (axis) {
            case CHILD -> AxisKind.CHILD;
            case DESCENDANT -> AxisKind.DESCENDANT;
            case ATTRIBUTE -> AxisKind.ATTRIBUTE;
            case SELF -> AxisKind.SELF;
            case DESCENDANT_OR_SELF -> AxisKind.DESCENDANT_OR_SELF;
            case FOLLOWING_SIBLING -> AxisKind.FOLLOWING_SIBLING;
            case FOLLOWING -> AxisKind.FOLLOWING;
            case NAMESPACE -> AxisKind.NAMESPACE;
            case PARENT -> AxisKind.PARENT;
            case ANCESTOR -> AxisKind.ANCESTOR;
            case PRECEDING_SIBLING -> AxisKind.PRECEDING_SIBLING;
            case PRECEDING -> AxisKind.PRECEDING;
            case ANCESTOR_OR_SELF -> AxisKind.ANCESTOR_OR_SELF;
        };
    }

    private static NodeFilter toRuntimeFilter(NodeTest test, Axis axis) {
        if (test instanceof NameTest nt) {
            return NodeFilters.byLocalName(nt.localName());
        }
        if (test instanceof WildcardTest) {
            return axis == Axis.ATTRIBUTE ? NodeFilters.attributes() : NodeFilters.elements();
        }
        if (test instanceof KindTest kt) {
            if (kt.kind() == NodeKind.ANY) return NodeFilters.anyNode();
            return NodeFilters.byKind(kt.kind());
        }
        return NodeFilters.anyNode();
    }

    @FunctionalInterface
    private interface DoublePredicate { boolean test(double a, double b); }

    @FunctionalInterface
    private interface StringPredicate { boolean test(String a, String b); }

    @FunctionalInterface
    private interface DoubleBinaryOp { double apply(double a, double b); }
}
