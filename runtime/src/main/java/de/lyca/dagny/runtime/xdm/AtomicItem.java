package de.lyca.dagny.runtime.xdm;

import java.math.BigDecimal;

/**
 * An XDM Atomic Item representing a primitive value (e.g. xs:string, xs:integer, xs:boolean).
 */
public interface AtomicItem extends Item {

    AtomicType atomicType();

    default boolean asBoolean() {
        throw new UnsupportedOperationException("Cannot treat " + atomicType() + " as boolean");
    }

    default long asLong() {
        throw new UnsupportedOperationException("Cannot treat " + atomicType() + " as long");
    }

    default double asDouble() {
        throw new UnsupportedOperationException("Cannot treat " + atomicType() + " as double");
    }

    default float asFloat() {
        return (float) asDouble();
    }

    default BigDecimal asBigDecimal() {
        throw new UnsupportedOperationException("Cannot treat " + atomicType() + " as BigDecimal");
    }
}
