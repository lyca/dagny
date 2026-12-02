// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.Objects;

/**
 * ItemType representing {@code map(*)} or typed {@code map(K, V)}.
 */
public record MapTest(AtomicItemType keyType, SequenceType valueType) implements ItemType {

    public static final MapTest ANY = new MapTest(AtomicItemType.ANY_ATOMIC_TYPE, SequenceType.ANY);

    public MapTest {
        Objects.requireNonNull(keyType, "keyType must not be null");
        Objects.requireNonNull(valueType, "valueType must not be null");
    }

    @Override
    public boolean matches(Item item) {
        if (!(item instanceof MapItem map)) {
            return false;
        }
        if (this.equals(ANY)) {
            return true;
        }
        for (MapItem.ItemKey k : map.getEntries().keySet()) {
            Item keyItem = k.item();
            if (!(keyItem instanceof AtomicItem) || !keyType.matches(keyItem)) {
                return false;
            }
            Sequence val = map.getEntries().get(k);
            if (!valueType.matches(val)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean isSubtypeOf(ItemType other) {
        if (other == null || other instanceof AnyItemType || other instanceof FunctionTest) {
            return true;
        }
        if (other instanceof MapTest targetMap) {
            return keyType.isSubtypeOfAtomic(targetMap.keyType)
                    && valueType.isSubtypeOf(targetMap.valueType);
        }
        if (other instanceof TypedFunctionTest targetFn) {
            if (targetFn.paramTypes().size() != 1) {
                return false;
            }
            return targetFn.paramTypes().get(0).isSubtypeOf(SequenceType.ANY_ATOMIC_TYPE)
                    && allowingEmpty(valueType).isSubtypeOf(targetFn.returnType());
        }
        return false;
    }

    private static SequenceType allowingEmpty(SequenceType st) {
        if (st.allowsEmpty()) {
            return st;
        }
        Occurrence occ = switch (st.occurrence()) {
            case EXACTLY_ONE -> Occurrence.ZERO_OR_ONE;
            case ONE_OR_MORE -> Occurrence.ZERO_OR_MORE;
            default -> st.occurrence();
        };
        return st.withOccurrence(occ);
    }

    @Override
    public String typeName() {
        if (this.equals(ANY)) {
            return "map(*)";
        }
        return "map(" + keyType.typeName() + ", " + valueType + ")";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
