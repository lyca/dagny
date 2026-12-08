// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.CopyRuntime;
import de.lyca.dagny.runtime.transform.DocumentRuntime;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ComplexContentProcessor {

    private ComplexContentProcessor() {
    }

    static Sequence toMergedSequence(List<Item> capturedItems) {
        if (capturedItems.isEmpty()) {
            return Sequence.empty();
        }
        List<Item> merged = new ArrayList<>(capturedItems.size());
        StringBuilder pendingText = null;
        for (Item itm : capturedItems) {
            if (itm instanceof NodeItem ni && ni.nodeKind() == NodeKind.TEXT) {
                CharSequence val = ni.nodeStore().getRawValue(ni.nodeId());
                if (val != null && val.length() > 0) {
                    if (pendingText == null) pendingText = new StringBuilder();
                    pendingText.append(val);
                }
            } else {
                if (pendingText != null && pendingText.length() > 0) {
                    merged.add(createSyntheticTextNode(pendingText.toString()));
                    pendingText = null;
                }
                merged.add(itm);
            }
        }
        if (pendingText != null && pendingText.length() > 0) {
            merged.add(createSyntheticTextNode(pendingText.toString()));
        }
        return Sequence.of(merged.toArray(Item[]::new));
    }

    static NodeItem constructComplexContentDocument(List<Item> capturedItems, DtdMetadata capturedDtdMetadata) {
        DtdMetadata docDtd = capturedDtdMetadata;
        if (docDtd == null) {
            for (Item raw : capturedItems) {
                if (raw instanceof NodeItem ni && ni.nodeKind() == NodeKind.DOCUMENT) {
                    DtdMetadata m = ni.nodeStore().getDtdMetadata();
                    if (m != null && m.hasUnparsedEntities()) {
                        docDtd = m.copyEntitiesOnly();
                        break;
                    }
                }
            }
        }
        List<Item> processed = processComplexContentItems(capturedItems, true);
        FlatNodeStoreBuilder b = FlatNodeStore.builder(resolveNamePool());
        String curBase = DocumentRuntime.currentBaseUri(Controller.current());
        if (curBase != null) {
            b.setBaseUri(curBase);
        }
        b.startDocument();
        for (Item itm : processed) {
            if (itm instanceof NodeItem ni) {
                CopyRuntime.copyNodeToBuilder(ni.nodeStore(), ni.nodeId(), b);
            } else {
                b.addText(itm.stringValue());
            }
        }
        b.endDocument();
        if (docDtd != null) {
            b.setDtdMetadata(docDtd.copyEntitiesOnly());
        }
        FlatNodeStore store = b.build();
        return NodeItem.of(store, store.getDocumentNode());
    }

    static void emitComplexContent(List<Item> capturedItems, XmlSerializer target) {
        List<Item> processed = processComplexContentItems(capturedItems, false);
        for (Item itm : processed) {
            emitComplexItemToTarget(itm, target);
        }
    }

    static void emitComplexItemToTarget(Item itm, XmlSerializer target) {
        if (itm instanceof NodeItem ni) {
            byte kind = ni.nodeKind();
            switch (kind) {
                case NodeKind.ATTRIBUTE -> {
                    String aPrefix = ni.prefix();
                    String aLocal = ni.localName();
                    String aUri = ni.uri();
                    if (aUri != null && !aUri.isEmpty() && !"xml".equals(aPrefix)) {
                        if (aPrefix == null || aPrefix.isEmpty()) {
                            aPrefix = target.generateInventedPrefix("ns");
                        } else {
                            String existingUri = target.getInScopeUri(aPrefix);
                            if (existingUri != null && !existingUri.equals(aUri)) {
                                aPrefix = target.generateInventedPrefix(aPrefix);
                            }
                        }
                        target.namespace(aPrefix, aUri);
                    }
                    String aName = (aPrefix != null && !aPrefix.isEmpty()) ? aPrefix + ":" + aLocal : aLocal;
                    target.attribute(aName, ni.stringValue());
                }
                case NodeKind.NAMESPACE -> target.namespace(namespacePrefix(ni), ni.stringValue());
                case NodeKind.TEXT -> target.characters(ni.stringValue(), false);
                case NodeKind.COMMENT -> target.comment(ni.stringValue());
                case NodeKind.PROCESSING_INSTRUCTION -> target.processingInstruction(ni.localName(), ni.stringValue());
                default -> CopyRuntime.serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), target);
            }
        } else {
            target.item(itm);
        }
    }

    static String namespacePrefix(NodeItem ni) {
        String local = ni.localName();
        if (local != null && !local.isEmpty()) {
            return local;
        }
        String prefix = ni.prefix();
        return prefix != null ? prefix : "";
    }

    static List<Item> processComplexContentItems(List<Item> rawItems, boolean isDocument) {
        if (rawItems == null || rawItems.isEmpty()) {
            return Collections.emptyList();
        }

        // Step 2: Recursively flatten arrays
        List<Item> step2Items = new ArrayList<>(rawItems.size());
        for (Item itm : rawItems) {
            if (itm instanceof ArrayItem arr) {
                flattenArray(arr, step2Items);
            } else {
                step2Items.add(itm);
            }
        }

        // Step 3 & 4: Convert atomic values to strings and merge consecutive atomics with " "
        List<Object> step4Objects = new ArrayList<>(step2Items.size());
        StringBuilder atomicRun = null;

        for (Item itm : step2Items) {
            if (itm instanceof AtomicItem ai) {
                if (atomicRun == null) {
                    atomicRun = new StringBuilder();
                } else {
                    atomicRun.append(' ');
                }
                atomicRun.append(ai.stringValue());
            } else if (itm instanceof StringValue sv && !(itm instanceof NodeItem)) {
                if (atomicRun == null) {
                    atomicRun = new StringBuilder();
                } else {
                    atomicRun.append(' ');
                }
                atomicRun.append(sv.stringValue());
            } else {
                if (atomicRun != null) {
                    step4Objects.add(atomicRun.toString());
                    atomicRun = null;
                }
                step4Objects.add(itm);
            }
        }
        if (atomicRun != null) {
            step4Objects.add(atomicRun.toString());
        }

        // Step 5, 6 & 7: Expand document nodes, drop zero-length text, and merge adjacent text nodes
        List<Item> step7Items = new ArrayList<>(step4Objects.size());
        StringBuilder pendingText = null;

        for (Object obj : step4Objects) {
            if (obj instanceof String s) {
                if (!s.isEmpty()) {
                    if (pendingText == null) pendingText = new StringBuilder();
                    pendingText.append(s);
                }
            } else if (obj instanceof NodeItem ni) {
                byte kind = ni.nodeKind();
                if (kind == NodeKind.DOCUMENT) {
                    NodeStore store = ni.nodeStore();
                    for (int c = store.getFirstChild(ni.nodeId()); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
                        if (store.getNodeKind(c) == NodeKind.TEXT) {
                            CharSequence val = store.getRawValue(c);
                            if (val != null && val.length() > 0) {
                                if (pendingText == null) pendingText = new StringBuilder();
                                pendingText.append(val);
                            }
                        } else {
                            if (pendingText != null && pendingText.length() > 0) {
                                step7Items.add(createSyntheticTextNode(pendingText.toString()));
                                pendingText.setLength(0);
                            }
                            step7Items.add(NodeItem.of(store, c));
                        }
                    }
                } else if (kind == NodeKind.TEXT) {
                    CharSequence val = ni.nodeStore().getRawValue(ni.nodeId());
                    if (val != null && val.length() > 0) {
                        if (pendingText == null) pendingText = new StringBuilder();
                        pendingText.append(val);
                    }
                } else {
                    if (pendingText != null && pendingText.length() > 0) {
                        step7Items.add(createSyntheticTextNode(pendingText.toString()));
                        pendingText.setLength(0);
                    }
                    step7Items.add(ni);
                }
            } else {
                if (pendingText != null && pendingText.length() > 0) {
                    step7Items.add(createSyntheticTextNode(pendingText.toString()));
                    pendingText.setLength(0);
                }
                step7Items.add((Item) obj);
            }
        }
        if (pendingText != null && pendingText.length() > 0) {
            step7Items.add(createSyntheticTextNode(pendingText.toString()));
        }

        // Step 8: Error checks (XTDE0410, XTDE0420, XTDE0450)
        boolean seenChild = false;
        for (Item itm : step7Items) {
            if (itm instanceof NodeItem ni) {
                byte kind = ni.nodeKind();
                if (kind == NodeKind.ATTRIBUTE || kind == NodeKind.NAMESPACE) {
                    if (isDocument) {
                        throw new DynamicError("XTDE0420", "Cannot create attribute or namespace node as child of a document node");
                    }
                    if (seenChild) {
                        throw new DynamicError("XTDE0410", "Cannot add attribute or namespace node after children have been written");
                    }
                } else {
                    seenChild = true;
                }
            } else if (itm instanceof FunctionItem || itm instanceof MapItem) {
                throw new DynamicError("XTDE0450", "Cannot copy a function or map item into complex content");
            } else {
                seenChild = true;
            }
        }

        // Step 9 & 10: Deduplicate namespaces and attributes
        List<Item> nonAttrNs = new ArrayList<>();
        Map<String, Item> attributesByQName = new LinkedHashMap<>();
        Map<String, Item> namespacesByPrefix = new LinkedHashMap<>();
        for (Item itm : step7Items) {
            if (itm instanceof NodeItem ni) {
                if (ni.nodeKind() == NodeKind.ATTRIBUTE) {
                    attributesByQName.put(ni.qName(), itm);
                } else if (ni.nodeKind() == NodeKind.NAMESPACE) {
                    namespacesByPrefix.put(namespacePrefix(ni), itm);
                } else {
                    nonAttrNs.add(itm);
                }
            } else {
                nonAttrNs.add(itm);
            }
        }

        List<Item> result = new ArrayList<>(namespacesByPrefix.size() + attributesByQName.size() + nonAttrNs.size());
        result.addAll(namespacesByPrefix.values());
        result.addAll(attributesByQName.values());
        result.addAll(nonAttrNs);
        return result;
    }

    private static void flattenArray(ArrayItem arr, List<Item> target) {
        for (int i = 0; i < arr.size(); i++) {
            Sequence member = arr.get(i);
            if (member != null) {
                SequenceIterator it = member.iterate();
                while (it.hasNext()) {
                    Item m = it.next();
                    if (m instanceof ArrayItem nested) {
                        flattenArray(nested, target);
                    } else {
                        target.add(m);
                    }
                }
            }
        }
    }

    static NodeItem createSyntheticTextNode(String text) {
        FlatNodeStore s = FlatNodeStore.singleRootNode(resolveNamePool(), NodeKind.TEXT, NamePool.NULL_NAME, text);
        return NodeItem.of(s, 0);
    }

    static NamePool resolveNamePool() {
        Controller ctrl = Controller.current();
        return ctrl != null ? ctrl.namePool() : NamePool.getDefault();
    }
}
