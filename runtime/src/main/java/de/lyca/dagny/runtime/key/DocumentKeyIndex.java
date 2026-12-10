// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.key;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.KeyDefinition;
import de.lyca.dagny.runtime.transform.XdmKeyIndex;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Lazy, iteratively constructed O(1) hash-bucket index per (Controller, NodeStore, keyName, bcMode)
 * backed by {@link XdmKeyIndex} with {@code nanEqualsNan = false} (XSLT 3.0 §16.3.2).
 */
final class DocumentKeyIndex {

    private static final class SubIndex {
        final Collation collation;
        final boolean composite;
        final XdmKeyIndex<IntBucket> index;

        SubIndex(Collation collation, boolean composite) {
            this.collation = collation;
            this.composite = composite;
            this.index = new XdmKeyIndex<>(collation, false);
        }
    }

    private final SubIndex[] subIndices;
    private boolean hasVirtualNs;

    private DocumentKeyIndex(SubIndex[] subIndices) {
        this.subIndices = subIndices;
    }

    static DocumentKeyIndex build(
            Controller ctrl,
            NodeStore store,
            int docRoot,
            List<KeyDefinition> matchingDefs,
            boolean bc) {
        int defCount = matchingDefs.size();
        KeyDefinition[] defs = matchingDefs.toArray(new KeyDefinition[defCount]);
        SubIndex[] defSubIndices = new SubIndex[defCount];
        List<SubIndex> uniqueSubs = new ArrayList<>(defCount);

        for (int i = 0; i < defCount; i++) {
            KeyDefinition kd = defs[i];
            Collation col = CollationRegistry.getCollation(kd.collation());
            boolean comp = kd.composite();
            SubIndex found = null;
            for (int j = 0; j < uniqueSubs.size(); j++) {
                SubIndex candidate = uniqueSubs.get(j);
                if (candidate.composite == comp && Objects.equals(candidate.collation, col)) {
                    found = candidate;
                    break;
                }
            }
            if (found == null) {
                found = new SubIndex(col, comp);
                uniqueSubs.add(found);
            }
            defSubIndices[i] = found;
        }

        DocumentKeyIndex built = new DocumentKeyIndex(uniqueSubs.toArray(new SubIndex[0]));
        built.populate(ctrl, store, docRoot, defs, defSubIndices, bc);
        return built;
    }

    private void populate(
            Controller ctrl,
            NodeStore store,
            int docRoot,
            KeyDefinition[] defs,
            SubIndex[] defSubIndices,
            boolean bc) {
        boolean checkNamespaces = mayMatchNamespace(defs);
        int docEnd = store.getSubtreeEnd(docRoot);
        for (int nodeId = docRoot; nodeId <= docEnd; nodeId++) {
            indexNode(ctrl, store, nodeId, defs, defSubIndices, bc);
            if (checkNamespaces && store.getNodeKind(nodeId) == NodeKind.ELEMENT) {
                store.iterateNamespaces(nodeId, nsNode -> indexNode(ctrl, store, nsNode, defs, defSubIndices, bc));
            }
        }
    }

    private void indexNode(
            Controller ctrl,
            NodeStore store,
            int nodeId,
            KeyDefinition[] defs,
            SubIndex[] defSubIndices,
            boolean bc) {
        for (int i = 0; i < defs.length; i++) {
            KeyDefinition def = defs[i];
            if (!def.matches(store, nodeId, ctrl)) {
                continue;
            }
            Sequence useSeq = def.evaluateUse(store, nodeId, ctrl);
            if (useSeq == null || useSeq.isEmpty()) {
                continue;
            }
            SubIndex sub = defSubIndices[i];
            Sequence atomized = XdmCoercion.atomize(useSeq);
            if (sub.composite) {
                Sequence keySeq = bc ? convertSequenceBc(atomized) : atomized;
                if (!bc && containsNaN(keySeq)) {
                    continue;
                }
                IntBucket bucket = sub.index.findOrComputeComposite(keySeq, _ -> new IntBucket());
                bucket.add(nodeId);
                if (NodeStore.isVirtualNamespace(nodeId)) {
                    hasVirtualNs = true;
                }
            } else {
                int count = atomized.size();
                for (int j = 0; j < count; j++) {
                    Item rawItem = atomized.itemAt(j);
                    Item keyItem = bc ? toBackwardsCompatibleString(rawItem) : rawItem;
                    if (!bc && keyItem instanceof NumericItem ni && NumericOperations.isNaN(ni)) {
                        continue;
                    }
                    IntBucket bucket = sub.index.findOrComputeSingle(keyItem, _ -> new IntBucket());
                    bucket.add(nodeId);
                    if (NodeStore.isVirtualNamespace(nodeId)) {
                        hasVirtualNs = true;
                    }
                }
            }
        }
    }

    NodeSequence lookup(NodeStore store, int docRoot, int topNode, Sequence keyValSeq, boolean bc) {
        Sequence atomized = XdmCoercion.atomize(keyValSeq);
        if (subIndices.length == 1) {
            SubIndex sub = subIndices[0];
            if (sub.composite) {
                Sequence searchSeq = bc ? convertSequenceBc(atomized) : atomized;
                if (!bc && containsNaN(searchSeq)) {
                    return NodeSequence.empty(store);
                }
                IntBucket bucket = sub.index.findComposite(searchSeq);
                return singleBucketResult(store, bucket, docRoot, topNode);
            }
            int count = atomized.size();
            if (count == 0) {
                return NodeSequence.empty(store);
            }
            if (count == 1) {
                Item keyItem = bc ? toBackwardsCompatibleString(atomized.itemAt(0)) : atomized.itemAt(0);
                if (!bc && keyItem instanceof NumericItem ni && NumericOperations.isNaN(ni)) {
                    return NodeSequence.empty(store);
                }
                return singleBucketResult(store, sub.index.findSingle(keyItem), docRoot, topNode);
            }
            List<IntBucket> hits = new ArrayList<>(count);
            collectSingleHits(sub, atomized, count, bc, hits);
            return IntBucket.toNodeSequence(store, hits, docRoot, topNode, hasVirtualNs);
        }

        List<IntBucket> hits = new ArrayList<>(subIndices.length * Math.max(1, atomized.size()));
        Sequence bcComposite = null;
        for (SubIndex sub : subIndices) {
            if (sub.composite) {
                Sequence searchSeq;
                if (bc) {
                    if (bcComposite == null) {
                        bcComposite = convertSequenceBc(atomized);
                    }
                    searchSeq = bcComposite;
                } else {
                    searchSeq = atomized;
                }
                if (bc || !containsNaN(searchSeq)) {
                    IntBucket bucket = sub.index.findComposite(searchSeq);
                    if (bucket != null && bucket.size() > 0) {
                        hits.add(bucket);
                    }
                }
            } else {
                collectSingleHits(sub, atomized, atomized.size(), bc, hits);
            }
        }
        return IntBucket.toNodeSequence(store, hits, docRoot, topNode, hasVirtualNs);
    }

    private NodeSequence singleBucketResult(NodeStore store, IntBucket bucket, int docRoot, int topNode) {
        if (bucket == null || bucket.size() == 0) {
            return NodeSequence.empty(store);
        }
        if (topNode == docRoot) {
            return NodeSequence.of(store, bucket.rawIds(), bucket.size());
        }
        int[] filtered = IntBucket.filterSubtree(store, bucket, topNode, hasVirtualNs);
        return NodeSequence.of(store, filtered, filtered.length);
    }

    private static void collectSingleHits(
            SubIndex sub,
            Sequence atomized,
            int count,
            boolean bc,
            List<IntBucket> hits) {
        for (int i = 0; i < count; i++) {
            Item keyItem = bc ? toBackwardsCompatibleString(atomized.itemAt(i)) : atomized.itemAt(i);
            if (!bc && keyItem instanceof NumericItem ni && NumericOperations.isNaN(ni)) {
                continue;
            }
            IntBucket bucket = sub.index.findSingle(keyItem);
            if (bucket != null && bucket.size() > 0) {
                hits.add(bucket);
            }
        }
    }

    private static boolean mayMatchNamespace(KeyDefinition[] defs) {
        for (KeyDefinition def : defs) {
            String m = def.match();
            if (m != null && m.contains("namespace")) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsNaN(Sequence seq) {
        for (int i = 0, len = seq.size(); i < len; i++) {
            if (seq.itemAt(i) instanceof NumericItem ni && NumericOperations.isNaN(ni)) {
                return true;
            }
        }
        return false;
    }

    private static Sequence convertSequenceBc(Sequence atomized) {
        int len = atomized.size();
        if (len == 0) {
            return Sequence.empty();
        }
        Item[] items = new Item[len];
        for (int i = 0; i < len; i++) {
            items[i] = toBackwardsCompatibleString(atomized.itemAt(i));
        }
        return Sequence.of(items);
    }

    private static StringValue toBackwardsCompatibleString(Item itm) {
        if (itm instanceof DoubleValue dv) {
            double d = dv.value();
            if (d == (long) d && !Double.isInfinite(d) && !Double.isNaN(d)) {
                return StringValue.of(Long.toString((long) d));
            }
        } else if (itm instanceof DecimalValue dec) {
            BigDecimal bd = dec.value();
            if (bd.remainder(BigDecimal.ONE).compareTo(BigDecimal.ZERO) == 0) {
                return StringValue.of(bd.toBigInteger().toString());
            }
        } else if (itm instanceof FloatValue fv) {
            float f = fv.value();
            if (f == (long) f && !Float.isInfinite(f) && !Float.isNaN(f)) {
                return StringValue.of(Long.toString((long) f));
            }
        }
        return StringValue.of(itm.stringValue());
    }
}
