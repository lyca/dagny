// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.MapEntry;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.MapArrayRuntimeHelper;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.CompositeSequence;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Package-private evaluator for XPath 3.1 collections (maps, arrays, sequences),
 * lookups, simple maps ({@code !}), and filter predicates.
 */
final class XPathCollectionAndFilterEvaluator {

    private XPathCollectionAndFilterEvaluator() {}

    static Sequence evalFilter(XPathNode expr, List<XPathNode> predicates, DynamicContext ctx) {
        Sequence base = XPathEvaluator.eval(expr, ctx);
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
                    Sequence res = XPathEvaluator.eval(pred, innerCtx);
                    if (res != null && res.size() == 1 && res.head() instanceof AtomicItem ai && XPathEvaluator.isNumeric(ai.atomicType())) {
                        if (XPathEvaluator.matchesPosition(ai, i + 1)) {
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
                DynamicContext innerCtx = new DynamicContext(
                        ctx.controller(), store, contextNode, i + 1, count, ctx.vars(), itm,
                        ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(),
                        ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation(), ctx.isStaticContext(),
                        ctx.slots(), ctx.insideFunctionItem(), ctx.inScopeNamespaces()
                );
                Sequence res = XPathEvaluator.eval(pred, innerCtx);
                if (res != null && res.size() == 1 && res.head() instanceof AtomicItem ai && XPathEvaluator.isNumeric(ai.atomicType())) {
                    if (XPathEvaluator.matchesPosition(ai, i + 1)) {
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

    static Sequence evalSimpleMap(XPathNode left, XPathNode right, boolean isSlash, DynamicContext ctx) {
        Sequence leftSeq = XPathEvaluator.eval(left, ctx);
        MapArrayRuntimeHelper.SimpleMapState state = MapArrayRuntimeHelper.beginSimpleMap(leftSeq, isSlash);
        if (state == null) {
            return Sequence.empty();
        }
        int count = state.count();
        for (int i = 0; i < count; i++) {
            NodeStore store = state.itemStore(i, ctx.store());
            Item item = state.item(i);
            int contextNode = state.itemNodeId(i);
            if (contextNode == NodeStore.NULL_NODE) {
                contextNode = ctx.contextNode();
            }
            DynamicContext innerCtx = new DynamicContext(
                    ctx.controller(), store, contextNode, i + 1, count, ctx.vars(), item,
                    ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(),
                    ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation(), ctx.isStaticContext(),
                    ctx.slots(), ctx.insideFunctionItem(), ctx.inScopeNamespaces()
            );
            state.accept(XPathEvaluator.eval(right, innerCtx));
        }
        return state.finish();
    }

    static Sequence evalMapConstructor(List<MapEntry> entries, DynamicContext ctx) {
        if (entries.isEmpty()) {
            return MapItem.EMPTY;
        }
        ctx = XPathOperatorEvaluator.groundContextIfStreaming(ctx);
        MapItem.Builder builder = MapItem.builder();
        for (MapEntry entry : entries) {
            Sequence keySeq = XPathEvaluator.eval(entry.key(), ctx);
            Sequence valSeq = XPathEvaluator.eval(entry.value(), ctx);
            MapArrayRuntimeHelper.putMapConstructorEntry(builder, keySeq, valSeq);
        }
        return builder.build();
    }

    static Sequence evalSequenceConstructor(List<XPathNode> items, DynamicContext ctx) {
        if (items.isEmpty()) {
            return Sequence.empty();
        }
        if (items.size() == 1) {
            return XPathEvaluator.eval(items.get(0), ctx);
        }
        List<Sequence> subSeqs = new ArrayList<>(items.size());
        for (XPathNode itemNode : items) {
            Sequence itemSeq = XPathEvaluator.eval(itemNode, ctx);
            if (itemSeq != null && !itemSeq.isEmpty()) {
                subSeqs.add(itemSeq);
            }
        }
        return CompositeSequence.of(subSeqs);
    }

    static Sequence evalArrayConstructor(List<XPathNode> items, boolean isCurly, DynamicContext ctx) {
        if (isCurly) {
            if (items.isEmpty()) {
                return ArrayItem.EMPTY;
            }
            Sequence innerSeq = XPathEvaluator.eval(items.get(0), ctx);
            return ArrayItem.ofItems(innerSeq);
        }
        Sequence[] members = new Sequence[items.size()];
        for (int i = 0; i < items.size(); i++) {
            members[i] = XPathEvaluator.eval(items.get(i), ctx);
        }
        return MapArrayRuntimeHelper.createSquareArray(members);
    }

    static Sequence evaluateLookup(Sequence targetSeq, XPathNode keySpec, DynamicContext ctx) {
        if (targetSeq == null || targetSeq.isEmpty()) return Sequence.empty();

        boolean isWildcard = keySpec instanceof WildcardExpr;
        Sequence keySeq = !isWildcard ? XPathEvaluator.eval(keySpec, ctx) : null;
        return MapArrayRuntimeHelper.lookup(targetSeq, keySeq, isWildcard);
    }
}
