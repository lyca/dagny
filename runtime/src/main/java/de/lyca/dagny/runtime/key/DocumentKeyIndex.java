// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.key;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.KeyDefinition;
import de.lyca.dagny.runtime.transform.TransformRuntime;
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
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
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

        SubIndex(Collation collation, boolean composite, int expectedEntries) {
            this.collation = collation;
            this.composite = composite;
            this.index = new XdmKeyIndex<>(collation, false, false, expectedEntries);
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

        int docEnd = store.getSubtreeEnd(docRoot);
        int subtreeNodes = Math.max(1, docEnd - docRoot + 1);
        int expectedEntries = Math.min(4096, Math.max(32, subtreeNodes >>> 3));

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
                found = new SubIndex(col, comp, expectedEntries);
                uniqueSubs.add(found);
            }
            defSubIndices[i] = found;
        }

        DocumentKeyIndex built = new DocumentKeyIndex(uniqueSubs.toArray(new SubIndex[0]));
        built.populate(ctrl, store, docRoot, docEnd, defs, defSubIndices, bc);
        return built;
    }

    private static final class PreparedDef {
        final KeyDefinition def;
        final SubIndex sub;
        final byte targetKind;
        final boolean hasNameFilter;
        final int targetFp;
        final boolean simpleMatch;
        final int patternIdx;
        final boolean simpleUseAttr;
        final int useAttrFp;
        final int useBodyIdx;
        final int useXPathIdx;
        final boolean impossible;

        PreparedDef(
                KeyDefinition def,
                SubIndex sub,
                CompiledStylesheet compiled,
                NamePool namePool) {
            this.def = def;
            this.sub = sub;
            byte kind = def.targetNodeKind();
            this.targetKind = kind;

            String targetLocal = def.targetLocalName();
            boolean nameFilter = namePool != null
                    && targetLocal != null
                    && (kind == NodeKind.ELEMENT || kind == NodeKind.ATTRIBUTE);
            int fp = nameFilter ? namePool.findFingerprint(def.targetNameUri(), targetLocal) : -1;
            boolean imp = nameFilter && fp < 0;

            String useAttrLocal = def.simpleUseAttributeLocalName();
            boolean useAttr = namePool != null && useAttrLocal != null;
            int attrFp = useAttr ? namePool.findFingerprint(def.simpleUseAttributeUri(), useAttrLocal) : -1;
            if (useAttr && attrFp < 0) {
                imp = true;
            }

            this.hasNameFilter = nameFilter;
            this.targetFp = fp;
            this.impossible = imp;
            this.simpleMatch = !imp && nameFilter && def.isSimpleNameMatch();
            this.patternIdx = (!imp && !this.simpleMatch && compiled != null)
                    ? def.resolveCompiledPatternIndex(compiled)
                    : -1;
            this.simpleUseAttr = !imp && useAttr;
            this.useAttrFp = attrFp;
            this.useBodyIdx = (!imp && !this.simpleUseAttr && compiled != null)
                    ? def.resolveCompiledUseBodyIndex(compiled)
                    : -1;
            this.useXPathIdx = (!imp && !this.simpleUseAttr && this.useBodyIdx < 0 && compiled != null)
                    ? def.resolveCompiledUseXPathIndex(compiled)
                    : -1;
        }
    }

    private void populate(
            Controller ctrl,
            NodeStore store,
            int docRoot,
            int docEnd,
            KeyDefinition[] defs,
            SubIndex[] defSubIndices,
            boolean bc) {
        Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
        CompiledStylesheet compiled = resolveCompiledStylesheet(effCtrl);
        NamePool namePool = store.getNamePool();

        PreparedDef[] active = new PreparedDef[defs.length];
        int activeCount = 0;
        boolean checkNamespaces = false;
        for (int i = 0; i < defs.length; i++) {
            PreparedDef pd = new PreparedDef(defs[i], defSubIndices[i], compiled, namePool);
            if (!pd.impossible) {
                active[activeCount++] = pd;
                if (!checkNamespaces && defs[i].mayMatchNamespaceNode()) {
                    checkNamespaces = true;
                }
            }
        }
        if (activeCount == 0) {
            return;
        }

        if (activeCount == 1 && !checkNamespaces) {
            populateSingleDef(effCtrl, compiled, store, docRoot, docEnd, active[0], bc);
            return;
        }

        for (int nodeId = docRoot; nodeId <= docEnd; nodeId++) {
            byte kind = store.getNodeKind(nodeId);
            indexNodePrepared(effCtrl, compiled, store, nodeId, kind, active, activeCount, bc);
            if (checkNamespaces && kind == NodeKind.ELEMENT) {
                int count = activeCount;
                store.iterateNamespaces(nodeId, nsNode ->
                        indexNodePrepared(effCtrl, compiled, store, nsNode, NodeKind.NAMESPACE, active, count, bc));
            }
        }
    }

    private void populateSingleDef(
            Controller effCtrl,
            CompiledStylesheet compiled,
            NodeStore store,
            int docRoot,
            int docEnd,
            PreparedDef pd,
            boolean bc) {
        byte targetKind = pd.targetKind;
        boolean hasNameFilter = pd.hasNameFilter;
        int targetFp = pd.targetFp;
        SubIndex sub = pd.sub;

        if (pd.simpleMatch && pd.simpleUseAttr && targetKind == NodeKind.ELEMENT) {
            int useAttrFp = pd.useAttrFp;
            boolean composite = sub.composite;
            NamePool namePool = store.getNamePool();
            int cachedElemMatchNc = NamePool.NULL_NAME;
            int cachedElemMissNc = NamePool.NULL_NAME;
            int cachedAttrMatchNc = NamePool.NULL_NAME;
            int cachedAttrMissNc = NamePool.NULL_NAME;
            for (int nodeId = docRoot; nodeId <= docEnd; nodeId++) {
                if (store.getNodeKind(nodeId) != NodeKind.ELEMENT) {
                    continue;
                }
                int nc = store.getNameCode(nodeId);
                if (nc != cachedElemMatchNc) {
                    if (nc == cachedElemMissNc || nc == NamePool.NULL_NAME || namePool.getFingerprint(nc) != targetFp) {
                        cachedElemMissNc = nc;
                        continue;
                    }
                    cachedElemMatchNc = nc;
                }
                int attr = NodeStore.NULL_NODE;
                for (int a = store.getFirstAttribute(nodeId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
                    int anc = store.getNameCode(a);
                    if (anc == cachedAttrMatchNc) {
                        attr = a;
                        break;
                    }
                    if (anc == cachedAttrMissNc) {
                        continue;
                    }
                    if (anc != NamePool.NULL_NAME && namePool.getFingerprint(anc) == useAttrFp) {
                        cachedAttrMatchNc = anc;
                        attr = a;
                        break;
                    }
                    cachedAttrMissNc = anc;
                }
                if (attr != NodeStore.NULL_NODE) {
                    String val = store.getStringValue(attr);
                    Item keyItem = bc ? StringValue.of(val) : UntypedAtomic.of(val);
                    indexSingleAtomic(sub, composite, keyItem, nodeId);
                }
            }
            return;
        }

        boolean simpleMatch = pd.simpleMatch;
        int patternIdx = pd.patternIdx;
        KeyDefinition def = pd.def;
        boolean simpleUseAttr = pd.simpleUseAttr;
        int useAttrFp = pd.useAttrFp;
        int useBodyIdx = pd.useBodyIdx;
        int useXPathIdx = pd.useXPathIdx;

        for (int nodeId = docRoot; nodeId <= docEnd; nodeId++) {
            byte kind = store.getNodeKind(nodeId);
            if (targetKind != NodeKind.ANY && kind != targetKind) {
                continue;
            }
            if (hasNameFilter && store.getFingerprint(nodeId) != targetFp) {
                continue;
            }
            if (!simpleMatch) {
                boolean matched = patternIdx >= 0
                        ? compiled.invokeCompiledPattern(patternIdx, effCtrl, store, nodeId)
                        : def.matches(store, nodeId, effCtrl);
                if (!matched) {
                    continue;
                }
            }
            evaluateAndIndex(effCtrl, compiled, store, nodeId, kind, def, sub,
                    simpleUseAttr, useAttrFp, useBodyIdx, useXPathIdx, bc);
        }
    }

    private void indexNodePrepared(
            Controller effCtrl,
            CompiledStylesheet compiled,
            NodeStore store,
            int nodeId,
            byte kind,
            PreparedDef[] active,
            int activeCount,
            boolean bc) {
        int cachedFp = Integer.MIN_VALUE;
        for (int i = 0; i < activeCount; i++) {
            PreparedDef pd = active[i];
            if (pd.targetKind != NodeKind.ANY && kind != pd.targetKind) {
                continue;
            }
            if (pd.hasNameFilter) {
                if (cachedFp == Integer.MIN_VALUE) {
                    cachedFp = store.getFingerprint(nodeId);
                }
                if (cachedFp != pd.targetFp) {
                    continue;
                }
            }
            if (!pd.simpleMatch) {
                boolean matched = pd.patternIdx >= 0
                        ? compiled.invokeCompiledPattern(pd.patternIdx, effCtrl, store, nodeId)
                        : pd.def.matches(store, nodeId, effCtrl);
                if (!matched) {
                    continue;
                }
            }
            evaluateAndIndex(effCtrl, compiled, store, nodeId, kind, pd.def, pd.sub,
                    pd.simpleUseAttr, pd.useAttrFp, pd.useBodyIdx, pd.useXPathIdx, bc);
        }
    }

    private void evaluateAndIndex(
            Controller effCtrl,
            CompiledStylesheet compiled,
            NodeStore store,
            int nodeId,
            byte kind,
            KeyDefinition def,
            SubIndex sub,
            boolean simpleUseAttr,
            int useAttrFp,
            int useBodyIdx,
            int useXPathIdx,
            boolean bc) {
        if (simpleUseAttr) {
            if (kind != NodeKind.ELEMENT) {
                return;
            }
            int attr = findAttributeByFingerprint(store, nodeId, useAttrFp);
            if (attr != NodeStore.NULL_NODE) {
                String val = store.getStringValue(attr);
                Item keyItem = bc ? StringValue.of(val) : UntypedAtomic.of(val);
                indexSingleAtomic(sub, sub.composite, keyItem, nodeId);
            }
            return;
        }
        Sequence useSeq;
        if (useBodyIdx >= 0) {
            useSeq = compiled.invokeCompiledBody(useBodyIdx, effCtrl, store, nodeId);
        } else if (useXPathIdx >= 0) {
            useSeq = compiled.invokeCompiledXPath(useXPathIdx, effCtrl, store, nodeId);
        } else {
            useSeq = def.evaluateUse(store, nodeId, effCtrl);
        }
        if (useSeq == null || useSeq.isEmpty()) {
            return;
        }
        Sequence atomized = XdmCoercion.atomize(useSeq);
        if (sub.composite) {
            Sequence keySeq = bc ? convertSequenceBc(atomized) : atomized;
            if (!bc && containsNaN(keySeq)) {
                return;
            }
            sub.index.addIntComposite(keySeq, nodeId, IntBucket::ofPair, IntBucket::add);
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
                sub.index.addIntSingle(keyItem, nodeId, IntBucket::ofPair, IntBucket::add);
                if (NodeStore.isVirtualNamespace(nodeId)) {
                    hasVirtualNs = true;
                }
            }
        }
    }

    private void indexSingleAtomic(SubIndex sub, boolean composite, Item keyItem, int nodeId) {
        if (composite) {
            sub.index.addIntComposite(keyItem, nodeId, IntBucket::ofPair, IntBucket::add);
        } else {
            sub.index.addIntSingle(keyItem, nodeId, IntBucket::ofPair, IntBucket::add);
        }
        if (NodeStore.isVirtualNamespace(nodeId)) {
            hasVirtualNs = true;
        }
    }

    private static int findAttributeByFingerprint(NodeStore store, int elemId, int attrFp) {
        for (int attr = store.getFirstAttribute(elemId); attr != NodeStore.NULL_NODE; attr = store.getNextAttribute(attr)) {
            if (store.getFingerprint(attr) == attrFp) {
                return attr;
            }
        }
        return NodeStore.NULL_NODE;
    }

    private static CompiledStylesheet resolveCompiledStylesheet(Controller effCtrl) {
        if (effCtrl != null && effCtrl.activeCompiledStylesheet() != null) {
            return effCtrl.activeCompiledStylesheet();
        }
        return TransformRuntime.getActiveStylesheet();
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
                return IntBucket.singleSlotResult(store, sub.index.findCompositeSlot(searchSeq), docRoot, topNode, hasVirtualNs);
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
                return IntBucket.singleSlotResult(store, sub.index.findSingleSlot(keyItem), docRoot, topNode, hasVirtualNs);
            }
            List<XdmKeyIndex.Slot<IntBucket>> hits = new ArrayList<>(count);
            collectSingleHits(sub, atomized, count, bc, hits);
            return IntBucket.slotsToNodeSequence(store, hits, docRoot, topNode, hasVirtualNs);
        }

        List<XdmKeyIndex.Slot<IntBucket>> hits = new ArrayList<>(subIndices.length * Math.max(1, atomized.size()));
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
                    XdmKeyIndex.Slot<IntBucket> slot = sub.index.findCompositeSlot(searchSeq);
                    if (slot != null) {
                        hits.add(slot);
                    }
                }
            } else {
                collectSingleHits(sub, atomized, atomized.size(), bc, hits);
            }
        }
        return IntBucket.slotsToNodeSequence(store, hits, docRoot, topNode, hasVirtualNs);
    }

    private static void collectSingleHits(
            SubIndex sub,
            Sequence atomized,
            int count,
            boolean bc,
            List<XdmKeyIndex.Slot<IntBucket>> hits) {
        for (int i = 0; i < count; i++) {
            Item keyItem = bc ? toBackwardsCompatibleString(atomized.itemAt(i)) : atomized.itemAt(i);
            if (!bc && keyItem instanceof NumericItem ni && NumericOperations.isNaN(ni)) {
                continue;
            }
            XdmKeyIndex.Slot<IntBucket> slot = sub.index.findSingleSlot(keyItem);
            if (slot != null) {
                hits.add(slot);
            }
        }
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
