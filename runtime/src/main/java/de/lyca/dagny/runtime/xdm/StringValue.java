// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.util.Objects;

/**
 * An XDM xs:string (or built-in string subtype) atomic value.
 */
public final class StringValue implements AtomicItem {

    public static final StringValue EMPTY = new StringValue("", null);

    private final String value;
    private final String schemaTypeName;

    public StringValue(String value) {
        this(value, null);
    }

    public StringValue(String value, String schemaTypeName) {
        this.value = Objects.requireNonNull(value, "value must not be null");
        this.schemaTypeName = schemaTypeName;
    }

    public static StringValue of(String value) {
        if (value == null || value.isEmpty()) {
            return EMPTY;
        }
        return new StringValue(value, null);
    }

    public static StringValue of(String value, String schemaTypeName) {
        if (schemaTypeName == null || "string".equals(schemaTypeName)) {
            return of(value);
        }
        return new StringValue(value != null ? value : "", schemaTypeName);
    }

    public String value() {
        return value;
    }

    @Override
    public String schemaTypeName() {
        return schemaTypeName;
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
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StringValue other)) return false;
        return Objects.equals(value, other.value);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
