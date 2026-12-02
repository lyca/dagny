// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xslt.model.TemplateRule;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Immutable sequence of {@link RuleEntry}s, pre-sorted according to XSLT precedence,
 * priority, and declaration order, with precomputed conflict group metadata.
 */
public final class RuleChain implements Iterable<RuleEntry> {

    private static final RuleEntry[] EMPTY_ARRAY = new RuleEntry[0];
    public static final RuleChain EMPTY = new RuleChain(EMPTY_ARRAY);

    private final RuleEntry[] entries;
    private final boolean hasConflicts;

    public RuleChain(RuleEntry[] entries) {
        this.entries = entries != null && entries.length > 0 ? entries.clone() : EMPTY_ARRAY;
        boolean conflict = false;
        for (RuleEntry e : this.entries) {
            if (e != null && e.hasConflict()) {
                conflict = true;
                break;
            }
        }
        this.hasConflicts = conflict;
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

    /**
     * Sorts the rule entries according to XSLT rule order (precedence DESC, priority DESC, declaration order DESC)
     * and assigns precomputed conflict group IDs to contiguous entries with identical (importPrecedence, priority)
     * that originate from different template declarations.
     */
    public static RuleChain sortAndMarkConflicts(List<RuleEntry> rules) {
        return sortAndMarkConflicts(rules, new AtomicInteger(0));
    }

    /**
     * Sorts the rule entries according to XSLT rule order (precedence DESC, priority DESC, declaration order DESC)
     * and assigns precomputed conflict group IDs using the provided counter to contiguous entries with identical
     * (importPrecedence, priority) that originate from different template declarations.
     */
    public static RuleChain sortAndMarkConflicts(List<RuleEntry> rules, AtomicInteger conflictGroupCounter) {
        if (rules == null || rules.isEmpty()) {
            return EMPTY;
        }
        if (rules.size() == 1) {
            RuleEntry single = rules.get(0);
            if (single.hasConflict()) {
                single = single.withConflictGroupId(-1);
            }
            return new RuleChain(new RuleEntry[]{single});
        }

        rules.sort(RuleEntry.COMPARATOR);

        if (conflictGroupCounter == null) {
            conflictGroupCounter = new AtomicInteger(0);
        }

        RuleEntry[] result = new RuleEntry[rules.size()];
        int n = rules.size();
        int i = 0;
        while (i < n) {
            int j = i + 1;
            int prec = rules.get(i).importPrecedence();
            double prio = rules.get(i).priority();

            while (j < n
                    && rules.get(j).importPrecedence() == prec
                    && Double.compare(rules.get(j).priority(), prio) == 0) {
                j++;
            }

            int count = j - i;
            if (count == 1) {
                RuleEntry entry = rules.get(i);
                result[i] = entry.hasConflict() ? entry.withConflictGroupId(-1) : entry;
            } else {
                boolean hasDifferentDeclarations = false;
                RuleEntry first = rules.get(i);
                for (int k = i + 1; k < j; k++) {
                    if (!first.isSameDeclaration(rules.get(k))) {
                        hasDifferentDeclarations = true;
                        break;
                    }
                }

                if (hasDifferentDeclarations) {
                    int groupId = conflictGroupCounter.getAndIncrement();
                    for (int k = i; k < j; k++) {
                        result[k] = rules.get(k).withConflictGroupId(groupId);
                    }
                } else {
                    for (int k = i; k < j; k++) {
                        RuleEntry entry = rules.get(k);
                        result[k] = entry.hasConflict() ? entry.withConflictGroupId(-1) : entry;
                    }
                }
            }
            i = j;
        }

        return new RuleChain(result);
    }

    public int size() {
        return entries.length;
    }

    public boolean isEmpty() {
        return entries.length == 0;
    }

    public boolean hasConflicts() {
        return hasConflicts;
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

    /**
     * Finds the index of the first rule entry holding the specified template rule, or -1 if not found.
     */
    public int indexOf(TemplateRule rule) {
        if (rule == null) {
            return -1;
        }
        for (int i = 0; i < entries.length; i++) {
            if (entries[i].rule() == rule) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Returns all rule entries in this chain belonging to the specified conflict group.
     */
    public List<RuleEntry> getConflictGroup(int conflictGroupId) {
        if (conflictGroupId < 0 || !hasConflicts) {
            return List.of();
        }
        List<RuleEntry> group = new ArrayList<>();
        for (RuleEntry e : entries) {
            if (e.conflictGroupId() == conflictGroupId) {
                group.add(e);
            }
        }
        return Collections.unmodifiableList(group);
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
