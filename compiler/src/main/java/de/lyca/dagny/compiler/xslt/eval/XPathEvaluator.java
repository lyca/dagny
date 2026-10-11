package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.runtime.error.*;

import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.compiler.codegen.BytecodeRuntimeHelper;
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
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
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
    private static final ThreadLocal<DynamicContext> CURRENT_DYNAMIC_CONTEXT = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> INSIDE_FUNCTION_ITEM = ThreadLocal.withInitial(() -> false);

    private static final FunctionRegistry FUNCTIONS = FunctionRegistry.standard();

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
            boolean isStaticContext
    ) {
        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition, boolean isFocusAbsent, boolean isDynamicEvaluation, String baseUri, boolean isSchemaAware, String defaultCollation) {
            this(controller, store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, false);
        }

        public DynamicContext(NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition, boolean isFocusAbsent, boolean isDynamicEvaluation, String baseUri, boolean isSchemaAware, String defaultCollation, boolean isStaticContext) {
            this(Controller.current(), store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, isStaticContext);
        }

        public DynamicContext(NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition, boolean isFocusAbsent, boolean isDynamicEvaluation, String baseUri, boolean isSchemaAware, String defaultCollation) {
            this(store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, isFocusAbsent, isDynamicEvaluation, baseUri, isSchemaAware, defaultCollation, false);
        }

        public DynamicContext(NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition) {
            this(Controller.current(), store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, false, false, Controller.current() != null ? Controller.current().baseUri() : BytecodeRuntimeHelper.currentBaseUri(), false, CollationContext.getDefaultCollation(), false);
        }

        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem, boolean isExplicitPosition) {
            this(controller, store, contextNode, position, size, vars, contextItem, currentNode, currentItem, isExplicitPosition, false, false, controller != null ? controller.baseUri() : BytecodeRuntimeHelper.currentBaseUri(), false, CollationContext.getDefaultCollation(), false);
        }

        public DynamicContext(NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem, int currentNode, Item currentItem) {
            this(store, contextNode, position, size, vars, contextItem, currentNode, currentItem, false);
        }

        private static Item resolveItem(Controller controller, NodeStore store, int contextNode, Item contextItem) {
            if (contextItem != null) return contextItem;
            if (contextNode >= 1_000_000_000) {
                return controller != null ? controller.getSyntheticItem(contextNode) : BytecodeRuntimeHelper.getSyntheticItem(contextNode);
            }
            if (contextNode != NodeStore.NULL_NODE && store != null) {
                return NodeItem.of(store, contextNode);
            }
            return null;
        }

        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem) {
            this(controller, store, contextNode, position, size, vars,
                    resolveItem(controller, store, contextNode, contextItem),
                    contextNode,
                    resolveItem(controller, store, contextNode, contextItem),
                    false, false, false,
                    controller != null ? controller.baseUri() : BytecodeRuntimeHelper.currentBaseUri(),
                    false, CollationContext.getDefaultCollation(), false);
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
            String baseUri = controller != null ? controller.baseUri() : BytecodeRuntimeHelper.currentBaseUri();
            return new DynamicContext(controller, store, contextNode, 1, 1, vars != null ? vars : Collections.emptyMap(), item, contextNode, item, false, false, false, baseUri, false, CollationContext.getDefaultCollation(), false);
        }

        public static DynamicContext of(NodeStore store, int contextNode) {
            return of(Controller.current(), store, contextNode, Collections.emptyMap());
        }

        public static DynamicContext of(NodeStore store, int contextNode, Map<String, Sequence> vars) {
            return of(Controller.current(), store, contextNode, vars);
        }

        public static DynamicContext ofStatic(Map<String, Sequence> vars) {
            Controller c = Controller.current();
            String baseUri = c != null ? c.baseUri() : BytecodeRuntimeHelper.currentBaseUri();
            return new DynamicContext(c, null, -1, 1, 1, vars != null ? vars : Collections.emptyMap(), null, -1, null, false, true, false, baseUri, false, CollationContext.getDefaultCollation(), true);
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

        if (node instanceof de.lyca.dagny.compiler.xpath.ast.FilterExpr filter) {
            Sequence base = eval(filter.expr(), ctx);
            if (base == null || base.isEmpty() || filter.predicates().isEmpty()) {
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
                DynamicContext innerCtx = new DynamicContext(ctx.controller(), store, contextNode, i + 1, count, ctx.vars(), itm, ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation());
                if (testPredicates(filter.predicates(), innerCtx)) {
                    result.add(itm);
                }
            }
            if (result.isEmpty()) return Sequence.empty();
            if (result.get(0) instanceof NodeItem) {
                boolean hasParentItem = result.stream().anyMatch(ni -> (ni instanceof NodeItem n) && n.parentItem() != null);
                if (!hasParentItem) {
                    NodeStore s = ((NodeItem) result.get(0)).nodeStore();
                    boolean same = result.stream().allMatch(ni -> (ni instanceof NodeItem n) && n.nodeStore() == s);
                    if (same) {
                        int[] ids = result.stream().mapToInt(ni -> ((NodeItem) ni).nodeId()).toArray();
                        return NodeSequence.of(s, ids, ids.length);
                    }
                }
            }
            return Sequence.of(result.toArray(Item[]::new));
        }

        if (node instanceof PathExpr path) {
            return evalPath(path, ctx);
        }

        if (node instanceof StepExpr step) {
            List<NodeItem> items = evalStep(
                    ctx.contextNode() != -1 ? List.of(NodeItem.of(ctx.store(), ctx.contextNode())) : List.of(),
                    step, ctx);
            if (items.isEmpty()) return Sequence.empty();
            boolean hasParentItem = items.stream().anyMatch(ni -> ni.parentItem() != null);
            if (!hasParentItem) {
                NodeStore s = items.get(0).nodeStore();
                boolean same = items.stream().allMatch(ni -> ni.nodeStore() == s);
                if (same) {
                    int[] ids = items.stream().mapToInt(NodeItem::nodeId).toArray();
                    return NodeSequence.of(s, ids, ids.length);
                }
            }
            return Sequence.of(items.toArray(Item[]::new));
        }

        if (node instanceof ContextItemExpr) {
            if (ctx.isFocusAbsent()) {
                throw new XsltDynamicError("XPDY0002", "Context item is absent");
            }
            if (ctx.contextItem() != null) {
                return ctx.contextItem();
            }
            if (ctx.contextNode() < 0) {
                throw new XsltDynamicError("XPDY0002", "Context item is absent");
            }
            if (ctx.contextNode() >= 1_000_000_000) {
                Item synth = BytecodeRuntimeHelper.getSyntheticItem(ctx.contextNode());
                if (synth != null) return synth;
            }
            return NodeItem.of(ctx.store(), ctx.contextNode());
        }

        if (node instanceof de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr) {
            return Sequence.empty();
        }

        if (node instanceof LiteralExpr lit) {
            return lit.value();
        }

        if (node instanceof VariableRefExpr var) {
            if (BytecodeRuntimeHelper.isVariableEvaluating(var.name()) || (var.localName() != null && BytecodeRuntimeHelper.isVariableEvaluating(var.localName()))) {
                throw new XsltDynamicError("XTDE0640", "Circular dependency detected for variable: " + var.name());
            }
            String eqName = var.eqName();
            String clark = var.prefix() != null ? "Q{" + var.prefix() + "}" + var.localName() : null;
            Sequence val = null;
            if (eqName != null) {
                val = ctx.vars().get(eqName);
            }
            if (val == null) {
                val = ctx.vars().get(var.name());
            }
            if (val == null && clark != null) {
                val = ctx.vars().get(clark);
            }
            if (val == null && var.namespaceUri() == null) {
                val = ctx.vars().get(var.localName());
            }
            if (val == null && eqName != null) {
                val = ctx.vars().get("$" + eqName);
            }
            if (val == null) {
                val = ctx.vars().get("$" + var.name());
            }
            if (val == null && clark != null) {
                val = ctx.vars().get("$" + clark);
            }
            if (val == null && var.namespaceUri() == null) {
                val = ctx.vars().get("$" + var.localName());
            }
            if (val == null && ctx.controller() != null && !INSIDE_FUNCTION_ITEM.get()) {
                if (eqName != null) {
                    val = ctx.controller().lookupVariable(eqName);
                }
                if (val == null) {
                    val = ctx.controller().lookupVariable(var.name());
                }
                if (val == null && clark != null) {
                    val = ctx.controller().lookupVariable(clark);
                }
                if (val == null && var.namespaceUri() == null) {
                    val = ctx.controller().lookupVariable(var.localName());
                }
            }
            if (val != null) {
                if (val instanceof BytecodeRuntimeHelper.ErrorSequence es) {
                    throw es.error();
                }
                if (val instanceof BytecodeRuntimeHelper.AbstractVariableSequence avs) {
                    throw new XsltDynamicError("XTDE3052", "Cannot evaluate abstract variable: " + avs.name());
                }
                return val;
            }
            if (ctx.vars().containsKey(var.name()) || (eqName != null && ctx.vars().containsKey(eqName))
                    || (clark != null && ctx.vars().containsKey(clark)) || ctx.vars().containsKey(var.localName())
                    || ctx.vars().containsKey("$" + var.name()) || (eqName != null && ctx.vars().containsKey("$" + eqName))
                    || (clark != null && ctx.vars().containsKey("$" + clark)) || ctx.vars().containsKey("$" + var.localName())) {
                return Sequence.empty();
            }
            if (ctx.controller() != null && !INSIDE_FUNCTION_ITEM.get()) {
                Frame f = ctx.controller().currentFrame();
                if (f != null && (f.hasVariable(var.name()) || (eqName != null && f.hasVariable(eqName))
                        || (clark != null && f.hasVariable(clark)) || f.hasVariable(var.localName()))) {
                    return Sequence.empty();
                }
            }

            throw new XsltStaticError("XPST0008", "Variable $" + var.name() + " has not been declared");
        }

        if (node instanceof BinaryExpr bin) {
            return evalBinary(bin, ctx);
        }

        if (node instanceof UnaryExpr unary) {
            Sequence opSeq = eval(unary.operand(), ctx);
            if (opSeq == null || opSeq.isEmpty()) return Sequence.empty();
            Sequence atom = XdmCoercion.atomize(opSeq);
            if (atom.isEmpty()) return Sequence.empty();
            Item head = atom.head();
            if (unary.op() == UnaryOp.PLUS) {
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

        if (node instanceof InstanceOfExpr instOf) {
            Sequence val = eval(instOf.expr(), ctx);
            boolean matches = instOf.sequenceType().matches(val);
            return BooleanValue.of(matches);
        }

        if (node instanceof TreatExpr treat) {
            Sequence val = eval(treat.expr(), ctx);
            if (!treat.sequenceType().matches(val)) {
                throw new XdmException("XPDY0050", "Value (" + val + ") does not match treat as type " + treat.sequenceType());
            }
            return val;
        }

        if (node instanceof CastExpr cast) {
            Sequence seq = eval(cast.expr(), ctx);
            Sequence atomized = XdmCoercion.atomize(seq);
            if (atomized.isEmpty()) {
                if (cast.singleType().allowsEmpty()) {
                    return Sequence.empty();
                }
                throw new XdmException("XPTY0004", "Empty sequence not allowed for cast as " + cast.singleType().targetType());
            }
            if (atomized.size() > 1) {
                throw new XdmException("XPTY0004", "Sequence of more than one item cannot be cast to atomic type: size=" + atomized.size());
            }
            AtomicItem item = (AtomicItem) atomized.head();
            AtomicType targetAtomicType = resolveAtomicType(cast.singleType().targetType());
            return XdmCoercion.castAs(item, targetAtomicType);
        }

        if (node instanceof CastableExpr castable) {
            Sequence seq = eval(castable.expr(), ctx);
            Sequence atomized;
            try {
                atomized = XdmCoercion.atomize(seq);
            } catch (Exception e) {
                return BooleanValue.FALSE;
            }
            if (atomized.isEmpty()) {
                return BooleanValue.of(castable.singleType().allowsEmpty());
            }
            if (atomized.size() > 1) {
                return BooleanValue.FALSE;
            }
            if (!(atomized.head() instanceof AtomicItem item)) {
                return BooleanValue.FALSE;
            }
            try {
                AtomicType targetAtomicType = resolveAtomicType(castable.singleType().targetType());
                XdmCoercion.castAs(item, targetAtomicType);
                return BooleanValue.TRUE;
            } catch (Exception e) {
                return BooleanValue.FALSE;
            }
        }

        if (node instanceof ArrowExpr arrow) {
            Sequence targetSeq = eval(arrow.target(), ctx);
            List<Sequence> allArgs = new ArrayList<>();
            allArgs.add(targetSeq);
            for (XPathNode argNode : arrow.functionCall().arguments()) {
                allArgs.add(eval(argNode, ctx));
            }
            FunctionCallExpr fn = arrow.functionCall();
            String uri = fn.namespaceUri();
            if (uri == null && fn.prefix() != null && !fn.prefix().isEmpty()) {
                de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = BytecodeRuntimeHelper.getCurrentStylesheet();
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
                FunctionDefinition fDef = BytecodeRuntimeHelper.getFunctionByQName(uri, fn.localName(), allArgs.size());
                if (fDef != null) {
                    return BytecodeRuntimeHelper.executeFunction(ctx.store(), ctx.contextNode(), fDef.name(), allArgs);
                }
            }
            String fullFuncName = (fn.prefix() != null && !fn.prefix().isEmpty())
                    ? fn.prefix() + ":" + fn.localName()
                    : (uri != null && !uri.isEmpty() ? "Q{" + uri + "}" + fn.localName() : fn.localName());
            if (BytecodeRuntimeHelper.hasFunction(fullFuncName, allArgs.size())) {
                return BytecodeRuntimeHelper.executeFunction(ctx.store(), ctx.contextNode(), fullFuncName, allArgs);
            }
            if (BytecodeRuntimeHelper.hasFunction(fn.localName(), allArgs.size())) {
                return BytecodeRuntimeHelper.executeFunction(ctx.store(), ctx.contextNode(), fn.localName(), allArgs);
            }
            return Sequence.empty();
        }

        if (node instanceof IfExpr ifExpr) {
            Sequence condSeq = eval(ifExpr.condition(), ctx);
            boolean cond = XdmCoercion.effectiveBooleanValue(condSeq);
            return cond ? eval(ifExpr.thenExpr(), ctx) : eval(ifExpr.elseExpr(), ctx);
        }

        if (node instanceof ForExpr forExpr) {
            return evalForExpr(forExpr, 0, ctx);
        }

        if (node instanceof LetExpr letExpr) {
            return evalLetExpr(letExpr, 0, ctx);
        }

        if (node instanceof QuantifiedExpr quantExpr) {
            return evalQuantifiedExpr(quantExpr, 0, ctx);
        }

        if (node instanceof SimpleMapExpr mapExpr) {
            Sequence leftSeq = eval(mapExpr.left(), ctx);
            if (leftSeq == null || leftSeq.isEmpty()) {
                return Sequence.empty();
            }
            Sequence.Builder builder = Sequence.builder();
            List<NodeItem> nodeList = mapExpr.isSlash() ? new ArrayList<>() : null;
            int size = leftSeq.size();
            int pos = 1;
            boolean hasNodes = false;
            boolean hasNonNodes = false;
            SequenceIterator it = leftSeq.iterate();
            while (it.hasNext()) {
                Item item = it.next();
                if (mapExpr.isSlash() && !(item instanceof NodeItem)) {
                    throw new XsltTypeError("XPTY0019", "Context item for / must be a node");
                }
                int contextNode = (item instanceof NodeItem ni) ? ni.nodeId() : ctx.contextNode();
                NodeStore store = (item instanceof NodeItem ni) ? ni.nodeStore() : ctx.store();
                DynamicContext innerCtx = new DynamicContext(ctx.controller(), store, contextNode, pos++, size, ctx.vars(), item, ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation());
                Sequence res = eval(mapExpr.right(), innerCtx);
                if (res != null && !res.isEmpty()) {
                    SequenceIterator rit = res.iterate();
                    while (rit.hasNext()) {
                        Item rItem = rit.next();
                        if (mapExpr.isSlash()) {
                            if (rItem instanceof NodeItem ni) {
                                hasNodes = true;
                                nodeList.add(ni);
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
            if (mapExpr.isSlash() && hasNodes) {
                return toDocumentOrderedNodeSequence(nodeList);
            }
            return builder.build();
        }

        if (node instanceof FunctionCallExpr fn) {
            return evalFunction(fn, ctx);
        }

        if (node instanceof InlineFunctionExpr inlineFn) {
            return evalInlineFunction(inlineFn, ctx);
        }

        if (node instanceof NamedFunctionRefExpr namedRef) {
            return evalNamedFunctionRef(namedRef, ctx);
        }

        if (node instanceof DynamicFunctionCallExpr dynCall) {
            return evalDynamicFunctionCall(dynCall, ctx);
        }

        if (node instanceof MapConstructorExpr mapExpr) {
            MapItem.Builder builder = MapItem.builder();
            for (MapEntry entry : mapExpr.entries()) {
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

        if (node instanceof LookupExpr lookupExpr) {
            Sequence targetSeq = eval(lookupExpr.target(), ctx);
            return evaluateLookup(targetSeq, lookupExpr.keySpecifier(), ctx);
        }

        if (node instanceof de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr seqExpr) {
            List<XPathNode> items = seqExpr.items();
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

        if (node instanceof ArrayConstructorExpr arr) {
            if (arr.isCurly()) {
                if (arr.items().isEmpty()) {
                    return ArrayItem.EMPTY;
                }
                Sequence innerSeq = eval(arr.items().get(0), ctx);
                return ArrayItem.ofItems(innerSeq);
            } else {
                List<Sequence> members = new ArrayList<>();
                for (XPathNode itemNode : arr.items()) {
                    Sequence itemSeq = eval(itemNode, ctx);
                    members.add(itemSeq != null ? itemSeq : Sequence.empty());
                }
                return new ArrayItem(members);
            }
        }

        return Sequence.empty();
    }

    private static Sequence evalPath(PathExpr path, DynamicContext ctx) {
        if (path.initialExpr() != null && path.steps().isEmpty()) {
            return eval(path.initialExpr(), ctx);
        }
        List<NodeItem> current;
        if (path.initialExpr() != null) {
            Sequence initSeq = eval(path.initialExpr(), ctx);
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
                    }
                }
            }
        } else {
            if (path.isAbsolute()) {
                if (ctx.isFocusAbsent()) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for absolute path expression");
                }
                NodeItem rootNode = null;
                if (ctx.contextItem() instanceof NodeItem ni) {
                    NodeStore s = ni.nodeStore();
                    int docNode = s.getDocumentNode();
                    if (docNode >= 0) {
                        rootNode = NodeItem.of(s, docNode);
                    } else {
                        int curr = ni.nodeId();
                        while (true) {
                            int p = s.getParent(curr);
                            if (p < 0) break;
                            curr = p;
                        }
                        rootNode = NodeItem.of(s, curr);
                    }
                } else if (ctx.contextNode() >= 0 && ctx.store() != null) {
                    int docNode = ctx.store().getDocumentNode();
                    if (docNode >= 0) {
                        rootNode = NodeItem.of(ctx.store(), docNode);
                    }
                }
                if (rootNode == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item / root document is absent");
                }
                current = List.of(rootNode);
            } else {
                if (ctx.isFocusAbsent()) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for relative path expression");
                }
                if (ctx.contextItem() != null) {
                    if (ctx.contextItem() instanceof NodeItem ni) {
                        current = List.of(ni);
                    } else {
                        throw new XsltDynamicError("XPTY0019", "Context item is not a node");
                    }
                } else if (ctx.contextNode() >= 0 && ctx.store() != null) {
                    current = List.of(NodeItem.of(ctx.store(), ctx.contextNode()));
                } else {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for relative path expression");
                }
            }
        }

        for (StepExpr step : path.steps()) {
            current = evalStep(current, step, ctx);
        }

        if (current.isEmpty()) {
            return Sequence.empty();
        }
        return toDocumentOrderedNodeSequence(current);
    }

    private static List<NodeItem> evalStep(List<NodeItem> contextNodes, StepExpr step, DynamicContext ctx) {
        if (step.axis() == Axis.NAMESPACE) {
            List<NodeItem> result = new ArrayList<>();
            for (NodeItem c : contextNodes) {
                NodeStore store = c.nodeStore();
                if (store.getNodeKind(c.nodeId()) == NodeKind.ELEMENT) {
                    Map<String, String> inScope = new LinkedHashMap<>(store.getInScopeNamespaces(c.nodeId()));
                    inScope.putIfAbsent("xml", "http://www.w3.org/XML/1998/namespace");
                    NodeFilter filter = toRuntimeFilter(step.nodeTest(), step.axis());
                    List<NodeItem> currentCandidates = new ArrayList<>();
                    for (Map.Entry<String, String> entry : inScope.entrySet()) {
                        String prefix = entry.getKey();
                        String uri = entry.getValue();
                        FlatNodeStoreBuilder b = FlatNodeStore.builder();
                        b.startDocument();
                        int nsId = b.addRootNamespace(prefix, uri);
                        b.endDocument();
                        FlatNodeStore nsStore = b.build();
                        if (filter.test(nsStore, nsId)) {
                            currentCandidates.add(NodeItem.of(nsStore, nsId, c));
                        }
                    }
                    for (XPathNode pred : step.predicates()) {
                        List<NodeItem> nextCandidates = new ArrayList<>();
                        int count = currentCandidates.size();
                        for (int i = 0; i < count; i++) {
                            NodeItem ni = currentCandidates.get(i);
                            DynamicContext stepCtx = new DynamicContext(ctx.controller(), ni.nodeStore(), ni.nodeId(), i + 1, count, ctx.vars(), ni, ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation());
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
            }
            return result;
        }

        AxisKind axis = toRuntimeAxis(step.axis());
        NodeFilter filter = toRuntimeFilter(step.nodeTest(), step.axis());

        List<NodeItem> result = new ArrayList<>();
        for (NodeItem c : contextNodes) {
            if (step.axis() == Axis.PARENT && c.parentItem() != null) {
                if (filter.test(c.parentItem().nodeStore(), c.parentItem().nodeId())) {
                    result.add(c.parentItem());
                }
                continue;
            }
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
                    DynamicContext stepCtx = new DynamicContext(ctx.controller(), store, ni.nodeId(), i + 1, count, ctx.vars(), ni, ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation());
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
        Sequence left = eval(bin.left(), ctx);

        return switch (bin.op()) {
            case OR -> BooleanValue.of(XdmCoercion.effectiveBooleanValue(left) ||
                                      XdmCoercion.effectiveBooleanValue(eval(bin.right(), ctx)));
            case AND -> BooleanValue.of(XdmCoercion.effectiveBooleanValue(left) &&
                                       XdmCoercion.effectiveBooleanValue(eval(bin.right(), ctx)));
            case EQ -> compare(left, eval(bin.right(), ctx), (a, b) -> a == b, (a, b, col) -> col.compare(a, b) == 0, ctx, false);
            case EQ_V -> compare(left, eval(bin.right(), ctx), (a, b) -> a == b, (a, b, col) -> col.compare(a, b) == 0, ctx, true);
            case NE -> compare(left, eval(bin.right(), ctx), (a, b) -> a != b, (a, b, col) -> col.compare(a, b) != 0, ctx, false);
            case NE_V -> compare(left, eval(bin.right(), ctx), (a, b) -> a != b, (a, b, col) -> col.compare(a, b) != 0, ctx, true);
            case LT -> compare(left, eval(bin.right(), ctx), (a, b) -> a < b, (a, b, col) -> col.compare(a, b) < 0, ctx, false);
            case LT_V -> compare(left, eval(bin.right(), ctx), (a, b) -> a < b, (a, b, col) -> col.compare(a, b) < 0, ctx, true);
            case LE -> compare(left, eval(bin.right(), ctx), (a, b) -> a <= b, (a, b, col) -> col.compare(a, b) <= 0, ctx, false);
            case LE_V -> compare(left, eval(bin.right(), ctx), (a, b) -> a <= b, (a, b, col) -> col.compare(a, b) <= 0, ctx, true);
            case GT -> compare(left, eval(bin.right(), ctx), (a, b) -> a > b, (a, b, col) -> col.compare(a, b) > 0, ctx, false);
            case GT_V -> compare(left, eval(bin.right(), ctx), (a, b) -> a > b, (a, b, col) -> col.compare(a, b) > 0, ctx, true);
            case GE -> compare(left, eval(bin.right(), ctx), (a, b) -> a >= b, (a, b, col) -> col.compare(a, b) >= 0, ctx, false);
            case GE_V -> compare(left, eval(bin.right(), ctx), (a, b) -> a >= b, (a, b, col) -> col.compare(a, b) >= 0, ctx, true);
            case PLUS -> arithmetic(left, eval(bin.right(), ctx), BinaryOp.PLUS);
            case MINUS -> arithmetic(left, eval(bin.right(), ctx), BinaryOp.MINUS);
            case MULTIPLY -> arithmetic(left, eval(bin.right(), ctx), BinaryOp.MULTIPLY);
            case DIV -> arithmetic(left, eval(bin.right(), ctx), BinaryOp.DIV);
            case IDIV -> arithmetic(left, eval(bin.right(), ctx), BinaryOp.IDIV);
            case MOD -> arithmetic(left, eval(bin.right(), ctx), BinaryOp.MOD);
            case CONCAT -> {
                Sequence right = eval(bin.right(), ctx);
                String s1 = left.isEmpty() ? "" : left.head().stringValue();
                String s2 = right.isEmpty() ? "" : right.head().stringValue();
                yield StringValue.of(s1 + s2);
            }
            case TO -> {
                Sequence right = eval(bin.right(), ctx);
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
                Sequence right = eval(bin.right(), ctx);
                List<NodeItem> leftNodes = toNodeItemList(left);
                List<NodeItem> rightNodes = toNodeItemList(right);
                List<NodeItem> combined = new ArrayList<>(leftNodes.size() + rightNodes.size());
                combined.addAll(leftNodes);
                combined.addAll(rightNodes);
                yield toDocumentOrderedNodeSequence(combined);
            }
            case INTERSECT -> {
                Sequence right = eval(bin.right(), ctx);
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
                Sequence right = eval(bin.right(), ctx);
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
                Sequence right = eval(bin.right(), ctx);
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
                Sequence right = eval(bin.right(), ctx);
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
                    yield BooleanValue.of(System.identityHashCode(ln.nodeStore()) < System.identityHashCode(rn.nodeStore()));
                }
                yield BooleanValue.of(ln.nodeId() < rn.nodeId());
            }
            case NODE_AFTER -> {
                Sequence right = eval(bin.right(), ctx);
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
                    yield BooleanValue.of(System.identityHashCode(ln.nodeStore()) > System.identityHashCode(rn.nodeStore()));
                }
                yield BooleanValue.of(ln.nodeId() > rn.nodeId());
            }
            default -> Sequence.empty();
        };
    }


    public static Sequence toDocumentOrderedNodeSequence(List<NodeItem> nodes) {
        if (nodes.isEmpty()) {
            return Sequence.empty();
        }
        boolean hasParentItem = false;
        for (NodeItem ni : nodes) {
            if (ni.parentItem() != null) {
                hasParentItem = true;
                break;
            }
        }
        if (!hasParentItem) {
            NodeStore firstStore = nodes.get(0).nodeStore();
            boolean allSameStore = true;
            for (NodeItem ni : nodes) {
                if (ni.nodeStore() != firstStore) {
                    allSameStore = false;
                    break;
                }
            }
            if (allSameStore) {
                int[] nodeIds = nodes.stream().mapToInt(NodeItem::nodeId).distinct().sorted().toArray();
                return NodeSequence.of(firstStore, nodeIds, nodeIds.length);
            }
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
                return Integer.compare(a.nodeId(), b.nodeId());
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

        if (BytecodeRuntimeHelper.isCurrentBackwardsCompatible()) {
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

    private static FunctionItem evalInlineFunction(InlineFunctionExpr inlineFn, DynamicContext ctx) {
        Map<String, Sequence> capturedVars = new HashMap<>(ctx.vars());
        if (ctx.controller() != null) {
            for (Map.Entry<String, Sequence> e : ctx.controller().currentVariables().entrySet()) {
                capturedVars.putIfAbsent(e.getKey(), e.getValue());
            }
        }
        return new FunctionItem() {
            @Override
            public Sequence invoke(List<Sequence> args) {
                Map<String, Sequence> localVars = new HashMap<>(capturedVars);
                for (int i = 0; i < inlineFn.paramNames().size(); i++) {
                    String paramName = inlineFn.paramNames().get(i);
                    Sequence argVal = (args != null && i < args.size()) ? args.get(i) : Sequence.empty();
                    if (inlineFn.paramTypes() != null && i < inlineFn.paramTypes().size()) {
                        SequenceType pt = inlineFn.paramTypes().get(i);
                        if (pt != null) {
                            argVal = BytecodeRuntimeHelper.validateAndCoerceFunctionParam("parameter $" + paramName, argVal, pt);
                        }
                    }
                    localVars.put(paramName, argVal);
                    int colon = paramName.indexOf(':');
                    if (colon > 0) {
                        localVars.put(paramName.substring(colon + 1), argVal);
                    }
                }
                DynamicContext innerCtx = new DynamicContext(ctx.controller(), ctx.store(), ctx.contextNode(), ctx.position(), ctx.size(), localVars, ctx.contextItem(), ctx.currentNode(), ctx.currentItem(), ctx.isExplicitPosition(), ctx.isFocusAbsent(), ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation());
                boolean prevInside = INSIDE_FUNCTION_ITEM.get();
                INSIDE_FUNCTION_ITEM.set(true);
                Sequence res;
                try {
                    res = eval(inlineFn.body(), innerCtx);
                } finally {
                    INSIDE_FUNCTION_ITEM.set(prevInside);
                }
                if (inlineFn.returnType() != null) {
                    res = BytecodeRuntimeHelper.validateAndCoerceFunctionReturn("inline function return", res, inlineFn.returnType());
                }
                return res;
            }

            @Override
            public int arity() {
                return inlineFn.paramNames().size();
            }

            @Override
            public List<SequenceType> parameterTypes() {
                return inlineFn.paramTypes();
            }

            @Override
            public SequenceType returnType() {
                return inlineFn.returnType() != null ? inlineFn.returnType() : SequenceType.ITEM_STAR;
            }
        };
    }

    private static FunctionItem evalNamedFunctionRef(NamedFunctionRefExpr namedRef, DynamicContext ctx) {
        String name = namedRef.functionName();
        int arity = namedRef.arity();
        String prefix = null;
        String local = name;
        String uri = null;
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close != -1) {
                uri = name.substring(2, close);
                local = name.substring(close + 1);
            }
        } else {
            int colon = name.indexOf(':');
            if (colon > 0) {
                prefix = name.substring(0, colon);
                local = name.substring(colon + 1);
                de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = BytecodeRuntimeHelper.getCurrentStylesheet();
                if (sheet != null && sheet.namespaces() != null) {
                    uri = sheet.namespaces().get(prefix);
                }
            }
        }
        final String fPrefix = prefix != null && !prefix.isEmpty() ? prefix : (uri != null && !uri.isEmpty() ? "" : "fn");
        final String fLocal = local;
        final String fUri = uri;

        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "current-group".equals(local) && arity == 0) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    throw new XsltDynamicError("XTDE1061", "A dynamic call on current-group() is not permitted");
                }

                @Override
                public int arity() {
                    return 0;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "current-group");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "current-grouping-key".equals(local) && arity == 0) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    throw new XsltDynamicError("XTDE1071", "A dynamic call on current-grouping-key() is not permitted");
                }

                @Override
                public int arity() {
                    return 0;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "current-grouping-key");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "current-output-uri".equals(local) && arity == 0) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return Sequence.empty();
                }

                @Override
                public int arity() {
                    return 0;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "current-output-uri");
                }
            };
        }

        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "regex-group".equals(local) && arity == 1) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return StringValue.EMPTY;
                }

                @Override
                public int arity() {
                    return 1;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "regex-group");
                }
            };
        }

        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && ("accumulator-before".equals(local) || "accumulator-after".equals(local)) && arity == 1) {
            boolean isAfter = "accumulator-after".equals(local);
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    DynamicContext effCtx = CURRENT_DYNAMIC_CONTEXT.get() != null ? CURRENT_DYNAMIC_CONTEXT.get() : ctx;
                    if (effCtx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for " + fLocal + "()");
                    }
                    NodeStore currStore = effCtx.store();
                    int currNode = effCtx.contextNode();
                    if (effCtx.contextItem() instanceof NodeItem ni) {
                        currStore = ni.nodeStore();
                        currNode = ni.nodeId();
                    } else if (effCtx.currentItem() instanceof NodeItem ni) {
                        currStore = ni.nodeStore();
                        currNode = ni.nodeId();
                    } else if (currNode < 0 || currStore == null) {
                        throw new XsltDynamicError("XPTY0004", "Context item is not a node for " + fLocal + "()");
                    }
                    Sequence arg0 = (args != null && !args.isEmpty()) ? args.get(0) : null;
                    if (arg0 == null || arg0.isEmpty()) {
                        throw new XsltDynamicError("XTDE3340", "Accumulator name cannot be empty sequence");
                    }
                    String accName = arg0.head().stringValue();
                    if (isAfter && effCtx.contextNode() >= 0 && effCtx.currentNode() >= 0 && effCtx.contextNode() != effCtx.currentNode()) {
                        throw new XsltDynamicError("XTDE3350", "accumulator-after cannot be called dynamically on parent/ancestor node: " + accName);
                    }
                    return BytecodeRuntimeHelper.getAccumulatorValue(currStore, currNode, accName, isAfter);
                }

                @Override
                public int arity() {
                    return 1;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", fLocal);
                }
            };
        }

        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix)) && "base-uri".equals(local) && (arity == 0 || arity == 1)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) {
                        return evalFunction(new FunctionCallExpr(fPrefix, fLocal, List.of()), ctx);
                    }
                    return BuiltInFunctions.baseUri(args.get(0));
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "base-uri");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix)) && "static-base-uri".equals(local) && arity == 0) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return evalFunction(new FunctionCallExpr(fPrefix, fLocal, List.of()), ctx);
                }

                @Override
                public int arity() {
                    return 0;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "static-base-uri");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix)) && "node-name".equals(local) && (arity == 0 || arity == 1)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) {
                        return evalFunction(new FunctionCallExpr(fPrefix, fLocal, List.of()), ctx);
                    }
                    return BuiltInFunctions.nodeName(args.get(0));
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "node-name");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix)) && "document-uri".equals(local) && (arity == 0 || arity == 1)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) {
                        return evalFunction(new FunctionCallExpr(fPrefix, fLocal, List.of()), ctx);
                    }
                    return BuiltInFunctions.documentUri(args.get(0));
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "document-uri");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix)) && "nilled".equals(local) && (arity == 0 || arity == 1)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) {
                        return evalFunction(new FunctionCallExpr(fPrefix, fLocal, List.of()), ctx);
                    }
                    return BuiltInFunctions.nilled(args.get(0));
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "nilled");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "root".equals(local) && (arity == 0 || arity == 1)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) {
                        return evalRoot(new FunctionCallExpr(fPrefix, fLocal, List.of()), ctx);
                    }
                    Sequence arg = args.get(0);
                    if (arg == null || arg.isEmpty()) return Sequence.empty();
                    Item item = arg.head();
                    if (!(item instanceof NodeItem ni)) {
                        throw new XsltDynamicError("XPTY0004", "Argument to fn:root() is not a node: " + item);
                    }
                    return NodeItem.of(ni.nodeStore(), getRootNode(ni.nodeStore(), ni.nodeId()));
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "root");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "path".equals(local) && (arity == 0 || arity == 1)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) {
                        return evalPathFunction(new FunctionCallExpr(fPrefix, fLocal, List.of()), ctx);
                    }
                    Sequence arg = args.get(0);
                    if (arg == null || arg.isEmpty()) return Sequence.empty();
                    Item item = arg.head();
                    if (!(item instanceof NodeItem ni)) {
                        throw new XsltDynamicError("XPTY0004", "Argument to fn:path() is not a node: " + item);
                    }
                    return evalPathForNode(ni.nodeStore(), ni.nodeId());
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "path");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "unparsed-text".equals(local) && (arity == 1 || arity == 2)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) return Sequence.empty();
                    Sequence hrefSeq = args.get(0);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
                    String href = hrefSeq.head().stringValue();
                    String enc = null;
                    if (args.size() > 1 && args.get(1) != null && !args.get(1).isEmpty()) {
                        enc = args.get(1).head().stringValue();
                    }
                    return BytecodeRuntimeHelper.unparsedText(href, enc);
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "unparsed-text");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "unparsed-text-lines".equals(local) && (arity == 1 || arity == 2)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) return Sequence.empty();
                    Sequence hrefSeq = args.get(0);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
                    String href = hrefSeq.head().stringValue();
                    String enc = null;
                    if (args.size() > 1 && args.get(1) != null && !args.get(1).isEmpty()) {
                        enc = args.get(1).head().stringValue();
                    }
                    return BytecodeRuntimeHelper.unparsedTextLines(href, enc);
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "unparsed-text-lines");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "unparsed-text-available".equals(local) && (arity == 1 || arity == 2)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) return BooleanValue.FALSE;
                    Sequence hrefSeq = args.get(0);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return BooleanValue.FALSE;
                    String href = hrefSeq.head().stringValue();
                    String enc = null;
                    if (args.size() > 1 && args.get(1) != null && !args.get(1).isEmpty()) {
                        enc = args.get(1).head().stringValue();
                    }
                    return BytecodeRuntimeHelper.unparsedTextAvailable(href, enc);
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "unparsed-text-available");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "json-doc".equals(local) && (arity == 1 || arity == 2)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) return Sequence.empty();
                    Sequence hrefSeq = args.get(0);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
                    String href = hrefSeq.head().stringValue();
                    Sequence options = args.size() > 1 ? args.get(1) : Sequence.empty();
                    Sequence textSeq = BytecodeRuntimeHelper.unparsedText(href, null);
                    if (textSeq.isEmpty()) return Sequence.empty();
                    return BuiltInFunctions.parseJson(textSeq, options);
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "json-doc");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "stream-available".equals(local) && arity == 1) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) return BooleanValue.FALSE;
                    Sequence hrefSeq = args.get(0);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return BooleanValue.FALSE;
                    String href = hrefSeq.head().stringValue();
                    return BytecodeRuntimeHelper.unparsedTextAvailable(href, null);
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "stream-available");
                }
            };
        }
        if ("concat".equals(local) && (prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && arity >= 2) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return BuiltInFunctions.concat(args != null ? args.toArray(Sequence[]::new) : new Sequence[0]);
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "concat");
                }
            };
        }
        XPathFunction builtin = uri != null ? FUNCTIONS.lookup(uri, local, arity) : null;
        if (builtin == null) {
            builtin = FUNCTIONS.lookup(prefix, local, arity);
        }
        if (builtin == null && (prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix))) {
            builtin = FUNCTIONS.lookup(FunctionRegistry.FN_URI, local, arity);
        }
        if (builtin != null) {
            final XPathFunction finalBuiltin = builtin;
            String bUri = "http://www.w3.org/2005/xpath-functions";
            if ("math".equals(prefix)) bUri = "http://www.w3.org/2005/xpath-functions/math";
            else if ("map".equals(prefix)) bUri = "http://www.w3.org/2005/xpath-functions/map";
            else if ("array".equals(prefix)) bUri = "http://www.w3.org/2005/xpath-functions/array";
            else if ("xs".equals(prefix)) bUri = "http://www.w3.org/2001/XMLSchema";
            final String finalUri = bUri;

            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args != null && args.size() != arity) {
                        throw new XsltDynamicError("XPTY0004", "Expected " + arity + " arguments, got " + args.size());
                    }
                    Sequence[] argArray = args != null ? args.toArray(Sequence[]::new) : new Sequence[0];
                    return finalBuiltin.call(argArray);
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of(fPrefix, finalUri, fLocal);
                }
            };
        }

        FunctionDefinition fDef = null;
        if (uri != null) {
            fDef = BytecodeRuntimeHelper.getFunctionByQName(uri, local, arity);
        }
        if (fDef == null && BytecodeRuntimeHelper.hasFunction(name, arity)) {
            fDef = BytecodeRuntimeHelper.getFunction(name, arity);
        }
        if (fDef == null && (uri == null || uri.isEmpty()) && (prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "math".equals(prefix) || "map".equals(prefix) || "array".equals(prefix) || "xs".equals(prefix))) {
            throw new XsltStaticError("XPST0017", "Unknown function: " + name + "#" + arity);
        }
        if (fDef == null) {
            throw new XsltStaticError("XPST0017", "Unknown function: " + name + "#" + arity);
        }

        final FunctionDefinition finalFDef = fDef;
        return new FunctionItem() {
            @Override
            public Sequence invoke(List<Sequence> args) {
                return BytecodeRuntimeHelper.executeFunction(ctx.store(), ctx.contextNode(), finalFDef.name(), args);
            }

            @Override
            public int arity() {
                return arity;
            }

            @Override
            public QNameValue functionName() {
                String ns = finalFDef.namespaceUri() != null ? finalFDef.namespaceUri() : (fUri != null ? fUri : "");
                return QNameValue.of(fPrefix, ns, fLocal);
            }

            @Override
            public List<SequenceType> parameterTypes() {
                if (finalFDef != null && finalFDef.params() != null) {
                    List<SequenceType> types = new ArrayList<>();
                    for (ParamInstruction p : finalFDef.params()) {
                        types.add(p.asType() != null ? p.asType() : SequenceType.ANY);
                    }
                    return types;
                }
                return null;
            }

            @Override
            public SequenceType returnType() {
                return finalFDef != null && finalFDef.asSequenceType() != null ? finalFDef.asSequenceType() : SequenceType.ANY;
            }
        };
    }

    private static Sequence evalDynamicFunctionCall(DynamicFunctionCallExpr dynCall, DynamicContext ctx) {
        Sequence targetSeq = eval(dynCall.functionExpr(), ctx);
        if (!(targetSeq.head() instanceof FunctionItem fnItem)) {
            throw new XsltTypeError("XPTY0004", "Expression in dynamic function call does not evaluate to a function item: " + targetSeq);
        }

        if (fnItem.arity() != dynCall.arguments().size()) {
            throw new XsltTypeError("XPTY0004", "Dynamic function call argument count " + dynCall.arguments().size() + " does not match function arity " + fnItem.arity());
        }

        boolean isPartial = false;
        for (XPathNode argNode : dynCall.arguments()) {
            if (argNode instanceof ArgumentPlaceholder) {
                isPartial = true;
                break;
            }
        }

        if (isPartial) {
            List<Object> stagedArgs = new ArrayList<>();
            for (XPathNode argNode : dynCall.arguments()) {
                if (argNode instanceof ArgumentPlaceholder) {
                    stagedArgs.add(ArgumentPlaceholder.INSTANCE);
                } else {
                    stagedArgs.add(eval(argNode, ctx));
                }
            }
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> suppliedArgs) {
                    List<Sequence> fullArgs = new ArrayList<>();
                    int suppliedIdx = 0;
                    for (Object staged : stagedArgs) {
                        if (staged instanceof ArgumentPlaceholder) {
                            Sequence s = (suppliedArgs != null && suppliedIdx < suppliedArgs.size()) ? suppliedArgs.get(suppliedIdx++) : Sequence.empty();
                            fullArgs.add(s);
                        } else {
                            fullArgs.add((Sequence) staged);
                        }
                    }
                    return fnItem.invoke(fullArgs);
                }

                @Override
                public int arity() {
                    int count = 0;
                    for (Object staged : stagedArgs) {
                        if (staged instanceof ArgumentPlaceholder) count++;
                    }
                    return count;
                }
            };
        }

        List<Sequence> evalArgs = new ArrayList<>();
        for (XPathNode argNode : dynCall.arguments()) {
            evalArgs.add(eval(argNode, ctx));
        }
        CURRENT_DYNAMIC_CONTEXT.set(ctx);
        try {
            return fnItem.invoke(evalArgs);
        } finally {
            CURRENT_DYNAMIC_CONTEXT.remove();
        }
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

    private static Sequence evalFunction(FunctionCallExpr fn, DynamicContext ctx) {
        String name = fn.localName();

        boolean isPartial = false;
        for (XPathNode argNode : fn.arguments()) {
            if (argNode instanceof ArgumentPlaceholder) {
                isPartial = true;
                break;
            }
        }

        if (isPartial) {
            List<Object> stagedArgs = new ArrayList<>();
            for (XPathNode argNode : fn.arguments()) {
                if (argNode instanceof ArgumentPlaceholder) {
                    stagedArgs.add(ArgumentPlaceholder.INSTANCE);
                } else {
                    stagedArgs.add(eval(argNode, ctx));
                }
            }
            int totalArity = fn.arguments().size();
            String uri = fn.namespaceUri();
            if (uri == null && fn.prefix() != null && !fn.prefix().isEmpty()) {
                de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = BytecodeRuntimeHelper.getCurrentStylesheet();
                if (sheet != null && sheet.namespaces() != null) {
                    uri = sheet.namespaces().get(fn.prefix());
                }
            }
            XPathFunction builtin = uri != null ? FUNCTIONS.lookup(uri, fn.localName(), totalArity) : null;
            if (builtin == null && fn.prefix() != null && !fn.prefix().isEmpty()) {
                builtin = FUNCTIONS.lookup(fn.prefix(), fn.localName(), totalArity);
            }
            if (builtin == null && (fn.prefix() == null || fn.prefix().isEmpty() || (uri != null && FunctionRegistry.FN_URI.equals(uri)))) {
                builtin = FUNCTIONS.lookup(FunctionRegistry.FN_URI, fn.localName(), totalArity);
            }
            FunctionDefinition fDef = uri != null ? BytecodeRuntimeHelper.getFunctionByQName(uri, fn.localName(), totalArity) : null;
            String fullName = fn.prefix() != null && !fn.prefix().isEmpty() ? fn.prefix() + ":" + fn.localName()
                    : (uri != null && !uri.isEmpty() ? "Q{" + uri + "}" + fn.localName() : fn.localName());
            if (fDef == null && BytecodeRuntimeHelper.hasFunction(fullName, totalArity)) {
                fDef = BytecodeRuntimeHelper.getFunction(fullName, totalArity);
            }
            if (fDef == null && BytecodeRuntimeHelper.hasFunction(fn.localName(), totalArity)) {
                fDef = BytecodeRuntimeHelper.getFunction(fn.localName(), totalArity);
            }
            if (builtin == null && fDef == null) {
                throw new XsltStaticError("XPST0017", "Cannot find function " + fullName + "#" + totalArity);
            }
            final XPathFunction finalBuiltin = builtin;
            final FunctionDefinition finalFDef = fDef;
            final String finalFullName = fullName;
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> suppliedArgs) {
                    List<Sequence> fullArgs = new ArrayList<>();
                    int suppliedIdx = 0;
                    for (Object staged : stagedArgs) {
                        if (staged instanceof ArgumentPlaceholder) {
                            Sequence s = (suppliedArgs != null && suppliedIdx < suppliedArgs.size()) ? suppliedArgs.get(suppliedIdx++) : Sequence.empty();
                            fullArgs.add(s);
                        } else {
                            fullArgs.add((Sequence) staged);
                        }
                    }
                    if (finalBuiltin != null) {
                        return finalBuiltin.call(fullArgs.toArray(Sequence[]::new));
                    }
                    String targetName = finalFDef != null ? finalFDef.name() : finalFullName;
                    return BytecodeRuntimeHelper.executeFunction(ctx.store(), ctx.contextNode(), targetName, fullArgs);
                }

                @Override
                public int arity() {
                    int count = 0;
                    for (Object staged : stagedArgs) {
                        if (staged instanceof ArgumentPlaceholder) count++;
                    }
                    return count;
                }
            };
        }

        String prefix = fn.prefix();
        String uri = fn.namespaceUri();
        if (uri == null && prefix != null && !prefix.isEmpty()) {
            de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = BytecodeRuntimeHelper.getCurrentStylesheet();
            if (sheet != null && sheet.namespaces() != null) {
                uri = sheet.namespaces().get(prefix);
            }
        }
        boolean isFn = prefix == null || prefix.isEmpty() || "fn".equals(prefix) || FunctionRegistry.FN_URI.equals(uri);
        boolean isFnOrXpath = isFn || "xpath".equals(prefix);
        boolean isFnOrXsl = isFn || "xsl".equals(prefix);
        int arity = fn.arguments().size();

        switch (name) {
            case "doc":
                if (isFn) {
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "doc() takes exactly 1 argument");
                    }
                    Sequence arg = eval(fn.arguments().get(0), ctx);
                    if (arg == null || arg.isEmpty()) {
                        return Sequence.empty();
                    }
                    String href = arg.head().stringValue();
                    return BytecodeRuntimeHelper.doc(href, ctx.store());
                }
                break;
            case "doc-available":
                if (isFn) {
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "doc-available() takes exactly 1 argument");
                    }
                    Sequence arg = eval(fn.arguments().get(0), ctx);
                    if (arg == null || arg.isEmpty()) {
                        return BooleanValue.FALSE;
                    }
                    String href = arg.head().stringValue();
                    try {
                        Sequence s = BytecodeRuntimeHelper.doc(href, ctx.store());
                        return (s != null && !s.isEmpty()) ? BooleanValue.TRUE : BooleanValue.FALSE;
                    } catch (Exception e) {
                        return BooleanValue.FALSE;
                    }
                }
                break;
            case "document":
                if (isFn) {
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "document() is not available in xsl:evaluate");
                    }
                    if (arity == 0 || arity > 2) {
                        throw new XsltStaticError("XPST0017", "fn:document() takes 1 or 2 arguments");
                    }
                    Sequence uriSeq = eval(fn.arguments().get(0), ctx);
                    if (uriSeq == null || uriSeq.isEmpty()) return Sequence.empty();
                    String uriStr = uriSeq.head().stringValue();
                    return BytecodeRuntimeHelper.doc(uriStr, ctx.store());
                }
                break;
            case "current-output-uri":
            case "current-result-document":
                if (isFn) {
                    if (ctx.isStaticContext()) {
                        throw new XsltStaticError("XPST0017", "fn:" + name + "() is not allowed in a static expression");
                    }
                    if (arity != 0) {
                        throw new XsltStaticError("XPST0017", "fn:" + name + "() takes 0 arguments");
                    }
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:" + name + "() is not allowed in dynamic XPath evaluation");
                    }
                    if (INSIDE_FUNCTION_ITEM.get()) {
                        return Sequence.empty();
                    }
                    if (ctx.controller() != null) {
                        return ctx.controller().currentOutputUri();
                    }
                    return BytecodeRuntimeHelper.currentResultDocument();
                }
                break;
            case "escape-html-uri":
                if (isFn) {
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "fn:escape-html-uri() takes exactly 1 argument");
                    }
                    return BuiltInFunctions.escapeHtmlUri(eval(fn.arguments().get(0), ctx));
                }
                break;
            case "encode-for-uri":
                if (isFn) {
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "fn:encode-for-uri() takes exactly 1 argument");
                    }
                    return BuiltInFunctions.encodeForUri(eval(fn.arguments().get(0), ctx));
                }
                break;
            case "iri-to-uri":
                if (isFn) {
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "fn:iri-to-uri() takes exactly 1 argument");
                    }
                    return BuiltInFunctions.iriToUri(eval(fn.arguments().get(0), ctx));
                }
                break;
            case "serialize":
                if (isFn && arity > 0) {
                    Sequence arg = eval(fn.arguments().get(0), ctx);
                    if (arg == null || arg.isEmpty()) return StringValue.EMPTY;
                    Item item = arg.head();
                    if (item instanceof NodeItem ni) {
                        java.io.StringWriter sw = new java.io.StringWriter();
                        de.lyca.dagny.runtime.serializer.XmlSerializer ser = new de.lyca.dagny.runtime.serializer.XmlSerializer(sw);
                        BytecodeRuntimeHelper.serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), ser);
                        return StringValue.of(sw.toString());
                    }
                    if (item instanceof MapItem || item instanceof ArrayItem) {
                        return StringValue.of(serializeToJson(item));
                    }
                    return StringValue.of(item.stringValue());
                }
                break;
            case "accumulator-before":
            case "accumulator-after":
                if (isFn) {
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", name + "() takes exactly 1 argument");
                    }
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for " + name + "()");
                    }
                    NodeStore currStore = ctx.store();
                    int currNode = ctx.contextNode();
                    if (ctx.contextItem() instanceof NodeItem ni) {
                        currStore = ni.nodeStore();
                        currNode = ni.nodeId();
                    } else if (ctx.currentItem() instanceof NodeItem ni) {
                        currStore = ni.nodeStore();
                        currNode = ni.nodeId();
                    } else if (currNode < 0 || currStore == null) {
                        throw new XsltDynamicError("XPTY0004", "Context item is not a node for " + name + "()");
                    }
                    Sequence nameSeq = eval(fn.arguments().get(0), ctx);
                    if (nameSeq == null || nameSeq.isEmpty()) {
                        throw new XsltDynamicError("XTDE3340", "Accumulator name cannot be empty sequence");
                    }
                    String accName = nameSeq.head().stringValue();
                    boolean isAfter = "accumulator-after".equals(name);
                    return BytecodeRuntimeHelper.getAccumulatorValue(currStore, currNode, accName, isAfter);
                }
                break;
            case "string":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:string()");
                    }
                    if (ctx.contextItem() != null) {
                        return StringValue.of(ctx.contextItem().stringValue());
                    }
                    if (ctx.contextNode() < 0) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:string()");
                    }
                    return StringValue.of(ctx.store().getRawValue(ctx.contextNode()).toString());
                }
                break;
            case "data":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:data()");
                    }
                    if (ctx.contextItem() != null) {
                        return XdmCoercion.atomize(ctx.contextItem());
                    }
                    if (ctx.contextNode() < 0) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:data()");
                    }
                    return XdmCoercion.atomize(NodeItem.of(ctx.store(), ctx.contextNode()));
                }
                break;
            case "number":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:number()");
                    }
                    Sequence target = ctx.contextItem() != null
                            ? Sequence.of(ctx.contextItem())
                            : (ctx.contextNode() >= 0 ? Sequence.of(NodeItem.of(ctx.store(), ctx.contextNode())) : Sequence.empty());
                    return BuiltInFunctions.number(target);
                }
                break;
            case "position":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:position()");
                    }
                    if (ctx.isExplicitPosition() || ctx.position() > 1 || ctx.size() > 1) {
                        return IntegerValue.of(ctx.position());
                    }
                    int curPos = BytecodeRuntimeHelper.currentPosition();
                    if (curPos > 0) return IntegerValue.of(curPos);
                    if (ctx.contextNode() < 0 && ctx.contextItem() == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:position()");
                    }
                    return IntegerValue.of(curPos > 0 ? curPos : ctx.position());
                }
                break;
            case "name":
            case "local-name":
            case "namespace-uri":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:" + name + "()");
                    }
                    int node = ctx.contextNode();
                    NodeStore store = ctx.store();
                    if (ctx.contextItem() instanceof NodeItem ni) {
                        store = ni.nodeStore();
                        node = ni.nodeId();
                    } else if (ctx.currentItem() instanceof NodeItem ni) {
                        store = ni.nodeStore();
                        node = ni.nodeId();
                    }
                    if (node < 0 || store == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:" + name + "()");
                    }
                    if (node >= 1_000_000_000) {
                        store = BytecodeRuntimeHelper.resolveStore(store, node);
                        node = BytecodeRuntimeHelper.resolveNodeId(node);
                    }
                    Sequence nodeSeq = Sequence.of(NodeItem.of(store, node));
                    if ("name".equals(name)) {
                        return BuiltInFunctions.name(nodeSeq);
                    } else if ("local-name".equals(name)) {
                        return BuiltInFunctions.localName(nodeSeq);
                    } else {
                        return BuiltInFunctions.namespaceUri(nodeSeq);
                    }
                } else if (arity == 1 && isFn) {
                    Sequence arg = eval(fn.arguments().get(0), ctx);
                    if ("name".equals(name)) {
                        return BuiltInFunctions.name(arg);
                    } else if ("local-name".equals(name)) {
                        return BuiltInFunctions.localName(arg);
                    } else {
                        return BuiltInFunctions.namespaceUri(arg);
                    }
                }
                break;
            case "document-uri":
                if (isFnOrXpath) {
                    if (arity == 0) {
                        if (ctx.isFocusAbsent()) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:document-uri()");
                        }
                        int node = ctx.contextNode();
                        NodeStore store = ctx.store();
                        if (ctx.contextItem() instanceof NodeItem ni) {
                            store = ni.nodeStore();
                            node = ni.nodeId();
                        } else if (ctx.currentItem() instanceof NodeItem ni) {
                            store = ni.nodeStore();
                            node = ni.nodeId();
                        } else if (ctx.contextItem() != null) {
                            throw new XsltDynamicError("XPTY0004", "Context item is not a node for fn:document-uri()");
                        }
                        if (node < 0 || store == null) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:document-uri()");
                        }
                        if (node >= 1_000_000_000) {
                            store = BytecodeRuntimeHelper.resolveStore(store, node);
                            node = BytecodeRuntimeHelper.resolveNodeId(node);
                        }
                        return BuiltInFunctions.documentUri(Sequence.of(NodeItem.of(store, node)));
                    } else if (arity == 1) {
                        return BuiltInFunctions.documentUri(eval(fn.arguments().get(0), ctx));
                    } else {
                        throw new XsltStaticError("XPST0017", "fn:document-uri() takes 0 or 1 arguments");
                    }
                }
                break;
            case "nilled":
                if (isFnOrXpath) {
                    if (arity == 0) {
                        if (ctx.isFocusAbsent()) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:nilled()");
                        }
                        int node = ctx.contextNode();
                        NodeStore store = ctx.store();
                        if (ctx.contextItem() instanceof NodeItem ni) {
                            store = ni.nodeStore();
                            node = ni.nodeId();
                        } else if (ctx.currentItem() instanceof NodeItem ni) {
                            store = ni.nodeStore();
                            node = ni.nodeId();
                        } else if (ctx.contextItem() != null) {
                            throw new XsltDynamicError("XPTY0004", "Context item is not a node for fn:nilled()");
                        }
                        if (node < 0 || store == null) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:nilled()");
                        }
                        if (node >= 1_000_000_000) {
                            store = BytecodeRuntimeHelper.resolveStore(store, node);
                            node = BytecodeRuntimeHelper.resolveNodeId(node);
                        }
                        return BuiltInFunctions.nilled(Sequence.of(NodeItem.of(store, node)));
                    } else if (arity == 1) {
                        return BuiltInFunctions.nilled(eval(fn.arguments().get(0), ctx));
                    } else {
                        throw new XsltStaticError("XPST0017", "fn:nilled() takes 0 or 1 arguments");
                    }
                }
                break;
            case "unparsed-entity-uri":
                if (isFnOrXpath) {
                    if (arity == 1) {
                        if (ctx.isFocusAbsent()) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:unparsed-entity-uri()");
                        }
                        NodeItem ni = null;
                        if (ctx.contextItem() instanceof NodeItem cni) {
                            ni = cni;
                        } else if (ctx.currentItem() instanceof NodeItem cni) {
                            ni = cni;
                        } else if (ctx.contextNode() >= 0 && ctx.store() != null) {
                            ni = NodeItem.of(ctx.store(), ctx.contextNode());
                        } else if (ctx.contextItem() != null) {
                            throw new XsltDynamicError("XPTY0004", "Context item for fn:unparsed-entity-uri() must be a node");
                        } else {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:unparsed-entity-uri()");
                        }
                        return BuiltInFunctions.unparsedEntityUri(eval(fn.arguments().get(0), ctx), Sequence.of(ni));
                    } else if (arity == 2) {
                        return BuiltInFunctions.unparsedEntityUri(eval(fn.arguments().get(0), ctx), eval(fn.arguments().get(1), ctx));
                    } else {
                        throw new XsltStaticError("XPST0017", "fn:unparsed-entity-uri() takes 1 or 2 arguments");
                    }
                }
                break;
            case "unparsed-entity-public-id":
                if (isFnOrXpath) {
                    if (arity == 1) {
                        if (ctx.isFocusAbsent()) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:unparsed-entity-public-id()");
                        }
                        NodeItem ni = null;
                        if (ctx.contextItem() instanceof NodeItem cni) {
                            ni = cni;
                        } else if (ctx.currentItem() instanceof NodeItem cni) {
                            ni = cni;
                        } else if (ctx.contextNode() >= 0 && ctx.store() != null) {
                            ni = NodeItem.of(ctx.store(), ctx.contextNode());
                        } else if (ctx.contextItem() != null) {
                            throw new XsltDynamicError("XPTY0004", "Context item for fn:unparsed-entity-public-id() must be a node");
                        } else {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:unparsed-entity-public-id()");
                        }
                        return BuiltInFunctions.unparsedEntityPublicId(eval(fn.arguments().get(0), ctx), Sequence.of(ni));
                    } else if (arity == 2) {
                        return BuiltInFunctions.unparsedEntityPublicId(eval(fn.arguments().get(0), ctx), eval(fn.arguments().get(1), ctx));
                    } else {
                        throw new XsltStaticError("XPST0017", "fn:unparsed-entity-public-id() takes 1 or 2 arguments");
                    }
                }
                break;
            case "root":
                if (isFn) {
                    return evalRoot(fn, ctx);
                }
                break;
            case "regex-group":
                if (isFn) {
                    if (ctx.isStaticContext()) {
                        throw new XsltStaticError("XPST0017", "fn:regex-group() is not allowed in a static expression");
                    }
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "fn:regex-group() takes exactly 1 argument");
                    }
                    Sequence arg = eval(fn.arguments().get(0), ctx);
                    if (arg == null || arg.isEmpty()) {
                        return StringValue.EMPTY;
                    }
                    double d;
                    try {
                        d = Double.parseDouble(arg.head().stringValue().trim());
                    } catch (NumberFormatException e) {
                        d = 0;
                    }
                    int groupNum = (int) Math.round(d);
                    if (ctx.controller() != null) {
                        return StringValue.of(ctx.controller().regexGroup(groupNum));
                    }
                    return StringValue.of(BytecodeRuntimeHelper.regexGroup(groupNum));
                }
                break;
            case "last":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:last()");
                    }
                    if (ctx.isExplicitPosition() || ctx.size() > 1) {
                        return IntegerValue.of(ctx.size());
                    }
                    int curSize = BytecodeRuntimeHelper.currentSize();
                    if (curSize > 0) return IntegerValue.of(curSize);
                    if (ctx.contextNode() < 0 && ctx.contextItem() == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:last()");
                    }
                    return IntegerValue.of(curSize > 0 ? curSize : ctx.size());
                }
                break;
            case "current":
                if (isFnOrXsl) {
                    if (ctx.isStaticContext()) {
                        throw new XsltStaticError("XPST0017", "fn:current() is not allowed in a static expression");
                    }
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:current() is not allowed in dynamic XPath evaluation");
                    }
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:current()");
                    }
                    if (arity != 0) {
                        throw new XsltStaticError("XPST0017", "current() takes 0 arguments");
                    }
                    if (ctx.currentItem() != null) {
                        return ctx.currentItem();
                    }
                    if (ctx.currentNode() != NodeStore.NULL_NODE && ctx.store() != null) {
                        return NodeItem.of(ctx.store(), ctx.currentNode());
                    }
                    return Sequence.empty();
                }
                break;
            case "function-lookup":
                if (isFn && arity == 2) {
                    Sequence qnameArg = eval(fn.arguments().get(0), ctx);
                    Sequence arityArg = eval(fn.arguments().get(1), ctx);
                    return evalFunctionLookup(qnameArg, arityArg, ctx);
                }
                break;
            case "lang":
                if (isFn) {
                    if (arity == 1) {
                        Sequence testArg = eval(fn.arguments().get(0), ctx);
                        int currNode = ctx.contextNode();
                        NodeStore currStore = ctx.store();
                        if (ctx.contextItem() instanceof NodeItem ni) {
                            currNode = ni.nodeId();
                            currStore = ni.nodeStore();
                        }
                        return BuiltInFunctions.langNode(testArg, currStore, currNode);
                    } else if (arity == 2) {
                        Sequence testArg = eval(fn.arguments().get(0), ctx);
                        Sequence nodeArg = eval(fn.arguments().get(1), ctx);
                        if (nodeArg.isEmpty() || !(nodeArg.head() instanceof NodeItem ni)) {
                            return BooleanValue.FALSE;
                        }
                        return BuiltInFunctions.langNode(testArg, ni.nodeStore(), ni.nodeId());
                    }
                }
                break;
            case "static-base-uri":
                if (isFn && arity == 0) {
                    if (ctx.baseUri() != null && !ctx.baseUri().isEmpty()) {
                        return AnyUriValue.of(ctx.baseUri());
                    }
                    String bu = BytecodeRuntimeHelper.currentBaseUri();
                    return (bu != null && !bu.isEmpty()) ? AnyUriValue.of(bu) : Sequence.empty();
                }
                break;
            case "base-uri":
                if (isFn) {
                    if (arity == 0) {
                        if (ctx.isFocusAbsent()) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:base-uri()");
                        }
                        Item ci = ctx.contextItem() != null ? ctx.contextItem() : (ctx.store() != null && ctx.contextNode() >= 0 ? NodeItem.of(ctx.store(), ctx.contextNode()) : null);
                        if (ci == null) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:base-uri()");
                        }
                        if (!(ci instanceof NodeItem ni)) {
                            throw new XsltDynamicError("XPTY0004", "Context item for fn:base-uri() must be a node");
                        }
                        String bu = ni.nodeStore().getBaseUri(ni.nodeId());
                        return (bu != null && !bu.isEmpty()) ? AnyUriValue.of(bu) : Sequence.empty();
                    } else if (arity == 1) {
                        Sequence arg = eval(fn.arguments().get(0), ctx);
                        if (arg.isEmpty()) return Sequence.empty();
                        Item item = arg.head();
                        if (!(item instanceof NodeItem ni)) {
                            throw new XsltDynamicError("XPTY0004", "Argument to fn:base-uri must be a node");
                        }
                        String bu = ni.nodeStore().getBaseUri(ni.nodeId());
                        return (bu != null && !bu.isEmpty()) ? AnyUriValue.of(bu) : Sequence.empty();
                    }
                }
                break;
            case "path":
                if (isFn) {
                    return evalPathFunction(fn, ctx);
                }
                break;
            case "unparsed-text":
                if (isFn) {
                    if (arity == 0 || arity > 2) {
                        throw new XsltStaticError("XPST0017", "fn:unparsed-text() takes 1 or 2 arguments");
                    }
                    Sequence hrefSeq = eval(fn.arguments().get(0), ctx);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
                    String href = hrefSeq.head().stringValue();
                    String encoding = null;
                    if (arity == 2) {
                        Sequence encSeq = eval(fn.arguments().get(1), ctx);
                        if (encSeq != null && !encSeq.isEmpty()) {
                            encoding = encSeq.head().stringValue();
                        }
                    }
                    return BytecodeRuntimeHelper.unparsedText(href, encoding);
                }
                break;
            case "unparsed-text-lines":
                if (isFn) {
                    if (arity == 0 || arity > 2) {
                        throw new XsltStaticError("XPST0017", "fn:unparsed-text-lines() takes 1 or 2 arguments");
                    }
                    Sequence hrefSeq = eval(fn.arguments().get(0), ctx);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
                    String href = hrefSeq.head().stringValue();
                    String encoding = null;
                    if (arity == 2) {
                        Sequence encSeq = eval(fn.arguments().get(1), ctx);
                        if (encSeq != null && !encSeq.isEmpty()) {
                            encoding = encSeq.head().stringValue();
                        }
                    }
                    return BytecodeRuntimeHelper.unparsedTextLines(href, encoding);
                }
                break;
            case "unparsed-text-available":
                if (isFn) {
                    if (arity == 0 || arity > 2) {
                        throw new XsltStaticError("XPST0017", "fn:unparsed-text-available() takes 1 or 2 arguments");
                    }
                    Sequence hrefSeq = eval(fn.arguments().get(0), ctx);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return BooleanValue.FALSE;
                    String href = hrefSeq.head().stringValue();
                    String encoding = null;
                    if (arity == 2) {
                        Sequence encSeq = eval(fn.arguments().get(1), ctx);
                        if (encSeq != null && !encSeq.isEmpty()) {
                            encoding = encSeq.head().stringValue();
                        }
                    }
                    return BytecodeRuntimeHelper.unparsedTextAvailable(href, encoding);
                }
                break;
            case "key":
                if (arity < 2 || arity > 3) {
                    throw new XsltStaticError("XPST0017", "key() expects 2 or 3 arguments");
                }
                Sequence keyName = eval(fn.arguments().get(0), ctx);
                Sequence keyValue = eval(fn.arguments().get(1), ctx);
                Sequence top = (arity == 3) ? eval(fn.arguments().get(2), ctx) : null;
                return BytecodeRuntimeHelper.lookupKey(ctx.store(), ctx.contextNode(), keyName, keyValue, top);
            case "id":
                if (arity < 1 || arity > 2) {
                    throw new XsltStaticError("XPST0017", "id() expects 1 or 2 arguments");
                }
                Sequence idRefs = eval(fn.arguments().get(0), ctx);
                Sequence topId = (arity == 2) ? eval(fn.arguments().get(1), ctx) : null;
                return BytecodeRuntimeHelper.lookupId(ctx.store(), ctx.contextNode(), idRefs, topId);
            case "idref":
                if (arity < 1 || arity > 2) {
                    throw new XsltStaticError("XPST0017", "idref() expects 1 or 2 arguments");
                }
                Sequence idRefs2 = eval(fn.arguments().get(0), ctx);
                Sequence topIdRef = (arity == 2) ? eval(fn.arguments().get(1), ctx) : null;
                return BytecodeRuntimeHelper.lookupIdref(ctx.store(), ctx.contextNode(), idRefs2, topIdRef);
            case "element-with-id":
                if (arity < 1 || arity > 2) {
                    throw new XsltStaticError("XPST0017", "element-with-id() expects 1 or 2 arguments");
                }
                Sequence idRefs3 = eval(fn.arguments().get(0), ctx);
                Sequence topElemId = (arity == 2) ? eval(fn.arguments().get(1), ctx) : null;
                return BytecodeRuntimeHelper.lookupElementWithId(ctx.store(), ctx.contextNode(), idRefs3, topElemId);
            case "current-group":
                if (arity == 0) {
                    return BytecodeRuntimeHelper.getCurrentGroup(ctx.store());
                }
                break;
            case "current-grouping-key":
                if (arity == 0) {
                    return BytecodeRuntimeHelper.getCurrentGroupingKey();
                }
                break;
            case "current-merge-group":
                if (arity == 0) {
                    return BuiltInFunctions.currentMergeGroup();
                } else if (arity == 1) {
                    Sequence srcSeq = eval(fn.arguments().get(0), ctx);
                    return BuiltInFunctions.currentMergeGroup(srcSeq);
                }
                break;
            case "current-merge-key":
                if (arity == 0) {
                    return BuiltInFunctions.currentMergeKey();
                }
                break;
            case "resolve-uri":
                if (isFn) {
                    if (arity == 1) {
                        Sequence relSeq = eval(fn.arguments().get(0), ctx);
                        String base = ctx.baseUri() != null ? ctx.baseUri() : BytecodeRuntimeHelper.currentBaseUri();
                        if (base == null) {
                            throw new XsltDynamicError("FONS0005", "Base URI is absent in static context");
                        }
                        return BuiltInFunctions.resolveUri(relSeq, StringValue.of(base));
                    } else if (arity == 2) {
                        Sequence relSeq = eval(fn.arguments().get(0), ctx);
                        Sequence baseSeq = eval(fn.arguments().get(1), ctx);
                        return BuiltInFunctions.resolveUri(relSeq, baseSeq);
                    }
                }
                break;
            case "json-doc":
                if (isFn) {
                    if (arity == 0 || arity > 2) {
                        throw new XsltStaticError("XPST0017", "fn:json-doc() takes 1 or 2 arguments");
                    }
                    Sequence hrefSeq = eval(fn.arguments().get(0), ctx);
                    if (hrefSeq.isEmpty()) return Sequence.empty();
                    String href = hrefSeq.head().stringValue();
                    Sequence optionsSeq = arity == 2 ? eval(fn.arguments().get(1), ctx) : Sequence.empty();
                    Sequence textSeq = BytecodeRuntimeHelper.unparsedText(href, null);
                    if (textSeq.isEmpty()) return Sequence.empty();
                    return BuiltInFunctions.parseJson(textSeq, optionsSeq);
                }
                break;
            case "stream-available":
                if (isFn) {
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "fn:stream-available() takes 1 argument");
                    }
                    Sequence hrefSeq = eval(fn.arguments().get(0), ctx);
                    if (hrefSeq.isEmpty()) return BooleanValue.FALSE;
                    String href = hrefSeq.head().stringValue();
                    return BytecodeRuntimeHelper.unparsedTextAvailable(href, null);
                }
                break;
            case "copy-of":
                if (arity == 0) {
                    if (ctx.contextNode() < 0 && ctx.contextItem() == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:copy-of()");
                    }
                    Item ci = ctx.contextItem() != null ? ctx.contextItem() : NodeItem.of(ctx.store(), ctx.contextNode());
                    return BuiltInFunctions.copyOf(ci);
                }
                break;
            case "snapshot":
                if (arity == 0) {
                    if (ctx.contextNode() < 0 && ctx.contextItem() == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:snapshot()");
                    }
                    Item ci = ctx.contextItem() != null ? ctx.contextItem() : NodeItem.of(ctx.store(), ctx.contextNode());
                    return BuiltInFunctions.snapshot(ci);
                }
                break;
            case "has-children":
                if (arity == 0) {
                    if (ctx.contextNode() < 0 && ctx.contextItem() == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:has-children()");
                    }
                    Item ci = ctx.contextItem() != null ? ctx.contextItem() : NodeItem.of(ctx.store(), ctx.contextNode());
                    return BuiltInFunctions.hasChildren(ci);
                }
                break;
            case "generate-id":
                if (arity == 0) {
                    if (ctx.contextNode() < 0 && ctx.contextItem() == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:generate-id()");
                    }
                    Item ci = ctx.contextItem() != null ? ctx.contextItem() : NodeItem.of(ctx.store(), ctx.contextNode());
                    return BuiltInFunctions.generateId(ci);
                }
                break;
            case "string-length":
                if (arity == 0) {
                    if (ctx.contextNode() < 0 && ctx.contextItem() == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:string-length()");
                    }
                    Item ci = ctx.contextItem() != null ? ctx.contextItem() : NodeItem.of(ctx.store(), ctx.contextNode());
                    return IntegerValue.of(ci.stringValue().length());
                }
                break;
            case "normalize-space":
                if (arity == 0) {
                    if (ctx.contextNode() < 0 && ctx.contextItem() == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:normalize-space()");
                    }
                    Item ci = ctx.contextItem() != null ? ctx.contextItem() : NodeItem.of(ctx.store(), ctx.contextNode());
                    return BuiltInFunctions.normalizeSpace(StringValue.of(ci.stringValue()));
                }
                break;
            case "node-name":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:node-name()");
                    }
                    Item ci = ctx.contextItem() != null ? ctx.contextItem() : (ctx.store() != null && ctx.contextNode() >= 0 ? NodeItem.of(ctx.store(), ctx.contextNode()) : null);
                    if (ci == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:node-name()");
                    }
                    if (!(ci instanceof NodeItem)) {
                        throw new XsltDynamicError("XPTY0004", "Context item for fn:node-name() must be a node");
                    }
                    return BuiltInFunctions.nodeName(ci);
                } else if (arity == 1 && isFn) {
                    Sequence arg = eval(fn.arguments().get(0), ctx);
                    return BuiltInFunctions.nodeName(arg);
                }
                break;
            case "default-collation":
                if (arity == 0) {
                    return StringValue.of("http://www.w3.org/2005/xpath-functions/collation/codepoint");
                }
                break;
            default:
                break;
        }

        List<Sequence> argValues = new ArrayList<>();
        for (XPathNode arg : fn.arguments()) {
            argValues.add(eval(arg, ctx));
        }



        XPathFunction func = null;
        if (uri != null) {
            func = FUNCTIONS.lookup(uri, fn.localName(), argValues.size());
        }
        if (func == null && (uri == null || FunctionRegistry.FN_URI.equals(uri)) && (fn.prefix() == null || fn.prefix().isEmpty() || "fn".equals(fn.prefix()))) {
            func = FUNCTIONS.lookup(FunctionRegistry.FN_URI, fn.localName(), argValues.size());
        }
        if (func == null && fn.prefix() != null && !fn.prefix().isEmpty()) {
            func = FUNCTIONS.lookup(fn.prefix(), fn.localName(), argValues.size());
        }
        if (func != null) {
            return func.call(argValues.toArray(new Sequence[0]));
        }

        // Check user stylesheet function by QName (URI + local)
        if (uri != null) {
            FunctionDefinition fDef = BytecodeRuntimeHelper.getFunctionByQName(uri, fn.localName(), argValues.size());
            if (fDef != null) {
                return BytecodeRuntimeHelper.executeFunction(ctx.store(), ctx.contextNode(), fDef.name(), argValues);
            }
        }

        String fullFuncName = (fn.prefix() != null && !fn.prefix().isEmpty())
                ? fn.prefix() + ":" + fn.localName()
                : (uri != null && !uri.isEmpty() ? "Q{" + uri + "}" + fn.localName() : fn.localName());
        if (BytecodeRuntimeHelper.hasFunction(fullFuncName, argValues.size())) {
            return BytecodeRuntimeHelper.executeFunction(ctx.store(), ctx.contextNode(), fullFuncName, argValues);
        }
        if (BytecodeRuntimeHelper.hasFunction(fn.localName(), argValues.size())) {
            return BytecodeRuntimeHelper.executeFunction(ctx.store(), ctx.contextNode(), fn.localName(), argValues);
        }

        throw new XsltStaticError("XPST0017", "Unknown function: " + fullFuncName + "#" + argValues.size());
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


    private static AtomicType resolveAtomicType(String typeStr) {
        String s = typeStr.trim();
        if (s.startsWith("xs:") || s.startsWith("xsd:")) {
            s = s.substring(s.indexOf(':') + 1);
        }
        return switch (s) {
            case "string", "normalizedString", "token", "language", "NMTOKEN", "Name", "NCName", "ID", "IDREF", "ENTITY" -> AtomicType.STRING;
            case "boolean" -> AtomicType.BOOLEAN;
            case "integer", "nonPositiveInteger", "negativeInteger", "long", "int", "short", "byte",
                 "nonNegativeInteger", "unsignedLong", "unsignedInt", "unsignedShort", "unsignedByte",
                 "positiveInteger" -> AtomicType.INTEGER;
            case "decimal" -> AtomicType.DECIMAL;
            case "double" -> AtomicType.DOUBLE;
            case "float" -> AtomicType.FLOAT;
            case "date" -> AtomicType.DATE;
            case "dateTime" -> AtomicType.DATE_TIME;
            case "time" -> AtomicType.TIME;
            case "duration" -> AtomicType.DURATION;
            case "dayTimeDuration" -> AtomicType.DAY_TIME_DURATION;
            case "yearMonthDuration" -> AtomicType.YEAR_MONTH_DURATION;
            case "anyURI" -> AtomicType.ANY_URI;
            case "QName" -> AtomicType.QNAME;
            case "untypedAtomic" -> AtomicType.UNTYPED_ATOMIC;
            default -> throw new XdmException("XPST0051", "Unknown atomic type: " + typeStr);
        };
    }

    private static Sequence evalRoot(FunctionCallExpr fn, DynamicContext ctx) {
        if (fn.arguments().size() > 1) {
            throw new XsltStaticError("XPST0017", "fn:root() takes at most 1 argument, but " + fn.arguments().size() + " provided");
        }
        int targetNode;
        NodeStore targetStore;
        if (fn.arguments().isEmpty()) {
            if (ctx.contextItem() != null) {
                if (ctx.contextItem() instanceof NodeItem ni) {
                    targetNode = ni.nodeId();
                    targetStore = ni.nodeStore();
                } else {
                    throw new XsltDynamicError("XPTY0004", "Context item for fn:root() is not a node: " + ctx.contextItem());
                }
            } else if (ctx.contextNode() != NodeStore.NULL_NODE && ctx.store() != null) {
                targetNode = ctx.contextNode();
                targetStore = ctx.store();
            } else {
                throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:root()");
            }
        } else {
            Sequence arg = eval(fn.arguments().get(0), ctx);
            if (arg == null || arg.isEmpty()) {
                return Sequence.empty();
            }
            Item item = arg.head();
            if (item instanceof NodeItem ni) {
                targetNode = ni.nodeId();
                targetStore = ni.nodeStore();
            } else {
                throw new XsltDynamicError("XPTY0004", "Argument to fn:root() is not a node: " + item);
            }
        }

        return NodeItem.of(targetStore, getRootNode(targetStore, targetNode));
    }

    private static int getRootNode(NodeStore store, int nodeId) {
        int curr = nodeId;
        while (true) {
            int parent = store.getParent(curr);
            if (parent == NodeStore.NULL_NODE || parent < 0 || parent == curr) {
                break;
            }
            curr = parent;
        }
        return curr;
    }

    private static Sequence evalPathFunction(FunctionCallExpr fn, DynamicContext ctx) {
        if (fn.arguments().size() > 1) {
            throw new XsltStaticError("XPST0017", "fn:path() takes at most 1 argument, but " + fn.arguments().size() + " provided");
        }
        NodeItem targetNodeItem;
        if (fn.arguments().isEmpty()) {
            if (ctx.contextItem() != null) {
                if (ctx.contextItem() instanceof NodeItem ni) {
                    targetNodeItem = ni;
                } else {
                    throw new XsltDynamicError("XPTY0004", "Context item for fn:path() is not a node: " + ctx.contextItem());
                }
            } else if (ctx.contextNode() != NodeStore.NULL_NODE && ctx.store() != null) {
                targetNodeItem = NodeItem.of(ctx.store(), ctx.contextNode());
            } else {
                throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:path()");
            }
        } else {
            Sequence arg = eval(fn.arguments().get(0), ctx);
            if (arg == null || arg.isEmpty()) {
                return Sequence.empty();
            }
            Item item = arg.head();
            if (item instanceof NodeItem ni) {
                targetNodeItem = ni;
            } else {
                throw new XsltDynamicError("XPTY0004", "Argument to fn:path() is not a node: " + item);
            }
        }

        return evalPathForNode(targetNodeItem);
    }

    private static Sequence evalPathForNode(NodeItem nodeItem) {
        if (nodeItem.parentItem() != null && nodeItem.nodeKind() == NodeKind.NAMESPACE) {
            String parentPath = evalPathForNode(nodeItem.parentItem()).head().stringValue();
            String step = computePathStep(nodeItem.nodeStore(), nodeItem.nodeId());
            return StringValue.of(parentPath.equals("/") ? "/" + step : parentPath + "/" + step);
        }
        return evalPathForNode(nodeItem.nodeStore(), nodeItem.nodeId());
    }

    private static Sequence evalPathForNode(NodeStore targetStore, int targetNode) {
        byte targetKind = targetStore.getNodeKind(targetNode);
        if (targetKind == NodeKind.DOCUMENT) {
            return StringValue.of("/");
        }

        List<Integer> chain = new ArrayList<>();
        int curr = targetNode;
        while (curr != NodeStore.NULL_NODE && curr >= 0) {
            chain.add(curr);
            int parent = targetStore.getParent(curr);
            if (parent == curr || parent == NodeStore.NULL_NODE || parent < 0) {
                break;
            }
            curr = parent;
        }
        Collections.reverse(chain);

        int rootNode = chain.get(0);
        byte rootKind = targetStore.getNodeKind(rootNode);

        StringBuilder sb = new StringBuilder();
        if (rootKind == NodeKind.DOCUMENT) {
            if (chain.size() == 1) {
                return StringValue.of("/");
            }
        } else {
            sb.append("Q{http://www.w3.org/2005/xpath-functions}root()");
        }

        for (int i = (rootKind == NodeKind.DOCUMENT ? 1 : 0); i < chain.size(); i++) {
            if (rootKind != NodeKind.DOCUMENT && i == 0) {
                continue;
            }
            int node = chain.get(i);
            sb.append("/").append(computePathStep(targetStore, node));
        }
        return StringValue.of(sb.toString());
    }

    private static String computePathStep(NodeStore store, int nodeId) {
        byte kind = store.getNodeKind(nodeId);
        switch (kind) {
            case NodeKind.ELEMENT -> {
                int code = store.getNameCode(nodeId);
                String local = store.getNamePool().getLocalName(code);
                String uri = store.getNamePool().getUri(code);
                String name = "Q{" + (uri != null ? uri : "") + "}" + local;
                int index = 1;
                int prev = store.getPrevSibling(nodeId);
                while (prev != NodeStore.NULL_NODE && prev >= 0) {
                    if (store.getNodeKind(prev) == NodeKind.ELEMENT) {
                        int pCode = store.getNameCode(prev);
                        String pLocal = store.getNamePool().getLocalName(pCode);
                        String pUri = store.getNamePool().getUri(pCode);
                        boolean uriMatches = (uri == null || uri.isEmpty())
                                ? (pUri == null || pUri.isEmpty())
                                : uri.equals(pUri);
                        if (local.equals(pLocal) && uriMatches) {
                            index++;
                        }
                    }
                    prev = store.getPrevSibling(prev);
                }
                return name + "[" + index + "]";
            }
            case NodeKind.ATTRIBUTE -> {
                int code = store.getNameCode(nodeId);
                String local = store.getNamePool().getLocalName(code);
                String uri = store.getNamePool().getUri(code);
                if (uri == null || uri.isEmpty()) {
                    return "@" + local;
                }
                return "@Q{" + uri + "}" + local;
            }
            case NodeKind.TEXT -> {
                int index = 1;
                int prev = store.getPrevSibling(nodeId);
                while (prev != NodeStore.NULL_NODE && prev >= 0) {
                    if (store.getNodeKind(prev) == NodeKind.TEXT) {
                        index++;
                    }
                    prev = store.getPrevSibling(prev);
                }
                return "text()[" + index + "]";
            }
            case NodeKind.COMMENT -> {
                int index = 1;
                int prev = store.getPrevSibling(nodeId);
                while (prev != NodeStore.NULL_NODE && prev >= 0) {
                    if (store.getNodeKind(prev) == NodeKind.COMMENT) {
                        index++;
                    }
                    prev = store.getPrevSibling(prev);
                }
                return "comment()[" + index + "]";
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                int code = store.getNameCode(nodeId);
                String target = store.getNamePool().getLocalName(code);
                int index = 1;
                int prev = store.getPrevSibling(nodeId);
                while (prev != NodeStore.NULL_NODE && prev >= 0) {
                    if (store.getNodeKind(prev) == NodeKind.PROCESSING_INSTRUCTION) {
                        int pCode = store.getNameCode(prev);
                        String pTarget = store.getNamePool().getLocalName(pCode);
                        if (target.equals(pTarget)) {
                            index++;
                        }
                    }
                    prev = store.getPrevSibling(prev);
                }
                return "processing-instruction(" + target + ")[" + index + "]";
            }
            case NodeKind.NAMESPACE -> {
                int code = store.getNameCode(nodeId);
                String prefix = store.getNamePool().getLocalName(code);
                return "namespace::" + (prefix != null && !prefix.isEmpty() ? prefix : "Q{}");
            }
            default -> {
                return "node()[1]";
            }
        }
    }

    private static Sequence evalForExpr(ForExpr forExpr, int bindingIndex, DynamicContext ctx) {
        if (bindingIndex >= forExpr.bindings().size()) {
            return eval(forExpr.returnExpr(), ctx);
        }
        ForExpr.ForBinding binding = forExpr.bindings().get(bindingIndex);
        Sequence inSeq = eval(binding.inExpr(), ctx);
        if (inSeq == null || inSeq.isEmpty()) {
            return Sequence.empty();
        }
        Sequence.Builder builder = Sequence.builder();
        SequenceIterator it = inSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Map<String, Sequence> newVars = new HashMap<>(ctx.vars());
            Sequence singleSeq = Sequence.of(item);
            newVars.put(binding.varName(), singleSeq);
            int colon = binding.varName().indexOf(":");
            if (colon > 0) {
                newVars.put(binding.varName().substring(colon + 1), singleSeq);
            }
            DynamicContext innerCtx = new DynamicContext(ctx.controller(), ctx.store(), ctx.contextNode(), ctx.position(), ctx.size(), newVars, ctx.contextItem(), ctx.currentNode(), ctx.currentItem(), ctx.isExplicitPosition(), ctx.isFocusAbsent(), ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation());
            Sequence subResult = evalForExpr(forExpr, bindingIndex + 1, innerCtx);
            if (subResult != null && !subResult.isEmpty()) {
                SequenceIterator subIt = subResult.iterate();
                while (subIt.hasNext()) {
                    builder.add(subIt.next());
                }
            }
        }
        return builder.build();
    }

    private static Sequence evalLetExpr(LetExpr letExpr, int bindingIndex, DynamicContext ctx) {
        if (bindingIndex >= letExpr.bindings().size()) {
            return eval(letExpr.returnExpr(), ctx);
        }
        LetExpr.LetBinding binding = letExpr.bindings().get(bindingIndex);
        Sequence valSeq = eval(binding.assignExpr(), ctx);
        Map<String, Sequence> newVars = new HashMap<>(ctx.vars());
        Sequence bound = valSeq != null ? valSeq : Sequence.empty();
        newVars.put(binding.varName(), bound);
        int colon = binding.varName().indexOf(":");
        if (colon > 0) {
            newVars.put(binding.varName().substring(colon + 1), bound);
        }
        DynamicContext innerCtx = new DynamicContext(ctx.controller(), ctx.store(), ctx.contextNode(), ctx.position(), ctx.size(), newVars, ctx.contextItem(), ctx.currentNode(), ctx.currentItem(), ctx.isExplicitPosition(), ctx.isFocusAbsent(), ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation());
        return evalLetExpr(letExpr, bindingIndex + 1, innerCtx);
    }

    private static Sequence evalQuantifiedExpr(QuantifiedExpr quantExpr, int bindingIndex, DynamicContext ctx) {
        if (bindingIndex >= quantExpr.bindings().size()) {
            Sequence res = eval(quantExpr.satisfiesExpr(), ctx);
            boolean ebv = XdmCoercion.effectiveBooleanValue(res);
            return BooleanValue.of(ebv);
        }
        QuantifiedExpr.QuantBinding binding = quantExpr.bindings().get(bindingIndex);
        Sequence inSeq = eval(binding.inExpr(), ctx);
        if (inSeq == null || inSeq.isEmpty()) {
            return BooleanValue.of(quantExpr.isEvery());
        }
        SequenceIterator it = inSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Map<String, Sequence> newVars = new HashMap<>(ctx.vars());
            Sequence singleSeq = Sequence.of(item);
            newVars.put(binding.varName(), singleSeq);
            int colon = binding.varName().indexOf(":");
            if (colon > 0) {
                newVars.put(binding.varName().substring(colon + 1), singleSeq);
            }
            DynamicContext innerCtx = new DynamicContext(ctx.controller(), ctx.store(), ctx.contextNode(), ctx.position(), ctx.size(), newVars, ctx.contextItem(), ctx.currentNode(), ctx.currentItem(), ctx.isExplicitPosition(), ctx.isFocusAbsent(), ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation());
            Sequence subResult = evalQuantifiedExpr(quantExpr, bindingIndex + 1, innerCtx);
            boolean ebv = XdmCoercion.effectiveBooleanValue(subResult);
            if (!quantExpr.isEvery() && ebv) {
                return BooleanValue.of(true);
            }
            if (quantExpr.isEvery() && !ebv) {
                return BooleanValue.of(false);
            }
        }
        return BooleanValue.of(quantExpr.isEvery());
    }

    private static String serializeToJson(Item item) {
        StringBuilder sb = new StringBuilder();
        serializeItemToJson(item, sb);
        return sb.toString();
    }

    private static void serializeItemToJson(Item item, StringBuilder sb) {
        if (item == null) {
            sb.append("null");
            return;
        }
        if (item instanceof MapItem mi) {
            sb.append("{");
            boolean first = true;
            for (Map.Entry<Item, Sequence> entry : mi.asMap().entrySet()) {
                if (!first) sb.append(",");
                first = false;
                escapeJsonString(entry.getKey().stringValue(), sb);
                sb.append(":");
                Sequence val = entry.getValue();
                if (val == null || val.isEmpty()) {
                    sb.append("null");
                } else if (val.size() == 1) {
                    serializeItemToJson(val.head(), sb);
                } else {
                    sb.append("[");
                    for (int i = 0; i < val.size(); i++) {
                        if (i > 0) sb.append(",");
                        serializeItemToJson(val.itemAt(i), sb);
                    }
                    sb.append("]");
                }
            }
            sb.append("}");
        } else if (item instanceof ArrayItem ai) {
            sb.append("[");
            for (int i = 1; i <= ai.arrayLength(); i++) {
                if (i > 1) sb.append(",");
                Sequence member = ai.get(i);
                if (member == null || member.isEmpty()) {
                    sb.append("null");
                } else if (member.size() == 1) {
                    serializeItemToJson(member.head(), sb);
                } else {
                    sb.append("[");
                    for (int j = 0; j < member.size(); j++) {
                        if (j > 0) sb.append(",");
                        serializeItemToJson(member.itemAt(j), sb);
                    }
                    sb.append("]");
                }
            }
            sb.append("]");
        } else if (item instanceof BooleanValue bv) {
            sb.append(bv.asBoolean() ? "true" : "false");
        } else if (item instanceof IntegerItem || item instanceof DoubleValue || item instanceof DecimalValue || item instanceof FloatValue) {
            sb.append(item.stringValue());
        } else {
            escapeJsonString(item.stringValue(), sb);
        }
    }

    private static void escapeJsonString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    private static Sequence evalFunctionLookup(Sequence qnameArg, Sequence arityArg, DynamicContext ctx) {
        if (qnameArg == null || qnameArg.isEmpty() || arityArg == null || arityArg.isEmpty()) {
            return Sequence.empty();
        }
        String prefix = "";
        String uri = "";
        String local = "";
        if (qnameArg.head() instanceof QNameValue qnv) {
            prefix = qnv.prefix();
            uri = qnv.namespaceUri();
            local = qnv.localName();
        } else {
            String s = qnameArg.head().stringValue().trim();
            if (s.startsWith("Q{") && s.contains("}")) {
                int c = s.indexOf('}');
                uri = s.substring(2, c);
                local = s.substring(c + 1);
            } else if (s.contains(":")) {
                int c = s.indexOf(':');
                prefix = s.substring(0, c);
                local = s.substring(c + 1);
                uri = switch (prefix) {
                    case "fn" -> FunctionRegistry.FN_URI;
                    case "xs" -> FunctionRegistry.XS_URI;
                    case "math" -> FunctionRegistry.MATH_URI;
                    case "map" -> FunctionRegistry.MAP_URI;
                    case "array" -> FunctionRegistry.ARRAY_URI;
                    case "xsl" -> "http://www.w3.org/1999/XSL/Transform";
                    default -> "";
                };
            } else {
                local = s;
                uri = FunctionRegistry.FN_URI;
            }
        }
        int arity = (int) BuiltInFunctions.toDouble(arityArg);
        if (arity < 0) {
            return Sequence.empty();
        }
        if ("http://www.w3.org/1999/XSL/Transform".equals(uri) && "original".equals(local)) {
            return Sequence.empty();
        }
        if (ctx.isDynamicEvaluation() && "document".equals(local) &&
                (uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri))) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    throw new XsltDynamicError("XTDE3160", "Dynamic call to fn:document() not allowed in xsl:evaluate");
                }
                @Override
                public int arity() { return 1; }
            };
        }

        // 1. Check built-in functions
        if (uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri)) {
            if ("concat".equals(local) && arity >= 2) {
                final int finalArity = arity;
                return new FunctionItem() {
                    @Override
                    public Sequence invoke(List<Sequence> args) {
                        return BuiltInFunctions.concat(args != null ? args.toArray(Sequence[]::new) : new Sequence[0]);
                    }
                    @Override
                    public int arity() { return finalArity; }
                    @Override
                    public QNameValue functionName() {
                        return QNameValue.of("fn", FunctionRegistry.FN_URI, "concat");
                    }
                };
            }
            if ("lang".equals(local) && arity == 1) {
                return new FunctionItem() {
                    @Override
                    public Sequence invoke(List<Sequence> args) {
                        if (args == null || args.isEmpty()) return BooleanValue.FALSE;
                        int currNode = ctx.contextNode();
                        NodeStore currStore = ctx.store();
                        if (ctx.contextItem() instanceof NodeItem ni) {
                            currNode = ni.nodeId();
                            currStore = ni.nodeStore();
                        }
                        return BuiltInFunctions.langNode(args.get(0), currStore, currNode);
                    }
                    @Override
                    public int arity() { return 1; }
                    @Override
                    public QNameValue functionName() {
                        return QNameValue.of("fn", FunctionRegistry.FN_URI, "lang");
                    }
                };
            }
        }

        String lookupUri = uri;
        if (lookupUri.isEmpty() || "fn".equals(prefix)) lookupUri = FunctionRegistry.FN_URI;
        else if ("math".equals(prefix) || FunctionRegistry.MATH_URI.equals(lookupUri)) lookupUri = FunctionRegistry.MATH_URI;
        else if ("map".equals(prefix) || FunctionRegistry.MAP_URI.equals(lookupUri)) lookupUri = FunctionRegistry.MAP_URI;
        else if ("array".equals(prefix) || FunctionRegistry.ARRAY_URI.equals(lookupUri)) lookupUri = FunctionRegistry.ARRAY_URI;
        else if ("xs".equals(prefix) || FunctionRegistry.XS_URI.equals(lookupUri)) lookupUri = FunctionRegistry.XS_URI;

        XPathFunction builtin = FUNCTIONS.lookup(lookupUri, local, arity);
        if (builtin != null) {
            final String finalUri = lookupUri;
            final String finalPrefix = (prefix != null && !prefix.isEmpty()) ? prefix : "fn";
            final String finalLocal = local;
            final int finalArity = arity;
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args != null && args.size() != finalArity) {
                        throw new XsltDynamicError("XPTY0004", "Expected " + finalArity + " arguments, got " + args.size());
                    }
                    Sequence[] argArray = args != null ? args.toArray(Sequence[]::new) : new Sequence[0];
                    return builtin.call(argArray);
                }
                @Override
                public int arity() { return finalArity; }
                @Override
                public QNameValue functionName() {
                    return QNameValue.of(finalPrefix, finalUri, finalLocal);
                }
            };
        }

        // 2. Check user stylesheet function
        FunctionDefinition fDef = BytecodeRuntimeHelper.getFunctionByQName(uri, local, arity);
        if (fDef != null) {
            final String fName = fDef.name();
            final String fPrefix = fName.contains(":") ? fName.substring(0, fName.indexOf(':')) : "";
            final String fLocal = local;
            final String fNs = fDef.namespaceUri() != null ? fDef.namespaceUri() : "";
            final int finalArity = arity;
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if ("abstract".equals(fDef.visibility())) {
                        throw new XsltDynamicError("XTDE3052", "Cannot invoke abstract function: " + fName + "#" + finalArity);
                    }
                    return BytecodeRuntimeHelper.executeFunction(ctx.store(), ctx.contextNode(), fName, args);
                }
                @Override
                public int arity() { return finalArity; }
                @Override
                public QNameValue functionName() {
                    return QNameValue.of(fPrefix, fNs, fLocal);
                }
                @Override
                public List<SequenceType> parameterTypes() {
                    if (fDef.params() != null) {
                        List<SequenceType> types = new ArrayList<>();
                        for (ParamInstruction p : fDef.params()) {
                            types.add(p.asType() != null ? p.asType() : SequenceType.ANY);
                        }
                        return types;
                    }
                    return null;
                }
                @Override
                public SequenceType returnType() {
                    return fDef.asSequenceType() != null ? fDef.asSequenceType() : SequenceType.ANY;
                }
            };
        }

        return Sequence.empty();
    }
}
