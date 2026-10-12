package de.lyca.dagny.compiler.xslt.dispatch;

import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Immutable sequence of {@link RuleEntry}s, pre-sorted according to XSLT precedence,
 * priority, and declaration order.
 */
public final class RuleChain implements Iterable<RuleEntry> {

    private static final RuleEntry[] EMPTY_ARRAY = new RuleEntry[0];
    public static final RuleChain EMPTY = new RuleChain(EMPTY_ARRAY);

    private final RuleEntry[] entries;

    public RuleChain(RuleEntry[] entries) {
        this.entries = entries != null && entries.length > 0 ? entries.clone() : EMPTY_ARRAY;
    }

    public static RuleChain of(RuleEntry... entries) {
        if (entries == null || entries.length == 0) {
            return EMPTY;
        }
        return new RuleChain(entries);
    }

    public static RuleChain of(List<RuleEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return EMPTY;
        }
        return new RuleChain(entries.toArray(RuleEntry[]::new));
    }

    public int size() {
        return entries.length;
    }

    public boolean isEmpty() {
        return entries.length == 0;
    }

    public RuleEntry get(int index) {
        return entries[index];
    }

    public RuleEntry[] rawEntries() {
        return entries;
    }

    public List<RuleEntry> asList() {
        return List.of(entries);
    }

    public RuleChain concat(RuleChain other) {
        if (other == null || other.isEmpty()) {
            return this;
        }
        if (this.isEmpty()) {
            return other;
        }
        RuleEntry[] combined = new RuleEntry[this.entries.length + other.entries.length];
        System.arraycopy(this.entries, 0, combined, 0, this.entries.length);
        System.arraycopy(other.entries, 0, combined, this.entries.length, other.entries.length);
        return new RuleChain(combined);
    }

    @Override
    public Iterator<RuleEntry> iterator() {
        return new Iterator<>() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < entries.length;
            }

            @Override
            public RuleEntry next() {
                if (cursor >= entries.length) {
                    throw new NoSuchElementException();
                }
                return entries[cursor++];
            }
        };
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RuleChain that)) return false;
        return Arrays.equals(entries, that.entries);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(entries);
    }

    @Override
    public String toString() {
        return "RuleChain" + Arrays.toString(entries);
    }
}
