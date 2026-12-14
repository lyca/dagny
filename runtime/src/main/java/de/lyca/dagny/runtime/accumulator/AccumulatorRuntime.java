// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.accumulator;

import de.lyca.dagny.runtime.transform.TransientNodeRegistry;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.AccumulatorDefinition;
import de.lyca.dagny.runtime.transform.AccumulatorValues;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Runtime execution and tree traversal logic for accumulators (xsl:accumulator, accumulator-before, accumulator-after).
 */
public final class AccumulatorRuntime {

    private AccumulatorRuntime() {}

    public static void registerStylesheetAccumulators(String className, List<? extends AccumulatorDefinition> accumulators) {
        // No-op: accumulators are encapsulated in Executable
    }

    public static void initStylesheetAccumulators(String className) {
        initStylesheetAccumulators(className, Controller.current());
    }

    public static void initStylesheetAccumulators(String className, Controller ctrl) {
        if (ctrl == null) return;
        if (ctrl.getExecutable() != null && !ctrl.getExecutable().accumulators().isEmpty()) {
            ctrl.setCurrentAccumulators(new java.util.ArrayList<>(ctrl.getExecutable().accumulators().values()));
        }
    }

    public static void unregisterStylesheet(String className) {
        // No-op: per-stylesheet metadata is garbage collected with Executable/HiddenClass
    }

    public static void clearAll() {
        // No-op
    }

    public static Sequence evaluateAccumulator(NodeStore store, int contextNode, String accName, boolean isAfter) {
        return getAccumulatorValue(Controller.current(), store, contextNode, accName, isAfter);
    }

    public static Sequence evaluateAccumulator(Controller controller, NodeStore store, int contextNode, String accName, boolean isAfter) {
        return getAccumulatorValue(controller, store, contextNode, accName, isAfter);
    }

    public static Sequence getAccumulatorValue(NodeStore store, int contextNode, String accName, boolean isAfter) {
        return getAccumulatorValue(Controller.current(), store, contextNode, accName, isAfter);
    }

    public static Sequence getAccumulatorValue(Controller controller, Item contextItem, String accName, boolean isAfter) {
        if (contextItem instanceof NodeItem ni) {
            return getAccumulatorValue(controller, ni.nodeStore(), ni.nodeId(), accName, isAfter);
        }
        if (contextItem instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem || (controller != null && controller.hasStreamContext())) {
            return controller != null && controller.hasStreamContext() ? controller.streamContext().getAccumulatorValue(accName, isAfter) : Sequence.empty();
        }
        throw new TypeError("XTTE3360", "Context item is not a node for accumulator lookup");
    }

    public static Sequence getAccumulatorValue(Controller controller, NodeStore store, int contextNode, String accName, boolean isAfter) {
        if (controller != null && TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item synth = controller.getSyntheticItem(contextNode);
            if (synth instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem) {
                return controller.hasStreamContext() ? controller.streamContext().getAccumulatorValue(accName, isAfter) : Sequence.empty();
            }
            if (synth instanceof NodeItem ni) {
                store = ni.nodeStore();
                contextNode = ni.nodeId();
            }
        }
        if ((store == null || contextNode < 0) && controller != null && controller.hasStreamContext()) {
            return controller.streamContext().getAccumulatorValue(accName, isAfter);
        }
        if (store == null || contextNode < 0) {
            throw new DynamicError("XPDY0002", "Context item is absent for accumulator lookup");
        }
        byte kind = store.getNodeKind(contextNode);
        if (kind == NodeKind.ATTRIBUTE || kind == NodeKind.NAMESPACE) {
            throw new TypeError("XTTE3360", "Context item must not be an attribute or namespace node for accumulator lookup");
        }

        List<AccumulatorDefinition> accList = controller != null ? controller.currentAccumulators() : List.of();
        if (accList.isEmpty()) {
            throw new DynamicError("XTDE3340", "No accumulators declared in stylesheet");
        }

        AccumulatorDefinition matchedDef = null;
        int maxPrec = -1;
        for (AccumulatorDefinition def : accList) {
            if (matchesAccDef(def, accName)) {
                if (matchedDef == null || def.importPrecedence() > maxPrec) {
                    matchedDef = def;
                    maxPrec = def.importPrecedence();
                }
            }
        }

        if (matchedDef == null) {
            throw new DynamicError("XTDE3340", "Accumulator '" + accName + "' not found");
        }

        if (controller != null && controller.hasApplicableAccumulators(store)) {
            Set<String> applicable = controller.getApplicableAccumulators(store);
            boolean isApplicable = false;
            for (String app : applicable) {
                if ("#all".equals(app) || matchesAccDef(matchedDef, app)) {
                    isApplicable = true;
                    break;
                }
            }
            if (!isApplicable) {
                throw new DynamicError("XTDE3362", "Accumulator '" + accName + "' is not applicable to this tree");
            }
        }

        String accCacheKey = System.identityHashCode(matchedDef) + "#" + matchedDef.qnameKey();
        if (controller != null) {
            String postDescentAcc = controller.currentlyEvaluatingPostDescentAccumulator();
            if (isAfter && postDescentAcc != null && (postDescentAcc.equals(accCacheKey) || postDescentAcc.equals(matchedDef.name()) || postDescentAcc.equals(matchedDef.qnameKey()))) {
                throw new DynamicError("XTDE3400", "Accumulator cannot invoke accumulator-after for itself during its own post-descent evaluation: " + accName);
            }

            AccumulatorValues cached = controller.getAccumulatorValues(store, accCacheKey);
            if (cached != null) {
                Sequence hit = isAfter ? cached.getAfter(contextNode) : cached.getBefore(contextNode);
                if (hit != null) {
                    return hit;
                }
            }

            if (controller.currentlyEvaluatingAccumulators().contains(accCacheKey)) {
                throw new DynamicError("XTDE3400", "Circular dependency detected for accumulator: " + accName);
            }

            controller.currentlyEvaluatingAccumulators().add(accCacheKey);
        }

        try {
            AccumulatorValues av = new AccumulatorValues(store.nodeCount());
            if (controller != null) {
                controller.putAccumulatorValues(store, accCacheKey, av);
            }

            int docNode = store.getDocumentNode();
            int root = docNode >= 0 ? docNode : contextNode;
            while (store.getParent(root) >= 0) {
                root = store.getParent(root);
            }

            Sequence initialVal = matchedDef.evaluateInitialValue(store, root, controller);
            traverseAccumulator(controller, store, root, matchedDef, initialVal, accCacheKey, av);

            Sequence res = isAfter ? av.getAfter(contextNode) : av.getBefore(contextNode);
            return res != null ? res : Sequence.empty();
        } finally {
            if (controller != null) {
                controller.currentlyEvaluatingAccumulators().remove(accCacheKey);
            }
        }
    }

    private static boolean matchesAccDef(AccumulatorDefinition def, String token) {
        if (token == null) return false;
        if (def.name().equals(token) || def.qnameKey().equals(token)) {
            return true;
        }
        if (def.name().endsWith("}" + token) || token.endsWith("}" + def.name())) {
            return true;
        }
        if (token.contains(":")) {
            String local = token.substring(token.indexOf(':') + 1);
            if (def.name().equals(local) || def.qnameKey().endsWith("}" + local)) {
                return true;
            }
            if (def.name().contains(":")) {
                String defLocal = def.name().substring(def.name().indexOf(':') + 1);
                if (defLocal.equals(local)) {
                    return true;
                }
            }
        } else if (def.name().contains(":")) {
            String local = def.name().substring(def.name().indexOf(':') + 1);
            if (local.equals(token)) {
                return true;
            }
        }
        return false;
    }

    private static void traverseAccumulator(Controller controller, NodeStore store, int root,
                                            AccumulatorDefinition def, Sequence initialVal,
                                            String postDescentKey, AccumulatorValues values) {
        if (root < 0) return;

        Sequence current = initialVal != null ? initialVal : Sequence.empty();

        // 1. Root start-tag phase
        current = evaluateStartTag(controller, store, root, def, current);
        values.setBefore(root, current);

        // Per XSLT 3.0 §19.1: Attribute and namespace nodes are not visited during accumulator traversal.
        int rootFirstChild = store.getFirstChild(root);
        if (rootFirstChild < 0) {
            current = evaluateEndTag(controller, store, root, def, current, postDescentKey);
            values.setAfter(root, current);
            return;
        }

        int[] nodeStack = new int[64];
        int[] nextChildStack = new int[64];
        int sp = 0;
        nodeStack[sp] = root;
        nextChildStack[sp] = rootFirstChild;
        sp++;

        while (sp > 0) {
            int top = sp - 1;
            int child = nextChildStack[top];
            if (child >= 0) {
                nextChildStack[top] = store.getNextSibling(child);

                // Start-tag phase
                current = evaluateStartTag(controller, store, child, def, current);
                values.setBefore(child, current);

                int firstGrandChild = store.getFirstChild(child);
                if (firstGrandChild >= 0) {
                    if (sp == nodeStack.length) {
                        int newLen = nodeStack.length << 1;
                        nodeStack = Arrays.copyOf(nodeStack, newLen);
                        nextChildStack = Arrays.copyOf(nextChildStack, newLen);
                    }
                    nodeStack[sp] = child;
                    nextChildStack[sp] = firstGrandChild;
                    sp++;
                } else {
                    // Leaf node: run end-tag phase immediately without stack push/pop
                    current = evaluateEndTag(controller, store, child, def, current, postDescentKey);
                    values.setAfter(child, current);
                }
            } else {
                // End-tag phase after all children have been traversed
                int finishedNode = nodeStack[top];
                sp--;
                current = evaluateEndTag(controller, store, finishedNode, def, current, postDescentKey);
                values.setAfter(finishedNode, current);
            }
        }
    }

    private static Sequence evaluateStartTag(Controller controller, NodeStore store, int node,
                                             AccumulatorDefinition def, Sequence current) {
        if (controller != null) {
            controller.enterTemporaryOutputState();
        } else {
            TransformRuntime.enterTemporaryOutputState();
        }
        try {
            Sequence next = def.evaluateStartTag(store, node, current, controller);
            return next != null ? next : Sequence.empty();
        } finally {
            if (controller != null) {
                controller.exitTemporaryOutputState();
            } else {
                TransformRuntime.exitTemporaryOutputState();
            }
        }
    }

    private static Sequence evaluateEndTag(Controller controller, NodeStore store, int node,
                                           AccumulatorDefinition def, Sequence current,
                                           String postDescentKey) {
        String prevPostDescent = null;
        if (controller != null) {
            prevPostDescent = controller.currentlyEvaluatingPostDescentAccumulator();
            controller.setCurrentlyEvaluatingPostDescentAccumulator(postDescentKey);
            controller.enterTemporaryOutputState();
        } else {
            TransformRuntime.enterTemporaryOutputState();
        }
        try {
            Sequence next = def.evaluateEndTag(store, node, current, controller);
            return next != null ? next : Sequence.empty();
        } finally {
            if (controller != null) {
                controller.exitTemporaryOutputState();
                controller.setCurrentlyEvaluatingPostDescentAccumulator(prevPostDescent);
            } else {
                TransformRuntime.exitTemporaryOutputState();
            }
        }
    }

    public static void preEvaluateApplicableAccumulators(Controller controller, NodeStore store, int contextNode) {
        if (controller == null || store == null) return;
        boolean hasFilter = controller.hasApplicableAccumulators(store);
        Set<String> applicable = hasFilter ? controller.getApplicableAccumulators(store) : null;
        if (hasFilter && (applicable == null || applicable.isEmpty())) return;
        List<AccumulatorDefinition> accList = controller.currentAccumulators();
        if (accList == null || accList.isEmpty()) return;
        for (AccumulatorDefinition def : accList) {
            boolean isApplicable = !hasFilter;
            if (hasFilter) {
                for (String app : applicable) {
                    if ("#all".equals(app) || matchesAccDef(def, app)) {
                        isApplicable = true;
                        break;
                    }
                }
            }
            if (isApplicable) {
                getAccumulatorValue(controller, store, contextNode, def.qnameKey(), false);
            }
        }
    }

    public static void copyAccumulatorValues(Controller controller, NodeStore srcStore, NodeStore dstStore, Map<Integer, Integer> nodeMap) {
        if (controller == null || srcStore == null || dstStore == null || nodeMap == null || nodeMap.isEmpty()) return;
        Map<String, AccumulatorValues> srcMap = controller.getAllAccumulatorValues(srcStore);
        if (srcMap == null || srcMap.isEmpty()) return;
        int dstNodeCount = dstStore.nodeCount();
        for (Map.Entry<String, AccumulatorValues> entry : srcMap.entrySet()) {
            String qname = entry.getKey();
            AccumulatorValues srcAv = entry.getValue();
            AccumulatorValues dstAv = new AccumulatorValues(dstNodeCount);
            for (Map.Entry<Integer, Integer> mapEntry : nodeMap.entrySet()) {
                int srcId = mapEntry.getKey();
                int dstId = mapEntry.getValue();
                Sequence b = srcAv.getBefore(srcId);
                if (b != null) {
                    dstAv.setBefore(dstId, b);
                }
                Sequence a = srcAv.getAfter(srcId);
                if (a != null) {
                    dstAv.setAfter(dstId, a);
                }
            }
            controller.putAccumulatorValues(dstStore, qname, dstAv);
        }
    }
}
