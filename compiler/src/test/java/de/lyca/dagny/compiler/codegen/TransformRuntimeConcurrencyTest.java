// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.runtime.transform.TransformRuntime;

import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.transform.AccumulatorValues;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class TransformRuntimeConcurrencyTest {

    @Test
    @DisplayName("initTransform on parallel virtual threads does not clear concurrent synthetic items")
    void testParallelInitTransformDoesNotClearSyntheticItems() throws Exception {
        final int THREAD_COUNT = 32;
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        CountDownLatch startLatch = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();

        for (int i = 0; i < THREAD_COUNT; i++) {
            final int index = i;
            futures.add(executor.submit(() -> {
                startLatch.await();

                new Controller().run(() -> {
                    TransformRuntime.initTransform();
                    String testStr = "val-" + index;
                    int id = TransformRuntime.registerSyntheticItem(StringValue.of(testStr));

                    // Small delay to allow interleaved initTransform calls from other threads
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }

                    Item retrieved = TransformRuntime.getSyntheticItem(id);
                    assertThat(retrieved).isNotNull();
                    assertThat(retrieved.stringValue()).isEqualTo(testStr);
                });
                return true;
            }));
        }

        startLatch.countDown();
        for (int i = 0; i < THREAD_COUNT; i++) {
            assertThat(futures.get(i).get(10, TimeUnit.SECONDS)).isTrue();
        }
        executor.shutdown();
    }

    @Test
    @DisplayName("Scoped Controllers on parallel virtual threads maintain complete key and accumulator isolation")
    void testScopedControllersConcurrencyIsolation() throws Exception {
        final int THREAD_COUNT = 32;
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        CountDownLatch startLatch = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();

        FlatNodeStoreBuilder b = FlatNodeStore.builder();
        b.startDocument();
        b.startElement("root");
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();

        for (int i = 0; i < THREAD_COUNT; i++) {
            final int index = i;
            futures.add(executor.submit(() -> {
                startLatch.await();

                Controller ctrl = new Controller();
                KeyDefinition keyDef = new KeyDefinition("key-" + index, "node", null, "@val", null);
                ctrl.setCurrentKeys(List.of(keyDef));

                AccumulatorValues av = new AccumulatorValues(store.nodeCount());
                av.setBefore(0, StringValue.of("acc-" + index));
                ctrl.putAccumulatorValues(store, "accQName", av);

                ctrl.run(() -> {
                    // Running inside ScopedValue
                    TransformRuntime.initTransform();

                    assertThat(TransformRuntime.getController()).isSameAs(ctrl);
                    assertThat(ctrl.currentKeys()).hasSize(1);
                    assertThat(ctrl.currentKeys().get(0).name()).isEqualTo("key-" + index);

                    AccumulatorValues cached = ctrl.getAccumulatorValues(store, "accQName");
                    assertThat(cached).isNotNull();
                    assertThat(cached.getBefore(0).head().stringValue()).isEqualTo("acc-" + index);

                    int synthId = TransformRuntime.registerSyntheticItem(StringValue.of("item-" + index));
                    assertThat(TransformRuntime.getSyntheticItem(synthId).stringValue()).isEqualTo("item-" + index);
                });

                return true;
            }));
        }

        startLatch.countDown();
        for (int i = 0; i < THREAD_COUNT; i++) {
            assertThat(futures.get(i).get(10, TimeUnit.SECONDS)).isTrue();
        }
        executor.shutdown();
    }
}
