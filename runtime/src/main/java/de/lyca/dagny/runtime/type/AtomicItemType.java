// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.Item;

import java.util.HashMap;
import java.util.Map;

/**
 * ItemType representing W3C XML Schema atomic types, built-in derived atomic types,
 * and XDM union/special atomic types.
 */
public enum AtomicItemType implements ItemType {
    ANY_ATOMIC_TYPE("xs:anyAtomicType", null, null),
    STRING("xs:string", AtomicType.STRING, ANY_ATOMIC_TYPE),
    NORMALIZED_STRING("xs:normalizedString", AtomicType.STRING, STRING),
    TOKEN("xs:token", AtomicType.STRING, NORMALIZED_STRING),
    LANGUAGE("xs:language", AtomicType.STRING, TOKEN),
    NMTOKEN("xs:NMTOKEN", AtomicType.STRING, TOKEN),
    NAME("xs:Name", AtomicType.STRING, TOKEN),
    NCNAME("xs:NCName", AtomicType.STRING, NAME),
    ID("xs:ID", AtomicType.STRING, NCNAME),
    IDREF("xs:IDREF", AtomicType.STRING, NCNAME),
    ENTITY("xs:ENTITY", AtomicType.STRING, NCNAME),
    UNTYPED_ATOMIC("xs:untypedAtomic", AtomicType.UNTYPED_ATOMIC, ANY_ATOMIC_TYPE),
    BOOLEAN("xs:boolean", AtomicType.BOOLEAN, ANY_ATOMIC_TYPE),
    DECIMAL("xs:decimal", AtomicType.DECIMAL, ANY_ATOMIC_TYPE),
    INTEGER("xs:integer", AtomicType.INTEGER, DECIMAL),
    NON_POSITIVE_INTEGER("xs:nonPositiveInteger", AtomicType.INTEGER, INTEGER),
    NEGATIVE_INTEGER("xs:negativeInteger", AtomicType.INTEGER, NON_POSITIVE_INTEGER),
    LONG("xs:long", AtomicType.INTEGER, INTEGER),
    INT("xs:int", AtomicType.INTEGER, LONG),
    SHORT("xs:short", AtomicType.INTEGER, INT),
    BYTE("xs:byte", AtomicType.INTEGER, SHORT),
    NON_NEGATIVE_INTEGER("xs:nonNegativeInteger", AtomicType.INTEGER, INTEGER),
    UNSIGNED_LONG("xs:unsignedLong", AtomicType.INTEGER, NON_NEGATIVE_INTEGER),
    UNSIGNED_INT("xs:unsignedInt", AtomicType.INTEGER, UNSIGNED_LONG),
    UNSIGNED_SHORT("xs:unsignedShort", AtomicType.INTEGER, UNSIGNED_INT),
    UNSIGNED_BYTE("xs:unsignedByte", AtomicType.INTEGER, UNSIGNED_SHORT),
    POSITIVE_INTEGER("xs:positiveInteger", AtomicType.INTEGER, NON_NEGATIVE_INTEGER),
    DOUBLE("xs:double", AtomicType.DOUBLE, ANY_ATOMIC_TYPE),
    FLOAT("xs:float", AtomicType.FLOAT, ANY_ATOMIC_TYPE),
    NUMERIC("xs:numeric", null, ANY_ATOMIC_TYPE),
    DATE("xs:date", AtomicType.DATE, ANY_ATOMIC_TYPE),
    DATE_TIME("xs:dateTime", AtomicType.DATE_TIME, ANY_ATOMIC_TYPE),
    DATE_TIME_STAMP("xs:dateTimeStamp", AtomicType.DATE_TIME, DATE_TIME),
    TIME("xs:time", AtomicType.TIME, ANY_ATOMIC_TYPE),
    DURATION("xs:duration", AtomicType.DURATION, ANY_ATOMIC_TYPE),
    DAY_TIME_DURATION("xs:dayTimeDuration", AtomicType.DAY_TIME_DURATION, DURATION),
    YEAR_MONTH_DURATION("xs:yearMonthDuration", AtomicType.YEAR_MONTH_DURATION, DURATION),
    G_YEAR_MONTH("xs:gYearMonth", AtomicType.G_YEAR_MONTH, ANY_ATOMIC_TYPE),
    G_YEAR("xs:gYear", AtomicType.G_YEAR, ANY_ATOMIC_TYPE),
    G_MONTH_DAY("xs:gMonthDay", AtomicType.G_MONTH_DAY, ANY_ATOMIC_TYPE),
    G_DAY("xs:gDay", AtomicType.G_DAY, ANY_ATOMIC_TYPE),
    G_MONTH("xs:gMonth", AtomicType.G_MONTH, ANY_ATOMIC_TYPE),
    HEX_BINARY("xs:hexBinary", AtomicType.HEX_BINARY, ANY_ATOMIC_TYPE),
    BASE64_BINARY("xs:base64Binary", AtomicType.BASE64_BINARY, ANY_ATOMIC_TYPE),
    ANY_URI("xs:anyURI", AtomicType.ANY_URI, ANY_ATOMIC_TYPE),
    QNAME("xs:QName", AtomicType.QNAME, ANY_ATOMIC_TYPE),
    NOTATION("xs:NOTATION", null, ANY_ATOMIC_TYPE),
    ERROR("xs:error", null, ANY_ATOMIC_TYPE);

    private static final Map<String, AtomicItemType> BY_LOCAL_NAME = new HashMap<>();

    static {
        for (AtomicItemType t : values()) {
            BY_LOCAL_NAME.put(t.localName, t);
        }
    }

    private final String typeName;
    private final String localName;
    private final AtomicType targetAtomicType;
    private final AtomicItemType parent;

    AtomicItemType(String typeName, AtomicType targetAtomicType, AtomicItemType parent) {
        this.typeName = typeName;
        int colon = typeName.indexOf(':');
        this.localName = colon >= 0 ? typeName.substring(colon + 1) : typeName;
        this.targetAtomicType = targetAtomicType;
        this.parent = parent;
    }

    public String localName() {
        return localName;
    }

    public AtomicType targetAtomicType() {
        return targetAtomicType;
    }

    public AtomicItemType parentType() {
        return parent;
    }

    public static AtomicItemType fromSchemaTypeName(String localName) {
        return localName != null ? BY_LOCAL_NAME.get(localName) : null;
    }

    public boolean isSubtypeOfAtomic(AtomicItemType target) {
        if (target == null) {
            return false;
        }
        if (this == target || target == ANY_ATOMIC_TYPE) {
            return true;
        }
        if (target == NUMERIC) {
            return this == NUMERIC || this == FLOAT || this == DOUBLE || isSubtypeOfAtomic(DECIMAL);
        }
        for (AtomicItemType cur = this.parent; cur != null; cur = cur.parent) {
            if (cur == target) {
                return true;
            }
        }
        return false;
    }

    public static AtomicItemType runtimeTypeOf(AtomicItem item) {
        if (item == null) {
            return ANY_ATOMIC_TYPE;
        }
        String schemaName = item.schemaTypeName();
        if (schemaName != null) {
            AtomicItemType annotated = BY_LOCAL_NAME.get(schemaName);
            if (annotated != null) {
                return annotated;
            }
        }
        return switch (item.atomicType()) {
            case STRING -> STRING;
            case UNTYPED_ATOMIC -> UNTYPED_ATOMIC;
            case BOOLEAN -> BOOLEAN;
            case INTEGER -> INTEGER;
            case DECIMAL -> DECIMAL;
            case DOUBLE -> DOUBLE;
            case FLOAT -> FLOAT;
            case DATE -> DATE;
            case DATE_TIME -> DATE_TIME;
            case TIME -> TIME;
            case DURATION -> DURATION;
            case DAY_TIME_DURATION -> DAY_TIME_DURATION;
            case YEAR_MONTH_DURATION -> YEAR_MONTH_DURATION;
            case G_YEAR_MONTH -> G_YEAR_MONTH;
            case G_YEAR -> G_YEAR;
            case G_MONTH_DAY -> G_MONTH_DAY;
            case G_DAY -> G_DAY;
            case G_MONTH -> G_MONTH;
            case HEX_BINARY -> HEX_BINARY;
            case BASE64_BINARY -> BASE64_BINARY;
            case ANY_URI -> ANY_URI;
            case QNAME -> QNAME;
        };
    }

    @Override
    public boolean matches(Item item) {
        if (this == ERROR || this == NOTATION) {
            return false;
        }
        if (!(item instanceof AtomicItem atomic)) {
            return false;
        }
        if (this == ANY_ATOMIC_TYPE) {
            return true;
        }
        return runtimeTypeOf(atomic).isSubtypeOfAtomic(this);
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
