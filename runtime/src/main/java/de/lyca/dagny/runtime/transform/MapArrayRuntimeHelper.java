// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * Runtime execution helpers for XPath 3.1 map constructors, array constructors,
 * postfix/unary lookups, and simple map ({@code !}) expressions.
 */
public final class MapArrayRuntimeHelper {

    private MapArrayRuntimeHelper() {}

    public static void putMapConstructorEntry(MapItem.Builder builder, Sequence keySeq, Sequence valSeq) {
        if (keySeq instanceof StringValue sv) {
            if (builder.containsKey(sv)) {
                throw new DynamicError("XQDY0137", "Duplicate key in map constructor: " + sv);
            }
            builder.put(sv, valSeq != null ? valSeq : Sequence.empty());
            return;
        }
        if (keySeq == null || keySeq.isEmpty()) {
            throw new TypeError("XPTY0004", "Map key cannot be empty in map constructor");
        }
        if (keySeq.size() > 1) {
            throw new TypeError("XPTY0004", "Map key cannot contain multiple items in map constructor");
        }
        if (keySeq.head() instanceof FunctionItem) {
            throw new TypeError("XPTY0004", "Map key cannot be a function item in map constructor");
        }
        Sequence atomKey = XdmCoercion.atomize(keySeq);
        if (atomKey.size() != 1) {
            throw new TypeError("XPTY0004", "Map key must atomize to a single atomic value in map constructor");
        }
        Item keyItem = atomKey.head();
        if (!(keyItem instanceof AtomicItem) || keyItem instanceof FunctionItem) {
            throw new TypeError("XPTY0004", "Map key cannot be a function or non-atomic item in map constructor");
        }
        MapItem.ItemKey ik = new MapItem.ItemKey(keyItem);
        if (builder.containsKey(ik)) {
            throw new DynamicError("XQDY0137", "Duplicate key in map constructor: " + keyItem);
        }
        builder.put(ik, valSeq != null ? valSeq : Sequence.empty());
    }

    public static ArrayItem createSquareArray(Sequence[] members) {
        if (members == null || members.length == 0) {
            return ArrayItem.EMPTY;
        }
        List<Sequence> list = new ArrayList<>(members.length);
        for (Sequence member : members) {
            list.add(member != null ? member : Sequence.empty());
        }
        return new ArrayItem(list);
    }

    public static Sequence lookup(Sequence targetSeq, Sequence keySeq, boolean isWildcard) {
        if (targetSeq == null || targetSeq.isEmpty()) {
            return Sequence.empty();
        }
        Sequence atomKey = null;
        if (!isWildcard && keySeq != null && !keySeq.isEmpty()) {
            atomKey = XdmCoercion.atomize(keySeq);
        }
        final Sequence effectiveKeySeq = atomKey;

        Sequence.Builder builder = Sequence.builder();
        SequenceIterator it = targetSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof MapItem mapItem) {
                lookupInMap(mapItem, effectiveKeySeq, isWildcard, builder);
            } else if (item instanceof ArrayItem arrayItem) {
                lookupInArray(arrayItem, effectiveKeySeq, isWildcard, builder);
            } else {
                throw new TypeError("XPTY0004",
                        "Lookup target must be a map or an array, got: " + item.getClass().getSimpleName());
            }
        }
        return builder.build();
    }

    private static void lookupInMap(MapItem mapItem, Sequence keySeq, boolean isWildcard, Sequence.Builder builder) {
        if (isWildcard) {
            for (Sequence seq : mapItem.asMap().values()) {
                builder.addSequence(seq);
            }
        } else if (keySeq != null && !keySeq.isEmpty()) {
            SequenceIterator kit = keySeq.iterate();
            while (kit.hasNext()) {
                Sequence val = mapItem.get(kit.next());
                builder.addSequence(val);
            }
        }
    }

    private static void lookupInArray(ArrayItem arrayItem, Sequence keySeq, boolean isWildcard, Sequence.Builder builder) {
        if (isWildcard) {
            for (Sequence member : arrayItem.members()) {
                builder.addSequence(member);
            }
        } else if (keySeq != null && !keySeq.isEmpty()) {
            SequenceIterator kit = keySeq.iterate();
            while (kit.hasNext()) {
                Item k = kit.next();
                if (k instanceof UntypedAtomic ua) {
                    k = de.lyca.dagny.runtime.xdm.NodeSequence.castStringToTargetType(ua.stringValue(), "xs:integer");
                }
                if (!(k instanceof IntegerItem)) {
                    throw new TypeError("XPTY0004",
                            "Array lookup index must be an integer, got: " + k.getClass().getSimpleName());
                }
                if (k instanceof IntegerValue iv) {
                    long idx = iv.asLong();
                    if (idx < 1 || idx > arrayItem.arrayLength()) {
                        throw new DynamicError("FOAY0001",
                                "Array index out of bounds: " + idx + " (size: " + arrayItem.arrayLength() + ")");
                    }
                    builder.addSequence(arrayItem.get((int) idx));
                } else if (k instanceof BigIntegerValue biv) {
                    BigInteger bi = biv.asBigInteger();
                    if (bi.compareTo(BigInteger.ONE) < 0 || bi.compareTo(BigInteger.valueOf(arrayItem.arrayLength())) > 0) {
                        throw new DynamicError("FOAY0001", "Array index out of bounds: " + k.stringValue());
                    }
                    builder.addSequence(arrayItem.get(bi.intValueExact()));
                }
            }
        }
    }

    public static SimpleMapState beginSimpleMap(Sequence leftSeq, boolean isSlash) {
        if (leftSeq == null || leftSeq.isEmpty()) {
            return null;
        }
        int sz = leftSeq.size();
        Item[] items = new Item[sz];
        SequenceIterator it = leftSeq.iterate();
        int idx = 0;
        while (it.hasNext() && idx < sz) {
            items[idx++] = it.next();
        }
        if (idx == 0) {
            return null;
        }
        return new SimpleMapState(items, idx, isSlash);
    }

    public static final class SimpleMapState {
        private final Item[] items;
        private final int count;
        private final boolean isSlash;
        private final Sequence.Builder builder = Sequence.builder();
        private final List<NodeItem> nodeList;
        private boolean hasNodes;
        private boolean hasNonNodes;

        private SimpleMapState(Item[] items, int count, boolean isSlash) {
            this.items = items;
            this.count = count;
            this.isSlash = isSlash;
            this.nodeList = isSlash ? new ArrayList<>() : null;
        }

        public int count() {
            return count;
        }

        public Item item(int index) {
            return items[index];
        }

        public NodeStore itemStore(int index, NodeStore outerStore) {
            Item item = items[index];
            if (isSlash && !(item instanceof XdmNode)) {
                throw new TypeError("XPTY0019", "Context item for / must be a node");
            }
            return item instanceof NodeItem ni ? ni.nodeStore() : outerStore;
        }

        public int itemNodeId(int index) {
            return items[index] instanceof NodeItem ni ? ni.nodeId() : NodeStore.NULL_NODE;
        }

        public boolean pushIterationIfNeeded(Controller ctrl, int index, boolean compileNeedsPush) {
            Item item = items[index];
            boolean isNode = item instanceof NodeItem;
            if (!compileNeedsPush && isNode) {
                return false;
            }
            if (ctrl != null) {
                ctrl.pushIteration(index + 1, count, item);
                return true;
            }
            return false;
        }

        public void accept(Sequence res) {
            if (res == null || res.isEmpty()) {
                return;
            }
            SequenceIterator rit = res.iterate();
            while (rit.hasNext()) {
                Item rItem = rit.next();
                if (isSlash) {
                    if (rItem instanceof NodeItem ni) {
                        hasNodes = true;
                        nodeList.add(ni);
                    } else if (rItem instanceof XdmNode) {
                        hasNodes = true;
                    } else {
                        hasNonNodes = true;
                    }
                    if (hasNodes && hasNonNodes) {
                        throw new TypeError("XPTY0018", "The result of a / step cannot contain both nodes and non-nodes");
                    }
                }
                builder.add(rItem);
            }
        }

        public Sequence finish() {
            if (isSlash && hasNodes) {
                return TransformExpressionHelper.toDocumentOrderedNodeSequence(nodeList);
            }
            return builder.build();
        }
    }
}
