// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.collation.CollationResolver;
import de.lyca.dagny.runtime.fn.ArrayHofFunctions;
import de.lyca.dagny.runtime.fn.HigherOrderFunctions;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class StableIntSortAndSchwartzianSortTest {

    @Test
    void stableIntSortPreservesOrderForEqualKeysAcrossThresholds() {
        for (int n : new int[]{0, 1, 2, 10, 24, 25, 100, 300}) {
            int[] buckets = new int[n];
            for (int i = 0; i < n; i++) {
                buckets[i] = (n - 1 - i) % 7;
            }
            int[] indices = StableIntSort.sortedIndices(n, (a, b) -> Integer.compare(buckets[a], buckets[b]));
            assertThat(indices).hasSize(n);
            for (int i = 1; i < n; i++) {
                int prev = indices[i - 1];
                int curr = indices[i];
                assertThat(buckets[prev]).isLessThanOrEqualTo(buckets[curr]);
                if (buckets[prev] == buckets[curr]) {
                    assertThat(prev).isLessThan(curr);
                }
            }
        }
    }

    @Test
    void fnSortAndArraySortPrecomputeCollationKeysOncePerItem() throws Exception {
        Collation delegate = CollationRegistry.getCollation(
                "http://www.w3.org/2013/collation/UCA?lang=de;strength=secondary");
        AtomicInteger keyCalls = new AtomicInteger();
        AtomicInteger compareCalls = new AtomicInteger();
        String customUri = "http://example.org/test-counting-uca";

        Collation counting = new Collation() {
            @Override
            public String uri() {
                return customUri;
            }

            @Override
            public int compare(String s1, String s2) {
                compareCalls.incrementAndGet();
                return delegate.compare(s1, s2);
            }

            @Override
            public boolean contains(String source, String substring) {
                return delegate.contains(source, substring);
            }

            @Override
            public boolean startsWith(String source, String prefix) {
                return delegate.startsWith(source, prefix);
            }

            @Override
            public boolean endsWith(String source, String suffix) {
                return delegate.endsWith(source, suffix);
            }

            @Override
            public String substringBefore(String source, String substring) {
                return delegate.substringBefore(source, substring);
            }

            @Override
            public String substringAfter(String source, String substring) {
                return delegate.substringAfter(source, substring);
            }

            @Override
            public int indexOf(String source, String substring) {
                return delegate.indexOf(source, substring);
            }

            @Override
            public byte[] getCollationKey(String s) {
                keyCalls.incrementAndGet();
                return delegate.getCollationKey(s);
            }
        };

        int n = 100;
        Item[] items = new Item[n];
        List<Sequence> members = new ArrayList<>(n);
        String[] words = {"Straße", "Apfel", "Öl", "Äpfel", "Übung", "Ofen", "Strasse", "Ufer"};
        for (int i = 0; i < n; i++) {
            StringValue sv = StringValue.of(words[i % words.length] + "-" + (n - i));
            items[i] = sv;
            members.add(sv);
        }

        CollationResolver resolver = uri -> customUri.equals(uri.toString()) ? counting : null;
        ScopedValue.where(CollationRegistry.CURRENT_RESOLVER, resolver).run(() -> {
            Sequence fnSorted = HigherOrderFunctions.sort(Sequence.of(items), StringValue.of(customUri));
            assertThat(fnSorted.size()).isEqualTo(n);
            assertThat(keyCalls.get()).isEqualTo(n);
            assertThat(compareCalls.get()).isZero();

            keyCalls.set(0);
            compareCalls.set(0);

            Sequence arrSorted = ArrayHofFunctions.sort(new ArrayItem(members), StringValue.of(customUri));
            assertThat(((ArrayItem) arrSorted.head()).arrayLength()).isEqualTo(n);
            assertThat(keyCalls.get()).isEqualTo(n);
            assertThat(compareCalls.get()).isZero();
        });
    }
}
