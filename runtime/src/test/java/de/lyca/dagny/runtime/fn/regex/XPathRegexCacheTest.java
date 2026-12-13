// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn.regex;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.fn.StringFunctions;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XPathRegexCacheTest {

    @BeforeEach
    void resetCache() {
        XPathRegexCache.clearForTesting();
    }

    @Test
    @DisplayName("Caches compiled regex by (regex, flags) with reference equality and canonical flags")
    void testReferenceEqualityAndFlagCanonicalization() {
        int flags1 = XPathRegexCache.parseFlags("im", "FORX0001");
        int flags2 = XPathRegexCache.parseFlags("miim", "FORX0001");
        assertThat(flags1).isEqualTo(flags2);

        XPathRegexCache.CompiledRegex first = XPathRegexCache.compile("(\\p{L}+)-([0-9]+)", flags1, "FORX0002");
        XPathRegexCache.CompiledRegex second = XPathRegexCache.compile("(\\p{L}+)-([0-9]+)", flags2, "FORX0002");
        XPathRegexCache.CompiledRegex differentFlags = XPathRegexCache.compile("(\\p{L}+)-([0-9]+)", 0, "FORX0002");

        assertThat(second).isSameAs(first);
        assertThat(second.pattern()).isSameAs(first.pattern());
        assertThat(second.groupParents()).isSameAs(first.groupParents());
        assertThat(differentFlags).isNotSameAs(first);
        assertThat(first.matchesEmpty()).isFalse();
        assertThat(first.groupParents()).containsExactly(0, 0, 0);
    }

    @Test
    @DisplayName("Precomputes matchesEmpty and lazily computes nested/literal groupParents")
    void testMatchesEmptyAndGroupParents() {
        assertThat(XPathRegexCache.compile("", 0, "FORX0002").matchesEmpty()).isTrue();
        assertThat(XPathRegexCache.compile("a*", 0, "FORX0002").matchesEmpty()).isTrue();
        assertThat(XPathRegexCache.compile("(foo)?", 0, "FORX0002").matchesEmpty()).isTrue();
        assertThat(XPathRegexCache.compile("a+", 0, "FORX0002").matchesEmpty()).isFalse();

        int qFlag = XPathRegexCache.parseFlags("q", "FORX0001");
        assertThat(XPathRegexCache.compile("a*", qFlag, "FORX0002").matchesEmpty()).isFalse();
        assertThat(XPathRegexCache.compile("", qFlag, "FORX0002").matchesEmpty()).isTrue();
        assertThat(XPathRegexCache.compile("(a)(b)", qFlag, "FORX0002").groupParents()).containsExactly(0);

        int xFlag = XPathRegexCache.parseFlags("x", "FORX0001");
        XPathRegexCache.CompiledRegex nested = XPathRegexCache.compile("( a (?: b (c) ) )", xFlag, "FORX0002");
        assertThat(nested.groupParents()).containsExactly(0, 0, 1);
    }

    @Test
    @DisplayName("Maps invalid flag and invalid regex error codes cleanly without caching errors")
    void testErrorCodeMappingAndNoErrorCaching() {
        assertThat(XPathRegexCache.parseFlags(null, "FORX0001")).isZero();
        assertThat(XPathRegexCache.parseFlags("", "XTDE1145")).isZero();
        assertThat(XPathRegexCache.parseFlags("ssmixxxm", "XTDE1145"))
                .isEqualTo(Pattern.DOTALL | Pattern.MULTILINE | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.COMMENTS);

        assertThatThrownBy(() -> XPathRegexCache.parseFlags("z", "FORX0001"))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("FORX0001");

        assertThatThrownBy(() -> XPathRegexCache.parseFlags(" ", "XTDE1145"))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("XTDE1145");

        int before = XPathRegexCache.cacheSize();

        assertThatThrownBy(() -> XPathRegexCache.compile("[a--b]", 0, "FORX0002"))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("FORX0002");

        assertThatThrownBy(() -> XPathRegexCache.compile("[a--b]", 0, "XTDE1140"))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("XTDE1140");

        assertThatThrownBy(() -> XPathRegexCache.compile("[unclosed", 0, "XTDE1140"))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("XTDE1140");

        assertThat(XPathRegexCache.cacheSize()).isEqualTo(before);
    }

    @Test
    @DisplayName("Enforces MAX_ENTRIES bound beyond 512 unique patterns and keeps caching subsequent hot patterns")
    void testBoundedCacheCapacity() {
        for (int i = 0; i < XPathRegexCache.MAX_ENTRIES * 2 + 128; i++) {
            XPathRegexCache.CompiledRegex compiled = XPathRegexCache.compile("token_" + i + "_\\d+", 0, "FORX0002");
            assertThat(compiled.pattern().matcher("token_" + i + "_42").matches()).isTrue();
            assertThat(XPathRegexCache.cacheSize()).isLessThanOrEqualTo(XPathRegexCache.MAX_ENTRIES);
        }

        // After overflow rotations, a hot pattern must still be cached and reused by identity.
        XPathRegexCache.CompiledRegex hot1 = XPathRegexCache.compile("hot_pattern_\\p{L}+", 0, "FORX0002");
        XPathRegexCache.CompiledRegex hot2 = XPathRegexCache.compile("hot_pattern_\\p{L}+", 0, "FORX0002");
        assertThat(hot2).isSameAs(hot1);
        assertThat(XPathRegexCache.cacheSize()).isLessThanOrEqualTo(XPathRegexCache.MAX_ENTRIES);
    }

    @Test
    @DisplayName("Supports concurrent Virtual Thread access with mixed hot, dynamic, and invalid patterns")
    void testConcurrentVirtualThreads() throws Exception {
        int threads = 32;
        int iterationsPerThread = 40;

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<Void>> tasks = new ArrayList<>(threads);
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                tasks.add(() -> {
                    for (int i = 0; i < iterationsPerThread; i++) {
                        // Shared hot pattern
                        XPathRegexCache.CompiledRegex shared = XPathRegexCache.compile(
                                "^\\p{Lu}\\p{Ll}+-(\\d{2,4})$", 0, "FORX0002");
                        assertThat(shared.pattern().matcher("Alpha-2026").matches()).isTrue();
                        assertThat(shared.groupParents()).containsExactly(0, 0);

                        // Dynamic unique pattern (total 32 * 40 = 1280 > MAX_ENTRIES)
                        String dyn = "vt_" + tid + "_" + i + "_\\w+";
                        XPathRegexCache.CompiledRegex dynamic = XPathRegexCache.compile(dyn, 0, "XTDE1140");
                        assertThat(dynamic.pattern().matcher("vt_" + tid + "_" + i + "_ok").matches()).isTrue();

                        // Occasional invalid pattern must still throw cleanly
                        if (i % 10 == 0) {
                            assertThatThrownBy(() -> XPathRegexCache.compile("(unclosed_" + tid, 0, "XTDE1140"))
                                    .isInstanceOf(DynamicError.class)
                                    .extracting(e -> ((DynamicError) e).errorCode())
                                    .isEqualTo("XTDE1140");
                        }
                    }
                    return null;
                });
            }

            List<Future<Void>> futures = executor.invokeAll(tasks);
            for (Future<Void> future : futures) {
                future.get();
            }
        }

        assertThat(XPathRegexCache.cacheSize()).isLessThanOrEqualTo(XPathRegexCache.MAX_ENTRIES);
    }

    @Test
    @DisplayName("Performance budget: 10,000 fn:matches calls with complex Unicode XPath regex complete under 100 ms")
    void testTenThousandUnicodeMatchesPerformanceBudget() {
        StringValue input = StringValue.of("Dagny_Engine/\u00E4\u00F6\u00FC/bcd/2026");
        StringValue pattern = StringValue.of("^\\i\\c*/\\p{IsLatin-1Supplement}+/[a-z-[aeiou]]+/[0-9]{4}$");
        StringValue flags = StringValue.of("");

        // Warmup JIT and populate cache
        for (int i = 0; i < 2_000; i++) {
            if (StringFunctions.matches(input, pattern, flags) != BooleanValue.TRUE) {
                throw new AssertionError("Warmup match failed");
            }
        }

        int matched = 0;
        long startNanos = System.nanoTime();
        for (int i = 0; i < 10_000; i++) {
            if (StringFunctions.matches(input, pattern, flags) == BooleanValue.TRUE) {
                matched++;
            }
        }
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;

        assertThat(matched).isEqualTo(10_000);
        assertThat(elapsedMs)
                .as("10,000 cached fn:matches calls should complete well under 100 ms (took %d ms)", elapsedMs)
                .isLessThan(100L);
    }
}
