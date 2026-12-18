// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.type.SequenceType;
import java.math.BigInteger;
import java.util.List;
import java.util.Objects;

/**
 * Represents an XPath 3.1 Array Item (array(*)).
 * An array is also a FunctionItem with arity 1 and signature function(xs:integer) as item()*.
 * Each member of an array is a Sequence.
 */
public final class ArrayItem implements FunctionItem {

    public static final ArrayItem EMPTY = new ArrayItem(PersistentSequenceVector.EMPTY);
    private static final List<SequenceType> ARRAY_PARAM_TYPES = List.of(SequenceType.INTEGER);

    private final PersistentSequenceVector members;

    public ArrayItem(List<Sequence> members) {
        this.members = PersistentSequenceVector.fromList(members);
    }

    private ArrayItem(PersistentSequenceVector members) {
        this.members = members;
    }

    public static ArrayItem of(Sequence... members) {
        if (members == null || members.length == 0) return EMPTY;
        return new ArrayItem(PersistentSequenceVector.of(members));
    }

    public static ArrayItem ofItems(Sequence sequence) {
        if (sequence == null || sequence.isEmpty()) return EMPTY;
        return new ArrayItem(PersistentSequenceVector.ofItems(sequence));
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final PersistentSequenceVector.Builder vecBuilder = new PersistentSequenceVector.Builder();

        public Builder add(Sequence member) {
            vecBuilder.add(member);
            return this;
        }

        public ArrayItem build() {
            PersistentSequenceVector vec = vecBuilder.build();
            return vec.isEmpty() ? EMPTY : new ArrayItem(vec);
        }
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
            throw new DynamicError("FOAY0001", "Array index out of bounds: " + oneBasedIndex + " (size: " + members.size() + ")");
        }
        return members.get(oneBasedIndex - 1);
    }

    public ArrayItem put(int oneBasedIndex, Sequence member) {
        if (oneBasedIndex < 1 || oneBasedIndex > members.size()) {
            throw new DynamicError("FOAY0001", "Array index out of bounds: " + oneBasedIndex + " (size: " + members.size() + ")");
        }
        return new ArrayItem(members.set(oneBasedIndex - 1, member));
    }

    public ArrayItem append(Sequence member) {
        return new ArrayItem(members.append(member));
    }

    public ArrayItem insertBefore(int oneBasedIndex, Sequence member) {
        if (oneBasedIndex < 1 || oneBasedIndex > members.size() + 1) {
            throw new DynamicError("FOAY0001", "Array index out of bounds: " + oneBasedIndex + " (size: " + members.size() + ")");
        }
        return new ArrayItem(members.insertAt(oneBasedIndex - 1, member));
    }

    public ArrayItem remove(int oneBasedIndex) {
        if (oneBasedIndex < 1 || oneBasedIndex > members.size()) {
            throw new DynamicError("FOAY0001", "Array index out of bounds: " + oneBasedIndex + " (size: " + members.size() + ")");
        }
        return new ArrayItem(members.removeAt(oneBasedIndex - 1));
    }

    public ArrayItem subarray(int oneBasedStart, int length) {
        int size = members.size();
        if (oneBasedStart < 1 || oneBasedStart > size + 1 || length < 0 || length > size - (oneBasedStart - 1)) {
            throw new DynamicError("FOAY0001", "Array subarray out of bounds");
        }
        if (length == 0) return EMPTY;
        if (oneBasedStart == 1 && length == size) return this;
        return new ArrayItem(members.subvector(oneBasedStart - 1, oneBasedStart - 1 + length));
    }

    public List<Sequence> members() {
        return members.asList();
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
        if (seq instanceof Item single) {
            if (single instanceof ArrayItem nestedArray) {
                for (Sequence subSeq : nestedArray.members) {
                    flattenSequence(subSeq, builder);
                }
            } else {
                builder.add(single);
            }
            return;
        }
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof ArrayItem nestedArray) {
                for (Sequence subSeq : nestedArray.members) {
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
            throw new TypeError("XPTY0004", "Array invocation requires exactly 1 argument (the 1-based position)");
        }
        return invoke1(args.get(0));
    }

    @Override
    public Sequence invoke1(Sequence arg0) {
        if (arg0 instanceof IntegerValue iv) {
            long val = iv.value();
            if (val < 1 || val > members.size()) {
                throw new DynamicError("FOAY0001", "Array index out of bounds: " + val + " (size: " + members.size() + ")");
            }
            return members.get((int) val - 1);
        }
        Sequence idxSeq = XdmCoercion.atomize(arg0);
        if (idxSeq.isEmpty() || idxSeq.size() > 1) {
            throw new TypeError("XPTY0004", "Array position must be a single xs:integer");
        }
        Item item = idxSeq.head();
        if (item instanceof UntypedAtomic ua) {
            item = NodeSequence.castStringToTargetType(ua.stringValue(), "xs:integer");
        }
        if (!(item instanceof IntegerItem idxItem)) {
            throw new TypeError("XPTY0004", "Array position must be an xs:integer, got: " + item.getClass().getSimpleName());
        }
        int index = switch (idxItem) {
            case IntegerValue iv -> {
                long val = iv.asLong();
                if (val < 1 || val > members.size()) {
                    throw new DynamicError("FOAY0001",
                            "Array index out of bounds: " + val + " (size: " + members.size() + ")");
                }
                yield (int) val;
            }
            case BigIntegerValue biv -> {
                BigInteger bi = biv.asBigInteger();
                if (bi.compareTo(BigInteger.ONE) < 0 || bi.compareTo(BigInteger.valueOf(members.size())) > 0) {
                    throw new DynamicError("FOAY0001",
                            "Array index out of bounds: " + bi + " (size: " + members.size() + ")");
                }
                yield bi.intValueExact();
            }
        };
        return get(index);
    }

    @Override
    public Sequence invoke1(Sequence arg0, DynamicCallContext callContext) {
        return invoke1(arg0);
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
        throw new TypeError("FOTY0014", "An array does not have a string value");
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
        boolean first = true;
        for (Sequence member : members) {
            if (!first) sb.append(", ");
            first = false;
            sb.append(member);
        }
        sb.append("]");
        return sb.toString();
    }
}
