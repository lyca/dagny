// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.HofRuntimeHelper;
import de.lyca.dagny.runtime.transform.StableIntSort;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.ArrayList;
import java.util.List;

/**
 * Higher-order array functions for XPath 3.1 ({@code array:filter}, {@code array:for-each},
 * {@code array:for-each-pair}, {@code array:fold-left}, {@code array:fold-right}, {@code array:sort}).
 */
public final class ArrayHofFunctions {

    private ArrayHofFunctions() {}

    public static Sequence filter(Sequence arraySeq, Sequence fnSeq) {
        ArrayItem arr = requireArray(arraySeq, "array:filter");
        FunctionItem fn = requireFunction(fnSeq, 1, "array:filter");
        List<Sequence> kept = new ArrayList<>();
        Controller ctrl = (fn instanceof HofRuntimeHelper.ControllerAwareCallable) ? Controller.current() : null;
        HofRuntimeHelper.ControllerAwareCallable direct = (ctrl != null) ? (HofRuntimeHelper.ControllerAwareCallable) fn : null;
        for (Sequence member : arr.members()) {
            Sequence res = direct != null ? direct.invoke1(ctrl, member) : fn.invoke1(member);
            if (res == null || res.size() != 1 || !(res.head() instanceof BooleanValue bv)) {
                throw new TypeError("XPTY0004",
                        "Callback function in array:filter must return a single xs:boolean");
            }
            if (bv.asBoolean()) {
                kept.add(member);
            }
        }
        return new ArrayItem(kept);
    }

    public static Sequence forEach(Sequence arraySeq, Sequence fnSeq) {
        ArrayItem arr = requireArray(arraySeq, "array:for-each");
        FunctionItem fn = requireFunction(fnSeq, 1, "array:for-each");
        List<Sequence> mapped = new ArrayList<>(arr.arrayLength());
        Controller ctrl = (fn instanceof HofRuntimeHelper.ControllerAwareCallable) ? Controller.current() : null;
        HofRuntimeHelper.ControllerAwareCallable direct = (ctrl != null) ? (HofRuntimeHelper.ControllerAwareCallable) fn : null;
        for (Sequence member : arr.members()) {
            Sequence res = direct != null ? direct.invoke1(ctrl, member) : fn.invoke1(member);
            mapped.add(res != null ? res : Sequence.empty());
        }
        return new ArrayItem(mapped);
    }

    public static Sequence forEachPair(Sequence arraySeq1, Sequence arraySeq2, Sequence fnSeq) {
        ArrayItem arr1 = requireArray(arraySeq1, "array:for-each-pair");
        ArrayItem arr2 = requireArray(arraySeq2, "array:for-each-pair");
        FunctionItem fn = requireFunction(fnSeq, 2, "array:for-each-pair");
        int len = Math.min(arr1.arrayLength(), arr2.arrayLength());
        List<Sequence> result = new ArrayList<>(len);
        Controller ctrl = (fn instanceof HofRuntimeHelper.ControllerAwareCallable) ? Controller.current() : null;
        HofRuntimeHelper.ControllerAwareCallable direct = (ctrl != null) ? (HofRuntimeHelper.ControllerAwareCallable) fn : null;
        for (int i = 1; i <= len; i++) {
            Sequence a1 = arr1.get(i);
            Sequence a2 = arr2.get(i);
            Sequence res = direct != null ? direct.invoke2(ctrl, a1, a2) : fn.invoke2(a1, a2);
            result.add(res != null ? res : Sequence.empty());
        }
        return new ArrayItem(result);
    }

    public static Sequence foldLeft(Sequence arraySeq, Sequence zeroSeq, Sequence fnSeq) {
        ArrayItem arr = requireArray(arraySeq, "array:fold-left");
        FunctionItem fn = requireFunction(fnSeq, 2, "array:fold-left");
        Sequence acc = zeroSeq != null ? zeroSeq : Sequence.empty();
        Controller ctrl = (fn instanceof HofRuntimeHelper.ControllerAwareCallable) ? Controller.current() : null;
        HofRuntimeHelper.ControllerAwareCallable direct = (ctrl != null) ? (HofRuntimeHelper.ControllerAwareCallable) fn : null;
        for (Sequence member : arr.members()) {
            acc = direct != null ? direct.invoke2(ctrl, acc, member) : fn.invoke2(acc, member);
            if (acc == null) {
                acc = Sequence.empty();
            }
        }
        return acc;
    }

    public static Sequence foldRight(Sequence arraySeq, Sequence zeroSeq, Sequence fnSeq) {
        ArrayItem arr = requireArray(arraySeq, "array:fold-right");
        FunctionItem fn = requireFunction(fnSeq, 2, "array:fold-right");
        Sequence acc = zeroSeq != null ? zeroSeq : Sequence.empty();
        Controller ctrl = (fn instanceof HofRuntimeHelper.ControllerAwareCallable) ? Controller.current() : null;
        HofRuntimeHelper.ControllerAwareCallable direct = (ctrl != null) ? (HofRuntimeHelper.ControllerAwareCallable) fn : null;
        for (int i = arr.arrayLength(); i >= 1; i--) {
            Sequence member = arr.get(i);
            acc = direct != null ? direct.invoke2(ctrl, member, acc) : fn.invoke2(member, acc);
            if (acc == null) {
                acc = Sequence.empty();
            }
        }
        return acc;
    }

    public static Sequence sort(Sequence arraySeq) {
        return sortImpl(arraySeq, null, null, false);
    }

    public static Sequence sort(Sequence arraySeq, Sequence arg2) {
        if (arg2 != null && arg2.size() == 1 && arg2.head() instanceof FunctionItem) {
            return sortImpl(arraySeq, null, arg2, true);
        }
        return sortImpl(arraySeq, arg2, null, false);
    }

    public static Sequence sort(Sequence arraySeq, Sequence collationSeq, Sequence keySeq) {
        return sortImpl(arraySeq, collationSeq, keySeq, true);
    }

    private static Sequence sortImpl(Sequence arraySeq, Sequence collationSeq, Sequence keySeq, boolean requireKey) {
        ArrayItem arr = requireArray(arraySeq, "array:sort");
        Collation collation = resolveSortCollation(collationSeq);
        FunctionItem keyFunc = requireKey ? requireFunction(keySeq, 1, "array:sort") : null;

        int n = arr.arrayLength();
        if (n == 0) {
            return ArrayItem.EMPTY;
        }

        List<Sequence> members = arr.members();
        List<Sequence> keys = new ArrayList<>(n);
        Controller ctrl = (keyFunc instanceof HofRuntimeHelper.ControllerAwareCallable) ? Controller.current() : null;
        HofRuntimeHelper.ControllerAwareCallable direct = (ctrl != null) ? (HofRuntimeHelper.ControllerAwareCallable) keyFunc : null;
        for (Sequence member : members) {
            Sequence rawKey = (keyFunc != null)
                    ? (direct != null ? direct.invoke1(ctrl, member) : keyFunc.invoke1(member))
                    : member;
            keys.add(XdmCoercion.atomize(rawKey));
        }
        if (n == 1) {
            return arr;
        }

        byte[][][] collationKeys = HigherOrderFunctions.precomputeSequenceCollationKeys(keys, collation);
        int[] indices = StableIntSort.sortedIndices(n, (i1, i2) -> HigherOrderFunctions.compareSortKeys(
                keys.get(i1), keys.get(i2),
                collationKeys != null ? collationKeys[i1] : null,
                collationKeys != null ? collationKeys[i2] : null,
                collation));

        List<Sequence> sorted = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            sorted.add(members.get(indices[i]));
        }
        return new ArrayItem(sorted);
    }

    private static Collation resolveSortCollation(Sequence collationSeq) {
        if (collationSeq == null || collationSeq.isEmpty()) {
            return StringFunctions.resolveCollation(null);
        }
        Sequence atomColl = XdmCoercion.atomize(collationSeq);
        if (atomColl.isEmpty()) {
            return StringFunctions.resolveCollation(null);
        }
        if (atomColl.size() > 1) {
            throw new TypeError("XPTY0004", "Collation argument to array:sort must be a single xs:string");
        }
        Item head = atomColl.head();
        if (!(head instanceof StringValue || head instanceof UntypedAtomic || head instanceof AnyUriValue || head instanceof DoeStringValue)) {
            throw new TypeError("XPTY0004",
                    "Collation argument to array:sort must be xs:string, got: " + head.getClass().getSimpleName());
        }
        return CollationRegistry.getCollation(head.stringValue());
    }

    private static ArrayItem requireArray(Sequence seq, String fnName) {
        if (seq == null || seq.size() != 1 || !(seq.head() instanceof ArrayItem arr)) {
            throw new TypeError("XPTY0004", "Expected a single array argument in " + fnName);
        }
        return arr;
    }

    private static FunctionItem requireFunction(Sequence seq, int expectedArity, String fnName) {
        if (seq == null || seq.size() != 1 || !(seq.head() instanceof FunctionItem fn)) {
            throw new TypeError("XPTY0004", "Expected a single function item in " + fnName);
        }
        if (fn.arity() != expectedArity) {
            throw new TypeError("XPTY0004",
                    "Function passed to " + fnName + " must have arity " + expectedArity + ", got " + fn.arity());
        }
        return fn;
    }
}
