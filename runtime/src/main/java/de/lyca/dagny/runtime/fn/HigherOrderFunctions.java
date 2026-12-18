// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.HofRuntimeHelper;
import de.lyca.dagny.runtime.transform.StableIntSort;
import de.lyca.dagny.runtime.transform.TransformComparisonHelper;
import de.lyca.dagny.runtime.transform.XdmKeyIndex;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import de.lyca.dagny.runtime.collation.CodepointCollation;
import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import java.util.Arrays;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.resolveCollation;

public final class HigherOrderFunctions {
    private HigherOrderFunctions() {}

    // --- Higher-Order Functions ---

    public static Sequence forEach(Sequence seq, Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn) || fn.arity() != 1) {
            throw new TypeError("XPTY0004", "Second argument to fn:for-each must be a single function item of arity 1");
        }
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Sequence.Builder builder = Sequence.builder();
        Controller ctrl = (fn instanceof HofRuntimeHelper.ControllerAwareCallable) ? Controller.current() : null;
        HofRuntimeHelper.ControllerAwareCallable direct = (ctrl != null) ? (HofRuntimeHelper.ControllerAwareCallable) fn : null;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Sequence res = direct != null ? direct.invoke1(ctrl, item) : fn.invoke1(item);
            if (res != null && !res.isEmpty()) {
                if (res instanceof Item single) {
                    builder.add(single);
                } else {
                    SequenceIterator resIt = res.iterate();
                    while (resIt.hasNext()) {
                        builder.add(resIt.next());
                    }
                }
            }
        }
        return builder.build();
    }

    public static Sequence filter(Sequence seq, Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn) || fn.arity() != 1) {
            throw new TypeError("XPTY0004", "Second argument to fn:filter must be a single function item of arity 1");
        }
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Sequence.Builder builder = Sequence.builder();
        Controller ctrl = (fn instanceof HofRuntimeHelper.ControllerAwareCallable) ? Controller.current() : null;
        HofRuntimeHelper.ControllerAwareCallable direct = (ctrl != null) ? (HofRuntimeHelper.ControllerAwareCallable) fn : null;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Sequence res = direct != null ? direct.invoke1(ctrl, item) : fn.invoke1(item);
            if (res instanceof BooleanValue bv) {
                if (bv.asBoolean()) {
                    builder.add(item);
                }
            } else if (res != null && res.size() == 1 && res.head() instanceof BooleanValue bv) {
                if (bv.asBoolean()) {
                    builder.add(item);
                }
            } else {
                throw new TypeError("XPTY0004", "Predicate function in fn:filter must return a single xs:boolean");
            }
        }
        return builder.build();
    }

    public static Sequence distinctValues(Sequence seq) {
        return distinctValues(seq, null);
    }

    public static Sequence distinctValues(Sequence seq, Sequence collationSeq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Collation collation = resolveCollation(collationSeq);
        Sequence atomSeq = XdmCoercion.atomize(seq);
        if (atomSeq.isEmpty()) return Sequence.empty();
        XdmKeyIndex<Item> index = new XdmKeyIndex<>(collation, true);
        SequenceIterator it = atomSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (!(item instanceof AtomicItem ai)) continue;
            index.findOrComputeSingle(ai, Function.identity());
        }
        List<Item> result = index.values();
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static Sequence sort(Sequence input) {
        return sortImpl(input, null, null, false);
    }

    public static Sequence sort(Sequence input, Sequence collationSeq) {
        if (collationSeq != null && collationSeq.size() == 1
                && collationSeq.head() instanceof FunctionItem fi && !(fi instanceof ArrayItem)) {
            return sortImpl(input, null, collationSeq, true);
        }
        return sortImpl(input, collationSeq, null, false);
    }

    public static Sequence sort(Sequence input, Sequence collationSeq, Sequence keySeq) {
        return sortImpl(input, collationSeq, keySeq, true);
    }

    private static Sequence sortImpl(Sequence input, Sequence collationSeq, Sequence keySeq, boolean hasKey) {
        Collation collation = resolveSortCollation(collationSeq);
        FunctionItem keyFunc = null;
        if (hasKey) {
            if (keySeq == null || keySeq.size() != 1 || !(keySeq.head() instanceof FunctionItem fi) || fi.arity() != 1) {
                throw new TypeError("XPTY0004", "Key argument to fn:sort must be a function item of arity 1");
            }
            keyFunc = fi;
        }
        if (input == null || input.isEmpty()) return Sequence.empty();

        List<Item> items = new ArrayList<>();
        SequenceIterator it = input.iterate();
        while (it.hasNext()) {
            items.add(it.next());
        }

        int n = items.size();
        List<Sequence> keys = new ArrayList<>(n);
        Controller ctrl = (keyFunc instanceof HofRuntimeHelper.ControllerAwareCallable) ? Controller.current() : null;
        HofRuntimeHelper.ControllerAwareCallable direct = (ctrl != null) ? (HofRuntimeHelper.ControllerAwareCallable) keyFunc : null;
        for (Item item : items) {
            Sequence rawKey = (keyFunc != null)
                    ? (direct != null ? direct.invoke1(ctrl, item) : keyFunc.invoke1(item))
                    : item;
            Sequence atomKey = XdmCoercion.atomize(rawKey);
            for (int k = 0; k < atomKey.size(); k++) {
                if (!(atomKey.itemAt(k) instanceof AtomicItem)) {
                    throw new TypeError("XPTY0004", "Sort keys must be atomic values");
                }
            }
            keys.add(atomKey);
        }
        if (n == 1) {
            return input;
        }

        byte[][][] collationKeys = precomputeSequenceCollationKeys(keys, collation);
        int[] indices = StableIntSort.sortedIndices(n, (i1, i2) -> compareSortKeys(
                keys.get(i1), keys.get(i2),
                collationKeys != null ? collationKeys[i1] : null,
                collationKeys != null ? collationKeys[i2] : null,
                collation));

        Item[] sorted = new Item[n];
        for (int i = 0; i < n; i++) {
            sorted[i] = items.get(indices[i]);
        }
        return Sequence.of(sorted);
    }

    static byte[][][] precomputeSequenceCollationKeys(List<Sequence> keys, Collation collation) {
        if (collation == null || collation instanceof CodepointCollation) {
            return null;
        }
        int n = keys.size();
        byte[][][] collationKeys = null;
        for (int i = 0; i < n; i++) {
            Sequence keySeq = keys.get(i);
            int len = keySeq.size();
            byte[][] row = null;
            for (int k = 0; k < len; k++) {
                Item item = keySeq.itemAt(k);
                if (TransformComparisonHelper.isStringCompatible(item)) {
                    if (row == null) {
                        row = new byte[len][];
                    }
                    row[k] = collation.getCollationKey(item.stringValue());
                }
            }
            if (row != null) {
                if (collationKeys == null) {
                    collationKeys = new byte[n][][];
                }
                collationKeys[i] = row;
            }
        }
        return collationKeys;
    }

    private static Collation resolveSortCollation(Sequence collationSeq) {
        if (collationSeq == null || collationSeq.isEmpty()) {
            return resolveCollation(null);
        }
        Sequence atomColl = XdmCoercion.atomize(collationSeq);
        if (atomColl.isEmpty()) {
            return resolveCollation(null);
        }
        if (atomColl.size() > 1) {
            throw new TypeError("XPTY0004", "Collation argument to fn:sort must be a single xs:string");
        }
        Item head = atomColl.head();
        if (!(head instanceof StringValue || head instanceof UntypedAtomic || head instanceof AnyUriValue || head instanceof DoeStringValue)) {
            throw new TypeError("XPTY0004", "Collation argument to fn:sort must be xs:string, got: " + head.getClass().getSimpleName());
        }
        return CollationRegistry.getCollation(head.stringValue());
    }

    static int compareSortKeys(Sequence k1, Sequence k2, byte[][] ck1, byte[][] ck2, Collation collation) {
        int len1 = k1.size(), len2 = k2.size();
        int minLen = Math.min(len1, len2);
        for (int k = 0; k < minLen; k++) {
            byte[] b1 = ck1 != null ? ck1[k] : null;
            byte[] b2 = ck2 != null ? ck2[k] : null;
            int cmp;
            if (b1 != null && b2 != null) {
                cmp = Arrays.compareUnsigned(b1, b2);
            } else {
                Item it1 = k1.itemAt(k);
                Item it2 = k2.itemAt(k);
                if (!(it1 instanceof AtomicItem a1) || !(it2 instanceof AtomicItem a2)) {
                    throw new TypeError("XPTY0004", "Sort keys must be atomic values");
                }
                cmp = TransformComparisonHelper.compareAtomicForSort(a1, a2, collation);
            }
            if (cmp != 0) return cmp;
        }
        return Integer.compare(len1, len2);
    }

    public static Sequence foldLeft(Sequence seq, Sequence zero, Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn) || fn.arity() != 2) {
            throw new TypeError("XPTY0004", "Third argument to fn:fold-left must be a single function item of arity 2");
        }
        Sequence result = zero != null ? zero : Sequence.empty();
        if (seq == null || seq.isEmpty()) return result;
        Controller ctrl = (fn instanceof HofRuntimeHelper.ControllerAwareCallable) ? Controller.current() : null;
        HofRuntimeHelper.ControllerAwareCallable direct = (ctrl != null) ? (HofRuntimeHelper.ControllerAwareCallable) fn : null;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            result = direct != null ? direct.invoke2(ctrl, result, item) : fn.invoke2(result, item);
        }
        return result;
    }

    public static Sequence foldRight(Sequence seq, Sequence zero, Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn) || fn.arity() != 2) {
            throw new TypeError("XPTY0004", "Third argument to fn:fold-right must be a single function item of arity 2");
        }
        Sequence result = zero != null ? zero : Sequence.empty();
        if (seq == null || seq.isEmpty()) return result;
        List<Item> items = new ArrayList<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            items.add(it.next());
        }
        Controller ctrl = (fn instanceof HofRuntimeHelper.ControllerAwareCallable) ? Controller.current() : null;
        HofRuntimeHelper.ControllerAwareCallable direct = (ctrl != null) ? (HofRuntimeHelper.ControllerAwareCallable) fn : null;
        for (int i = items.size() - 1; i >= 0; i--) {
            Item item = items.get(i);
            result = direct != null ? direct.invoke2(ctrl, item, result) : fn.invoke2(item, result);
        }
        return result;
    }

    public static Sequence forEachPair(Sequence seq1, Sequence seq2, Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn) || fn.arity() != 2) {
            throw new TypeError("XPTY0004", "Third argument to fn:for-each-pair must be a single function item of arity 2");
        }
        if (seq1 == null || seq1.isEmpty() || seq2 == null || seq2.isEmpty()) return Sequence.empty();
        Sequence.Builder builder = Sequence.builder();
        Controller ctrl = (fn instanceof HofRuntimeHelper.ControllerAwareCallable) ? Controller.current() : null;
        HofRuntimeHelper.ControllerAwareCallable direct = (ctrl != null) ? (HofRuntimeHelper.ControllerAwareCallable) fn : null;
        SequenceIterator it1 = seq1.iterate();
        SequenceIterator it2 = seq2.iterate();
        while (it1.hasNext() && it2.hasNext()) {
            Item item1 = it1.next();
            Item item2 = it2.next();
            Sequence res = direct != null ? direct.invoke2(ctrl, item1, item2) : fn.invoke2(item1, item2);
            if (res != null && !res.isEmpty()) {
                if (res instanceof Item single) {
                    builder.add(single);
                } else {
                    SequenceIterator resIt = res.iterate();
                    while (resIt.hasNext()) {
                        builder.add(resIt.next());
                    }
                }
            }
        }
        return builder.build();
    }

    public static Sequence functionName(Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn)) {
            throw new TypeError("XPTY0004", "Argument to fn:function-name must be a single function item");
        }
        QNameValue name = fn.functionName();
        return name != null ? name : Sequence.empty();
    }

    public static Sequence functionArity(Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn)) {
            throw new TypeError("XPTY0004", "Argument to fn:function-arity must be a single function item");
        }
        return IntegerValue.of(fn.arity());
    }

    public static Sequence roundHalfToEven(Sequence val, Sequence precisionSeq) {
        return RoundingFunctions.roundHalfToEven(val, precisionSeq);
    }

    public static Sequence deepEqual(Sequence seq1, Sequence seq2) {
        return deepEqualWithCollation(seq1, seq2, resolveCollation(null));
    }

    public static Sequence deepEqual(Sequence seq1, Sequence seq2, Sequence collationSeq) {
        Collation collation;
        if (collationSeq != null) {
            Sequence atomColl = XdmCoercion.atomize(collationSeq);
            if (atomColl.isEmpty() || atomColl.size() > 1) {
                throw new TypeError("XPTY0004", "Collation argument to fn:deep-equal must be a single xs:string");
            }
            Item head = atomColl.head();
            if (!(head instanceof StringValue || head instanceof UntypedAtomic || head instanceof AnyUriValue || head instanceof DoeStringValue)) {
                throw new TypeError("XPTY0004", "Collation argument to fn:deep-equal must be xs:string");
            }
            collation = CollationRegistry.getCollation(head.stringValue());
        } else {
            collation = resolveCollation(null);
        }
        return deepEqualWithCollation(seq1, seq2, collation);
    }

    private static Sequence deepEqualWithCollation(Sequence seq1, Sequence seq2, Collation collation) {
        if (containsPlainFunctionItem(seq1) || containsPlainFunctionItem(seq2)) {
            throw new TypeError("FOTY0015", "Cannot compare function items with fn:deep-equal");
        }
        return BooleanValue.of(deepEqualSequence(seq1, seq2, collation));
    }

    private static boolean deepEqualSequence(Sequence seq1, Sequence seq2, Collation collation) {
        if (seq1 == null || seq1.isEmpty()) {
            return seq2 == null || seq2.isEmpty();
        }
        if (seq2 == null || seq2.isEmpty()) {
            return false;
        }
        if (seq1.size() != seq2.size()) {
            return false;
        }
        SequenceIterator it1 = seq1.iterate();
        SequenceIterator it2 = seq2.iterate();
        while (it1.hasNext() && it2.hasNext()) {
            if (!deepEqualItem(it1.next(), it2.next(), collation)) {
                return false;
            }
        }
        return true;
    }

    private static boolean deepEqualItem(Item i1, Item i2, Collation collation) {
        if (i1 instanceof NodeItem n1 && i2 instanceof NodeItem n2) {
            return NodeDeepEqual.nodeDeepEqual(n1.nodeStore(), n1.nodeId(), n2.nodeStore(), n2.nodeId(), collation);
        }
        if (i1 instanceof MapItem m1 && i2 instanceof MapItem m2) {
            if (m1.mapSize() != m2.mapSize()) return false;
            for (Map.Entry<MapItem.ItemKey, Sequence> entry : m1.getEntries().entrySet()) {
                Item key = entry.getKey().item();
                if (!m2.contains(key)) {
                    return false;
                }
                Sequence v2 = m2.get(key);
                if (!deepEqualSequence(entry.getValue(), v2, collation)) {
                    return false;
                }
            }
            return true;
        }
        if (i1 instanceof ArrayItem a1 && i2 instanceof ArrayItem a2) {
            if (a1.arrayLength() != a2.arrayLength()) return false;
            for (int i = 1; i <= a1.arrayLength(); i++) {
                if (!deepEqualSequence(a1.get(i), a2.get(i), collation)) {
                    return false;
                }
            }
            return true;
        }
        if (i1 instanceof AtomicItem a1 && i2 instanceof AtomicItem a2) {
            return deepEqualAtomic(a1, a2, collation);
        }
        return false;
    }

    private static boolean deepEqualAtomic(AtomicItem a1, AtomicItem a2, Collation collation) {
        if (a1 instanceof NumericItem n1 && a2 instanceof NumericItem n2) {
            if (NumericOperations.isNaN(n1) && NumericOperations.isNaN(n2)) {
                return true;
            }
            if (NumericOperations.isNaN(n1) || NumericOperations.isNaN(n2)) {
                return false;
            }
            return NumericOperations.compare(n1, n2) == 0;
        }
        try {
            return TransformComparisonHelper.valueEqualAtomic(a1, a2, collation);
        } catch (TypeError e) {
            return false;
        }
    }

    private static boolean containsPlainFunctionItem(Sequence seq) {
        if (seq == null || seq.isEmpty()) return false;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            if (itemContainsPlainFunctionItem(it.next())) {
                return true;
            }
        }
        return false;
    }

    private static boolean itemContainsPlainFunctionItem(Item item) {
        if (item instanceof ArrayItem array) {
            for (Sequence member : array.members()) {
                if (containsPlainFunctionItem(member)) return true;
            }
            return false;
        }
        if (item instanceof MapItem map) {
            for (Sequence val : map.getEntries().values()) {
                if (containsPlainFunctionItem(val)) return true;
            }
            return false;
        }
        return item instanceof FunctionItem;
    }
}
