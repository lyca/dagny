// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.runtime.transform.TransientNodeRegistry;

import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.InlineFunctionExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.collation.CollationContext;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.Frame;
import de.lyca.dagny.runtime.transform.FunctionLookupRuntimeHelper;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.AbstractVariableSequence;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.ErrorSequence;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
    ) implements FunctionLookupRuntimeHelper.FocusContextAdapter {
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

        @Override
        public FunctionLookupRuntimeHelper.FocusSnapshot toFocusSnapshot() {
            Controller effCtrl = this.controller != null ? this.controller : Controller.current();
            if (this.isFocusAbsent) {
                return new FunctionLookupRuntimeHelper.FocusSnapshot(
                        effCtrl, this.store, NodeStore.NULL_NODE, null, 0, 0, false,
                        true, this.isDynamicEvaluation, this.baseUri, null, NodeStore.NULL_NODE);
            }
            return new FunctionLookupRuntimeHelper.FocusSnapshot(
                    effCtrl, this.store, this.contextNode, contextItem(), this.position, this.size,
                    this.isExplicitPosition, false, this.isDynamicEvaluation, this.baseUri, currentItem(), this.currentNode);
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
            if (TransientNodeRegistry.isSyntheticId(contextNode)) {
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

        private static Item resolveCurrentItem(Controller controller, Item resolvedCtxItem) {
            if (controller != null && !controller.hasPinnedCurrentBarrier() && controller.pinnedCurrentItem() != null) {
                return controller.pinnedCurrentItem();
            }
            return resolvedCtxItem;
        }

        private static int resolveCurrentNode(Controller controller, int contextNode) {
            if (controller != null && !controller.hasPinnedCurrentBarrier() && controller.pinnedCurrentItem() != null) {
                return (controller.pinnedCurrentItem() instanceof NodeItem ni) ? ni.nodeId() : NodeStore.NULL_NODE;
            }
            return contextNode;
        }

        public DynamicContext(Controller controller, Item contextItem, int position, int size, Map<String, Sequence> vars) {
            this(controller, contextItem instanceof NodeItem ni ? ni.nodeStore() : null, contextItem instanceof NodeItem ni ? ni.nodeId() : NodeStore.NULL_NODE,
                    position, size, vars, contextItem,
                    resolveCurrentNode(controller, contextItem instanceof NodeItem ni ? ni.nodeId() : NodeStore.NULL_NODE),
                    resolveCurrentItem(controller, contextItem),
                    true, false, false, controller != null ? controller.baseUri() : TransformRuntime.currentBaseUri(), false, resolveDefaultCollation(controller), false, null);
        }

        public DynamicContext(Controller controller, NodeStore store, int contextNode, int position, int size, Map<String, Sequence> vars, Item contextItem) {
            this(controller, store, contextNode, position, size, vars, resolveItem(controller, store, contextNode, contextItem),
                    resolveCurrentNode(controller, contextNode),
                    resolveCurrentItem(controller, resolveItem(controller, store, contextNode, contextItem)), false, false, false,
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
            return new DynamicContext(controller, store, contextNode, focusAbsent ? -1 : 1, focusAbsent ? -1 : 1, vars != null ? vars : Collections.emptyMap(), item, resolveCurrentNode(controller, contextNode), resolveCurrentItem(controller, item), false, focusAbsent, false, baseUri, false, resolveDefaultCollation(controller), false, null, false);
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
            return ofStatic(store, vars, inScopeNamespaces, null);
        }

        public static DynamicContext ofStatic(NodeStore store, Map<String, Sequence> vars, Map<String, String> inScopeNamespaces, String explicitBaseUri) {
            Controller c = Controller.current();
            String baseUri = explicitBaseUri != null ? explicitBaseUri : (c != null ? c.baseUri() : TransformRuntime.currentBaseUri());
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
                if (controller != null && !isDynamicEvaluation && !insideFunctionItem) {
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
        return evalStatic(node, store, vars, inScopeNamespaces, null);
    }

    public static Sequence evalStatic(XPathNode node, NodeStore store, Map<String, Sequence> vars, Map<String, String> inScopeNamespaces, String baseUri) {
        return eval(node, DynamicContext.ofStatic(store, vars, inScopeNamespaces, baseUri));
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
            case ArrayConstructorExpr(var items, var isCurly, _, _) -> XPathCollectionAndFilterEvaluator.evalArrayConstructor(items, isCurly, ctx);
            case ArrowExpr(var target, var functionCall, _, _) -> XPathFunctionEvaluator.evalArrow(target, functionCall, ctx);
            case BinaryExpr bin -> XPathOperatorEvaluator.evalBinary(bin, ctx);
            case CastExpr(var expr, var singleType, _, _) -> XPathOperatorEvaluator.evalCast(expr, singleType, ctx);
            case CastableExpr(var expr, var singleType, _, _) -> XPathOperatorEvaluator.evalCastable(expr, singleType, ctx);
            case ContextItemExpr _ -> evalContextItem(ctx);
            case DynamicFunctionCallExpr dynCall -> XPathHofEvaluator.evalDynamicFunctionCall(dynCall, ctx);
            case EmptySequenceExpr _ -> Sequence.empty();
            case FilterExpr(var expr, var predicates, _, _) -> XPathCollectionAndFilterEvaluator.evalFilter(expr, predicates, ctx);
            case ForExpr forExpr -> XPathFlworEvaluator.evalForExpr(forExpr, 0, ctx);
            case FunctionCallExpr fn -> XPathFunctionEvaluator.evalFunction(fn, ctx);
            case IfExpr(var condition, var thenExpr, var elseExpr, _, _) ->
                    XdmCoercion.effectiveBooleanValue(eval(condition, ctx)) ? eval(thenExpr, ctx) : eval(elseExpr, ctx);
            case InlineFunctionExpr inlineFn -> XPathHofEvaluator.evalInlineFunction(inlineFn, ctx);
            case InstanceOfExpr(var expr, var sequenceType, _, _) -> XPathOperatorEvaluator.evalInstanceOf(expr, sequenceType, ctx);
            case LetExpr letExpr -> XPathFlworEvaluator.evalLetExpr(letExpr, 0, ctx);
            case LiteralExpr(var value, _, _) -> value;
            case LookupExpr(var target, var keySpecifier, _, _) -> XPathCollectionAndFilterEvaluator.evaluateLookup(eval(target, ctx), keySpecifier, ctx);
            case MapConstructorExpr(var entries, _, _) -> XPathCollectionAndFilterEvaluator.evalMapConstructor(entries, ctx);
            case NamedFunctionRefExpr namedRef -> XPathHofEvaluator.evalNamedFunctionRef(namedRef, ctx);
            case PathExpr(var isAbsolute, var initExpr, var steps, _, _) -> XPathNodePathEvaluator.evalPath(isAbsolute, initExpr, steps, ctx);
            case QuantifiedExpr quantExpr -> XPathFlworEvaluator.evalQuantifiedExpr(quantExpr, 0, ctx);
            case SequenceConstructorExpr(var items, _, _) -> XPathCollectionAndFilterEvaluator.evalSequenceConstructor(items, ctx);
            case SimpleMapExpr(var left, var right, var isSlash, _, _) -> XPathCollectionAndFilterEvaluator.evalSimpleMap(left, right, isSlash, ctx);
            case StepExpr step -> XPathNodePathEvaluator.evalStepExpr(step, ctx);
            case TreatExpr(var expr, var sequenceType, _, _) -> XPathOperatorEvaluator.evalTreat(expr, sequenceType, ctx);
            case UnaryExpr(var op, var operand, _, _) -> XPathOperatorEvaluator.evalUnary(op, operand, ctx);
            case VariableRefExpr(var qname, var slotIndex, var loc, _) -> evalVariableRef(qname, slotIndex, loc, ctx);
            case WildcardExpr _ -> Sequence.empty();
        };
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
        if (TransientNodeRegistry.isSyntheticId(ctx.contextNode())) {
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
            if (val instanceof ErrorSequence es) {
                throw es.error();
            }
            if (val instanceof AbstractVariableSequence avs) {
                throw new XsltDynamicError("XTDE3052", "Cannot evaluate abstract variable: " + avs.name());
            }
            return val;
        }

        de.lyca.dagny.compiler.xslt.model.Stylesheet activeStylesheet = null;
        if (ctx.controller() != null && ctx.controller().getAttachment("stylesheet") instanceof de.lyca.dagny.compiler.xslt.model.Stylesheet ss) {
            activeStylesheet = ss;
        } else {
            activeStylesheet = XPathFunctionHelper.getCurrentStylesheet();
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

    static boolean isNumeric(AtomicType type) {
        return type == AtomicType.INTEGER || type == AtomicType.DECIMAL ||
               type == AtomicType.DOUBLE || type == AtomicType.FLOAT;
    }

    public static List<NodeItem> sortAndDeduplicateNodeItems(List<NodeItem> nodes) {
        return XPathOperatorEvaluator.sortAndDeduplicateNodeItems(nodes);
    }

    public static Sequence toDocumentOrderedNodeSequence(List<NodeItem> nodes) {
        return XPathOperatorEvaluator.toDocumentOrderedNodeSequence(nodes);
    }
}
