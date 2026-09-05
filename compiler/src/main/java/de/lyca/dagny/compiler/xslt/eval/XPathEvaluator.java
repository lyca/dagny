package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilter;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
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

    public record DynamicContext(NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars) {
        public static DynamicContext of(NodeStore store, int contextNode) {
            return new DynamicContext(store, contextNode, 1, 1, Collections.emptyMap());
        }

        public static DynamicContext of(NodeStore store, int contextNode, Map<String, Sequence> vars) {
            return new DynamicContext(store, contextNode, 1, 1, vars != null ? vars : Collections.emptyMap());
        }
    }

    private XPathEvaluator() {}

    public static Sequence eval(XPathNode node, NodeStore store, int contextNode, Map<String, Sequence> vars) {
        return eval(node, DynamicContext.of(store, contextNode, vars));
    }

    public static Sequence eval(XPathNode node, DynamicContext ctx) {
        if (node == null) {
            return Sequence.empty();
        }

        if (node instanceof PathExpr path) {
            return evalPath(path, ctx);
        }

        if (node instanceof StepExpr step) {
            return evalStep(List.of(ctx.contextNode()), step, ctx);
        }

        if (node instanceof ContextItemExpr) {
            return NodeItem.of(ctx.store(), ctx.contextNode());
        }

        if (node instanceof LiteralExpr lit) {
            return lit.value();
        }

        if (node instanceof VariableRefExpr var) {
            Sequence val = ctx.vars().get(var.localName());
            return val != null ? val : Sequence.empty();
        }

        if (node instanceof BinaryExpr bin) {
            return evalBinary(bin, ctx);
        }

        if (node instanceof FunctionCallExpr fn) {
            return evalFunction(fn, ctx);
        }

        return Sequence.empty();
    }

    private static Sequence evalPath(PathExpr path, DynamicContext ctx) {
        List<Integer> current;
        if (path.isAbsolute()) {
            current = List.of(ctx.store().getDocumentNode());
        } else {
            current = List.of(ctx.contextNode());
        }

        for (StepExpr step : path.steps()) {
            Sequence nextSeq = evalStep(current, step, ctx);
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
        return NodeSequence.of(ctx.store(), nodeIds, nodeIds.length);
    }

    private static Sequence evalStep(List<Integer> contextNodes, StepExpr step, DynamicContext ctx) {
        AxisKind axis = toRuntimeAxis(step.axis());
        NodeFilter filter = toRuntimeFilter(step.nodeTest(), step.axis());

        List<Integer> result = new ArrayList<>();
        for (int c : contextNodes) {
            NodeSequence matches = AxisNavigator.select(axis, ctx.store(), c, filter);
            List<Integer> candidateList = new ArrayList<>(matches.size());
            matches.forEachNodeId(candidateList::add);

            int count = candidateList.size();
            for (int i = 0; i < count; i++) {
                int nodeId = candidateList.get(i);
                DynamicContext stepCtx = new DynamicContext(ctx.store(), nodeId, i + 1, count, ctx.vars());
                if (step.predicates().isEmpty() || testPredicates(step.predicates(), stepCtx)) {
                    result.add(nodeId);
                }
            }
        }

        int[] nodeIds = result.stream().mapToInt(Integer::intValue).toArray();
        return NodeSequence.of(ctx.store(), nodeIds, nodeIds.length);
    }

    private static boolean testPredicates(List<XPathNode> predicates, DynamicContext ctx) {
        for (XPathNode pred : predicates) {
            Sequence res = eval(pred, ctx);
            Item head = res.head();
            if (head instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                long pos = Math.round(ai.asDouble());
                if (pos != ctx.position()) {
                    return false;
                }
            } else if (!XdmCoercion.effectiveBooleanValue(res)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isNumeric(AtomicType type) {
        return type == AtomicType.INTEGER || type == AtomicType.DECIMAL ||
               type == AtomicType.DOUBLE || type == AtomicType.FLOAT;
    }

    private static Sequence evalBinary(BinaryExpr bin, DynamicContext ctx) {
        Sequence left = eval(bin.left(), ctx);
        Sequence right = eval(bin.right(), ctx);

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

    private static Sequence evalFunction(FunctionCallExpr fn, DynamicContext ctx) {
        String name = fn.localName();

        // Context-aware functions
        if (name.equals("position") && fn.arguments().isEmpty()) {
            return IntegerValue.of(ctx.position());
        }
        if (name.equals("last") && fn.arguments().isEmpty()) {
            return IntegerValue.of(ctx.size());
        }

        // 0-arity context-item defaulting functions
        if (fn.arguments().isEmpty()) {
            if (name.equals("string")) {
                return StringValue.of(ctx.store().getRawValue(ctx.contextNode()).toString());
            }
            if (name.equals("string-length")) {
                return IntegerValue.of(ctx.store().getRawValue(ctx.contextNode()).length());
            }
            if (name.equals("normalize-space")) {
                return BuiltInFunctions.normalizeSpace(StringValue.of(ctx.store().getRawValue(ctx.contextNode()).toString()));
            }
            if (name.equals("number")) {
                return BuiltInFunctions.number(StringValue.of(ctx.store().getRawValue(ctx.contextNode()).toString()));
            }
            if (name.equals("local-name")) {
                int code = ctx.store().getNameCode(ctx.contextNode());
                return StringValue.of(code != -1 ? ctx.store().getNamePool().getLocalName(code) : "");
            }
            if (name.equals("name")) {
                int code = ctx.store().getNameCode(ctx.contextNode());
                if (code == -1) return StringValue.EMPTY;
                String prefix = ctx.store().getNamePool().getPrefix(code);
                String local = ctx.store().getNamePool().getLocalName(code);
                return StringValue.of(prefix.isEmpty() ? local : prefix + ":" + local);
            }
        }

        // 1-arity node-name functions
        if (fn.arguments().size() == 1) {
            if (name.equals("local-name")) {
                Sequence arg = eval(fn.arguments().get(0), ctx);
                if (arg.head() instanceof NodeItem ni) {
                    int code = ctx.store().getNameCode(ni.nodeId());
                    return StringValue.of(code != -1 ? ctx.store().getNamePool().getLocalName(code) : "");
                }
                return StringValue.EMPTY;
            }
            if (name.equals("name")) {
                Sequence arg = eval(fn.arguments().get(0), ctx);
                if (arg.head() instanceof NodeItem ni) {
                    int code = ctx.store().getNameCode(ni.nodeId());
                    if (code == -1) return StringValue.EMPTY;
                    String prefix = ctx.store().getNamePool().getPrefix(code);
                    String local = ctx.store().getNamePool().getLocalName(code);
                    return StringValue.of(prefix.isEmpty() ? local : prefix + ":" + local);
                }
                return StringValue.EMPTY;
            }
        }

        List<Sequence> argValues = new ArrayList<>();
        for (XPathNode arg : fn.arguments()) {
            argValues.add(eval(arg, ctx));
        }
        XPathFunction func = FUNCTIONS.lookup(FunctionRegistry.FN_URI, name, argValues.size());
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
