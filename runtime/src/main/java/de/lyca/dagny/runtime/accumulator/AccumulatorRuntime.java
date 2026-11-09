package de.lyca.dagny.runtime.accumulator;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.AccumulatorDefinition;
import de.lyca.dagny.runtime.transform.AccumulatorValues;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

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
        if (contextItem instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem || (controller != null && controller.hasStreamContext())) {
            return controller != null && controller.hasStreamContext() ? controller.streamContext().getAccumulatorValue(accName, isAfter) : Sequence.empty();
        }
        if (contextItem instanceof NodeItem ni) {
            return getAccumulatorValue(controller, ni.nodeStore(), ni.nodeId(), accName, isAfter);
        }
        throw new XsltDynamicError("XTTE3360", "Context item is not a node for accumulator lookup");
    }

    public static Sequence getAccumulatorValue(Controller controller, NodeStore store, int contextNode, String accName, boolean isAfter) {
        if (controller != null && controller.hasStreamContext()) {
            return controller.streamContext().getAccumulatorValue(accName, isAfter);
        }
        if (store == null) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for accumulator lookup");
        }
        if (controller != null && contextNode >= 1_000_000_000) {
            Item synth = controller.getSyntheticItem(contextNode);
            if (synth instanceof NodeItem ni) {
                store = ni.nodeStore();
                contextNode = ni.nodeId();
            }
        }
        if (contextNode < 0) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for accumulator lookup");
        }
        byte kind = store.getNodeKind(contextNode);
        if (kind == NodeKind.ATTRIBUTE || kind == NodeKind.NAMESPACE) {
            throw new XsltDynamicError("XTTE3360", "Context item must not be an attribute or namespace node for accumulator lookup");
        }

        List<AccumulatorDefinition> accList = controller != null ? controller.currentAccumulators() : List.of();
        if (accList.isEmpty()) {
            throw new XsltDynamicError("XTDE3340", "No accumulators declared in stylesheet");
        }

        AccumulatorDefinition matchedDef = null;
        int maxPrec = -1;
        for (AccumulatorDefinition def : accList) {
            boolean matches = def.name().equals(accName) || def.qnameKey().equals(accName);
            if (!matches) {
                if (accName.contains(":")) {
                    String local = accName.substring(accName.indexOf(':') + 1);
                    if (def.name().equals(local) || def.qnameKey().endsWith("}" + local)) {
                        matches = true;
                    }
                } else if (def.name().contains(":")) {
                    String local = def.name().substring(def.name().indexOf(':') + 1);
                    if (local.equals(accName)) {
                        matches = true;
                    }
                }
            }
            if (matches) {
                if (matchedDef == null || def.importPrecedence() > maxPrec) {
                    matchedDef = def;
                    maxPrec = def.importPrecedence();
                }
            }
        }

        if (matchedDef == null) {
            throw new XsltDynamicError("XTDE3340", "Accumulator '" + accName + "' not found");
        }

        if (controller != null && controller.hasApplicableAccumulators(store)) {
            Set<String> applicable = controller.getApplicableAccumulators(store);
            boolean isApplicable = false;
            for (String app : applicable) {
                if (app.equals(matchedDef.name()) || app.equals(matchedDef.qnameKey())) {
                    isApplicable = true;
                    break;
                }
                if (matchedDef.name().endsWith("}" + app) || app.endsWith("}" + matchedDef.name())) {
                    isApplicable = true;
                    break;
                }
            }
            if (!isApplicable) {
                throw new XsltDynamicError("XTDE3362", "Accumulator '" + accName + "' is not applicable to this tree");
            }
        }

        if (controller != null) {
            String postDescentAcc = controller.currentlyEvaluatingPostDescentAccumulator();
            if (isAfter && postDescentAcc != null && (postDescentAcc.equals(matchedDef.name()) || postDescentAcc.equals(matchedDef.qnameKey()))) {
                throw new XsltDynamicError("XTDE3400", "Accumulator cannot invoke accumulator-after for itself during its own post-descent evaluation: " + accName);
            }

            AccumulatorValues cached = controller.getAccumulatorValues(store, matchedDef.qnameKey());
            if (cached != null) {
                if (isAfter && cached.after().containsKey(contextNode)) {
                    return cached.after().get(contextNode);
                }
                if (!isAfter && cached.before().containsKey(contextNode)) {
                    return cached.before().get(contextNode);
                }
            }

            if (controller.currentlyEvaluatingAccumulators().contains(matchedDef.qnameKey())) {
                throw new XsltDynamicError("XTDE3400", "Circular dependency detected for accumulator: " + accName);
            }

            controller.currentlyEvaluatingAccumulators().add(matchedDef.qnameKey());
        }

        try {
            Map<Integer, Sequence> before = new HashMap<>();
            Map<Integer, Sequence> after = new HashMap<>();
            AccumulatorValues av = new AccumulatorValues(before, after);
            if (controller != null) {
                controller.putAccumulatorValues(store, matchedDef.qnameKey(), av);
            }

            int docNode = store.getDocumentNode();
            int root = docNode >= 0 ? docNode : contextNode;
            while (store.getParent(root) >= 0) {
                root = store.getParent(root);
            }

            Sequence initialVal = matchedDef.evaluateInitialValue(store, root, controller);
            Sequence[] currentHolder = new Sequence[]{initialVal};
            traverseAccumulator(controller, store, root, matchedDef, currentHolder, before, after);

            Sequence res = isAfter ? after.get(contextNode) : before.get(contextNode);
            return res != null ? res : Sequence.empty();
        } finally {
            if (controller != null) {
                controller.currentlyEvaluatingAccumulators().remove(matchedDef.qnameKey());
            }
        }
    }

    private static void traverseAccumulator(Controller controller, NodeStore store, int node,
                                            AccumulatorDefinition def, Sequence[] currentHolder,
                                            Map<Integer, Sequence> before, Map<Integer, Sequence> after) {
        if (node < 0) return;

        // 1. Start-tag phase
        de.lyca.dagny.runtime.transform.TransformRuntime.enterTemporaryOutputState();
        try {
            currentHolder[0] = def.evaluateStartTag(store, node, currentHolder[0], controller);
        } finally {
            de.lyca.dagny.runtime.transform.TransformRuntime.exitTemporaryOutputState();
        }
        before.put(node, currentHolder[0]);

        // Per XSLT 3.0 §19.1: Attribute and namespace nodes are not visited during accumulator traversal.

        // 2. Children
        int child = store.getFirstChild(node);
        while (child != -1) {
            traverseAccumulator(controller, store, child, def, currentHolder, before, after);
            child = store.getNextSibling(child);
        }

        // 3. End-tag phase
        if (controller != null) {
            controller.setCurrentlyEvaluatingPostDescentAccumulator(def.name());
        }
        de.lyca.dagny.runtime.transform.TransformRuntime.enterTemporaryOutputState();
        try {
            currentHolder[0] = def.evaluateEndTag(store, node, currentHolder[0], controller);
        } finally {
            de.lyca.dagny.runtime.transform.TransformRuntime.exitTemporaryOutputState();
            if (controller != null) {
                controller.setCurrentlyEvaluatingPostDescentAccumulator(null);
            }
        }
        after.put(node, currentHolder[0]);
    }

    public static void preEvaluateApplicableAccumulators(Controller controller, NodeStore store, int contextNode) {
        if (controller == null || store == null) return;
        Set<String> applicable = controller.getApplicableAccumulators(store);
        if (applicable == null || applicable.isEmpty()) return;
        List<AccumulatorDefinition> accList = controller.currentAccumulators();
        if (accList == null || accList.isEmpty()) return;
        for (AccumulatorDefinition def : accList) {
            boolean isApplicable = false;
            for (String app : applicable) {
                if ("#all".equals(app) || app.equals(def.name()) || app.equals(def.qnameKey())
                        || def.name().endsWith("}" + app) || app.endsWith("}" + def.name())) {
                    isApplicable = true;
                    break;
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
        for (Map.Entry<String, AccumulatorValues> entry : srcMap.entrySet()) {
            String qname = entry.getKey();
            AccumulatorValues srcAv = entry.getValue();
            Map<Integer, Sequence> dstBefore = new HashMap<>();
            Map<Integer, Sequence> dstAfter = new HashMap<>();
            for (Map.Entry<Integer, Integer> mapEntry : nodeMap.entrySet()) {
                int srcId = mapEntry.getKey();
                int dstId = mapEntry.getValue();
                Sequence b = srcAv.before().get(srcId);
                if (b != null) {
                    dstBefore.put(dstId, b);
                }
                Sequence a = srcAv.after().get(srcId);
                if (a != null) {
                    dstAfter.put(dstId, a);
                }
            }
            controller.putAccumulatorValues(dstStore, qname, new AccumulatorValues(dstBefore, dstAfter));
        }
    }
}
