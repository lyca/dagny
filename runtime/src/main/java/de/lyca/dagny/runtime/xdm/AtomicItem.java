// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * An XDM Atomic Item representing a primitive value (e.g. xs:string, xs:integer, xs:boolean).
 */
public sealed interface AtomicItem extends Item
        permits NumericItem, BooleanValue, StringValue, UntypedAtomic, QNameValue,
                AnyUriValue, DoeStringValue, DateTimeValue, DateValue, DurationValue,
                TimeValue, BinaryValue, GregorianValue {

    AtomicType atomicType();

    /**
     * Returns the specific built-in schema subtype local name (e.g. "int", "NCName")
     * if this item carries a derived atomic type annotation, or null otherwise.
     */
    default String schemaTypeName() {
        return null;
    }

    default boolean asBoolean() {
        throw new UnsupportedOperationException("Cannot treat " + atomicType() + " as boolean");
    }

    default long asLong() {
        throw new UnsupportedOperationException("Cannot treat " + atomicType() + " as long");
    }

    default BigInteger asBigInteger() {
        if (this instanceof IntegerItem ii) {
            return ii.asBigInteger();
        }
        return asBigDecimal().toBigInteger();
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
