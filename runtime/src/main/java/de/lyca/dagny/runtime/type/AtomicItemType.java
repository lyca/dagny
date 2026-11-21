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
    DAY_TIME_DURATION("xs:dayTimeDuration", AtomicType.DAY_TIME_DURATION),
    YEAR_MONTH_DURATION("xs:yearMonthDuration", AtomicType.YEAR_MONTH_DURATION),
    G_YEAR_MONTH("xs:gYearMonth", AtomicType.G_YEAR_MONTH),
    G_YEAR("xs:gYear", AtomicType.G_YEAR),
    G_MONTH_DAY("xs:gMonthDay", AtomicType.G_MONTH_DAY),
    G_DAY("xs:gDay", AtomicType.G_DAY),
    G_MONTH("xs:gMonth", AtomicType.G_MONTH),
    HEX_BINARY("xs:hexBinary", AtomicType.HEX_BINARY),
    BASE64_BINARY("xs:base64Binary", AtomicType.BASE64_BINARY),
    ANY_URI("xs:anyURI", AtomicType.ANY_URI),
    QNAME("xs:QName", AtomicType.QNAME),
    ERROR("xs:error", null);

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
        if (this == ERROR) {
            return false;
        }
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
        if (this == DECIMAL) {
            return itemType == AtomicType.DECIMAL || itemType == AtomicType.INTEGER;
        }
        if (this == DURATION) {
            return itemType == AtomicType.DURATION
                    || itemType == AtomicType.DAY_TIME_DURATION
                    || itemType == AtomicType.YEAR_MONTH_DURATION;
        }
        if (this == DAY_TIME_DURATION) {
            return itemType == AtomicType.DAY_TIME_DURATION;
        }
        if (this == YEAR_MONTH_DURATION) {
            return itemType == AtomicType.YEAR_MONTH_DURATION;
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
