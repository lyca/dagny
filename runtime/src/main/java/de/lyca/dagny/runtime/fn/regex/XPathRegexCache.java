// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn.regex;

import de.lyca.dagny.runtime.error.DynamicError;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Thread-safe, lock-free, bounded cache for translated and compiled XPath 3.1 / XSLT 3.0
 * regular expressions.
 *
 * <p>Caches {@link CompiledRegex} entries keyed by {@code (regex, flags)}, precomputing
 * {@code matchesEmpty} once per unique pattern and lazily computing capturing-group parent
 * relationships for {@code fn:analyze-string}. Invalid regular expressions are never cached.
 */
public final class XPathRegexCache {

    static final int MAX_ENTRIES = 512;

    private record RegexKey(String regex, int flags) {}

    private static final class CacheGeneration {
        final ConcurrentHashMap<RegexKey, CompiledRegex> map = new ConcurrentHashMap<>();
        final AtomicInteger count = new AtomicInteger();

        CompiledRegex putIfSpace(RegexKey key, CompiledRegex value) {
            if (!tryReserveSlot()) {
                return null;
            }
            CompiledRegex raced = map.putIfAbsent(key, value);
            if (raced != null) {
                count.decrementAndGet();
                return raced;
            }
            return value;
        }

        private boolean tryReserveSlot() {
            while (true) {
                int current = count.get();
                if (current >= MAX_ENTRIES) return false;
                if (count.compareAndSet(current, current + 1)) return true;
            }
        }
    }

    /**
     * Immutable compiled XPath regex entry with precomputed zero-length match status
     * and lazily cached capturing-group parent hierarchy.
     */
    public static final class CompiledRegex {
        private static final int[] LITERAL_GROUP_PARENTS = new int[1];

        private final Pattern pattern;
        private final boolean matchesEmpty;
        private final String rawRegex;
        private final int flags;
        private volatile int[] groupParents;

        private CompiledRegex(Pattern pattern, boolean matchesEmpty, String rawRegex, int flags) {
            this.pattern = pattern;
            this.matchesEmpty = matchesEmpty;
            this.rawRegex = rawRegex;
            this.flags = flags;
        }

        public Pattern pattern() { return pattern; }
        public boolean matchesEmpty() { return matchesEmpty; }

        public int[] groupParents() {
            int[] cached = groupParents;
            if (cached != null) {
                return cached;
            }
            int[] computed;
            if ((flags & Pattern.LITERAL) != 0) {
                computed = LITERAL_GROUP_PARENTS;
            } else {
                String groupRegex = (flags & Pattern.COMMENTS) != 0
                        ? XPathRegexProperties.stripCommentsWhitespace(rawRegex)
                        : rawRegex;
                computed = XPathRegexProperties.computeGroupParents(groupRegex);
            }
            groupParents = computed;
            return computed;
        }
    }

    private static final AtomicReference<CacheGeneration> CURRENT = new AtomicReference<>(new CacheGeneration());

    private XPathRegexCache() {}

    /**
     * Parses an XPath 3.1 / XSLT 3.0 regex flags string into a {@link Pattern} flag bitmask.
     * Per F&amp;O 3.1 §5.6.2 and XSLT 3.0 §15.2, valid flags ({@code s}, {@code m}, {@code i},
     * {@code x}, {@code q}) may appear in any order and may be repeated.
     */
    public static int parseFlags(String flagsStr, String invalidFlagErrorCode) {
        if (flagsStr == null || flagsStr.isEmpty()) {
            return 0;
        }
        int flags = 0;
        for (int i = 0; i < flagsStr.length(); i++) {
            char ch = flagsStr.charAt(i);
            switch (ch) {
                case 's' -> flags |= Pattern.DOTALL;
                case 'm' -> flags |= Pattern.MULTILINE;
                case 'i' -> flags |= Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
                case 'x' -> flags |= Pattern.COMMENTS;
                case 'q' -> flags |= Pattern.LITERAL;
                default -> throw new DynamicError(invalidFlagErrorCode, "Invalid regex flag: '" + ch + "'");
            }
        }
        return flags;
    }

    /**
     * Looks up or compiles an XPath/XSLT regex for the given canonical flag bitmask.
     * Invalid patterns are not cached and raise a {@link DynamicError} with {@code invalidRegexErrorCode}.
     */
    public static CompiledRegex compile(String regex, int flags, String invalidRegexErrorCode) {
        Objects.requireNonNull(regex, "regex must not be null");
        Objects.requireNonNull(invalidRegexErrorCode, "invalidRegexErrorCode must not be null");

        RegexKey key = new RegexKey(regex, flags);
        CacheGeneration gen = CURRENT.get();
        CompiledRegex cached = gen.map.get(key);
        if (cached != null) {
            return cached;
        }

        CompiledRegex created = compileUncached(regex, flags, invalidRegexErrorCode);
        CompiledRegex stored = gen.putIfSpace(key, created);
        if (stored != null) {
            return stored;
        }

        CacheGeneration next = new CacheGeneration();
        CacheGeneration active = CURRENT.compareAndSet(gen, next) ? next : CURRENT.get();
        CompiledRegex rotated = active.putIfSpace(key, created);
        return rotated != null ? rotated : created;
    }

    static int cacheSize() { return CURRENT.get().map.size(); }
    static void clearForTesting() { CURRENT.set(new CacheGeneration()); }

    private static CompiledRegex compileUncached(String regex, int flags, String invalidRegexErrorCode) {
        int javaFlags = (flags & ~Pattern.COMMENTS) | Pattern.UNIX_LINES;
        Pattern pattern;
        try {
            if ((flags & Pattern.LITERAL) != 0) {
                pattern = Pattern.compile(regex, javaFlags);
            } else {
                String translated = XPathRegexTranslator.translate(regex, flags);
                pattern = Pattern.compile(translated, javaFlags);
            }
        } catch (DynamicError e) {
            if (invalidRegexErrorCode.equals(e.errorCode())) {
                throw e;
            }
            throw new DynamicError(invalidRegexErrorCode, "Invalid regular expression: " + regex, e);
        } catch (Exception e) {
            throw new DynamicError(invalidRegexErrorCode, "Invalid regular expression: " + regex, e);
        }
        boolean matchesEmpty = pattern.matcher("").matches();
        return new CompiledRegex(pattern, matchesEmpty, regex, flags);
    }
}
