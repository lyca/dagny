package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.runtime.error.*;

import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.Frame;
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
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.xdm.*;
import de.lyca.dagny.runtime.collation.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.math.BigDecimal;
import java.math.MathContext;

import java.util.*;

/**
 * Primitive AST evaluator for XPath 3.1 expressions over {@link NodeStore}.
 */
public final class XPathEvaluator {
    static final ThreadLocal<Boolean> INSIDE_FUNCTION_ITEM = ThreadLocal.withInitial(() -> false);
    static final FunctionRegistry FUNCTIONS = FunctionRegistry.standard();


    public record DynamicContext(
            Controller controller,
            NodeStore store,
            int contextNode,
            int position,
            int size,
            Map<String, Sequence> vars,
            Item contextItem,
            int currentNode,
            Item currentItem,
            boolean isExplicitPosition,
            boolean isFocusAbsent,
            boolean isDynamicEvaluation,
            String baseUri,
            boolean isSchemaAware,
            String defaultCollation,
            boolean isStaticContext,
            Sequence[] slots
    ) implements DynamicCallContext {
        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition, boolean isFocusAbsent, boolean isDynamicEvaluation, String baseUri, boolean isSchemaAware, String defaultCollation, boolean isStaticContext) {
            this(controller, store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, isStaticContext, null);
        }

        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition, boolean isFocusAbsent, boolean isDynamicEvaluation, String baseUri, boolean isSchemaAware, String defaultCollation) {
            this(controller, store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, false, null);
        }

        public DynamicContext(NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition, boolean isFocusAbsent, boolean isDynamicEvaluation, String baseUri, boolean isSchemaAware, String defaultCollation, boolean isStaticContext) {
            this(Controller.current(), store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, isStaticContext, null);
        }

        public DynamicContext(NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition, boolean isFocusAbsent, boolean isDynamicEvaluation, String baseUri, boolean isSchemaAware, String defaultCollation) {
            this(store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, false);
        }

        private static String resolveDefaultCollation(Controller controller) {
            if (controller != null && controller.defaultCollation() != null) {
                return controller.defaultCollation();
            }
            Controller cur = Controller.current();
            if (cur != null && cur.defaultCollation() != null) {
                return cur.defaultCollation();
            }
            return CollationContext.getDefaultCollation();
        }

        public DynamicContext(NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition) {
            this(Controller.current(), store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, false, false, Controller.current() != null ? Controller.current().baseUri() : TransformRuntime.currentBaseUri(), false, resolveDefaultCollation(Controller.current()), false, null);
        }

        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition) {
            this(controller, store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, false, false, controller != null ? controller.baseUri() : TransformRuntime.currentBaseUri(), false, resolveDefaultCollation(controller), false, null);
        }

        public DynamicContext(NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem) {
            this(store, contextNode, position, size, vars, contextItem, currentNode, currentItem, false);
        }

        private static Item resolveItem(Controller controller, NodeStore store, int contextNode, Item contextItem) {
            if (contextItem != null) return contextItem;
            if (contextNode >= 1_000_000_000) {
                return controller != null ? controller.getSyntheticItem(contextNode) : TransformRuntime.getSyntheticItem(contextNode);
            }
            if (contextNode != NodeStore.NULL_NODE && store != null) {
                return NodeItem.of(store, contextNode);
            }
            if (controller != null && controller.hasStreamContext()) {
                return controller.currentStreamedNode();
            }
            return null;
        }

        public DynamicContext(Controller controller, Item contextItem, int position, int size, Map<String, Sequence> vars) {
            this(controller,
                    contextItem instanceof NodeItem ni ? ni.nodeStore() : null,
                    contextItem instanceof NodeItem ni ? ni.nodeId() : NodeStore.NULL_NODE,
                    position, size, vars,
                    contextItem,
                    contextItem instanceof NodeItem ni ? ni.nodeId() : NodeStore.NULL_NODE,
                    contextItem,
                    true, false, false,
                    controller != null ? controller.baseUri() : TransformRuntime.currentBaseUri(),
                    false, resolveDefaultCollation(controller), false, null);
        }

        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem) {
            this(controller, store, contextNode, position, size, vars,
                    resolveItem(controller, store, contextNode, contextItem),
                    contextNode,
                    resolveItem(controller, store, contextNode, contextItem),
                    false, false, false,
                    controller != null ? controller.baseUri() : TransformRuntime.currentBaseUri(),
                    false, resolveDefaultCollation(controller), false, null);
        }

        public DynamicContext(NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem) {
            this(Controller.current(), store, contextNode, position, size, vars, contextItem);
        }

        public DynamicContext(NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars) {
            this(Controller.current(), store, contextNode, position, size, vars, (Item) null);
        }

        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars) {
            this(controller, store, contextNode, position, size, vars, (Item) null);
        }

        public static DynamicContext of(Controller controller, NodeStore store, int contextNode, Map<String, Sequence> vars) {
            if (controller == null) {
                controller = Controller.current();
            }
            Item item = resolveItem(controller, store, contextNode, null);
            String baseUri = controller != null ? controller.baseUri() : TransformRuntime.currentBaseUri();
            boolean focusAbsent = (contextNode == NodeStore.NULL_NODE && item == null);
            return new DynamicContext(controller, store, contextNode, focusAbsent ? -1 : 1, focusAbsent ? -1 : 1, vars != null ? vars : Collections.emptyMap(), item, contextNode, item, false, focusAbsent, false, baseUri, false, resolveDefaultCollation(controller), false, null);
        }

        public static DynamicContext of(NodeStore store, int contextNode) {
            return of(Controller.current(), store, contextNode, Collections.emptyMap());
        }

        public static DynamicContext of(NodeStore store, int contextNode, Map<String, Sequence> vars) {
            return of(Controller.current(), store, contextNode, vars);
        }

        public static DynamicContext ofStatic(Map<String, Sequence> vars) {
            Controller c = Controller.current();
            String baseUri = c != null ? c.baseUri() : TransformRuntime.currentBaseUri();
            return new DynamicContext(c, null, -1, 1, 1, vars != null ? vars : Collections.emptyMap(), null, -1, null, false, true, false, baseUri, false, resolveDefaultCollation(c), true, null);
        }

        public Sequence getVariable(int slot) {
            if (slot >= 0) {
                if (slots != null && slot < slots.length && slots[slot] != null) {
                    return slots[slot];
                }
                if (controller != null && !isDynamicEvaluation) {
                    Sequence val = controller.lookupVariable(slot);
                    if (val != null) {
                        return val;
                    }
                }
            }
            return null;
        }

        public Sequence getVariable(int slot, StructuredQName qname) {
            Sequence val = getVariable(slot);
            if (val != null) {
                return val;
            }
            if (qname != null) {
                String varName = qname.prefix().isEmpty() ? qname.localName() : qname.prefix() + ":" + qname.localName();
                String localName = qname.localName();
                String eqName = qname.eqName();
                String clark = !qname.prefix().isEmpty() && !qname.uri().isEmpty() ? "Q{" + qname.uri() + "}" + localName : null;

                if (eqName != null) val = vars.get(eqName);
                if (val == null) val = vars.get(varName);
                if (val == null && clark != null) val = vars.get(clark);
                if (val == null && (qname.uri() == null || qname.uri().isEmpty())) val = vars.get(localName);
                if (val == null && eqName != null) val = vars.get("$" + eqName);
                if (val == null) val = vars.get("$" + varName);
                if (val == null && clark != null) val = vars.get("$" + clark);
                if (val == null && (qname.uri() == null || qname.uri().isEmpty())) val = vars.get("$" + localName);

                if (val == null && controller != null && !isDynamicEvaluation && !INSIDE_FUNCTION_ITEM.get()) {
                    if (eqName != null) val = controller.lookupVariable(eqName);
                    if (val == null) val = controller.lookupVariable(varName);
                    if (val == null && clark != null) val = controller.lookupVariable(clark);
                    if (val == null && (qname.uri() == null || qname.uri().isEmpty())) val = controller.lookupVariable(localName);
                }
            }
            return val;
        }

        public DynamicContext withVariable(int slot, String name, StructuredQName qname, Sequence value) {
            Map<String, Sequence> newVars = new HashMap<>(this.vars);
            if (name != null) {
                newVars.put(name, value);
                int colon = name.indexOf(':');
                if (colon > 0) {
                    newVars.put(name.substring(colon + 1), value);
                }
            }
            if (qname != null) {
                if (!qname.prefix().isEmpty()) {
                    newVars.put(qname.prefix() + ":" + qname.localName(), value);
                }
                if (!qname.uri().isEmpty()) {
                    newVars.put("Q{" + qname.uri() + "}" + qname.localName(), value);
                }
                newVars.put(qname.localName(), value);
            }
            Sequence[] newSlots;
            if (slot >= 0) {
                if (this.slots == null) {
                    newSlots = new Sequence[Math.max(16, slot + 1)];
                } else if (slot >= this.slots.length) {
                    newSlots = Arrays.copyOf(this.slots, Math.max(slot + 1, this.slots.length * 2));
                } else {
                    newSlots = this.slots.clone();
                }
                newSlots[slot] = value;
            } else {
                newSlots = this.slots;
            }
            return new DynamicContext(controller, store, contextNode, position, size, newVars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, isStaticContext, newSlots);
        }

        public DynamicContext withVariable(int slot, String name, Sequence value) {
            return withVariable(slot, name, null, value);
        }

        public DynamicContext withoutFocus() {
            return new DynamicContext(
                    this.controller,
                    this.store,
                    NodeStore.NULL_NODE,
                    -1,
                    -1,
                    this.vars,
                    null,
                    NodeStore.NULL_NODE,
                    null,
                    false,
                    true,
                    this.isDynamicEvaluation,
                    this.baseUri,
                    this.isSchemaAware,
                    this.defaultCollation,
                    this.isStaticContext,
                    this.slots
            );
        }

        public DynamicContext forFunctionBody(Map<String, Sequence> localVars, Sequence[] localSlots) {
            return new DynamicContext(
                    this.controller,
                    this.store,
                    NodeStore.NULL_NODE,
                    -1,
                    -1,
                    localVars != null ? localVars : Collections.emptyMap(),
                    null,
                    NodeStore.NULL_NODE,
                    null,
                    false,
                    true,
                    this.isDynamicEvaluation,
                    this.baseUri,
                    this.isSchemaAware,
                    this.defaultCollation,
                    this.isStaticContext,
                    localSlots
            );
        }

        public DynamicContext forFunctionBody(Map<String, Sequence> localVars) {
            return forFunctionBody(localVars, null);
        }
    }

    public static Sequence evalStatic(XPathNode node, Map<String, Sequence> vars) {
        return eval(node, DynamicContext.ofStatic(vars));
    }

    private XPathEvaluator() {}

    public static Sequence evaluate(XPathNode node, Controller controller, NodeStore store, int contextNode) {
        return eval(node, controller, store, contextNode, null);
    }

    public static Sequence evaluate(XPathNode node, Controller controller, NodeStore store, int contextNode, Map<String, Sequence> vars) {
        return eval(node, controller, store, contextNode, vars);
    }

    public static Sequence evaluate(XPathNode node, NodeStore store, int contextNode, Map<String, Sequence> vars) {
        return eval(node, null, store, contextNode, vars);
    }

    public static Sequence evaluate(XPathNode node, NodeStore store, int contextNode) {
        return eval(node, null, store, contextNode, null);
    }

    public static Sequence evaluate(XPathNode node, DynamicContext ctx) {
        return eval(node, ctx);
    }

    public static Sequence eval(XPathNode node, Controller controller, NodeStore store, int contextNode) {
        return eval(node, controller, store, contextNode, null);
    }

    public static Sequence eval(XPathNode node, Controller controller, NodeStore store, int contextNode, Map<String, Sequence> vars) {
        if (controller == null) {
            controller = Controller.current();
        }
        if (vars == null && controller != null) {
            vars = controller.currentVariables();
        }
        return eval(node, DynamicContext.of(controller, store, contextNode, vars));
    }

    public static Sequence eval(XPathNode node, NodeStore store, int contextNode, Map<String, Sequence> vars) {
        return eval(node, null, store, contextNode, vars);
    }

    public static Sequence eval(XPathNode node, DynamicContext ctx) {
        if (node == null) {
            return Sequence.empty();
        }
        String prevCollation = CollationContext.getDefaultCollation();
        if (ctx != null && ctx.defaultCollation() != null) {
            CollationContext.setDefaultCollation(ctx.defaultCollation());
        }
        try {
            return doEval(node, ctx);
        } finally {
            CollationContext.setDefaultCollation(prevCollation);
        }
    }

    private static Sequence doEval(XPathNode node, DynamicContext ctx) {
        return switch (node) {
            case ArgumentPlaceholder _ -> Sequence.empty();
            case ArrayConstructorExpr(var items, var isCurly, _, _) -> evalArrayConstructor(items, isCurly, ctx);
            case ArrowExpr(var target, var functionCall, _, _) -> evalArrow(target, functionCall, ctx);
            case BinaryExpr(var op, var left, var right, _, _) -> evalBinary(op, left, right, ctx);
            case CastExpr(var expr, var singleType, _, _) -> XPathCastEvaluator.evalCast(expr, singleType, ctx);
            case CastableExpr(var expr, var singleType, _, _) -> XPathCastEvaluator.evalCastable(expr, singleType, ctx);
            case ContextItemExpr _ -> evalContextItem(ctx);
            case DynamicFunctionCallExpr dynCall -> XPathFunctionEvaluator.evalDynamicFunctionCall(dynCall, ctx);
            case EmptySequenceExpr _ -> Sequence.empty();
            case FilterExpr(var expr, var predicates, _, _) -> evalFilter(expr, predicates, ctx);
            case ForExpr forExpr -> XPathFlworEvaluator.evalForExpr(forExpr, 0, ctx);
            case FunctionCallExpr fn -> XPathFunctionEvaluator.evalFunction(fn, ctx);
            case IfExpr(var condition, var thenExpr, var elseExpr, _, _) ->
                    XdmCoercion.effectiveBooleanValue(eval(condition, ctx)) ? eval(thenExpr, ctx) : eval(elseExpr, ctx);
            case InlineFunctionExpr inlineFn -> XPathFunctionEvaluator.evalInlineFunction(inlineFn, ctx);
            case InstanceOfExpr(var expr, var sequenceType, _, _) -> BooleanValue.of(sequenceType.matches(eval(expr, ctx)));
            case LetExpr letExpr -> XPathFlworEvaluator.evalLetExpr(letExpr, 0, ctx);
            case LiteralExpr(var value, _, _) -> value;
            case LookupExpr(var target, var keySpecifier, _, _) -> evaluateLookup(eval(target, ctx), keySpecifier, ctx);
            case MapConstructorExpr(var entries, _, _) -> evalMapConstructor(entries, ctx);
            case NamedFunctionRefExpr namedRef -> XPathFunctionEvaluator.evalNamedFunctionRef(namedRef, ctx);
            case PathExpr(var isAbsolute, var initExpr, var steps, _, _) -> evalPath(isAbsolute, initExpr, steps, ctx);
            case QuantifiedExpr quantExpr -> XPathFlworEvaluator.evalQuantifiedExpr(quantExpr, 0, ctx);
            case SequenceConstructorExpr(var items, _, _) -> evalSequenceConstructor(items, ctx);
            case SimpleMapExpr(var left, var right, var isSlash, _, _) -> evalSimpleMap(left, right, isSlash, ctx);
            case StepExpr step -> evalStepExpr(step, ctx);
            case TreatExpr(var expr, var sequenceType, _, _) -> evalTreat(expr, sequenceType, ctx);
            case UnaryExpr(var op, var operand, _, _) -> evalUnary(op, operand, ctx);
            case VariableRefExpr(var qname, var slotIndex, var loc, _) -> evalVariableRef(qname, slotIndex, loc, ctx);
            case WildcardExpr _ -> Sequence.empty();
        };
    }

    private static Sequence evalFilter(XPathNode expr, List<XPathNode> predicates, DynamicContext ctx) {
        Sequence base = eval(expr, ctx);
        if (base == null || base.isEmpty() || predicates.isEmpty()) {
            return base;
        }
        List<Item> result = new ArrayList<>();
        List<Item> allItems = new ArrayList<>();
        SequenceIterator it = base.iterate();
        while (it.hasNext()) {
            allItems.add(it.next());
        }
        int count = allItems.size();
        for (int i = 0; i < count; i++) {
            Item itm = allItems.get(i);
            int contextNode = (itm instanceof NodeItem ni) ? ni.nodeId() : ctx.contextNode();
            NodeStore store = (itm instanceof NodeItem ni) ? ni.nodeStore() : ctx.store();
            DynamicContext innerCtx = new DynamicContext(ctx.controller(), store, contextNode, i + 1, count, ctx.vars(), itm, ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation(), ctx.isStaticContext(), ctx.slots());
            if (testPredicates(predicates, innerCtx)) {
                result.add(itm);
            }
        }
        if (result.isEmpty()) return Sequence.empty();
        if (result.get(0) instanceof NodeItem) {
            NodeStore s = ((NodeItem) result.get(0)).nodeStore();
            boolean same = result.stream().allMatch(ni -> (ni instanceof NodeItem n) && n.nodeStore() == s);
            if (same) {
                int[] ids = result.stream().mapToInt(ni -> ((NodeItem) ni).nodeId()).toArray();
                return NodeSequence.of(s, ids, ids.length);
            }
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    private static Sequence evalStepExpr(StepExpr step, DynamicContext ctx) {
        if (ctx.isFocusAbsent()) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for axis step");
        }
        if (ctx.contextItem() != null && !(ctx.contextItem() instanceof de.lyca.dagny.runtime.xdm.XdmNode)) {
            throw new XsltDynamicError("XPTY0019", "Context item is not a node for axis step: " + ctx.contextItem());
        }
        List<NodeItem> current;
        if (ctx.contextItem() instanceof NodeItem ni) {
            current = List.of(ni);
        } else if (ctx.contextItem() instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
            return evalStreamedPath(sni, List.of(step), ctx);
        } else if (ctx.contextNode() >= 0 && ctx.store() != null) {
            current = List.of(NodeItem.of(ctx.store(), ctx.contextNode()));
        } else if (ctx.controller() != null && ctx.controller().hasStreamContext() && ctx.controller().currentStreamedNode() != null) {
            return evalStreamedPath(ctx.controller().currentStreamedNode(), List.of(step), ctx);
        } else {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for axis step");
        }
        List<NodeItem> items = evalStep(current, step, ctx);
        if (items.isEmpty()) return Sequence.empty();
        NodeStore s = items.get(0).nodeStore();
        boolean same = items.stream().allMatch(ni -> ni.nodeStore() == s);
        if (same) {
            int[] ids = items.stream().mapToInt(NodeItem::nodeId).toArray();
            return NodeSequence.of(s, ids, ids.length);
        }
        return Sequence.of(items.toArray(Item[]::new));
    }

    private static Sequence evalContextItem(DynamicContext ctx) {
        if (ctx.isFocusAbsent()) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent");
        }
        if (ctx.contextItem() != null) {
            return ctx.contextItem();
        }
        if (ctx.contextNode() < 0) {
            if (ctx.controller() != null && ctx.controller().hasStreamContext()) {
                de.lyca.dagny.runtime.streaming.StreamedNodeItem sni = ctx.controller().streamContext().currentNode();
                if (sni != null) return sni;
            }
            throw new XsltDynamicError("XPDY0002", "Context item is absent");
        }
        if (ctx.contextNode() >= 1_000_000_000) {
            Item synth = TransformRuntime.getSyntheticItem(ctx.contextNode());
            if (synth != null) return synth;
        }
        return NodeItem.of(ctx.store(), ctx.contextNode());
    }

    private static Sequence evalVariableRef(StructuredQName qname, int slotIndex, SourceLocation loc, DynamicContext ctx) {
        String varName = qname.prefix().isEmpty() ? qname.localName() : qname.prefix() + ":" + qname.localName();
        String localName = qname.localName();
        if (TransformRuntime.isVariableEvaluating(varName) || (localName != null && TransformRuntime.isVariableEvaluating(localName))) {
            throw new XsltDynamicError("XTDE0640", "Circular dependency detected for variable: " + varName);
        }

        Sequence val = null;
        if (slotIndex >= 0) {
            val = ctx.getVariable(slotIndex);
        }
        if (val == null) {
            val = ctx.getVariable(slotIndex, qname);
        }
        if (val != null) {
            if (val instanceof TransformRuntime.ErrorSequence es) {
                throw es.error();
            }
            if (val instanceof TransformRuntime.AbstractVariableSequence avs) {
                throw new XsltDynamicError("XTDE3052", "Cannot evaluate abstract variable: " + avs.name());
            }
            return val;
        }

        String eqName = qname.eqName();
        String clark = !qname.prefix().isEmpty() && !qname.uri().isEmpty() ? "Q{" + qname.uri() + "}" + localName : null;
        if (ctx.vars().containsKey(varName) || (eqName != null && ctx.vars().containsKey(eqName))
                || (clark != null && ctx.vars().containsKey(clark)) || ctx.vars().containsKey(localName)
                || ctx.vars().containsKey("$" + varName) || (eqName != null && ctx.vars().containsKey("$" + eqName))
                || (clark != null && ctx.vars().containsKey("$" + clark)) || ctx.vars().containsKey("$" + localName)) {
            return Sequence.empty();
        }
        if (ctx.controller() != null && !ctx.isDynamicEvaluation() && !INSIDE_FUNCTION_ITEM.get()) {
            Frame f = ctx.controller().currentFrame();
            if (f != null && (f.hasVariable(varName) || (eqName != null && f.hasVariable(eqName))
                    || (clark != null && f.hasVariable(clark)) || f.hasVariable(localName))) {
                return Sequence.empty();
            }
        }

        throw new StaticError(StaticError.XPST0008, loc, "Variable $" + varName + " has not been declared");
    }

    private static Sequence evalUnary(UnaryOp op, XPathNode operand, DynamicContext ctx) {
        Sequence opSeq = eval(operand, ctx);
        if (opSeq == null || opSeq.isEmpty()) return Sequence.empty();
        Sequence atom = XdmCoercion.atomize(opSeq);
        if (atom.isEmpty()) return Sequence.empty();
        Item head = atom.head();
        if (op == UnaryOp.PLUS) {
            if (head instanceof UntypedAtomic ua) {
                try {
                    return DoubleValue.of(Double.parseDouble(ua.stringValue()));
                } catch (NumberFormatException e) {
                    throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double: " + ua.stringValue());
                }
            }
            return atom;
        } else { // MINUS
            if (head instanceof AtomicItem ai) {
                try {
                    return NumericOperations.negate(ai);
                } catch (XsltTypeError | XsltDynamicError e) {
                    throw e;
                } catch (Exception e) {
                    throw new XsltDynamicError("XPTY0004", "Unary minus operand is not numeric: " + head);
                }
            }
            throw new XsltDynamicError("XPTY0004", "Unary minus operand is not numeric: " + head);
        }
    }

    private static Sequence evalTreat(XPathNode expr, SequenceType sequenceType, DynamicContext ctx) {
        Sequence val = eval(expr, ctx);
        if (!sequenceType.matches(val)) {
            throw new XdmException("XPDY0050", "Value (" + val + ") does not match treat as type " + sequenceType);
        }
        return val;
    }

    private static Sequence evalArrow(XPathNode target, FunctionCallExpr fn, DynamicContext ctx) {
        Sequence targetSeq = eval(target, ctx);
        List<Sequence> allArgs = new ArrayList<>();
        allArgs.add(targetSeq);
        for (XPathNode argNode : fn.arguments()) {
            allArgs.add(eval(argNode, ctx));
        }
        String uri = fn.namespaceUri();
        if (uri == null && fn.prefix() != null && !fn.prefix().isEmpty()) {
            de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = AstInstructionEvaluator.getCurrentStylesheet();
            if (sheet != null && sheet.namespaces() != null) {
                uri = sheet.namespaces().get(fn.prefix());
            }
        }
        XPathFunction func = uri != null ? FUNCTIONS.lookup(uri, fn.localName(), allArgs.size()) : null;
        if (func == null && fn.prefix() != null && !fn.prefix().isEmpty()) {
            func = FUNCTIONS.lookup(fn.prefix(), fn.localName(), allArgs.size());
        }
        if (func == null && (fn.prefix() == null || fn.prefix().isEmpty() || (uri != null && FunctionRegistry.FN_URI.equals(uri)))) {
            func = FUNCTIONS.lookup(FunctionRegistry.FN_URI, fn.localName(), allArgs.size());
        }
        if (func != null) {
            return func.call(allArgs.toArray(new Sequence[0]));
        }
        if (uri != null) {
            FunctionDefinition fDef = AstInstructionEvaluator.getFunctionByQName(uri, fn.localName(), allArgs.size());
            if (fDef != null) {
                return AstInstructionEvaluator.executeFunction(ctx.store(), ctx.contextNode(), fDef.name(), allArgs);
            }
        }
        String fullFuncName = (fn.prefix() != null && !fn.prefix().isEmpty())
                ? fn.prefix() + ":" + fn.localName()
                : (uri != null && !uri.isEmpty() ? "Q{" + uri + "}" + fn.localName() : fn.localName());
        if (AstInstructionEvaluator.hasFunction(fullFuncName, allArgs.size())) {
            return AstInstructionEvaluator.executeFunction(ctx.store(), ctx.contextNode(), fullFuncName, allArgs);
        }
        if (AstInstructionEvaluator.hasFunction(fn.localName(), allArgs.size())) {
            return AstInstructionEvaluator.executeFunction(ctx.store(), ctx.contextNode(), fn.localName(), allArgs);
        }
        return Sequence.empty();
    }

    private static Sequence evalSimpleMap(XPathNode left, XPathNode right, boolean isSlash, DynamicContext ctx) {
        Sequence leftSeq = eval(left, ctx);
        if (leftSeq == null || leftSeq.isEmpty()) {
            return Sequence.empty();
        }
        Sequence.Builder builder = Sequence.builder();
        List<NodeItem> nodeList = isSlash ? new ArrayList<>() : null;
        int size = leftSeq.size();
        int pos = 1;
        boolean hasNodes = false;
        boolean hasNonNodes = false;
        SequenceIterator it = leftSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (isSlash && !(item instanceof de.lyca.dagny.runtime.xdm.XdmNode)) {
                throw new XsltTypeError("XPTY0019", "Context item for / must be a node");
            }
            int contextNode = (item instanceof NodeItem ni) ? ni.nodeId() : ctx.contextNode();
            NodeStore store = (item instanceof NodeItem ni) ? ni.nodeStore() : ctx.store();
            DynamicContext innerCtx = new DynamicContext(ctx.controller(), store, contextNode, pos++, size, ctx.vars(), item, ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation(), ctx.isStaticContext(), ctx.slots());
            Sequence res = eval(right, innerCtx);
            if (res != null && !res.isEmpty()) {
                SequenceIterator rit = res.iterate();
                while (rit.hasNext()) {
                    Item rItem = rit.next();
                    if (isSlash) {
                        if (rItem instanceof NodeItem ni) {
                            hasNodes = true;
                            nodeList.add(ni);
                        } else if (rItem instanceof de.lyca.dagny.runtime.xdm.XdmNode) {
                            hasNodes = true;
                        } else {
                            hasNonNodes = true;
                        }
                        if (hasNodes && hasNonNodes) {
                            throw new XsltTypeError("XPTY0018", "The result of a / step cannot contain both nodes and non-nodes");
                        }
                    }
                    builder.add(rItem);
                }
            }
        }
        if (isSlash && hasNodes) {
            return toDocumentOrderedNodeSequence(nodeList);
        }
        return builder.build();
    }

    private static Sequence evalMapConstructor(List<MapEntry> entries, DynamicContext ctx) {
        MapItem.Builder builder = MapItem.builder();
        for (MapEntry entry : entries) {
            Sequence keySeq = eval(entry.key(), ctx);
            if (keySeq == null || keySeq.isEmpty()) {
                throw new XsltTypeError("XPTY0004", "Map key cannot be empty in map constructor");
            }
            if (keySeq.size() > 1) {
                throw new XsltTypeError("XPTY0004", "Map key cannot contain multiple items in map constructor");
            }
            if (keySeq.head() instanceof FunctionItem) {
                throw new XsltTypeError("XPTY0004", "Map key cannot be a function item in map constructor");
            }
            Sequence atomKey = XdmCoercion.atomize(keySeq);
            if (atomKey.size() != 1) {
                throw new XsltTypeError("XPTY0004", "Map key must atomize to a single atomic value in map constructor");
            }
            Item keyItem = atomKey.head();
            if (!(keyItem instanceof AtomicItem) || keyItem instanceof FunctionItem) {
                throw new XsltTypeError("XPTY0004", "Map key cannot be a function or non-atomic item in map constructor");
            }
            MapItem.ItemKey ik = new MapItem.ItemKey(keyItem);
            if (builder.containsKey(ik)) {
                throw new XsltDynamicError("XQDY0137", "Duplicate key in map constructor: " + keyItem);
            }
            Sequence valSeq = eval(entry.value(), ctx);
            builder.put(ik, valSeq != null ? valSeq : Sequence.empty());
        }
        return builder.build();
    }

    private static Sequence evalSequenceConstructor(List<XPathNode> items, DynamicContext ctx) {
        if (items.isEmpty()) {
            return Sequence.empty();
        }
        if (items.size() == 1) {
            return eval(items.get(0), ctx);
        }
        List<Sequence> subSeqs = new ArrayList<>(items.size());
        for (XPathNode itemNode : items) {
            Sequence itemSeq = eval(itemNode, ctx);
            if (itemSeq != null && !itemSeq.isEmpty()) {
                subSeqs.add(itemSeq);
            }
        }
        return CompositeSequence.of(subSeqs);
    }

    private static Sequence evalArrayConstructor(List<XPathNode> items, boolean isCurly, DynamicContext ctx) {
        if (isCurly) {
            if (items.isEmpty()) {
                return ArrayItem.EMPTY;
            }
            Sequence innerSeq = eval(items.get(0), ctx);
            return ArrayItem.ofItems(innerSeq);
        } else {
            List<Sequence> members = new ArrayList<>();
            for (XPathNode itemNode : items) {
                Sequence itemSeq = eval(itemNode, ctx);
                members.add(itemSeq != null ? itemSeq : Sequence.empty());
            }
            return new ArrayItem(members);
        }
    }

    private static Sequence evalPath(PathExpr path, DynamicContext ctx) {
        return evalPath(path.isAbsolute(), path.initialExpr(), path.steps(), ctx);
    }

    private static Sequence evalPath(boolean isAbsolute, XPathNode initialExpr, List<StepExpr> steps, DynamicContext ctx) {
        if (initialExpr != null && steps.isEmpty()) {
            return eval(initialExpr, ctx);
        }
        List<NodeItem> current;
        if (initialExpr != null) {
            Sequence initSeq = eval(initialExpr, ctx);
            if (initSeq instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
                return evalStreamedPath(sni, steps, ctx);
            }
            current = new ArrayList<>();
            if (initSeq instanceof NodeSequence ns) {
                int sz = ns.size();
                for (int i = 0; i < sz; i++) {
                    current.add((NodeItem) ns.itemAt(i));
                }
            } else {
                SequenceIterator it = initSeq.iterate();
                while (it.hasNext()) {
                    Item item = it.next();
                    if (item instanceof NodeItem ni) {
                        current.add(ni);
                    } else if (item != null && !steps.isEmpty()) {
                        throw new XsltDynamicError("XPTY0019", "Path step requires node, found: " + item);
                    }
                }
            }
        } else {
            if (isAbsolute) {
                if (ctx.isFocusAbsent()) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for absolute path expression");
                }
                Item rootItem = null;
                if (ctx.contextItem() instanceof NodeItem ni) {
                    NodeStore s = ni.nodeStore();
                    int docNode = s.getDocumentNode();
                    if (docNode >= 0) {
                        rootItem = NodeItem.of(s, docNode);
                    } else {
                        int curr = ni.nodeId();
                        while (true) {
                            int p = s.getParent(curr);
                            if (p < 0) break;
                            curr = p;
                        }
                        rootItem = NodeItem.of(s, curr);
                    }
                } else if (ctx.contextItem() instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
                    rootItem = new de.lyca.dagny.runtime.streaming.StreamedNodeItem(sni.streamContext(), NodeKind.DOCUMENT, 0, "", "", "", "");
                } else if (ctx.contextNode() >= 0 && ctx.store() != null) {
                    int docNode = ctx.store().getDocumentNode();
                    if (docNode >= 0) {
                        rootItem = NodeItem.of(ctx.store(), docNode);
                    }
                } else if (ctx.controller() != null && ctx.controller().hasStreamContext()) {
                    de.lyca.dagny.runtime.streaming.StreamContext sc = ctx.controller().streamContext();
                    if (sc != null) {
                        rootItem = new de.lyca.dagny.runtime.streaming.StreamedNodeItem(sc, NodeKind.DOCUMENT, 0, "", "", "", "");
                    }
                }
                if (rootItem == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item / root document is absent");
                }
                if (rootItem instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
                    return evalStreamedPath(sni, steps, ctx);
                }
                current = List.of((NodeItem) rootItem);
            } else {
                if (ctx.isFocusAbsent()) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for relative path expression");
                }
                if (ctx.contextItem() != null) {
                    if (ctx.contextItem() instanceof NodeItem ni) {
                        current = List.of(ni);
                    } else if (ctx.contextItem() instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
                        return evalStreamedPath(sni, steps, ctx);
                    } else {
                        throw new XsltDynamicError("XPTY0019", "Context item is not a node");
                    }
                } else if (ctx.contextNode() >= 0 && ctx.store() != null) {
                    current = List.of(NodeItem.of(ctx.store(), ctx.contextNode()));
                } else if (ctx.controller() != null && ctx.controller().hasStreamContext() && ctx.controller().currentStreamedNode() != null) {
                    return evalStreamedPath(ctx.controller().currentStreamedNode(), steps, ctx);
                } else {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for relative path expression");
                }
            }
        }

        for (StepExpr step : steps) {
            current = evalStep(current, step, ctx);
        }

        if (current.isEmpty()) {
            return Sequence.empty();
        }
        return toDocumentOrderedNodeSequence(current);
    }


    private static List<StepExpr> normalizeStreamedSteps(List<StepExpr> steps) {
        if (steps.size() < 2) return steps;
        List<StepExpr> result = new ArrayList<>(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            StepExpr s = steps.get(i);
            if (s.axis() == Axis.DESCENDANT_OR_SELF
                    && s.nodeTest() instanceof KindTest kt && kt.kind() == NodeKind.ANY
                    && (s.predicates() == null || s.predicates().isEmpty())
                    && i + 1 < steps.size() && steps.get(i + 1).axis() == Axis.CHILD) {
                StepExpr next = steps.get(i + 1);
                result.add(new StepExpr(Axis.DESCENDANT, next.nodeTest(), next.predicates(), next.location()));
                i++;
            } else {
                result.add(s);
            }
        }
        return result;
    }

    private static Sequence evalStreamedPath(de.lyca.dagny.runtime.streaming.StreamedNodeItem sni, List<StepExpr> steps, DynamicContext ctx) {
        if (steps.isEmpty()) {
            return sni;
        }
        steps = normalizeStreamedSteps(steps);
        List<Item> current = List.of(sni);
        for (StepExpr step : steps) {
            List<Item> next = new ArrayList<>();
            List<NodeItem> grounded = new ArrayList<>();
            for (Item itm : current) {
                if (itm instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem currentSni) {
                    if (step.axis() == Axis.ATTRIBUTE) {
                        if (step.nodeTest() instanceof NameTest nt) {
                            de.lyca.dagny.runtime.streaming.StreamedNodeItem attr = currentSni.getAttribute(nt.localName(), nt.uri());
                            if (attr != null && testStreamedPredicates(step.predicates(), attr, ctx, 1)) {
                                next.add(attr);
                            }
                        } else if (step.nodeTest() instanceof WildcardTest wt) {
                            int attrPos = 0;
                            for (de.lyca.dagny.runtime.streaming.StreamedNodeItem attr : currentSni.attributes()) {
                                if (matchesStreamedWildcard(wt, attr)) {
                                    attrPos++;
                                    if (testStreamedPredicates(step.predicates(), attr, ctx, attrPos)) {
                                        next.add(attr);
                                    }
                                }
                            }
                        }
                    } else if (step.axis() == Axis.SELF) {
                        if (matchesStreamedNodeTest(step.nodeTest(), currentSni) && testStreamedPredicates(step.predicates(), currentSni, ctx, ctx.position())) {
                            next.add(currentSni);
                        }
                    } else if (step.axis() == Axis.CHILD && currentSni.nodeKind() == NodeKind.DOCUMENT) {
                        try {
                            de.lyca.dagny.runtime.streaming.StaxStreamCursor c = currentSni.streamContext().cursor();
                            if (c.getEventType() == javax.xml.stream.XMLStreamConstants.START_DOCUMENT || c.depth() == 0) {
                                while (c.hasNext()) {
                                    int ev = c.next();
                                    if (ev == javax.xml.stream.XMLStreamConstants.START_ELEMENT) {
                                        currentSni.streamContext().updateCurrentNode();
                                        de.lyca.dagny.runtime.streaming.StreamedNodeItem rootElem = currentSni.streamContext().currentNode();
                                        if (matchesStreamedNodeTest(step.nodeTest(), rootElem) && testStreamedPredicates(step.predicates(), rootElem, ctx, 1)) {
                                            next.add(rootElem);
                                        }
                                        break;
                                    }
                                }
                            } else if (c.depth() == 1) {
                                de.lyca.dagny.runtime.streaming.StreamedNodeItem rootElem = currentSni.streamContext().currentNode();
                                if (matchesStreamedNodeTest(step.nodeTest(), rootElem) && testStreamedPredicates(step.predicates(), rootElem, ctx, 1)) {
                                    next.add(rootElem);
                                }
                            }
                        } catch (javax.xml.stream.XMLStreamException e) {
                            throw new RuntimeException("Failed to advance stream cursor to root element", e);
                        }
                    } else if (step.axis() == Axis.CHILD && currentSni.nodeKind() == NodeKind.ELEMENT) {
                        try {
                            de.lyca.dagny.runtime.streaming.StreamContext sCtx = currentSni.streamContext();
                            int parentDepth = currentSni.depth();
                            int childPos = 0;
                            boolean onlyElements = step.nodeTest() instanceof NameTest
                                    || step.nodeTest() instanceof WildcardTest
                                    || (step.nodeTest() instanceof KindTest kt && kt.kind() == NodeKind.ELEMENT);
                            if (onlyElements) {
                                while (sCtx.nextChildElement(parentDepth)) {
                                    de.lyca.dagny.runtime.streaming.StreamedNodeItem childItem = sCtx.currentNode();
                                    int chDepth = sCtx.depth();
                                    if (matchesStreamedNodeTest(step.nodeTest(), childItem)) {
                                        childPos++;
                                        if (testStreamedPredicates(step.predicates(), childItem, ctx, childPos)) {
                                            NodeItem materialized = sCtx.cursor().materializeSnapshotSubtree();
                                            next.add(materialized);
                                        }
                                    }
                                    if (childItem.nodeKind() == NodeKind.ELEMENT && sCtx.depth() >= chDepth) {
                                        sCtx.cursor().skipSubtree(chDepth);
                                    }
                                }
                            } else {
                                while (sCtx.nextChildNode(parentDepth)) {
                                    de.lyca.dagny.runtime.streaming.StreamedNodeItem childItem = sCtx.currentNode();
                                    int chDepth = sCtx.depth();
                                    if (matchesStreamedNodeTest(step.nodeTest(), childItem)) {
                                        childPos++;
                                        if (testStreamedPredicates(step.predicates(), childItem, ctx, childPos)) {
                                            if (childItem.nodeKind() == NodeKind.ELEMENT) {
                                                NodeItem materialized = sCtx.cursor().materializeSnapshotSubtree();
                                                next.add(materialized);
                                            } else {
                                                next.add(childItem);
                                            }
                                        }
                                    }
                                    if (childItem.nodeKind() == NodeKind.ELEMENT && sCtx.depth() >= chDepth) {
                                        sCtx.cursor().skipSubtree(chDepth);
                                    }
                                }
                            }
                        } catch (javax.xml.stream.XMLStreamException e) {
                            throw new RuntimeException("Failed while streaming child elements", e);
                        }
                    } else if (step.axis() == Axis.DESCENDANT) {
                        try {
                            de.lyca.dagny.runtime.streaming.StreamContext sCtx = currentSni.streamContext();
                            de.lyca.dagny.runtime.streaming.StaxStreamCursor cursor = sCtx.cursor();
                            int startDepth = currentSni.depth();
                            int descPos = 0;
                            while (cursor.hasNext()) {
                                int ev = cursor.next();
                                if (ev == javax.xml.stream.XMLStreamConstants.START_ELEMENT) {
                                    sCtx.updateCurrentNode();
                                    de.lyca.dagny.runtime.streaming.StreamedNodeItem descItem = sCtx.currentNode();
                                    if (matchesStreamedNodeTest(step.nodeTest(), descItem)) {
                                        descPos++;
                                        if (testStreamedPredicates(step.predicates(), descItem, ctx, descPos)) {
                                            NodeItem materialized = cursor.materializeSnapshotSubtree();
                                            next.add(materialized);
                                            List<NodeItem> nestedDescendants = evalStep(
                                                    List.of(materialized),
                                                    new StepExpr(Axis.DESCENDANT, step.nodeTest(), step.predicates(), step.location()),
                                                    ctx
                                            );
                                            if (nestedDescendants != null && !nestedDescendants.isEmpty()) {
                                                next.addAll(nestedDescendants);
                                            }
                                        }
                                    }
                                } else if (ev == javax.xml.stream.XMLStreamConstants.CHARACTERS || ev == javax.xml.stream.XMLStreamConstants.CDATA
                                        || ev == javax.xml.stream.XMLStreamConstants.COMMENT || ev == javax.xml.stream.XMLStreamConstants.PROCESSING_INSTRUCTION) {
                                    sCtx.updateCurrentNode();
                                    de.lyca.dagny.runtime.streaming.StreamedNodeItem descItem = sCtx.currentNode();
                                    if (matchesStreamedNodeTest(step.nodeTest(), descItem)) {
                                        descPos++;
                                        if (testStreamedPredicates(step.predicates(), descItem, ctx, descPos)) {
                                            next.add(descItem);
                                        }
                                    }
                                } else if (ev == javax.xml.stream.XMLStreamConstants.END_ELEMENT) {
                                    if (startDepth == 0 ? cursor.depth() == 0 : cursor.depth() < startDepth) {
                                        sCtx.updateCurrentNode();
                                        break;
                                    }
                                }
                            }
                        } catch (javax.xml.stream.XMLStreamException e) {
                            throw new RuntimeException("Failed while streaming descendant elements", e);
                        }
                    } else if (step.axis() == Axis.PARENT) {
                        if (currentSni.depth() > 1 && currentSni.streamContext() != null && currentSni.streamContext().cursor() != null) {
                            List<de.lyca.dagny.runtime.streaming.StaxStreamCursor.AncestorElement> allAncestors =
                                    currentSni.streamContext().cursor().getAncestorStack();
                            int parentIdx = currentSni.depth() - 2;
                            if (parentIdx >= 0 && parentIdx < allAncestors.size()) {
                                de.lyca.dagny.runtime.streaming.StaxStreamCursor.AncestorElement p = allAncestors.get(parentIdx);
                                de.lyca.dagny.runtime.streaming.StreamedNodeItem parentItem = new de.lyca.dagny.runtime.streaming.StreamedNodeItem(
                                        currentSni.streamContext(), NodeKind.ELEMENT, currentSni.depth() - 1, p.prefix(), p.localName(), p.uri(), null);
                                if (matchesStreamedNodeTest(step.nodeTest(), parentItem) && testStreamedPredicates(step.predicates(), parentItem, ctx, 1)) {
                                    next.add(parentItem);
                                }
                            }
                        } else if (currentSni.depth() == 1) {
                            de.lyca.dagny.runtime.streaming.StreamedNodeItem docItem = new de.lyca.dagny.runtime.streaming.StreamedNodeItem(
                                    currentSni.streamContext(), NodeKind.DOCUMENT, 0, "", "", "", "");
                            if (matchesStreamedNodeTest(step.nodeTest(), docItem) && testStreamedPredicates(step.predicates(), docItem, ctx, 1)) {
                                next.add(docItem);
                            }
                        }
                    } else if (step.axis() == Axis.ANCESTOR || step.axis() == Axis.ANCESTOR_OR_SELF) {
                        if (currentSni.streamContext() != null && currentSni.streamContext().cursor() != null) {
                            de.lyca.dagny.runtime.streaming.StreamedNodeItem docItem = new de.lyca.dagny.runtime.streaming.StreamedNodeItem(
                                    currentSni.streamContext(), NodeKind.DOCUMENT, 0, "", "", "", "");
                            if (matchesStreamedNodeTest(step.nodeTest(), docItem) && testStreamedPredicates(step.predicates(), docItem, ctx, next.size() + 1)) {
                                next.add(docItem);
                            }
                            List<de.lyca.dagny.runtime.streaming.StaxStreamCursor.AncestorElement> allAncestors =
                                    currentSni.streamContext().cursor().getAncestorStack();
                            int ancLimit = Math.min(Math.max(0, currentSni.depth() - 1), allAncestors.size());

                            for (int a = 0; a < ancLimit; a++) {
                                de.lyca.dagny.runtime.streaming.StaxStreamCursor.AncestorElement p = allAncestors.get(a);
                                de.lyca.dagny.runtime.streaming.StreamedNodeItem ancItem = new de.lyca.dagny.runtime.streaming.StreamedNodeItem(
                                        currentSni.streamContext(), NodeKind.ELEMENT, a + 1, p.prefix(), p.localName(), p.uri(), null);
                                if (matchesStreamedNodeTest(step.nodeTest(), ancItem) && testStreamedPredicates(step.predicates(), ancItem, ctx, next.size() + 1)) {
                                    next.add(ancItem);
                                }
                            }
                            if (step.axis() == Axis.ANCESTOR_OR_SELF && currentSni.nodeKind() == NodeKind.ELEMENT) {
                                if (matchesStreamedNodeTest(step.nodeTest(), currentSni) && testStreamedPredicates(step.predicates(), currentSni, ctx, next.size() + 1)) {
                                    next.add(currentSni);
                                }
                            }
                        }
                    }
                } else if (itm instanceof NodeItem ni) {
                    grounded.add(ni);
                } else {
                    next.add(itm);
                }
            }
            if (!grounded.isEmpty()) {
                next.addAll(evalStep(grounded, step, ctx));
            }
            current = next;
            if (current.isEmpty()) {
                return Sequence.empty();
            }
        }
        if (current.isEmpty()) return Sequence.empty();
        if (current.size() == 1) return current.get(0);
        return Sequence.of(current.toArray(Item[]::new));
    }

    private static boolean matchesStreamedWildcard(WildcardTest wt, de.lyca.dagny.runtime.streaming.StreamedNodeItem node) {
        if (node.nodeKind() != NodeKind.ELEMENT && node.nodeKind() != NodeKind.ATTRIBUTE) return false;
        if (wt.localName() != null && !"*".equals(wt.localName()) && !Objects.equals(wt.localName(), node.localName())) return false;
        if (wt.uri() != null && !"*".equals(wt.uri()) && !Objects.equals(wt.uri(), node.uri())) return false;
        if (wt.prefix() != null && !"*".equals(wt.prefix()) && !Objects.equals(wt.prefix(), node.prefix())) return false;
        return true;
    }

    private static boolean matchesStreamedNodeTest(NodeTest test, de.lyca.dagny.runtime.streaming.StreamedNodeItem node) {
        if (test instanceof NameTest nt) {
            if (node.nodeKind() != NodeKind.ELEMENT && node.nodeKind() != NodeKind.ATTRIBUTE) return false;
            if (!Objects.equals(nt.localName(), node.localName())) return false;
            if (nt.uri() != null) return Objects.equals(nt.uri(), node.uri());
            return node.uri() == null || node.uri().isEmpty();
        } else if (test instanceof WildcardTest wt) {
            return matchesStreamedWildcard(wt, node);
        } else if (test instanceof KindTest kt) {
            return kt.kind() == NodeKind.ANY || kt.kind() == node.nodeKind();
        }
        return false;
    }

    private static boolean testStreamedPredicates(List<XPathNode> predicates, Item item, DynamicContext ctx) {
        return testStreamedPredicates(predicates, item, ctx, 1);
    }

    private static boolean testStreamedPredicates(List<XPathNode> predicates, Item item, DynamicContext ctx, int position) {
        if (predicates == null || predicates.isEmpty()) return true;
        for (XPathNode pred : predicates) {
            DynamicContext predCtx = new DynamicContext(ctx.controller(), item, position, -1, ctx.vars());
            Sequence res = eval(pred, predCtx);
            Item head = res != null ? res.head() : null;
            if (head instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                if (Math.round(ai.asDouble()) != position) {
                    return false;
                }
            } else if (!XdmCoercion.effectiveBooleanValue(res)) {
                return false;
            }
        }
        return true;
    }

    private static List<NodeItem> evalStep(List<NodeItem> contextNodes, StepExpr step, DynamicContext ctx) {
        AxisKind axis = toRuntimeAxis(step.axis());
        NodeFilter filter = toRuntimeFilter(step.nodeTest(), step.axis());

        List<NodeItem> result = new ArrayList<>();
        for (NodeItem c : contextNodes) {
            NodeStore store = c.nodeStore();
            NodeSequence matches = AxisNavigator.select(axis, store, c.nodeId(), filter);
            List<Integer> candidateList = new ArrayList<>(matches.size());
            matches.forEachNodeId(candidateList::add);

            List<NodeItem> currentCandidates = new ArrayList<>(candidateList.size());
            for (int nodeId : candidateList) {
                currentCandidates.add(NodeItem.of(store, nodeId));
            }

            for (XPathNode pred : step.predicates()) {
                List<NodeItem> nextCandidates = new ArrayList<>();
                int count = currentCandidates.size();
                for (int i = 0; i < count; i++) {
                    NodeItem ni = currentCandidates.get(i);
                    DynamicContext stepCtx = new DynamicContext(ctx.controller(), store, ni.nodeId(), i + 1, count, ctx.vars(), ni, ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation(), ctx.isStaticContext(), ctx.slots());
                    Sequence res = eval(pred, stepCtx);
                    Item head = res.head();
                    if (head instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                        long pos = Math.round(ai.asDouble());
                        if (pos == i + 1) {
                            nextCandidates.add(ni);
                        }
                    } else if (XdmCoercion.effectiveBooleanValue(res)) {
                        nextCandidates.add(ni);
                    }
                }
                currentCandidates = nextCandidates;
            }
            result.addAll(currentCandidates);
        }

        return result;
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

    private static boolean isNumericItem(Item item) {
        return item instanceof AtomicItem ai && isNumeric(ai.atomicType());
    }

    private static boolean isNumeric(AtomicType type) {
        return type == AtomicType.INTEGER || type == AtomicType.DECIMAL ||
               type == AtomicType.DOUBLE || type == AtomicType.FLOAT;
    }

    private static Sequence evalBinary(BinaryExpr bin, DynamicContext ctx) {
        return evalBinary(bin.op(), bin.left(), bin.right(), ctx);
    }

    private static Sequence evalBinary(BinaryOp op, XPathNode leftNode, XPathNode rightNode, DynamicContext ctx) {
        Sequence left = eval(leftNode, ctx);

        return switch (op) {
            case OR -> BooleanValue.of(XdmCoercion.effectiveBooleanValue(left) ||
                                      XdmCoercion.effectiveBooleanValue(eval(rightNode, ctx)));
            case AND -> BooleanValue.of(XdmCoercion.effectiveBooleanValue(left) &&
                                       XdmCoercion.effectiveBooleanValue(eval(rightNode, ctx)));
            case EQ -> compare(left, eval(rightNode, ctx), (a, b) -> a == b, (a, b, col) -> col.compare(a, b) == 0, ctx, false);
            case EQ_V -> compare(left, eval(rightNode, ctx), (a, b) -> a == b, (a, b, col) -> col.compare(a, b) == 0, ctx, true);
            case NE -> compare(left, eval(rightNode, ctx), (a, b) -> a != b, (a, b, col) -> col.compare(a, b) != 0, ctx, false);
            case NE_V -> compare(left, eval(rightNode, ctx), (a, b) -> a != b, (a, b, col) -> col.compare(a, b) != 0, ctx, true);
            case LT -> compare(left, eval(rightNode, ctx), (a, b) -> a < b, (a, b, col) -> col.compare(a, b) < 0, ctx, false);
            case LT_V -> compare(left, eval(rightNode, ctx), (a, b) -> a < b, (a, b, col) -> col.compare(a, b) < 0, ctx, true);
            case LE -> compare(left, eval(rightNode, ctx), (a, b) -> a <= b, (a, b, col) -> col.compare(a, b) <= 0, ctx, false);
            case LE_V -> compare(left, eval(rightNode, ctx), (a, b) -> a <= b, (a, b, col) -> col.compare(a, b) <= 0, ctx, true);
            case GT -> compare(left, eval(rightNode, ctx), (a, b) -> a > b, (a, b, col) -> col.compare(a, b) > 0, ctx, false);
            case GT_V -> compare(left, eval(rightNode, ctx), (a, b) -> a > b, (a, b, col) -> col.compare(a, b) > 0, ctx, true);
            case GE -> compare(left, eval(rightNode, ctx), (a, b) -> a >= b, (a, b, col) -> col.compare(a, b) >= 0, ctx, false);
            case GE_V -> compare(left, eval(rightNode, ctx), (a, b) -> a >= b, (a, b, col) -> col.compare(a, b) >= 0, ctx, true);
            case PLUS -> arithmetic(left, eval(rightNode, ctx), BinaryOp.PLUS);
            case MINUS -> arithmetic(left, eval(rightNode, ctx), BinaryOp.MINUS);
            case MULTIPLY -> arithmetic(left, eval(rightNode, ctx), BinaryOp.MULTIPLY);
            case DIV -> arithmetic(left, eval(rightNode, ctx), BinaryOp.DIV);
            case IDIV -> arithmetic(left, eval(rightNode, ctx), BinaryOp.IDIV);
            case MOD -> arithmetic(left, eval(rightNode, ctx), BinaryOp.MOD);
            case CONCAT -> {
                Sequence right = eval(rightNode, ctx);
                String s1 = left.isEmpty() ? "" : left.head().stringValue();
                String s2 = right.isEmpty() ? "" : right.head().stringValue();
                yield StringValue.of(s1 + s2);
            }
            case TO -> {
                Sequence right = eval(rightNode, ctx);
                if (left.isEmpty() || right.isEmpty()) yield Sequence.empty();
                long start = left.head() instanceof AtomicItem ai && ai.atomicType() == AtomicType.INTEGER
                        ? ai.asLong()
                        : Math.round(Double.parseDouble(left.head().stringValue()));
                long end = right.head() instanceof AtomicItem ai && ai.atomicType() == AtomicType.INTEGER
                        ? ai.asLong()
                        : Math.round(Double.parseDouble(right.head().stringValue()));
                yield RangeSequence.of(start, end);
            }
            case UNION -> {
                Sequence right = eval(rightNode, ctx);
                List<NodeItem> leftNodes = toNodeItemList(left);
                List<NodeItem> rightNodes = toNodeItemList(right);
                List<NodeItem> combined = new ArrayList<>(leftNodes.size() + rightNodes.size());
                combined.addAll(leftNodes);
                combined.addAll(rightNodes);
                yield toDocumentOrderedNodeSequence(combined);
            }
            case INTERSECT -> {
                Sequence right = eval(rightNode, ctx);
                List<NodeItem> leftNodes = toNodeItemList(left);
                List<NodeItem> rightNodes = toNodeItemList(right);
                Set<NodeItem> rightSet = new HashSet<>(rightNodes);
                List<NodeItem> common = new ArrayList<>();
                for (NodeItem ni : leftNodes) {
                    if (rightSet.contains(ni)) {
                        common.add(ni);
                    }
                }
                yield toDocumentOrderedNodeSequence(common);
            }
            case EXCEPT -> {
                Sequence right = eval(rightNode, ctx);
                List<NodeItem> leftNodes = toNodeItemList(left);
                List<NodeItem> rightNodes = toNodeItemList(right);
                Set<NodeItem> rightSet = new HashSet<>(rightNodes);
                List<NodeItem> diff = new ArrayList<>();
                for (NodeItem ni : leftNodes) {
                    if (!rightSet.contains(ni)) {
                        diff.add(ni);
                    }
                }
                yield toDocumentOrderedNodeSequence(diff);
            }
            case IS -> {
                Sequence right = eval(rightNode, ctx);
                if (left.isEmpty() || right.isEmpty()) yield Sequence.empty();
                if (left.size() != 1 || right.size() != 1) {
                    throw new XsltDynamicError("XPTY0004", "Operands to 'is' must be single nodes");
                }
                Item li = left.head();
                Item ri = right.head();
                if (!(li instanceof NodeItem ln) || !(ri instanceof NodeItem rn)) {
                    throw new XsltDynamicError("XPTY0004", "Operands to 'is' must be nodes");
                }
                yield BooleanValue.of(ln.nodeStore() == rn.nodeStore() && ln.nodeId() == rn.nodeId());
            }
            case NODE_BEFORE -> {
                Sequence right = eval(rightNode, ctx);
                if (left.isEmpty() || right.isEmpty()) yield Sequence.empty();
                if (left.size() != 1 || right.size() != 1) {
                    throw new XsltDynamicError("XPTY0004", "Operands to '<<' must be single nodes");
                }
                Item li = left.head();
                Item ri = right.head();
                if (!(li instanceof NodeItem ln) || !(ri instanceof NodeItem rn)) {
                    throw new XsltDynamicError("XPTY0004", "Operands to '<<' must be nodes");
                }
                if (ln.nodeStore() != rn.nodeStore()) {
                    yield BooleanValue.of(ln.nodeStore().documentId() < rn.nodeStore().documentId());
                }
                yield BooleanValue.of(ln.nodeStore().compareDocumentOrder(ln.nodeId(), rn.nodeId()) < 0);
            }
            case NODE_AFTER -> {
                Sequence right = eval(rightNode, ctx);
                if (left.isEmpty() || right.isEmpty()) yield Sequence.empty();
                if (left.size() != 1 || right.size() != 1) {
                    throw new XsltDynamicError("XPTY0004", "Operands to '>>' must be single nodes");
                }
                Item li = left.head();
                Item ri = right.head();
                if (!(li instanceof NodeItem ln) || !(ri instanceof NodeItem rn)) {
                    throw new XsltDynamicError("XPTY0004", "Operands to '>>' must be nodes");
                }
                if (ln.nodeStore() != rn.nodeStore()) {
                    yield BooleanValue.of(ln.nodeStore().documentId() > rn.nodeStore().documentId());
                }
                yield BooleanValue.of(ln.nodeStore().compareDocumentOrder(ln.nodeId(), rn.nodeId()) > 0);
            }
            default -> Sequence.empty();
        };
    }


    public static Sequence toDocumentOrderedNodeSequence(List<NodeItem> nodes) {
        if (nodes.isEmpty()) {
            return Sequence.empty();
        }
        NodeStore firstStore = nodes.get(0).nodeStore();
        boolean allSameStore = true;
        for (NodeItem ni : nodes) {
            if (ni.nodeStore() != firstStore) {
                allSameStore = false;
                break;
            }
        }
        if (allSameStore) {
            int[] nodeIds = nodes.stream().mapToInt(NodeItem::nodeId).distinct().toArray();
            boolean hasVirtual = false;
            for (int id : nodeIds) {
                if (FlatNodeStore.isVirtualNamespace(id)) {
                    hasVirtual = true;
                    break;
                }
            }
            if (!hasVirtual) {
                Arrays.sort(nodeIds);
            } else {
                Integer[] boxed = new Integer[nodeIds.length];
                for (int i = 0; i < nodeIds.length; i++) {
                    boxed[i] = nodeIds[i];
                }
                Arrays.sort(boxed, firstStore::compareDocumentOrder);
                for (int i = 0; i < nodeIds.length; i++) {
                    nodeIds[i] = boxed[i];
                }
            }
            return NodeSequence.of(firstStore, nodeIds, nodeIds.length);
        }
        List<NodeItem> distinct = new ArrayList<>();
        Set<NodeItem> seen = new HashSet<>();
        for (NodeItem ni : nodes) {
            if (seen.add(ni)) {
                distinct.add(ni);
            }
        }
        distinct.sort((a, b) -> {
            if (a.nodeStore() == b.nodeStore()) {
                return a.nodeStore().compareDocumentOrder(a.nodeId(), b.nodeId());
            }
            return Long.compare(a.nodeStore().documentId(), b.nodeStore().documentId());
        });
        return Sequence.of(distinct.toArray(Item[]::new));
    }

    private static List<NodeItem> toNodeItemList(Sequence seq) {
        List<NodeItem> list = new ArrayList<>();
        if (seq instanceof NodeSequence ns) {
            int sz = ns.size();
            for (int i = 0; i < sz; i++) {
                list.add((NodeItem) ns.itemAt(i));
            }
        } else {
            SequenceIterator it = seq.iterate();
            while (it.hasNext()) {
                Item item = it.next();
                if (item instanceof NodeItem ni) {
                    list.add(ni);
                } else {
                    throw new XsltDynamicError("XPTY0004", "Sequence operand of set operation contains non-node item: " + item);
                }
            }
        }
        return list;
    }

    private static int getComparisonKind(DoublePredicate numOp) {
        boolean t00 = numOp.test(0, 0);
        boolean t01 = numOp.test(0, 1);
        boolean t10 = numOp.test(1, 0);
        if (t00 && !t01 && !t10) return 1; // EQ
        if (!t00 && t01 && t10) return 2;  // NE
        if (!t00 && t01 && !t10) return 3; // LT
        if (t00 && t01 && !t10) return 4;  // LE
        if (!t00 && !t01 && t10) return 5; // GT
        if (t00 && !t01 && t10) return 6;  // GE
        return 0; // Unknown
    }

    private static Boolean compareRangesFast(RangeSequence r1, RangeSequence r2, DoublePredicate numOp) {
        long S1 = r1.start(), E1 = r1.end();
        long S2 = r2.start(), E2 = r2.end();
        if (S1 > E1 || S2 > E2) return false;
        int op = getComparisonKind(numOp);
        return switch (op) {
            case 1 -> Math.max(S1, S2) <= Math.min(E1, E2);
            case 2 -> (S1 != E1) || (S2 != E2) || (S1 != S2);
            case 3 -> S1 < E2;
            case 4 -> S1 <= E2;
            case 5 -> E1 > S2;
            case 6 -> E1 >= S2;
            default -> null;
        };
    }

    private static Boolean compareRangeFast(Item item, RangeSequence range, boolean itemOnLeft, DoublePredicate numOp) {
        double v;
        if (isNumericItem(item)) {
            v = ((AtomicItem) item).asDouble();
        } else if (item instanceof UntypedAtomic) {
            try {
                v = Double.parseDouble(item.stringValue());
            } catch (NumberFormatException e) {
                return false;
            }
        } else {
            return null;
        }

        long S = range.start();
        long E = range.end();
        if (S > E) return false;

        int op = getComparisonKind(numOp);
        if (itemOnLeft) {
            return switch (op) {
                case 1 -> (v == Math.floor(v)) && (v >= S && v <= E);
                case 2 -> (S < E) || (v != S);
                case 3 -> v < E;
                case 4 -> v <= E;
                case 5 -> v > S;
                case 6 -> v >= S;
                default -> null;
            };
        } else {
            return switch (op) {
                case 1 -> (v == Math.floor(v)) && (v >= S && v <= E);
                case 2 -> (S < E) || (v != S);
                case 3 -> S < v;
                case 4 -> S <= v;
                case 5 -> E > v;
                case 6 -> E >= v;
                default -> null;
            };
        }
    }

    private static Sequence compare(Sequence left, Sequence right, DoublePredicate numOp, StringPredicate strOp, DynamicContext ctx, boolean isValueComp) {
        if (left.isEmpty() || right.isEmpty()) return isValueComp ? Sequence.empty() : BooleanValue.FALSE;
        Sequence atomLeft = XdmCoercion.atomize(left);
        Sequence atomRight = XdmCoercion.atomize(right);
        if (atomLeft.isEmpty() || atomRight.isEmpty()) return isValueComp ? Sequence.empty() : BooleanValue.FALSE;

        if (isValueComp) {
            if (atomLeft.size() > 1 || atomRight.size() > 1) {
                throw new XsltTypeError("XPTY0004", "Value comparison operand cannot be a sequence of length greater than one");
            }
            return BooleanValue.of(compareItems(atomLeft.head(), atomRight.head(), numOp, strOp, ctx));
        }

        // Fast-path: RangeSequence and CompositeSequence comparisons
        if (atomLeft instanceof RangeSequence rL && atomRight instanceof RangeSequence rR) {
            Boolean res = compareRangesFast(rL, rR, numOp);
            if (res != null) return BooleanValue.of(res);
        } else if (atomRight instanceof RangeSequence rR) {
            if (atomLeft instanceof CompositeSequence compL) {
                for (Sequence subL : compL.sequences()) {
                    if (compare(subL, rR, numOp, strOp, ctx, false) == BooleanValue.TRUE) {
                        return BooleanValue.TRUE;
                    }
                }
                return BooleanValue.FALSE;
            }
            SequenceIterator itL = atomLeft.iterate();
            while (itL.hasNext()) {
                Item l = itL.next();
                Boolean res = compareRangeFast(l, rR, true, numOp);
                if (res != null) {
                    if (res) return BooleanValue.TRUE;
                } else {
                    SequenceIterator itR = rR.iterate();
                    while (itR.hasNext()) {
                        if (compareItems(l, itR.next(), numOp, strOp, ctx)) {
                            return BooleanValue.TRUE;
                        }
                    }
                }
            }
            return BooleanValue.FALSE;
        } else if (atomLeft instanceof RangeSequence rL) {
            if (atomRight instanceof CompositeSequence compR) {
                for (Sequence subR : compR.sequences()) {
                    if (compare(rL, subR, numOp, strOp, ctx, false) == BooleanValue.TRUE) {
                        return BooleanValue.TRUE;
                    }
                }
                return BooleanValue.FALSE;
            }
            SequenceIterator itR = atomRight.iterate();
            while (itR.hasNext()) {
                Item r = itR.next();
                Boolean res = compareRangeFast(r, rL, false, numOp);
                if (res != null) {
                    if (res) return BooleanValue.TRUE;
                } else {
                    SequenceIterator itL = rL.iterate();
                    while (itL.hasNext()) {
                        if (compareItems(itL.next(), r, numOp, strOp, ctx)) {
                            return BooleanValue.TRUE;
                        }
                    }
                }
            }
            return BooleanValue.FALSE;
        } else if (atomLeft instanceof CompositeSequence compL) {
            for (Sequence subL : compL.sequences()) {
                if (compare(subL, atomRight, numOp, strOp, ctx, false) == BooleanValue.TRUE) {
                    return BooleanValue.TRUE;
                }
            }
            return BooleanValue.FALSE;
        } else if (atomRight instanceof CompositeSequence compR) {
            for (Sequence subR : compR.sequences()) {
                if (compare(atomLeft, subR, numOp, strOp, ctx, false) == BooleanValue.TRUE) {
                    return BooleanValue.TRUE;
                }
            }
            return BooleanValue.FALSE;
        }

        SequenceIterator itL = atomLeft.iterate();
        while (itL.hasNext()) {
            Item l = itL.next();
            SequenceIterator itR = atomRight.iterate();
            while (itR.hasNext()) {
                Item r = itR.next();
                if (compareItems(l, r, numOp, strOp, ctx)) {
                    return BooleanValue.TRUE;
                }
            }
        }
        return BooleanValue.FALSE;
    }

    private static int compareDateTime(DateTimeValue dt1, DateTimeValue dt2) {
        ZoneOffset off1 = dt1.offset();
        ZoneOffset off2 = dt2.offset();
        if (off1 != null && off2 != null) {
            return dt1.asLocalDateTime().atOffset(off1).toInstant()
                    .compareTo(dt2.asLocalDateTime().atOffset(off2).toInstant());
        } else if (off1 == null && off2 == null) {
            return dt1.asLocalDateTime().compareTo(dt2.asLocalDateTime());
        } else {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            return dt1.asLocalDateTime().atOffset(eff1).toInstant()
                    .compareTo(dt2.asLocalDateTime().atOffset(eff2).toInstant());
        }
    }

    private static int compareDate(DateValue d1, DateValue d2) {
        ZoneOffset off1 = d1.offset();
        ZoneOffset off2 = d2.offset();
        if (off1 == null && off2 == null) {
            return d1.asLocalDate().compareTo(d2.asLocalDate());
        } else {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            return d1.asLocalDate().atStartOfDay().atOffset(eff1).toInstant()
                    .compareTo(d2.asLocalDate().atStartOfDay().atOffset(eff2).toInstant());
        }
    }

    private static int compareTime(TimeValue t1, TimeValue t2) {
        ZoneOffset off1 = t1.offset();
        ZoneOffset off2 = t2.offset();
        if (off1 == null && off2 == null) {
            return t1.asLocalTime().compareTo(t2.asLocalTime());
        } else {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            LocalDate epoch = LocalDate.of(1972, 1, 1);
            return epoch.atTime(t1.asLocalTime()).atOffset(eff1).toInstant()
                    .compareTo(epoch.atTime(t2.asLocalTime()).atOffset(eff2).toInstant());
        }
    }

    private static int compareDuration(DurationValue dur1, DurationValue dur2, DoublePredicate numOp) {
        if (dur1.durationType() == AtomicType.YEAR_MONTH_DURATION && dur2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
            return Integer.compare(dur1.totalMonths(), dur2.totalMonths());
        }
        if (dur1.durationType() == AtomicType.DAY_TIME_DURATION && dur2.durationType() == AtomicType.DAY_TIME_DURATION) {
            return Double.compare(dur1.totalSeconds(), dur2.totalSeconds());
        }
        boolean isEq = numOp.test(0, 0) && !numOp.test(1, 0);
        boolean isNe = !numOp.test(0, 0) && numOp.test(1, 0);
        if (isEq || isNe) {
            int m1 = dur1.totalMonths();
            int m2 = dur2.totalMonths();
            double s1 = dur1.totalSeconds();
            double s2 = dur2.totalSeconds();
            return (m1 == m2 && Double.compare(s1, s2) == 0) ? 0 : 1;
        }
        throw new XsltTypeError("XPTY0004", "xs:duration values can only be compared for equality, not ordering: " + dur1 + " vs " + dur2);
    }

    private static boolean compareItems(Item l, Item r, DoublePredicate numOp, StringPredicate strOp, DynamicContext ctx) {
        if (l instanceof QNameValue q1 && r instanceof QNameValue q2) {
            if (numOp.test(0, 0) && !numOp.test(1, 0)) {
                return q1.equals(q2);
            } else if (!numOp.test(0, 0) && numOp.test(1, 0)) {
                return !q1.equals(q2);
            }
            throw new XsltTypeError("XPTY0004", "xs:QName values cannot be compared using ordering operators");
        }

        if (l instanceof BooleanValue b1 && r instanceof BooleanValue b2) {
            if (numOp.test(0, 0) && !numOp.test(1, 0)) {
                return b1.asBoolean() == b2.asBoolean();
            } else if (!numOp.test(0, 0) && numOp.test(1, 0)) {
                return b1.asBoolean() != b2.asBoolean();
            }
            throw new XsltTypeError("XPTY0004", "xs:boolean values cannot be compared using ordering operators");
        }

        if (l instanceof UntypedAtomic ua && (r instanceof DateTimeValue || r instanceof DateValue || r instanceof TimeValue || r instanceof DurationValue)) {
            try {
                if (r instanceof DateTimeValue) l = DateTimeValue.of(ua.stringValue());
                else if (r instanceof DateValue) l = DateValue.of(ua.stringValue());
                else if (r instanceof TimeValue) l = TimeValue.of(ua.stringValue());
                else if (r instanceof DurationValue dv) l = DurationValue.parse(ua.stringValue(), dv.durationType());
            } catch (Exception e) {
                return false;
            }
        }
        if (r instanceof UntypedAtomic ua && (l instanceof DateTimeValue || l instanceof DateValue || l instanceof TimeValue || l instanceof DurationValue)) {
            try {
                if (l instanceof DateTimeValue) r = DateTimeValue.of(ua.stringValue());
                else if (l instanceof DateValue) r = DateValue.of(ua.stringValue());
                else if (l instanceof TimeValue) r = TimeValue.of(ua.stringValue());
                else if (l instanceof DurationValue dv) r = DurationValue.parse(ua.stringValue(), dv.durationType());
            } catch (Exception e) {
                return false;
            }
        }

        if (l instanceof DateTimeValue dt1 && r instanceof DateTimeValue dt2) {
            int cmp = compareDateTime(dt1, dt2);
            return numOp.test(cmp, 0);
        }
        if (l instanceof DateValue d1 && r instanceof DateValue d2) {
            int cmp = compareDate(d1, d2);
            return numOp.test(cmp, 0);
        }
        if (l instanceof TimeValue t1 && r instanceof TimeValue t2) {
            int cmp = compareTime(t1, t2);
            return numOp.test(cmp, 0);
        }
        if (l instanceof DurationValue dur1 && r instanceof DurationValue dur2) {
            int cmp = compareDuration(dur1, dur2, numOp);
            return numOp.test(cmp, 0);
        }

        boolean lIsNum = isNumericItem(l);
        boolean rIsNum = isNumericItem(r);

        if (lIsNum && rIsNum) {
            if (l instanceof DoubleValue || r instanceof DoubleValue || l instanceof FloatValue || r instanceof FloatValue) {
                return numOp.test(((AtomicItem) l).asDouble(), ((AtomicItem) r).asDouble());
            }
            int cmp = NumericOperations.compare((AtomicItem) l, (AtomicItem) r);
            return numOp.test(cmp, 0);
        }
        if (lIsNum && r instanceof UntypedAtomic) {
            try {
                return numOp.test(((AtomicItem) l).asDouble(), Double.parseDouble(r.stringValue()));
            } catch (NumberFormatException e) {
                return false;
            }
        }
        if (rIsNum && l instanceof UntypedAtomic) {
            try {
                return numOp.test(Double.parseDouble(l.stringValue()), ((AtomicItem) r).asDouble());
            } catch (NumberFormatException e) {
                return false;
            }
        }

        String defColl = (ctx != null && ctx.defaultCollation() != null) ? ctx.defaultCollation() : CollationContext.getDefaultCollation();
        Collation collation = CollationRegistry.getCollation(defColl);
        return strOp.test(l.stringValue(), r.stringValue(), collation);
    }

    private static boolean isIntegerItem(Item item) {
        if (item instanceof IntegerItem) return true;
        if (item instanceof StringValue sv) {
            String s = sv.stringValue().trim();
            if (s.isEmpty()) return false;
            try {
                new java.math.BigInteger(s);
                return true;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return false;
    }

    private static Sequence arithmetic(Sequence left, Sequence right, BinaryOp op) {
        if (left.isEmpty() || right.isEmpty()) return Sequence.empty();
        Sequence atomLeft = XdmCoercion.atomize(left);
        Sequence atomRight = XdmCoercion.atomize(right);
        if (atomLeft.isEmpty() || atomRight.isEmpty()) return Sequence.empty();
        Item l = atomLeft.head();
        Item r = atomRight.head();

        // Duration / Date / Time arithmetic
        if (l instanceof DurationValue dv && isNumericItem(r)) {
            double factor = (r instanceof AtomicItem ai && isNumericItem(ai) ? ai.asDouble() : Double.parseDouble(r.stringValue()));
            if (op == BinaryOp.MULTIPLY) return dv.multiply(factor);
            if (op == BinaryOp.DIV) {
                if (factor == 0.0) throw new XsltDynamicError("FOAR0001", "Division by zero");
                return dv.divide(factor);
            }
        }
        if (r instanceof DurationValue dv && isNumericItem(l) && op == BinaryOp.MULTIPLY) {
            double factor = (l instanceof AtomicItem ai && isNumericItem(ai) ? ai.asDouble() : Double.parseDouble(l.stringValue()));
            return dv.multiply(factor);
        }
        if (l instanceof DurationValue dv1 && r instanceof DurationValue dv2) {
            if (op == BinaryOp.MINUS) return dv1.subtract(dv2);
            if (op == BinaryOp.PLUS) return dv1.add(dv2);
            if (op == BinaryOp.DIV) {
                if (dv1.durationType() == AtomicType.YEAR_MONTH_DURATION && dv2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
                    if (dv2.totalMonths() == 0) throw new XsltDynamicError("FOAR0001", "Division by zero");
                    return DecimalValue.of(BigDecimal.valueOf(dv1.totalMonths()).divide(BigDecimal.valueOf(dv2.totalMonths()), MathContext.DECIMAL128).stripTrailingZeros());
                }
                if (dv1.durationType() == AtomicType.DAY_TIME_DURATION && dv2.durationType() == AtomicType.DAY_TIME_DURATION) {
                    if (dv2.totalSeconds() == 0.0) throw new XsltDynamicError("FOAR0001", "Division by zero");
                    return DecimalValue.of(BigDecimal.valueOf(dv1.totalSeconds()).divide(BigDecimal.valueOf(dv2.totalSeconds()), MathContext.DECIMAL128).stripTrailingZeros());
                }
                throw new XsltTypeError("XPTY0004", "Cannot divide durations of different types: " + dv1 + " div " + dv2);
            }
        }
        if (l instanceof DateTimeValue dt1 && r instanceof DateTimeValue dt2 && op == BinaryOp.MINUS) {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset off1 = dt1.offset() != null ? dt1.offset() : (dt2.offset() != null ? defaultTz : null);
            ZoneOffset off2 = dt2.offset() != null ? dt2.offset() : (dt1.offset() != null ? defaultTz : null);
            if (off1 != null && off2 != null) {
                long sec1 = dt1.asLocalDateTime().atOffset(off1).toInstant().getEpochSecond();
                int nano1 = dt1.asLocalDateTime().getNano();
                long sec2 = dt2.asLocalDateTime().atOffset(off2).toInstant().getEpochSecond();
                int nano2 = dt2.asLocalDateTime().getNano();
                double diffSecs = (sec1 - sec2) + (nano1 - nano2) / 1_000_000_000.0;
                return DurationValue.ofSeconds(diffSecs);
            } else {
                long sec1 = dt1.asLocalDateTime().toEpochSecond(ZoneOffset.UTC);
                int nano1 = dt1.asLocalDateTime().getNano();
                long sec2 = dt2.asLocalDateTime().toEpochSecond(ZoneOffset.UTC);
                int nano2 = dt2.asLocalDateTime().getNano();
                double diffSecs = (sec1 - sec2) + (nano1 - nano2) / 1_000_000_000.0;
                return DurationValue.ofSeconds(diffSecs);
            }
        }
        if (l instanceof DateValue d1 && r instanceof DateValue d2 && op == BinaryOp.MINUS) {
            if (d1.offset() != null || d2.offset() != null) {
                ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
                ZoneOffset off1 = d1.offset() != null ? d1.offset() : defaultTz;
                ZoneOffset off2 = d2.offset() != null ? d2.offset() : defaultTz;
                long sec1 = d1.asLocalDate().atStartOfDay().atOffset(off1).toInstant().getEpochSecond();
                long sec2 = d2.asLocalDate().atStartOfDay().atOffset(off2).toInstant().getEpochSecond();
                return DurationValue.ofSeconds((double) (sec1 - sec2));
            } else {
                long days = java.time.temporal.ChronoUnit.DAYS.between(d2.asLocalDate(), d1.asLocalDate());
                return DurationValue.ofSeconds(days * 86400.0);
            }
        }
        if (l instanceof TimeValue t1 && r instanceof TimeValue t2 && op == BinaryOp.MINUS) {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset off1 = t1.offset() != null ? t1.offset() : (t2.offset() != null ? defaultTz : null);
            ZoneOffset off2 = t2.offset() != null ? t2.offset() : (t1.offset() != null ? defaultTz : null);
            LocalDate epoch = LocalDate.of(1972, 1, 1);
            if (off1 != null && off2 != null) {
                long sec1 = epoch.atTime(t1.asLocalTime()).atOffset(off1).toInstant().getEpochSecond();
                int nano1 = t1.asLocalTime().getNano();
                long sec2 = epoch.atTime(t2.asLocalTime()).atOffset(off2).toInstant().getEpochSecond();
                int nano2 = t2.asLocalTime().getNano();
                double diffSecs = (sec1 - sec2) + (nano1 - nano2) / 1_000_000_000.0;
                return DurationValue.ofSeconds(diffSecs);
            } else {
                long sec1 = t1.asLocalTime().toSecondOfDay();
                int nano1 = t1.asLocalTime().getNano();
                long sec2 = t2.asLocalTime().toSecondOfDay();
                int nano2 = t2.asLocalTime().getNano();
                double diffSecs = (sec1 - sec2) + (nano1 - nano2) / 1_000_000_000.0;
                return DurationValue.ofSeconds(diffSecs);
            }
        }
        if (l instanceof DateValue dateVal && r instanceof DurationValue durVal && (op == BinaryOp.PLUS || op == BinaryOp.MINUS)) {
            DurationValue eff = (op == BinaryOp.MINUS) ? durVal.multiply(-1.0) : durVal;
            return DateValue.of(eff.addToDate(dateVal.asLocalDate()), dateVal.offset());
        }
        if (l instanceof DurationValue durVal && r instanceof DateValue dateVal && op == BinaryOp.PLUS) {
            return DateValue.of(durVal.addToDate(dateVal.asLocalDate()), dateVal.offset());
        }
        if (l instanceof TimeValue timeVal && r instanceof DurationValue durVal && (op == BinaryOp.PLUS || op == BinaryOp.MINUS)) {
            DurationValue eff = (op == BinaryOp.MINUS) ? durVal.multiply(-1.0) : durVal;
            return TimeValue.of(eff.addToTime(timeVal.asLocalTime()), timeVal.offset());
        }
        if (l instanceof DurationValue durVal && r instanceof TimeValue timeVal && op == BinaryOp.PLUS) {
            return TimeValue.of(durVal.addToTime(timeVal.asLocalTime()), timeVal.offset());
        }
        if (l instanceof DateTimeValue dtVal && r instanceof DurationValue durVal && (op == BinaryOp.PLUS || op == BinaryOp.MINUS)) {
            DurationValue eff = (op == BinaryOp.MINUS) ? durVal.multiply(-1.0) : durVal;
            return DateTimeValue.of(eff.addToDateTime(dtVal.asLocalDateTime()), dtVal.offset());
        }
        if (l instanceof DurationValue durVal && r instanceof DateTimeValue dtVal && op == BinaryOp.PLUS) {
            return DateTimeValue.of(durVal.addToDateTime(dtVal.asLocalDateTime()), dtVal.offset());
        }

        if (TransformRuntime.isCurrentBackwardsCompatible()) {
            if (l instanceof StringValue sv) {
                try {
                    l = DoubleValue.of(Double.parseDouble(sv.stringValue().trim()));
                } catch (Exception ignored) {}
            }
            if (r instanceof StringValue sv) {
                try {
                    r = DoubleValue.of(Double.parseDouble(sv.stringValue().trim()));
                } catch (Exception ignored) {}
            }
        }

        if (l instanceof AtomicItem al && r instanceof AtomicItem ar) {
            return switch (op) {
                case PLUS -> NumericOperations.add(al, ar);
                case MINUS -> NumericOperations.subtract(al, ar);
                case MULTIPLY -> NumericOperations.multiply(al, ar);
                case DIV -> NumericOperations.divide(al, ar);
                case IDIV -> NumericOperations.integerDivide(al, ar);
                case MOD -> NumericOperations.mod(al, ar);
                default -> throw new IllegalArgumentException("Unsupported arithmetic op: " + op);
            };
        }
        throw new XsltTypeError("XPTY0004", "Unsupported operands for arithmetic: " + l + ", " + r);
    }

    private static Sequence evaluateLookup(Sequence targetSeq, XPathNode keySpec, DynamicContext ctx) {
        if (targetSeq == null || targetSeq.isEmpty()) return Sequence.empty();

        Sequence.Builder builder = Sequence.builder();
        boolean isWildcard = keySpec instanceof de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
        Sequence keySeq = !isWildcard ? eval(keySpec, ctx) : null;

        if (!isWildcard && keySeq != null && !keySeq.isEmpty()) {
            SequenceIterator checkIt = keySeq.iterate();
            while (checkIt.hasNext()) {
                Item k = checkIt.next();
                if (!(k instanceof AtomicItem)) {
                    throw new XsltTypeError("XPTY0004", "Key specifier in lookup must evaluate to atomic values, got: " + k.getClass().getSimpleName());
                }
            }
        }

        SequenceIterator it = targetSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof MapItem mapItem) {
                if (isWildcard) {
                    for (Sequence seq : mapItem.asMap().values()) {
                        SequenceIterator vit = seq.iterate();
                        while (vit.hasNext()) {
                            builder.add(vit.next());
                        }
                    }
                } else if (keySeq != null && !keySeq.isEmpty()) {
                    SequenceIterator kit = keySeq.iterate();
                    while (kit.hasNext()) {
                        Item k = kit.next();
                        Sequence val = mapItem.get(k);
                        if (val != null && !val.isEmpty()) {
                            SequenceIterator vit = val.iterate();
                            while (vit.hasNext()) {
                                builder.add(vit.next());
                            }
                        }
                    }
                }
            } else if (item instanceof ArrayItem arrayItem) {
                if (isWildcard) {
                    for (Sequence member : arrayItem.members()) {
                        SequenceIterator vit = member.iterate();
                        while (vit.hasNext()) {
                            builder.add(vit.next());
                        }
                    }
                } else if (keySeq != null && !keySeq.isEmpty()) {
                    SequenceIterator kit = keySeq.iterate();
                    while (kit.hasNext()) {
                        Item k = kit.next();
                        if (!(k instanceof IntegerItem)) {
                            throw new XsltTypeError("XPTY0004", "Array lookup index must be an integer, got: " + k.getClass().getSimpleName());
                        }
                        if (k instanceof IntegerValue iv) {
                            long idx = iv.asLong();
                            if (idx >= 1 && idx <= arrayItem.arrayLength()) {
                                Sequence val = arrayItem.get((int) idx);
                                if (val != null && !val.isEmpty()) {
                                    SequenceIterator vit = val.iterate();
                                    while (vit.hasNext()) {
                                        builder.add(vit.next());
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                throw new XsltTypeError("XPTY0004", "Lookup target must be a map or an array, got: " + item.getClass().getSimpleName());
            }
        }
        return builder.build();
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
            if (axis == Axis.NAMESPACE) {
                return (s, id) -> s.getNodeKind(id) == NodeKind.NAMESPACE && Objects.equals(nt.localName(), s.getLocalName(id));
            }
            if (nt.uri() != null) {
                return NodeFilters.byUriAndLocalName(nt.uri(), nt.localName());
            }
            return NodeFilters.byLocalName(nt.localName());
        }
        if (test instanceof WildcardTest wt) {
            byte expectedKind = axis == Axis.ATTRIBUTE ? NodeKind.ATTRIBUTE : (axis == Axis.NAMESPACE ? NodeKind.NAMESPACE : NodeKind.ELEMENT);
            if (wt.localName() != null) {
                return (s, id) -> s.getNodeKind(id) == expectedKind &&
                        Objects.equals(wt.localName(), s.getNamePool().getLocalName(s.getNameCode(id)));
            }
            if (wt.uri() != null) {
                return (s, id) -> s.getNodeKind(id) == expectedKind &&
                        Objects.equals(wt.uri(), s.getNamePool().getUri(s.getNameCode(id)));
            }
            if (wt.prefix() != null) {
                return (s, id) -> s.getNodeKind(id) == expectedKind &&
                        Objects.equals(wt.prefix(), s.getNamePool().getPrefix(s.getNameCode(id)));
            }
            return axis == Axis.ATTRIBUTE ? NodeFilters.attributes() : (axis == Axis.NAMESPACE ? NodeFilters.byKind(NodeKind.NAMESPACE) : NodeFilters.elements());
        }
        if (test instanceof KindTest kt) {
            if (kt.kind() == NodeKind.ANY) return NodeFilters.anyNode();
            if (kt.name() != null && !kt.name().equals("*")) {
                String mn = kt.name();
                if (mn.contains(":")) {
                    mn = mn.substring(mn.indexOf(":") + 1);
                }
                final String matchName = mn;
                return (s, id) -> s.getNodeKind(id) == kt.kind() && Objects.equals(matchName, s.getLocalName(id));
            }
            return NodeFilters.byKind(kt.kind());
        }
        return NodeFilters.anyNode();
    }

    @FunctionalInterface
    private interface DoublePredicate { boolean test(double a, double b); }

    @FunctionalInterface
    private interface StringPredicate { boolean test(String a, String b, Collation collation); }



}
