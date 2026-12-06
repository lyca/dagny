// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies safe read-only publication of {@link FlatNodeStore} metadata fields
 * and lock-free virtual-thread concurrency in {@link VirtualNamespaceCache}.
 */
class FlatNodeStoreConcurrencyAndImmutabilityTest {

    @Test
    void testEntityBaseUrisDefensiveCopyAndFinalFields() throws Exception {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder builder = FlatNodeStore.builder(pool)
                .setDocumentUri("file:///doc.xml")
                .setBaseUri("file:///doc.xml")
                .trackSourceLocations(true);

        builder.startDocument();
        int root = builder.startElement("", "", "root", 1, 1);
        int included = builder.startElement("", "", "included", 2, 3);
        builder.endElement();
        builder.endElement();
        builder.endDocument();

        Map<Integer, String> entityUris = new HashMap<>();
        entityUris.put(included, "file:///entity.xml");
        DtdMetadata dtd = new DtdMetadata();
        dtd.addUnparsedEntity("logo", "file:///logo.png", "");

        FlatNodeStore store = builder
                .setEntityBaseUris(entityUris)
                .setDtdMetadata(dtd)
                .build();

        // Mutate the caller's map after build(); FlatNodeStore must stay isolated.
        entityUris.put(included, "file:///tampered.xml");
        entityUris.put(root, "file:///tampered-root.xml");

        assertThat(store.getBaseUri(included)).isEqualTo("file:///entity.xml");
        assertThat(store.getSourceLocation(included).moduleUri()).isEqualTo("file:///entity.xml");
        assertThat(store.getBaseUri(root)).isEqualTo("file:///doc.xml");
        assertThat(store.getDtdMetadata()).isSameAs(dtd);

        Field entityField = FlatNodeStore.class.getDeclaredField("entityBaseUris");
        Field dtdField = FlatNodeStore.class.getDeclaredField("dtdMetadata");
        assertThat(Modifier.isFinal(entityField.getModifiers())).isTrue();
        assertThat(Modifier.isFinal(dtdField.getModifiers())).isTrue();
        assertThat(FlatNodeStore.class.getDeclaredFields())
                .extracting(Field::getName)
                .doesNotContain("virtualNsLock");
    }

    @Test
    void testConcurrentVirtualThreadNamespaceIterationOnSharedStore() throws Exception {
        verifyConcurrentNamespaceIteration(false);
    }

    @Test
    void testConcurrentVirtualThreadNamespaceIterationWithFrozenNamePool() throws Exception {
        verifyConcurrentNamespaceIteration(true);
    }

    @Test
    void testInvalidVirtualNamespaceIdThrowsIndexOutOfBounds() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder(new NamePool());
        builder.startDocument();
        int root = builder.startElement("", "", "root");
        builder.endElement();
        builder.endDocument();

        FlatNodeStore store = builder.build();
        int bogusId = FlatNodeStore.VIRTUAL_NS_BIT | 999;

        assertThatThrownBy(() -> store.getParent(bogusId))
                .isInstanceOf(IndexOutOfBoundsException.class);

        store.iterateNamespaces(root, id -> {});
        assertThatThrownBy(() -> store.getParent(bogusId))
                .isInstanceOf(IndexOutOfBoundsException.class);
    }

    private void verifyConcurrentNamespaceIteration(boolean freezePool) throws Exception {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder builder = FlatNodeStore.builder(pool);
        builder.startDocument();
        int root = builder.startElement("p0", "urn:ns0", "root");
        builder.addNamespaceDeclaration(root, "p0", "urn:ns0");
        builder.addNamespaceDeclaration(root, "shared", "urn:shared");

        int elemCount = 80;
        int[] elemIds = new int[elemCount];
        for (int i = 0; i < elemCount; i++) {
            String p = "p" + (i % 12);
            String u = "urn:elem-" + (i % 12);
            int id = builder.startElement(p, u, "item" + i);
            builder.addNamespaceDeclaration(id, p, u);
            builder.addNamespaceDeclaration(id, "", "urn:default-" + (i % 5));
            elemIds[i] = id;
            builder.endElement();
        }
        builder.endElement();
        builder.endDocument();

        if (freezePool) {
            pool.freeze();
        }
        FlatNodeStore store = builder.build();

        int threads = 128;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<String>>> futures = new ArrayList<>(threads);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int t = 0; t < threads; t++) {
                final int threadIdx = t;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    List<String> observed = new ArrayList<>();
                    for (int pass = 0; pass < 3; pass++) {
                        // Start all threads on the exact same element index to maximize contention on cold slots
                        int offset = (pass == 0) ? 0 : (threadIdx * 7);
                        for (int k = 0; k < elemCount; k++) {
                            int elemId = elemIds[(k + offset) % elemCount];
                            List<Integer> nsIds = new ArrayList<>();
                            store.iterateNamespaces(elemId, nsIds::add);
                            assertThat(nsIds).isNotEmpty();
                            for (int i = 0; i < nsIds.size(); i++) {
                                int nsId = nsIds.get(i);
                                assertThat(FlatNodeStore.isVirtualNamespace(nsId)).isTrue();
                                assertThat(store.getParent(nsId)).isEqualTo(elemId);
                                if (i > 0) {
                                    assertThat(store.compareDocumentOrder(nsIds.get(i - 1), nsId)).isNegative();
                                }
                            }
                            if (pass == 0 && k == 0 && offset == 0) {
                                for (int nsId : nsIds) {
                                    observed.add(store.getLocalName(nsId) + "=" + store.getStringValue(nsId));
                                }
                            }
                        }
                    }
                    return observed;
                }));
            }
            ready.await();
            start.countDown();
            List<String> baseline = futures.get(0).get();
            assertThat(baseline).contains("xml=http://www.w3.org/XML/1998/namespace", "p0=urn:elem-0", "shared=urn:shared");
            for (Future<List<String>> f : futures) {
                assertThat(f.get()).isEqualTo(baseline);
            }
        }
    }
}
