// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.dispatch;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Int2ObjectMapTest {

    @Test
    void testBasicPutAndGet() {
        Int2ObjectMap<String> map = new Int2ObjectMap<>();
        assertThat(map.isEmpty()).isTrue();
        assertThat(map.size()).isEqualTo(0);

        map.put(1, "one");
        map.put(2, "two");
        map.put(100, "hundred");

        assertThat(map.size()).isEqualTo(3);
        assertThat(map.isEmpty()).isFalse();
        assertThat(map.get(1)).isEqualTo("one");
        assertThat(map.get(2)).isEqualTo("two");
        assertThat(map.get(100)).isEqualTo("hundred");
        assertThat(map.get(999)).isNull();

        assertThat(map.containsKey(1)).isTrue();
        assertThat(map.containsKey(2)).isTrue();
        assertThat(map.containsKey(100)).isTrue();
        assertThat(map.containsKey(999)).isFalse();
    }

    @Test
    void testZeroKeyHandling() {
        Int2ObjectMap<String> map = new Int2ObjectMap<>();
        map.put(0, "zero");
        map.put(10, "ten");

        assertThat(map.get(0)).isEqualTo("zero");
        assertThat(map.containsKey(0)).isTrue();
        assertThat(map.size()).isEqualTo(2);

        String old = map.put(0, "zero-updated");
        assertThat(old).isEqualTo("zero");
        assertThat(map.get(0)).isEqualTo("zero-updated");
        assertThat(map.size()).isEqualTo(2);
    }

    @Test
    void testNegativeKeys() {
        Int2ObjectMap<String> map = new Int2ObjectMap<>();
        map.put(-1, "minus one");
        map.put(-42, "minus 42");

        assertThat(map.get(-1)).isEqualTo("minus one");
        assertThat(map.get(-42)).isEqualTo("minus 42");
        assertThat(map.containsKey(-1)).isTrue();
        assertThat(map.containsKey(-42)).isTrue();
    }

    @Test
    void testRehashAndManyEntries() {
        Int2ObjectMap<Integer> map = new Int2ObjectMap<>(4);
        int total = 1000;
        for (int i = 0; i < total; i++) {
            map.put(i * 7, i);
        }

        assertThat(map.size()).isEqualTo(total);
        for (int i = 0; i < total; i++) {
            assertThat(map.get(i * 7)).isEqualTo(i);
            assertThat(map.containsKey(i * 7)).isTrue();
        }

        int[] keys = map.keys();
        assertThat(keys).hasSize(total);
    }

    @Test
    void testForEach() {
        Int2ObjectMap<String> map = new Int2ObjectMap<>();
        map.put(10, "A");
        map.put(20, "B");
        map.put(30, "C");

        Map<Integer, String> collector = new HashMap<>();
        map.forEach(collector::put);

        assertThat(collector).containsEntry(10, "A")
                .containsEntry(20, "B")
                .containsEntry(30, "C")
                .hasSize(3);
    }

    @Test
    void testNullValueThrows() {
        Int2ObjectMap<String> map = new Int2ObjectMap<>();
        assertThatThrownBy(() -> map.put(1, null))
                .isInstanceOf(NullPointerException.class);
    }
}
