// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

/**
 * Represents an XDM SequenceType consisting of an {@link ItemType} and an {@link Occurrence} indicator.
 */
public record SequenceType(ItemType itemType, Occurrence occurrence) {

    public static final SequenceType ANY = new SequenceType(AnyItemType.INSTANCE, Occurrence.ZERO_OR_MORE);
    public static final SequenceType EMPTY = new SequenceType(null, Occurrence.EMPTY);

    public static final SequenceType ITEM = new SequenceType(AnyItemType.INSTANCE, Occurrence.EXACTLY_ONE);
    public static final SequenceType ITEM_OPTIONAL = new SequenceType(AnyItemType.INSTANCE, Occurrence.ZERO_OR_ONE);
    public static final SequenceType ITEM_STAR = new SequenceType(AnyItemType.INSTANCE, Occurrence.ZERO_OR_MORE);
    public static final SequenceType ITEM_PLUS = new SequenceType(AnyItemType.INSTANCE, Occurrence.ONE_OR_MORE);

    public static final SequenceType NODE = new SequenceType(AnyNodeType.INSTANCE, Occurrence.EXACTLY_ONE);
    public static final SequenceType NODE_OPTIONAL = new SequenceType(AnyNodeType.INSTANCE, Occurrence.ZERO_OR_ONE);
    public static final SequenceType NODE_STAR = new SequenceType(AnyNodeType.INSTANCE, Occurrence.ZERO_OR_MORE);
    public static final SequenceType NODE_PLUS = new SequenceType(AnyNodeType.INSTANCE, Occurrence.ONE_OR_MORE);

    public static final SequenceType STRING = new SequenceType(AtomicItemType.STRING, Occurrence.EXACTLY_ONE);
    public static final SequenceType STRING_OPTIONAL = new SequenceType(AtomicItemType.STRING, Occurrence.ZERO_OR_ONE);
    public static final SequenceType STRING_STAR = new SequenceType(AtomicItemType.STRING, Occurrence.ZERO_OR_MORE);

    public static final SequenceType BOOLEAN = new SequenceType(AtomicItemType.BOOLEAN, Occurrence.EXACTLY_ONE);
    public static final SequenceType BOOLEAN_OPTIONAL = new SequenceType(AtomicItemType.BOOLEAN, Occurrence.ZERO_OR_ONE);

    public static final SequenceType INTEGER = new SequenceType(AtomicItemType.INTEGER, Occurrence.EXACTLY_ONE);
    public static final SequenceType INTEGER_OPTIONAL = new SequenceType(AtomicItemType.INTEGER, Occurrence.ZERO_OR_ONE);
    public static final SequenceType INTEGER_STAR = new SequenceType(AtomicItemType.INTEGER, Occurrence.ZERO_OR_MORE);

    public static final SequenceType DOUBLE = new SequenceType(AtomicItemType.DOUBLE, Occurrence.EXACTLY_ONE);
    public static final SequenceType DOUBLE_OPTIONAL = new SequenceType(AtomicItemType.DOUBLE, Occurrence.ZERO_OR_ONE);
    public static final SequenceType DECIMAL = new SequenceType(AtomicItemType.DECIMAL, Occurrence.EXACTLY_ONE);
    public static final SequenceType DECIMAL_OPTIONAL = new SequenceType(AtomicItemType.DECIMAL, Occurrence.ZERO_OR_ONE);
    public static final SequenceType FLOAT = new SequenceType(AtomicItemType.FLOAT, Occurrence.EXACTLY_ONE);
    public static final SequenceType FLOAT_OPTIONAL = new SequenceType(AtomicItemType.FLOAT, Occurrence.ZERO_OR_ONE);
    public static final SequenceType NUMERIC = new SequenceType(AtomicItemType.NUMERIC, Occurrence.EXACTLY_ONE);
    public static final SequenceType NUMERIC_OPTIONAL = new SequenceType(AtomicItemType.NUMERIC, Occurrence.ZERO_OR_ONE);

    public static final SequenceType DATE = new SequenceType(AtomicItemType.DATE, Occurrence.EXACTLY_ONE);
    public static final SequenceType DATE_OPTIONAL = new SequenceType(AtomicItemType.DATE, Occurrence.ZERO_OR_ONE);
    public static final SequenceType DATE_TIME = new SequenceType(AtomicItemType.DATE_TIME, Occurrence.EXACTLY_ONE);
    public static final SequenceType DATE_TIME_OPTIONAL = new SequenceType(AtomicItemType.DATE_TIME, Occurrence.ZERO_OR_ONE);
    public static final SequenceType TIME = new SequenceType(AtomicItemType.TIME, Occurrence.EXACTLY_ONE);
    public static final SequenceType TIME_OPTIONAL = new SequenceType(AtomicItemType.TIME, Occurrence.ZERO_OR_ONE);
    public static final SequenceType DURATION = new SequenceType(AtomicItemType.DURATION, Occurrence.EXACTLY_ONE);
    public static final SequenceType DURATION_OPTIONAL = new SequenceType(AtomicItemType.DURATION, Occurrence.ZERO_OR_ONE);
    public static final SequenceType DAY_TIME_DURATION = new SequenceType(AtomicItemType.DAY_TIME_DURATION, Occurrence.EXACTLY_ONE);
    public static final SequenceType DAY_TIME_DURATION_OPTIONAL = new SequenceType(AtomicItemType.DAY_TIME_DURATION, Occurrence.ZERO_OR_ONE);
    public static final SequenceType YEAR_MONTH_DURATION = new SequenceType(AtomicItemType.YEAR_MONTH_DURATION, Occurrence.EXACTLY_ONE);
    public static final SequenceType YEAR_MONTH_DURATION_OPTIONAL = new SequenceType(AtomicItemType.YEAR_MONTH_DURATION, Occurrence.ZERO_OR_ONE);

    public static final SequenceType G_YEAR_MONTH_OPTIONAL = new SequenceType(AtomicItemType.G_YEAR_MONTH, Occurrence.ZERO_OR_ONE);
    public static final SequenceType G_YEAR_OPTIONAL = new SequenceType(AtomicItemType.G_YEAR, Occurrence.ZERO_OR_ONE);
    public static final SequenceType G_MONTH_DAY_OPTIONAL = new SequenceType(AtomicItemType.G_MONTH_DAY, Occurrence.ZERO_OR_ONE);
    public static final SequenceType G_DAY_OPTIONAL = new SequenceType(AtomicItemType.G_DAY, Occurrence.ZERO_OR_ONE);
    public static final SequenceType G_MONTH_OPTIONAL = new SequenceType(AtomicItemType.G_MONTH, Occurrence.ZERO_OR_ONE);
    public static final SequenceType HEX_BINARY_OPTIONAL = new SequenceType(AtomicItemType.HEX_BINARY, Occurrence.ZERO_OR_ONE);
    public static final SequenceType BASE64_BINARY_OPTIONAL = new SequenceType(AtomicItemType.BASE64_BINARY, Occurrence.ZERO_OR_ONE);

    public static final SequenceType ANY_URI = new SequenceType(AtomicItemType.ANY_URI, Occurrence.EXACTLY_ONE);
    public static final SequenceType ANY_URI_OPTIONAL = new SequenceType(AtomicItemType.ANY_URI, Occurrence.ZERO_OR_ONE);
    public static final SequenceType QNAME = new SequenceType(AtomicItemType.QNAME, Occurrence.EXACTLY_ONE);
    public static final SequenceType QNAME_OPTIONAL = new SequenceType(AtomicItemType.QNAME, Occurrence.ZERO_OR_ONE);
    public static final SequenceType UNTYPED_ATOMIC = new SequenceType(AtomicItemType.UNTYPED_ATOMIC, Occurrence.EXACTLY_ONE);
    public static final SequenceType ANY_ATOMIC_TYPE = new SequenceType(AtomicItemType.ANY_ATOMIC_TYPE, Occurrence.EXACTLY_ONE);
    public static final SequenceType ANY_ATOMIC_TYPE_STAR = new SequenceType(AtomicItemType.ANY_ATOMIC_TYPE, Occurrence.ZERO_OR_MORE);
    public static final SequenceType ANY_ATOMIC_TYPE_OPTIONAL = new SequenceType(AtomicItemType.ANY_ATOMIC_TYPE, Occurrence.ZERO_OR_ONE);
    public static final SequenceType ERROR = new SequenceType(AtomicItemType.ERROR, Occurrence.EXACTLY_ONE);
    public static final SequenceType ERROR_OPTIONAL = new SequenceType(AtomicItemType.ERROR, Occurrence.ZERO_OR_ONE);

    public static final SequenceType ELEMENT_STAR = new SequenceType(ElementTest.ANY, Occurrence.ZERO_OR_MORE);
    public static final SequenceType ATTRIBUTE_STAR = new SequenceType(AttributeTest.ANY, Occurrence.ZERO_OR_MORE);
    public static final SequenceType ATTRIBUTE_OPTIONAL = new SequenceType(AttributeTest.ANY, Occurrence.ZERO_OR_ONE);

    public static final SequenceType MAP = new SequenceType(MapTest.ANY, Occurrence.EXACTLY_ONE);
    public static final SequenceType ARRAY = new SequenceType(ArrayTest.ANY, Occurrence.EXACTLY_ONE);
    public static final SequenceType FUNCTION = new SequenceType(FunctionTest.ANY, Occurrence.EXACTLY_ONE);

    public boolean allowsEmpty() {
        return occurrence.allows(0);
    }

    public SequenceType withOccurrence(Occurrence newOccurrence) {
        return new SequenceType(this.itemType, newOccurrence);
    }

    /**
     * Checks whether this SequenceType is a subtype of the specified target SequenceType.
     */
    public boolean isSubtypeOf(SequenceType other) {
        if (other == null || other == ANY) {
            return true;
        }
        if (this.occurrence == Occurrence.EMPTY) {
            return other.allowsEmpty();
        }
        if (this.itemType == AtomicItemType.ERROR && this.allowsEmpty()) {
            return other.allowsEmpty();
        }
        if (!this.occurrence.isSubtypeOf(other.occurrence)) {
            return false;
        }
        if (this.itemType == null) {
            return other.allowsEmpty();
        }
        if (other.itemType == null) {
            return false;
        }
        return this.itemType.isSubtypeOf(other.itemType);
    }

    /**
     * Checks if a runtime sequence matches this SequenceType.
     */
    public boolean matches(Sequence sequence) {
        if (sequence == null || sequence.isEmpty()) {
            return occurrence.allows(0);
        }
        if (sequence instanceof Item single) {
            return occurrence.allows(1) && itemType != null && itemType.matches(single);
        }
        int size = sequence.size();
        if (!occurrence.allows(size)) {
            return false;
        }
        if (itemType == null) {
            return false;
        }
        SequenceIterator it = sequence.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (!itemType.matches(item)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String toString() {
        if (occurrence == Occurrence.EMPTY || itemType == null) {
            return "empty-sequence()";
        }
        if (occurrence == Occurrence.EXACTLY_ONE) {
            return itemType.typeName();
        }
        if (itemType instanceof FunctionTest || itemType instanceof TypedFunctionTest) {
            return "(" + itemType.typeName() + ")" + occurrence.symbol();
        }
        return itemType.typeName() + occurrence.symbol();
    }
}
