package de.lyca.dagny.runtime.xdm;

import java.util.Objects;

/**
 * An XDM xs:string atomic value.
 */
public record StringValue(String value) implements AtomicItem {

    public static final StringValue EMPTY = new StringValue("");

    public StringValue {
        Objects.requireNonNull(value, "value must not be null");
    }

    public static StringValue of(String value) {
        if (value == null || value.isEmpty()) {
            return EMPTY;
        }
        return new StringValue(value);
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.STRING;
    }

    @Override
    public String stringValue() {
        return value;
    }

    @Override
    public String toString() {
        return value;
    }
}
