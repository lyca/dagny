package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.Item;

/**
 * ItemType representing W3C XML Schema atomic types and XDM atomic types.
 */
public enum AtomicItemType implements ItemType {
    ANY_ATOMIC_TYPE("xs:anyAtomicType", null),
    STRING("xs:string", AtomicType.STRING),
    UNTYPED_ATOMIC("xs:untypedAtomic", AtomicType.UNTYPED_ATOMIC),
    BOOLEAN("xs:boolean", AtomicType.BOOLEAN),
    INTEGER("xs:integer", AtomicType.INTEGER),
    DECIMAL("xs:decimal", AtomicType.DECIMAL),
    DOUBLE("xs:double", AtomicType.DOUBLE),
    FLOAT("xs:float", AtomicType.FLOAT),
    NUMERIC("xs:numeric", null),
    DATE("xs:date", AtomicType.DATE),
    DATE_TIME("xs:dateTime", AtomicType.DATE_TIME),
    TIME("xs:time", AtomicType.TIME),
    DURATION("xs:duration", AtomicType.DURATION),
    ANY_URI("xs:anyURI", AtomicType.ANY_URI),
    QNAME("xs:QName", AtomicType.QNAME);

    private final String typeName;
    private final AtomicType targetAtomicType;

    AtomicItemType(String typeName, AtomicType targetAtomicType) {
        this.typeName = typeName;
        this.targetAtomicType = targetAtomicType;
    }

    public AtomicType targetAtomicType() {
        return targetAtomicType;
    }

    @Override
    public boolean matches(Item item) {
        if (!(item instanceof AtomicItem atomic)) {
            return false;
        }
        if (this == ANY_ATOMIC_TYPE) {
            return true;
        }
        AtomicType itemType = atomic.atomicType();
        if (this == NUMERIC) {
            return itemType == AtomicType.INTEGER
                    || itemType == AtomicType.DECIMAL
                    || itemType == AtomicType.DOUBLE
                    || itemType == AtomicType.FLOAT;
        }
        if (this == DOUBLE) {
            return itemType == AtomicType.DOUBLE
                    || itemType == AtomicType.FLOAT
                    || itemType == AtomicType.DECIMAL
                    || itemType == AtomicType.INTEGER;
        }
        if (this == FLOAT) {
            return itemType == AtomicType.FLOAT
                    || itemType == AtomicType.DECIMAL
                    || itemType == AtomicType.INTEGER;
        }
        if (this == DECIMAL) {
            return itemType == AtomicType.DECIMAL || itemType == AtomicType.INTEGER;
        }
        if (this == STRING) {
            return itemType == AtomicType.STRING || itemType == AtomicType.ANY_URI;
        }
        return itemType == targetAtomicType;
    }

    @Override
    public String typeName() {
        return typeName;
    }

    @Override
    public String toString() {
        return typeName();
    }
}
