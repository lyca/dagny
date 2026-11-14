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
import java.util.function.IntConsumer;

/**
 * Primitive AST evaluator for XPath 3.1 expressions over {@link NodeStore}.
 */
public final class XPathEvaluator {
    static final FunctionRegistry FUNCTIONS = FunctionRegistry.standard();


    public record DynamicContext(
            Controller controller, NodeStore store, int contextNode, int position, int size,
            Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem,
            boolean isExplicitPosition, boolean isFocusAbsent, boolean isDynamicEvaluation,
            String baseUri, boolean isSchemaAware, String defaultCollation, boolean isStaticContext,
            Sequence[] slots, boolean insideFunctionItem, Map<String, String> inScopeNamespaces
    ) implements DynamicCallContext {
        public DynamicContext {
            if (vars == null) {
                vars = Collections.emptyMap();
            }
            if (contextItem == null && contextNode == NodeStore.NULL_NODE && controller != null && controller.currentIterationItem() != null && !isFocusAbsent) {
                contextItem = controller.currentIterationItem();
                if (currentItem == null) {
                    currentItem = contextItem;
                }
            }
        }

        @Override
        public Item contextItem() {
            if (contextItem != null) {
                return contextItem;
            }
            return resolveItem(controller, store, contextNode, null);
        }

        @Override
        public Item currentItem() {
            if (currentItem != null) {
                return currentItem;
            }
            if (currentNode != NodeStore.NULL_NODE && store != null) {
                return NodeItem.of(store, currentNode);
            }
            return contextItem();
        }
        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition, boolean isFocusAbsent, boolean isDynamicEvaluation, String baseUri, boolean isSchemaAware, String defaultCollation, boolean isStaticContext, Sequence[] slots, boolean insideFunctionItem) {
            this(controller, store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, isStaticContext, slots, insideFunctionItem, null);
        }
        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition, boolean isFocusAbsent, boolean isDynamicEvaluation, String baseUri, boolean isSchemaAware, String defaultCollation, boolean isStaticContext, Sequence[] slots) {
            this(controller, store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, isStaticContext, slots, false, null);
        }
        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition, boolean isFocusAbsent, boolean isDynamicEvaluation, String baseUri, boolean isSchemaAware, String defaultCollation, boolean isStaticContext) {
            this(controller, store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, isStaticContext, null, false, null);
        }
        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition, boolean isFocusAbsent, boolean isDynamicEvaluation, String baseUri, boolean isSchemaAware, String defaultCollation) {
            this(controller, store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, false, null, false, null);
        }
        public DynamicContext(NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition, boolean isFocusAbsent, boolean isDynamicEvaluation, String baseUri, boolean isSchemaAware, String defaultCollation, boolean isStaticContext) {
            this(Controller.current(), store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, isStaticContext, null, false, null);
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
            Controller ctrl = controller != null ? controller : Controller.current();
            if (contextNode == NodeStore.NULL_NODE && ctrl != null && ctrl.currentIterationItem() != null) {
                return ctrl.currentIterationItem();
            }
            if (ctrl != null && ctrl.hasStreamContext()) {
                return ctrl.currentStreamedNode();
            }
            return null;
        }

        public DynamicContext(Controller controller, Item contextItem, int position, int size, Map<String, Sequence> vars) {
            this(controller, contextItem instanceof NodeItem ni ? ni.nodeStore() : null, contextItem instanceof NodeItem ni ? ni.nodeId() : NodeStore.NULL_NODE,
                    position, size, vars, contextItem, contextItem instanceof NodeItem ni ? ni.nodeId() : NodeStore.NULL_NODE, contextItem,
                    true, false, false, controller != null ? controller.baseUri() : TransformRuntime.currentBaseUri(), false, resolveDefaultCollation(controller), false, null);
        }

        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem) {
            this(controller, store, contextNode, position, size, vars, resolveItem(controller, store, contextNode, contextItem), contextNode,
                    resolveItem(controller, store, contextNode, contextItem), false, false, false,
                    controller != null ? controller.baseUri() : TransformRuntime.currentBaseUri(), false, resolveDefaultCollation(controller), false, null);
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
            return new DynamicContext(controller, store, contextNode, focusAbsent ? -1 : 1, focusAbsent ? -1 : 1, vars != null ? vars : Collections.emptyMap(), item, contextNode, item, false, focusAbsent, false, baseUri, false, resolveDefaultCollation(controller), false, null, false);
        }

        public static DynamicContext of(NodeStore store, int contextNode) {
            return of(Controller.current(), store, contextNode, Collections.emptyMap());
        }

        public static DynamicContext of(NodeStore store, int contextNode, Map<String, Sequence> vars) {
            return of(Controller.current(), store, contextNode, vars);
        }

        public static DynamicContext ofStatic(Map<String, Sequence> vars) {
            return ofStatic(null, vars);
        }

        public static DynamicContext ofStatic(NodeStore store, Map<String, Sequence> vars) {
            return ofStatic(store, vars, null);
        }

        public static DynamicContext ofStatic(NodeStore store, Map<String, Sequence> vars, Map<String, String> inScopeNamespaces) {
            Controller c = Controller.current();
            String baseUri = c != null ? c.baseUri() : TransformRuntime.currentBaseUri();
            return new DynamicContext(c, store, -1, 1, 1, vars != null ? vars : Collections.emptyMap(), null, -1, null, false, true, false, baseUri, false, resolveDefaultCollation(c), true, null, false, inScopeNamespaces);
        }

        public DynamicContext withInScopeNamespaces(Map<String, String> namespaces) {
            return new DynamicContext(controller, store, contextNode, position, size, vars, contextItem, currentNode, currentItem,
                    isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, isStaticContext,
                    slots, insideFunctionItem, namespaces);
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

                if (val == null && controller != null && !isDynamicEvaluation && !insideFunctionItem) {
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
            return new DynamicContext(controller, store, contextNode, position, size, newVars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, isStaticContext, newSlots, insideFunctionItem, inScopeNamespaces);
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
                    this.slots,
                    this.insideFunctionItem,
                    this.inScopeNamespaces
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
                    localSlots,
                    this.insideFunctionItem,
                    this.inScopeNamespaces
            );
        }

        public DynamicContext withInsideFunctionItem(boolean insideFunctionItem) {
            return new DynamicContext(this.controller, this.store, this.contextNode, this.position, this.size,
                    this.vars, this.contextItem, this.currentNode, this.currentItem, this.isExplicitPosition,
                    this.isFocusAbsent, this.isDynamicEvaluation, this.baseUri, this.isSchemaAware,
                    this.defaultCollation, this.isStaticContext, this.slots, insideFunctionItem, this.inScopeNamespaces);
        }

        public DynamicContext forFunctionBody(Map<String, Sequence> localVars) {
            return forFunctionBody(localVars, null);
        }
    }

    public static Sequence evalStatic(XPathNode node, Map<String, Sequence> vars) {
        return evalStatic(node, null, vars);
    }

    public static Sequence evalStatic(XPathNode node, NodeStore store, Map<String, Sequence> vars) {
        return evalStatic(node, store, vars, null);
    }

    public static Sequence evalStatic(XPathNode node, NodeStore store, Map<String, Sequence> vars, Map<String, String> inScopeNamespaces) {
        return eval(node, DynamicContext.ofStatic(store, vars, inScopeNamespaces));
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

    public static Sequence eval(XPathNode node, NodeStore store, int contextNode) {
        return eval(node, null, store, contextNode, null);
    }

    public static Sequence eval(XPathNode node, Controller controller, NodeStore store, int contextNode, Map<String, Sequence> vars) {
        if (controller == null) {
            controller = Controller.current();
        }
        return eval(node, DynamicContext.of(controller, store, contextNode, vars != null ? vars : Collections.emptyMap()));
    }

    public static Sequence eval(XPathNode node, NodeStore store, int contextNode, Map<String, Sequence> vars) {
        return eval(node, null, store, contextNode, vars);
    }

    public static Sequence eval(XPathNode node, DynamicContext ctx) {
        if (node == null) {
            return Sequence.empty();
        }
        return doEval(node, ctx);
    }

    private static Sequence doEval(XPathNode node, DynamicContext ctx) {
        return switch (node) {
            case ArgumentPlaceholder _ -> Sequence.empty();
            case ArrayConstructorExpr(var items, var isCurly, _, _) -> evalArrayConstructor(items, isCurly, ctx);
            case ArrowExpr(var target, var functionCall, _, _) -> evalArrow(target, functionCall, ctx);
            case BinaryExpr(var op, var left, var right, _, _) -> XPathOperatorEvaluator.evalBinary(op, left, right, ctx);
            case CastExpr(var expr, var singleType, _, _) -> XPathOperatorEvaluator.evalCast(expr, singleType, ctx);
            case CastableExpr(var expr, var singleType, _, _) -> XPathOperatorEvaluator.evalCastable(expr, singleType, ctx);
            case ContextItemExpr _ -> evalContextItem(ctx);
            case DynamicFunctionCallExpr dynCall -> XPathFunctionEvaluator.evalDynamicFunctionCall(dynCall, ctx);
            case EmptySequenceExpr _ -> Sequence.empty();
            case FilterExpr(var expr, var predicates, _, _) -> evalFilter(expr, predicates, ctx);
            case ForExpr forExpr -> XPathFlworEvaluator.evalForExpr(forExpr, 0, ctx);
            case FunctionCallExpr fn -> XPathFunctionEvaluator.evalFunction(fn, ctx);
            case IfExpr(var condition, var thenExpr, var elseExpr, _, _) ->
                    XdmCoercion.effectiveBooleanValue(eval(condition, ctx)) ? eval(thenExpr, ctx) : eval(elseExpr, ctx);
            case InlineFunctionExpr inlineFn -> XPathFunctionEvaluator.evalInlineFunction(inlineFn, ctx);
            case InstanceOfExpr(var expr, var sequenceType, _, _) -> XPathOperatorEvaluator.evalInstanceOf(expr, sequenceType, ctx);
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
            case TreatExpr(var expr, var sequenceType, _, _) -> XPathOperatorEvaluator.evalTreat(expr, sequenceType, ctx);
            case UnaryExpr(var op, var operand, _, _) -> XPathOperatorEvaluator.evalUnary(op, operand, ctx);
            case VariableRefExpr(var qname, var slotIndex, var loc, _) -> evalVariableRef(qname, slotIndex, loc, ctx);
            case WildcardExpr _ -> Sequence.empty();
        };
    }

    private static Sequence evalFilter(XPathNode expr, List<XPathNode> predicates, DynamicContext ctx) {
        Sequence base = eval(expr, ctx);
        if (base == null || base.isEmpty() || predicates.isEmpty()) {
            return base;
        }
        if (base instanceof NodeSequence ns) {
            NodeStore store = ns.nodeStore();
            int count = ns.size();
            int[] ids = ns.nodeIds();
            XPathStepEvaluator.IntBuffer curBuf = new XPathStepEvaluator.IntBuffer(count);
            curBuf.addAll(ids, count);
            XPathStepEvaluator.IntBuffer nextBuf = new XPathStepEvaluator.IntBuffer(count);

            for (XPathNode pred : predicates) {
                if (curBuf.isEmpty()) {
                    return Sequence.empty();
                }
                nextBuf.clear();
                int curCount = curBuf.size();
                for (int i = 0; i < curCount; i++) {
                    int nodeId = curBuf.get(i);
                    DynamicContext innerCtx = new DynamicContext(
                            ctx.controller(), store, nodeId, i + 1, curCount, ctx.vars(), null,
                            ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(),
                            ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation(), ctx.isStaticContext(),
                            ctx.slots(), ctx.insideFunctionItem(), ctx.inScopeNamespaces()
                    );
                    Sequence res = eval(pred, innerCtx);
                    if (res != null && res.size() == 1 && res.head() instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                        if (matchesPosition(ai, i + 1)) {
                            nextBuf.add(nodeId);
                        }
                    } else if (XdmCoercion.effectiveBooleanValue(res)) {
                        nextBuf.add(nodeId);
                    }
                }
                XPathStepEvaluator.IntBuffer tmp = curBuf;
                curBuf = nextBuf;
                nextBuf = tmp;
            }
            if (curBuf.isEmpty()) {
                return Sequence.empty();
            }
            int[] resIds = curBuf.size() == curBuf.array().length ? curBuf.array() : Arrays.copyOf(curBuf.array(), curBuf.size());
            return NodeSequence.of(store, resIds, curBuf.size());
        }

        List<Item> currentItems = new ArrayList<>();
        SequenceIterator it = base.iterate();
        while (it.hasNext()) {
            currentItems.add(it.next());
        }
        for (XPathNode pred : predicates) {
            if (currentItems.isEmpty()) {
                return Sequence.empty();
            }
            List<Item> nextItems = new ArrayList<>();
            int count = currentItems.size();
            for (int i = 0; i < count; i++) {
                Item itm = currentItems.get(i);
                int contextNode = (itm instanceof NodeItem ni) ? ni.nodeId() : ctx.contextNode();
                NodeStore store = (itm instanceof NodeItem ni) ? ni.nodeStore() : ctx.store();
                DynamicContext innerCtx = new DynamicContext(ctx.controller(), store, contextNode, i + 1, count, ctx.vars(), itm, ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation(), ctx.isStaticContext(), ctx.slots(), ctx.insideFunctionItem(), ctx.inScopeNamespaces());
                Sequence res = eval(pred, innerCtx);
                if (res != null && res.size() == 1 && res.head() instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                    if (matchesPosition(ai, i + 1)) {
                        nextItems.add(itm);
                    }
                } else if (XdmCoercion.effectiveBooleanValue(res)) {
                    nextItems.add(itm);
                }
            }
            currentItems = nextItems;
        }
        if (currentItems.isEmpty()) return Sequence.empty();
        if (currentItems.get(0) instanceof NodeItem) {
            NodeStore s = ((NodeItem) currentItems.get(0)).nodeStore();
            boolean same = currentItems.stream().allMatch(ni -> (ni instanceof NodeItem n) && n.nodeStore() == s);
            if (same) {
                int[] ids = currentItems.stream().mapToInt(ni -> ((NodeItem) ni).nodeId()).toArray();
                return NodeSequence.of(s, ids, ids.length);
            }
        }
        return Sequence.of(currentItems.toArray(Item[]::new));
    }

    private static Sequence evalStepExpr(StepExpr step, DynamicContext ctx) {
        if (ctx.isFocusAbsent()) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for axis step");
        }
        if (ctx.contextItem() != null && !(ctx.contextItem() instanceof de.lyca.dagny.runtime.xdm.XdmNode)) {
            throw new XsltDynamicError("XPTY0019", "Context item is not a node for axis step: " + ctx.contextItem());
        }
        if (ctx.contextItem() instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
            return evalStreamedPath(sni, List.of(step), ctx);
        } else if (ctx.controller() != null && ctx.controller().hasStreamContext() && ctx.controller().currentStreamedNode() != null) {
            return evalStreamedPath(ctx.controller().currentStreamedNode(), List.of(step), ctx);
        }
        NodeStore store;
        int nodeId;
        if (ctx.contextItem() instanceof NodeItem ni) {
            store = ni.nodeStore();
            nodeId = ni.nodeId();
        } else if (ctx.contextNode() >= 0 && ctx.store() != null) {
            store = ctx.store();
            nodeId = ctx.contextNode();
        } else {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for axis step");
        }
        NodeSequence current = NodeSequence.of(store, new int[]{nodeId}, 1);
        NodeSequence items = evalStep(current, step, ctx);
        return items.isEmpty() ? Sequence.empty() : items;
    }

    private static Sequence evalContextItem(DynamicContext ctx) {
        if (ctx.isFocusAbsent()) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent");
        }
        if (ctx.contextItem() != null) {
            return ctx.contextItem();
        }
        if (ctx.contextNode() < 0) {
            if (ctx.controller() != null && ctx.controller().currentIterationItem() != null) {
                return ctx.controller().currentIterationItem();
            }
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
        Controller ctrl = ctx.controller() != null ? ctx.controller() : Controller.current();
        boolean isEval = (ctrl != null && (ctrl.currentlyEvaluatingVariables().contains(varName) || (localName != null && ctrl.currentlyEvaluatingVariables().contains(localName))))
                || TransformRuntime.isVariableEvaluating(varName)
                || (localName != null && TransformRuntime.isVariableEvaluating(localName));
        if (isEval) {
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


        de.lyca.dagny.compiler.xslt.model.Stylesheet activeStylesheet = null;
        if (ctx.controller() != null && ctx.controller().getAttachment("stylesheet") instanceof de.lyca.dagny.compiler.xslt.model.Stylesheet ss) {
            activeStylesheet = ss;
        } else {
            activeStylesheet = AstInstructionEvaluator.getCurrentStylesheet();
        }
        if (activeStylesheet != null && activeStylesheet.globalVariables().stream().anyMatch(g -> g.name().equals(varName) || g.name().equals(localName))) {
            throw new XsltDynamicError("XTDE0640", "Circular dependency detected for variable: " + varName);
        }

        String eqName = qname.eqName();
        String clark = !qname.prefix().isEmpty() && !qname.uri().isEmpty() ? "Q{" + qname.uri() + "}" + localName : null;
        if (ctx.vars().containsKey(varName) || (eqName != null && ctx.vars().containsKey(eqName))
                || (clark != null && ctx.vars().containsKey(clark)) || ctx.vars().containsKey(localName)
                || ctx.vars().containsKey("$" + varName) || (eqName != null && ctx.vars().containsKey("$" + eqName))
                || (clark != null && ctx.vars().containsKey("$" + clark)) || ctx.vars().containsKey("$" + localName)) {
            return Sequence.empty();
        }
        if (ctx.controller() != null && !ctx.isDynamicEvaluation() && !ctx.insideFunctionItem()) {
            Frame f = ctx.controller().currentFrame();
            if (f != null && (f.hasVariable(varName) || (eqName != null && f.hasVariable(eqName))
                    || (clark != null && f.hasVariable(clark)) || f.hasVariable(localName))) {
                return Sequence.empty();
            }
        }

        throw new StaticError(StaticError.XPST0008, loc, "Variable $" + varName + " has not been declared");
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
        boolean isFnNs = (fn.prefix() == null || fn.prefix().isEmpty() || "fn".equals(fn.prefix()) || FunctionRegistry.FN_URI.equals(uri))
                && (uri == null || uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri));
        if (isFnNs && "system-property".equals(fn.localName()) && allArgs.size() == 1) {
            return BuiltInFunctions.systemProperty(allArgs.get(0), XPathFunctionEvaluator.resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx));
        }
        if (isFnNs && "function-available".equals(fn.localName()) && (allArgs.size() == 1 || allArgs.size() == 2)) {
            if (ctx.isDynamicEvaluation()) {
                throw new XsltDynamicError("XTDE3160", "fn:function-available() is not allowed in dynamic XPath evaluation");
            }
            return BuiltInFunctions.functionAvailable(allArgs.get(0), allArgs.size() == 2 ? allArgs.get(1) : null,
                    XPathFunctionEvaluator.resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx));
        }
        XPathFunction func = uri != null ? FUNCTIONS.lookup(uri, fn.localName(), allArgs.size()) : null;
        if (func == null && fn.prefix() != null && !fn.prefix().isEmpty()) {
            func = FUNCTIONS.lookup(fn.prefix(), fn.localName(), allArgs.size());
        }
        if (func == null && (uri == null || uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri)) && (fn.prefix() == null || fn.prefix().isEmpty() || FunctionRegistry.FN_URI.equals(uri))) {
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
            DynamicContext innerCtx = new DynamicContext(ctx.controller(), store, contextNode, pos++, size, ctx.vars(), item, ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation(), ctx.isStaticContext(), ctx.slots(), ctx.insideFunctionItem(), ctx.inScopeNamespaces());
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
        ctx = XPathOperatorEvaluator.groundContextIfStreaming(ctx);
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
                throw new XsltDynamicError("XTDE3365", "Duplicate key in map constructor (XQDY0137): " + keyItem);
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
        NodeSequence currentNs = null;
        List<NodeItem> currentMulti = null;

        if (initialExpr != null) {
            Sequence initSeq = eval(initialExpr, ctx);
            if (initSeq instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
                return evalStreamedPath(sni, steps, ctx);
            }
            if (initSeq == null || initSeq.isEmpty()) {
                return Sequence.empty();
            }
            if (initSeq instanceof NodeSequence ns) {
                currentNs = ns;
            } else {
                List<NodeItem> list = new ArrayList<>(initSeq.size());
                SequenceIterator it = initSeq.iterate();
                NodeStore firstStore = null;
                boolean sameStore = true;
                while (it.hasNext()) {
                    Item item = it.next();
                    if (item instanceof NodeItem ni) {
                        list.add(ni);
                        if (firstStore == null) {
                            firstStore = ni.nodeStore();
                        } else if (firstStore != ni.nodeStore()) {
                            sameStore = false;
                        }
                    } else if (item != null && !steps.isEmpty()) {
                        throw new XsltDynamicError("XPTY0019", "Path step requires node, found: " + item);
                    }
                }
                if (list.isEmpty()) {
                    return Sequence.empty();
                }
                if (sameStore && firstStore != null) {
                    int sz = list.size();
                    int[] ids = new int[sz];
                    for (int i = 0; i < sz; i++) {
                        ids[i] = list.get(i).nodeId();
                    }
                    currentNs = NodeSequence.of(firstStore, ids, sz);
                } else {
                    currentMulti = list;
                }
            }
        } else {
            if (isAbsolute) {
                if (ctx.isFocusAbsent()) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for absolute path expression");
                }
                if (ctx.contextItem() != null && !(ctx.contextItem() instanceof NodeItem) && !(ctx.contextItem() instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem)) {
                    throw new XsltDynamicError("XPTY0020", "Context item is not a node for path expression");
                }
                if (ctx.contextItem() instanceof NodeItem ni) {
                    NodeStore s = ni.nodeStore();
                    int docNode = s.getDocumentNode();
                    if (docNode < 0) {
                        int curr = ni.nodeId();
                        while (true) {
                            int p = s.getParent(curr);
                            if (p < 0) break;
                            curr = p;
                        }
                        docNode = curr;
                    }
                    currentNs = NodeSequence.of(s, new int[]{docNode}, 1);
                } else if (ctx.contextItem() instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
                    return evalStreamedPath(new de.lyca.dagny.runtime.streaming.StreamedNodeItem(sni.streamContext(), NodeKind.DOCUMENT, 0, "", "", "", ""), steps, ctx);
                } else if (ctx.contextNode() >= 0 && ctx.store() != null) {
                    int docNode = ctx.store().getDocumentNode();
                    if (docNode < 0) {
                        int curr = ctx.contextNode();
                        while (true) {
                            int p = ctx.store().getParent(curr);
                            if (p < 0) break;
                            curr = p;
                        }
                        docNode = curr;
                    }
                    currentNs = NodeSequence.of(ctx.store(), new int[]{docNode}, 1);
                } else if (ctx.controller() != null && ctx.controller().hasStreamContext()) {
                    de.lyca.dagny.runtime.streaming.StreamContext sc = ctx.controller().streamContext();
                    if (sc != null) {
                        return evalStreamedPath(new de.lyca.dagny.runtime.streaming.StreamedNodeItem(sc, NodeKind.DOCUMENT, 0, "", "", "", ""), steps, ctx);
                    }
                    throw new XsltDynamicError("XPDY0002", "Context item / root document is absent");
                } else {
                    throw new XsltDynamicError("XPDY0002", "Context item / root document is absent");
                }
            } else {
                if (ctx.isFocusAbsent()) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for relative path expression");
                }
                if (ctx.contextItem() != null) {
                    if (ctx.contextItem() instanceof NodeItem ni) {
                        currentNs = NodeSequence.of(ni.nodeStore(), new int[]{ni.nodeId()}, 1);
                    } else if (ctx.contextItem() instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
                        return evalStreamedPath(sni, steps, ctx);
                    } else {
                        throw new XsltDynamicError("XPTY0020", "Context item is not a node");
                    }
                } else if (ctx.contextNode() >= 0 && ctx.store() != null) {
                    currentNs = NodeSequence.of(ctx.store(), new int[]{ctx.contextNode()}, 1);
                } else if (ctx.controller() != null && ctx.controller().hasStreamContext() && ctx.controller().currentStreamedNode() != null) {
                    return evalStreamedPath(ctx.controller().currentStreamedNode(), steps, ctx);
                } else {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for relative path expression");
                }
            }
        }

        if (currentNs != null) {
            for (StepExpr step : steps) {
                if (currentNs.isEmpty()) {
                    return Sequence.empty();
                }
                currentNs = evalStep(currentNs, step, ctx);
            }
            return currentNs.isEmpty() ? Sequence.empty() : currentNs;
        }

        List<NodeItem> current = currentMulti;
        for (StepExpr step : steps) {
            current = evalStep(current, step, ctx);
            if (current.isEmpty()) {
                return Sequence.empty();
            }
        }
        return toDocumentOrderedNodeSequence(current);
    }


    static Sequence evalStreamedPath(de.lyca.dagny.runtime.streaming.StreamedNodeItem sni, List<StepExpr> steps, DynamicContext ctx) {
        return XPathStreamedPathEvaluator.evalStreamedPath(sni, steps, ctx);
    }

    static NodeSequence evalStep(NodeSequence contextNodes, StepExpr step, DynamicContext ctx) {
        return XPathStepEvaluator.evalStep(contextNodes, step, ctx);
    }

    public static List<NodeItem> evalStep(List<NodeItem> contextNodes, StepExpr step, DynamicContext ctx) {
        return XPathStepEvaluator.evalStep(contextNodes, step, ctx);
    }

    public static boolean matchesPosition(AtomicItem ai, long pos) {
        return NumericOperations.matchesPosition(ai, pos);
    }

    static boolean isNumericItem(Item item) {
        return item instanceof AtomicItem ai && isNumeric(ai.atomicType());
    }

    static boolean isNumeric(AtomicType type) {
        return type == AtomicType.INTEGER || type == AtomicType.DECIMAL ||
               type == AtomicType.DOUBLE || type == AtomicType.FLOAT;
    }

    public static NodeSequence sortAndDeduplicate(NodeStore store, int[] ids, int length) {
        return XPathOperatorEvaluator.sortAndDeduplicate(store, ids, length);
    }

    public static List<NodeItem> sortAndDeduplicateNodeItems(List<NodeItem> nodes) {
        return XPathOperatorEvaluator.sortAndDeduplicateNodeItems(nodes);
    }

    public static Sequence toDocumentOrderedNodeSequence(List<NodeItem> nodes) {
        return XPathOperatorEvaluator.toDocumentOrderedNodeSequence(nodes);
    }

    public static Sequence toDocumentOrderedSequence(List<XdmNode> nodes) {
        return XPathOperatorEvaluator.toDocumentOrderedSequence(nodes);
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
                            if (idx < 1 || idx > arrayItem.arrayLength()) {
                                throw new XsltDynamicError("FOAY0001", "Array index out of bounds: " + idx + " (size: " + arrayItem.arrayLength() + ")");
                            }
                            Sequence val = arrayItem.get((int) idx);
                            if (val != null && !val.isEmpty()) {
                                SequenceIterator vit = val.iterate();
                                while (vit.hasNext()) {
                                    builder.add(vit.next());
                                }
                            }
                        } else if (k instanceof BigIntegerValue) {
                            throw new XsltDynamicError("FOAY0001", "Array index out of bounds: " + k.stringValue());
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
        return XPathStepEvaluator.toRuntimeAxis(axis);
    }

    private static NodeFilter toRuntimeFilter(NodeTest test, Axis axis) {
        return XPathStepEvaluator.toRuntimeFilter(test, axis);
    }


}
