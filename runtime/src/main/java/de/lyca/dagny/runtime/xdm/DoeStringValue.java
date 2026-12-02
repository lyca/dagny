// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

public record DoeStringValue(String value) implements AtomicItem {

    public static DoeStringValue of(String value) {
        return new DoeStringValue(value != null ? value : "");
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.STRING;
    }

    @Override
    public String stringValue() {
        return value != null ? value : "";
    }

    @Override
    public String toString() {
        return value != null ? value : "";
    }
}
