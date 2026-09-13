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
    public static final SequenceType DECIMAL = new SequenceType(AtomicItemType.DECIMAL, Occurrence.EXACTLY_ONE);

    public static final SequenceType MAP = new SequenceType(MapTest.ANY, Occurrence.EXACTLY_ONE);
    public static final SequenceType ARRAY = new SequenceType(ArrayTest.ANY, Occurrence.EXACTLY_ONE);
    public static final SequenceType FUNCTION = new SequenceType(FunctionTest.ANY, Occurrence.EXACTLY_ONE);

    public boolean allowsEmpty() {
        return occurrence.allows(0);
    }

    /**\n     * Checks whether this SequenceType is a subtype of the specified target SequenceType.\n     */
    public boolean isSubtypeOf(SequenceType other) {
        if (other == null || other == ANY) {
            return true;
        }
        if (this.occurrence == Occurrence.EMPTY) {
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
