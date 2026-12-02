// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

/**
 * Occurrence indicator for XDM SequenceTypes.
 */
public enum Occurrence {
    EXACTLY_ONE("", 1, 1),
    ZERO_OR_ONE("?", 0, 1),
    ZERO_OR_MORE("*", 0, Integer.MAX_VALUE),
    ONE_OR_MORE("+", 1, Integer.MAX_VALUE),
    EMPTY("empty-sequence()", 0, 0);

    private final String symbol;
    private final int min;
    private final int max;

    Occurrence(String symbol, int min, int max) {
        this.symbol = symbol;
        this.min = min;
        this.max = max;
    }

    public String symbol() {
        return symbol;
    }

    public int min() {
        return min;
    }

    public int max() {
        return max;
    }

    public boolean allows(int count) {
        return count >= min && count <= max;
    }

    public boolean isSubtypeOf(Occurrence other) {
        if (other == null) return true;
        return this.min >= other.min && this.max <= other.max;
    }
}
