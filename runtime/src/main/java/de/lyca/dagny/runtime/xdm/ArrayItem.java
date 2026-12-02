// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.type.SequenceType;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Represents an XPath 3.1 Array Item (array(*)).
 * An array is also a FunctionItem with arity 1 and signature function(xs:integer) as item()*.
 * Each member of an array is a Sequence.
 */
public final class ArrayItem implements FunctionItem {

    public static final ArrayItem EMPTY = new ArrayItem(Collections.emptyList());
    private static final List<SequenceType> ARRAY_PARAM_TYPES = List.of(SequenceType.INTEGER);

    private final List<Sequence> members;

    public ArrayItem(List<Sequence> members) {
        this.members = members != null ? Collections.unmodifiableList(new ArrayList<>(members)) : Collections.emptyList();
    }

    public static ArrayItem of(Sequence... members) {
        if (members == null || members.length == 0) return EMPTY;
        return new ArrayItem(List.of(members));
    }

    public static ArrayItem ofItems(Sequence sequence) {
        if (sequence == null || sequence.isEmpty()) return EMPTY;
        List<Sequence> list = new ArrayList<>();
        SequenceIterator it = sequence.iterate();
        while (it.hasNext()) {
            list.add(it.next());
        }
        return new ArrayItem(list);
    }

    @Override
    public int size() {
        return 1;
    }

    public int arrayLength() {
        return members.size();
    }

    public boolean isEmptyArray() {
        return members.isEmpty();
    }

    public Sequence get(int oneBasedIndex) {
        if (oneBasedIndex < 1 || oneBasedIndex > members.size()) {
            throw new XsltDynamicError("FOAY0001", "Array index out of bounds: " + oneBasedIndex + " (size: " + members.size() + ")");
        }
        return members.get(oneBasedIndex - 1);
    }

    public ArrayItem put(int oneBasedIndex, Sequence member) {
        if (oneBasedIndex < 1 || oneBasedIndex > members.size()) {
            throw new XsltDynamicError("FOAY0001", "Array index out of bounds: " + oneBasedIndex + " (size: " + members.size() + ")");
        }
        List<Sequence> newMembers = new ArrayList<>(members);
        newMembers.set(oneBasedIndex - 1, member != null ? member : EmptySequence.INSTANCE);
        return new ArrayItem(newMembers);
    }

    public ArrayItem append(Sequence member) {
        List<Sequence> newMembers = new ArrayList<>(members);
        newMembers.add(member != null ? member : EmptySequence.INSTANCE);
        return new ArrayItem(newMembers);
    }

    public ArrayItem insertBefore(int oneBasedIndex, Sequence member) {
        if (oneBasedIndex < 1 || oneBasedIndex > members.size() + 1) {
            throw new XsltDynamicError("FOAY0001", "Array index out of bounds: " + oneBasedIndex + " (size: " + members.size() + ")");
        }
        List<Sequence> newMembers = new ArrayList<>(members);
        newMembers.add(oneBasedIndex - 1, member != null ? member : EmptySequence.INSTANCE);
        return new ArrayItem(newMembers);
    }

    public ArrayItem remove(int oneBasedIndex) {
        if (oneBasedIndex < 1 || oneBasedIndex > members.size()) {
            throw new XsltDynamicError("FOAY0001", "Array index out of bounds: " + oneBasedIndex + " (size: " + members.size() + ")");
        }
        List<Sequence> newMembers = new ArrayList<>(members);
        newMembers.remove(oneBasedIndex - 1);
        return new ArrayItem(newMembers);
    }

    public ArrayItem subarray(int oneBasedStart, int length) {
        if (oneBasedStart < 1 || oneBasedStart > members.size() + 1 || length < 0 || (oneBasedStart - 1 + length) > members.size()) {
            throw new XsltDynamicError("FOAY0001", "Array subarray out of bounds");
        }
        return new ArrayItem(members.subList(oneBasedStart - 1, oneBasedStart - 1 + length));
    }

    public List<Sequence> members() {
        return members;
    }

    public Sequence flatten() {
        Sequence.Builder builder = Sequence.builder();
        for (Sequence member : members) {
            flattenSequence(member, builder);
        }
        return builder.build();
    }

    private static void flattenSequence(Sequence seq, Sequence.Builder builder) {
        if (seq == null || seq.isEmpty()) return;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof ArrayItem nestedArray) {
                for (Sequence subSeq : nestedArray.members()) {
                    flattenSequence(subSeq, builder);
                }
            } else {
                builder.add(item);
            }
        }
    }

    @Override
    public Sequence invoke(List<Sequence> args) {
        if (args == null || args.size() != 1) {
            throw new XsltTypeError("XPTY0004", "Array invocation requires exactly 1 argument (the 1-based position)");
        }
        Sequence idxSeq = XdmCoercion.atomize(args.get(0));
        if (idxSeq.isEmpty() || idxSeq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Array position must be a single xs:integer");
        }
        Item item = idxSeq.head();
        if (item instanceof UntypedAtomic ua) {
            item = NodeSequence.castStringToTargetType(ua.stringValue(), "xs:integer");
        }
        if (!(item instanceof IntegerItem idxItem)) {
            throw new XsltTypeError("XPTY0004", "Array position must be an xs:integer, got: " + item.getClass().getSimpleName());
        }
        int index = switch (idxItem) {
            case IntegerValue iv -> {
                long val = iv.asLong();
                if (val < 1 || val > members.size()) {
                    throw new XsltDynamicError("FOAY0001",
                            "Array index out of bounds: " + val + " (size: " + members.size() + ")");
                }
                yield (int) val;
            }
            case BigIntegerValue biv -> {
                BigInteger bi = biv.asBigInteger();
                if (bi.compareTo(BigInteger.ONE) < 0 || bi.compareTo(BigInteger.valueOf(members.size())) > 0) {
                    throw new XsltDynamicError("FOAY0001",
                            "Array index out of bounds: " + bi + " (size: " + members.size() + ")");
                }
                yield bi.intValueExact();
            }
        };
        return get(index);
    }

    @Override
    public int arity() {
        return 1;
    }

    @Override
    public List<SequenceType> parameterTypes() {
        return ARRAY_PARAM_TYPES;
    }

    @Override
    public SequenceType returnType() {
        return SequenceType.ITEM_STAR;
    }

    @Override
    public String stringValue() {
        throw new XsltTypeError("FOTY0014", "An array does not have a string value");
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        ArrayItem arrayItem = (ArrayItem) o;
        return Objects.equals(members, arrayItem.members);
    }

    @Override
    public int hashCode() {
        return Objects.hash(members);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < members.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(members.get(i));
        }
        sb.append("]");
        return sb.toString();
    }
}
