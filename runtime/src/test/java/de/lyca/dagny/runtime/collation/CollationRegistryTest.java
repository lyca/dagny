// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.transform.Controller;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CollationRegistryTest {

    private static final String QT_FOTS_CASEBLIND_URI =
            "http://www.w3.org/2010/09/qt-fots-catalog/collation/caseblind";

    @Test
    void dynamicUcaCacheRemainsBoundedFor5000DistinctUris() {
        CollationRegistry.clearDynamicCache();
        for (int i = 0; i < 5_000; i++) {
            String uri = "http://www.w3.org/2013/collation/UCA?fallback=yes;k=" + i;
            Collation c = CollationRegistry.getCollation(uri);
            assertThat(c).isNotNull();
            assertThat(c.compare("abc", "def")).isEqualTo(-1);
            assertThat(CollationRegistry.dynamicCacheSize())
                    .isLessThanOrEqualTo(CollationRegistry.MAX_DYNAMIC_CACHE_ENTRIES);
        }
        assertThat(CollationRegistry.dynamicCacheSize())
                .isEqualTo(CollationRegistry.MAX_DYNAMIC_CACHE_ENTRIES);

        // Built-in static collations remain resolvable without occupying dynamic cache slots
        assertThat(CollationRegistry.getCollation(CollationRegistry.CODEPOINT_URI))
                .isSameAs(CodepointCollation.INSTANCE);
        assertThat(CollationRegistry.getCollation(CollationRegistry.HTML_ASCII_URI))
                .isSameAs(HtmlAsciiCaseInsensitiveCollation.INSTANCE);
        assertThat(CollationRegistry.getCollation(CollationRegistry.UCA_BASE_URI)).isNotNull();
    }

    @Test
    void qtFotsCaseblindIsNotBuiltInToProductionRegistry() {
        assertThat(CollationRegistry.isRecognized(QT_FOTS_CASEBLIND_URI)).isFalse();
        assertThatThrownBy(() -> CollationRegistry.getCollation(QT_FOTS_CASEBLIND_URI))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FOCH0002");
    }

    @Test
    void controllerCollationResolverResolvesCustomUriWithoutLeakingGlobally() {
        String customUri = "http://example.com/collation/custom-caseblind";
        Collation secondary = CollationRegistry.getCollation(CollationRegistry.UCA_BASE_URI + "?strength=secondary");
        CollationResolver resolver = uri ->
                uri != null && customUri.equals(uri.toString()) ? secondary : null;

        Controller ctrl = new Controller();
        ctrl.setCollationResolver(resolver);
        ctrl.run(() -> {
            assertThat(CollationRegistry.isRecognized(customUri)).isTrue();
            Collation resolved = CollationRegistry.getCollation(customUri);
            assertThat(resolved).isSameAs(secondary);
            assertThat(resolved.compare("abc", "ABC")).isZero();
        });

        // Outside the controller scope, custom collation must not be cached or recognized
        assertThat(CollationRegistry.isRecognized(customUri)).isFalse();
        assertThatThrownBy(() -> CollationRegistry.getCollation(customUri))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FOCH0002");
    }

    @Test
    void concurrentVirtualThreadsRespectDynamicCacheBound() throws Exception {
        CollationRegistry.clearDynamicCache();
        int threads = 32;
        int perThread = 100;
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Void>> futures = new ArrayList<>(threads);
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                futures.add(executor.submit(() -> {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        String uri = "http://www.w3.org/2013/collation/UCA?fallback=yes;t=" + tid + ";i=" + i;
                        Collation c = CollationRegistry.getCollation(uri);
                        assertThat(c).isNotNull();
                        assertThat(CollationRegistry.dynamicCacheSize())
                                .isLessThanOrEqualTo(CollationRegistry.MAX_DYNAMIC_CACHE_ENTRIES);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<Void> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }
        assertThat(CollationRegistry.dynamicCacheSize())
                .isLessThanOrEqualTo(CollationRegistry.MAX_DYNAMIC_CACHE_ENTRIES);
    }
}
