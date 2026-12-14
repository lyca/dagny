// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.accumulator.AccumulatorRuntime;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.AccumulatorDefinition;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.CopyNodeStoreHelper;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Runtime implementations for fn:copy-of and fn:snapshot functions.
 */
public final class NodeCopyAndSnapshotFunctions {
    private NodeCopyAndSnapshotFunctions() {}

    public static Sequence copyOf(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        List<Item> result = new ArrayList<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof NodeItem ni) {
                result.add(deepCopyNode(ni));
            } else if (item instanceof StreamedNodeItem sni) {
                result.add(copyStreamedNode(sni));
            } else {
                result.add(item);
            }
        }
        if (result.size() == 1) {
            return result.get(0);
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static NodeItem copyStreamedNode(StreamedNodeItem sni) {
        if (sni.nodeKind() == NodeKind.DOCUMENT) {
            return sni.materializeSubtree();
        }
        if (sni.nodeKind() == NodeKind.ELEMENT) {
            if (sni.streamContext() != null && sni.streamContext().cursor() != null
                    && sni.streamContext().cursor().getEventType() == javax.xml.stream.XMLStreamConstants.START_ELEMENT
                    && sni.streamContext().cursor().depth() == sni.depth()) {
                return sni.materializeSubtree();
            }
            FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder();
            int rootId = builder.startRootElement(sni.prefix(), sni.uri(), sni.localName());
            for (StreamedNodeItem attr : sni.attributes()) {
                builder.addAttribute(attr.prefix(), attr.uri(), attr.localName(), attr.stringValue());
            }
            builder.endElement();
            FlatNodeStore store = builder.build();
            return NodeItem.of(store, rootId);
        }
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder();
        int rootId;
        switch (sni.nodeKind()) {
            case NodeKind.ATTRIBUTE -> rootId = builder.addRootAttribute(sni.prefix(), sni.uri(), sni.localName(), sni.stringValue());
            case NodeKind.TEXT -> rootId = builder.addRootText(sni.stringValue());
            case NodeKind.COMMENT -> rootId = builder.addRootComment(sni.stringValue());
            case NodeKind.PROCESSING_INSTRUCTION -> rootId = builder.addRootProcessingInstruction(sni.localName(), sni.stringValue());
            default -> {
                return sni.materializeSubtree();
            }
        }
        FlatNodeStore store = builder.build();
        return NodeItem.of(store, rootId);
    }

    public static NodeItem deepCopyNode(NodeItem ni) {
        NodeStore src = ni.nodeStore();
        int srcId = ni.nodeId();
        byte kind = src.getNodeKind(srcId);

        Controller ctrl = Controller.current();
        Map<Integer, Integer> nodeMap = (ctrl != null && ctrl.hasAccumulatorValues(src)) ? new HashMap<>() : null;
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(src.getNamePool());
        int rootId;
        switch (kind) {
            case NodeKind.DOCUMENT -> {
                builder.startDocument();
                if (nodeMap != null) {
                    nodeMap.put(srcId, 0);
                }
                CopyNodeStoreHelper.copyChildrenToBuilder(src, srcId, builder, nodeMap, true);
                builder.endDocument();
                if (src.getDtdMetadata() != null) {
                    builder.setDtdMetadata(src.getDtdMetadata().copyEntitiesOnly());
                }
                FlatNodeStore store = builder.build();
                propagateAccumulators(ctrl, src, srcId, store, nodeMap);
                return NodeItem.of(store, 0);
            }
            case NodeKind.ELEMENT -> {
                rootId = CopyNodeStoreHelper.copyRootElementToBuilder(src, srcId, builder, nodeMap, true);
                FlatNodeStore store = builder.build();
                propagateAccumulators(ctrl, src, srcId, store, nodeMap);
                return NodeItem.of(store, rootId);
            }
            case NodeKind.ATTRIBUTE -> {
                rootId = builder.addRootAttribute(src.getNameCode(srcId), src.getRawValue(srcId));
                FlatNodeStore store = builder.build();
                return NodeItem.of(store, rootId);
            }
            case NodeKind.TEXT -> {
                rootId = builder.addRootText(src.getRawValue(srcId));
                if (nodeMap != null) {
                    nodeMap.put(srcId, rootId);
                }
                FlatNodeStore store = builder.build();
                propagateAccumulators(ctrl, src, srcId, store, nodeMap);
                return NodeItem.of(store, rootId);
            }
            case NodeKind.COMMENT -> {
                rootId = builder.addRootComment(src.getRawValue(srcId));
                if (nodeMap != null) {
                    nodeMap.put(srcId, rootId);
                }
                FlatNodeStore store = builder.build();
                propagateAccumulators(ctrl, src, srcId, store, nodeMap);
                return NodeItem.of(store, rootId);
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                int code = src.getNameCode(srcId);
                String target = src.getNamePool().getLocalName(code);
                rootId = builder.addRootProcessingInstruction(target, src.getRawValue(srcId));
                if (nodeMap != null) {
                    nodeMap.put(srcId, rootId);
                }
                FlatNodeStore store = builder.build();
                propagateAccumulators(ctrl, src, srcId, store, nodeMap);
                return NodeItem.of(store, rootId);
            }
            default -> {
                return ni;
            }
        }
    }

    public static Sequence snapshot(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        List<Item> result = new ArrayList<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof NodeItem ni) {
                result.add(snapshotNode(ni));
            } else if (item instanceof StreamedNodeItem sni) {
                result.add(sni.snapshot());
            } else {
                result.add(item);
            }
        }
        if (result.size() == 1) {
            return result.get(0);
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static NodeItem snapshotNode(NodeItem ni) {
        NodeStore src = ni.nodeStore();
        int srcId = ni.nodeId();
        byte kind = src.getNodeKind(srcId);
        if (kind == NodeKind.DOCUMENT) {
            return deepCopyNode(ni);
        }

        int[] ancestors = new int[16];
        int ancestorCount = 0;
        for (int p = src.getParent(srcId); p != -1 && p != NodeStore.NULL_NODE; p = src.getParent(p)) {
            if (ancestorCount == ancestors.length) {
                ancestors = Arrays.copyOf(ancestors, ancestors.length * 2);
            }
            ancestors[ancestorCount++] = p;
        }

        Controller ctrl = Controller.current();
        Map<Integer, Integer> nodeMap = (ctrl != null && ctrl.hasAccumulatorValues(src)) ? new HashMap<>() : null;
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(src.getNamePool());
        boolean hasDoc = false;
        int lastAncestorElemId = -1;
        for (int i = ancestorCount - 1; i >= 0; i--) {
            int a = ancestors[i];
            byte ak = src.getNodeKind(a);
            if (ak == NodeKind.DOCUMENT) {
                builder.startDocument();
                if (nodeMap != null) {
                    nodeMap.put(a, 0);
                }
                hasDoc = true;
            } else if (ak == NodeKind.ELEMENT) {
                int code = src.getNameCode(a);
                int aid = (builder.stackDepth() == 0 && !hasDoc)
                        ? builder.startRootElement(code)
                        : builder.startElement(code);
                lastAncestorElemId = aid;
                if (nodeMap != null) {
                    nodeMap.put(a, aid);
                }
                CopyNodeStoreHelper.copyDeclaredNamespaces(src, a, builder, aid);
                for (int at = src.getFirstAttribute(a); at != NodeStore.NULL_NODE; at = src.getNextAttribute(at)) {
                    if (at == srcId) {
                        continue;
                    }
                    int dstAttrId = builder.addAttribute(src.getNameCode(at), src.getRawValue(at));
                    if (nodeMap != null) {
                        nodeMap.put(at, dstAttrId);
                    }
                }
            }
        }

        int targetNodeId;
        if (kind == NodeKind.ELEMENT) {
            int code = src.getNameCode(srcId);
            targetNodeId = (builder.stackDepth() == 0 && !hasDoc)
                    ? builder.startRootElement(code)
                    : builder.startElement(code);
            if (nodeMap != null) {
                nodeMap.put(srcId, targetNodeId);
            }
            CopyNodeStoreHelper.copyDeclaredNamespaces(src, srcId, builder, targetNodeId);
            for (int at = src.getFirstAttribute(srcId); at != NodeStore.NULL_NODE; at = src.getNextAttribute(at)) {
                int dstAttrId = builder.addAttribute(src.getNameCode(at), src.getRawValue(at));
                if (nodeMap != null) {
                    nodeMap.put(at, dstAttrId);
                }
            }
            CopyNodeStoreHelper.copyChildrenToBuilder(src, srcId, builder, nodeMap, true);
            builder.endElement();
        } else if (kind == NodeKind.ATTRIBUTE) {
            int atc = src.getNameCode(srcId);
            targetNodeId = builder.stackDepth() > 0
                    ? builder.addAttribute(atc, src.getRawValue(srcId))
                    : builder.addRootAttribute(atc, src.getRawValue(srcId));
        } else if (kind == NodeKind.TEXT) {
            targetNodeId = builder.addText(src.getRawValue(srcId));
            if (nodeMap != null) {
                nodeMap.put(srcId, targetNodeId);
            }
        } else if (kind == NodeKind.COMMENT) {
            targetNodeId = builder.addComment(src.getRawValue(srcId));
            if (nodeMap != null) {
                nodeMap.put(srcId, targetNodeId);
            }
        } else if (kind == NodeKind.PROCESSING_INSTRUCTION) {
            targetNodeId = builder.addProcessingInstruction(src.getNameCode(srcId), src.getRawValue(srcId));
            if (nodeMap != null) {
                nodeMap.put(srcId, targetNodeId);
            }
        } else if (kind == NodeKind.NAMESPACE) {
            int code = src.getNameCode(srcId);
            String nsPrefix = src.getNamePool().getLocalName(code);
            if (nsPrefix == null) nsPrefix = "";
            String nsUri = src.getStringValue(srcId);
            if (ancestorCount == 0) {
                targetNodeId = builder.addRootNamespace(nsPrefix, nsUri);
            } else {
                int parentElemId = lastAncestorElemId;
                if (!"xml".equals(nsPrefix)) {
                    builder.addNamespaceDeclaration(parentElemId, nsPrefix, nsUri);
                }
                closeAncestors(src, ancestors, ancestorCount, builder);
                if (hasDoc && src.getDtdMetadata() != null) {
                    builder.setDtdMetadata(src.getDtdMetadata().copyEntitiesOnly());
                }
                FlatNodeStore store = builder.build();
                propagateAccumulators(ctrl, src, srcId, store, nodeMap);
                int[] foundNsId = { parentElemId };
                String targetPrefix = nsPrefix;
                store.iterateNamespaces(parentElemId, id -> {
                    String lp = store.getLocalName(id);
                    if (targetPrefix.equals(lp != null ? lp : "")) foundNsId[0] = id;
                });
                return NodeItem.of(store, foundNsId[0]);
            }
        } else {
            return ni;
        }

        closeAncestors(src, ancestors, ancestorCount, builder);
        if (hasDoc && src.getDtdMetadata() != null) {
            builder.setDtdMetadata(src.getDtdMetadata().copyEntitiesOnly());
        }
        FlatNodeStore store = builder.build();
        propagateAccumulators(ctrl, src, srcId, store, nodeMap);
        return NodeItem.of(store, targetNodeId);
    }

    private static void closeAncestors(NodeStore src, int[] ancestors, int ancestorCount, FlatNodeStoreBuilder builder) {
        for (int i = 0; i < ancestorCount; i++) {
            byte ak = src.getNodeKind(ancestors[i]);
            if (ak == NodeKind.ELEMENT) {
                builder.endElement();
            } else if (ak == NodeKind.DOCUMENT) {
                builder.endDocument();
            }
        }
    }

    private static void propagateAccumulators(Controller ctrl, NodeStore src, int srcId, FlatNodeStore dst, Map<Integer, Integer> nodeMap) {
        if (ctrl == null || src == null || dst == null) return;
        if (ctrl.hasApplicableAccumulators(src)) {
            ctrl.setApplicableAccumulators(dst, ctrl.getApplicableAccumulators(src));
        }
        if (nodeMap == null || nodeMap.isEmpty()) return;
        List<AccumulatorDefinition> accList = ctrl.currentAccumulators();
        if (accList != null && !accList.isEmpty()) {
            AccumulatorRuntime.preEvaluateApplicableAccumulators(ctrl, src, srcId);
            AccumulatorRuntime.copyAccumulatorValues(ctrl, src, dst, nodeMap);
        }
    }
}
