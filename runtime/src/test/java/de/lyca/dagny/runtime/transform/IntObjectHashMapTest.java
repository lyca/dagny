// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IntObjectHashMapTest {

    @Test
    void testBoundaryKeysOverwriteAndSize() {
        IntObjectHashMap<String> map = new IntObjectHashMap<>();
        assertThat(map.size()).isZero();
        assertThat(map.get(0)).isNull();
        assertThat(map.get(Integer.MIN_VALUE)).isNull();
        assertThat(map.get(Integer.MAX_VALUE)).isNull();

        assertThat(map.put(0, "zero")).isNull();
        assertThat(map.put(Integer.MIN_VALUE, "min")).isNull();
        assertThat(map.put(Integer.MAX_VALUE, "max")).isNull();
        assertThat(map.size()).isEqualTo(3);

        assertThat(map.get(0)).isEqualTo("zero");
        assertThat(map.get(Integer.MIN_VALUE)).isEqualTo("min");
        assertThat(map.get(Integer.MAX_VALUE)).isEqualTo("max");

        assertThat(map.put(0, "zero-v2")).isEqualTo("zero");
        assertThat(map.put(Integer.MIN_VALUE, "min-v2")).isEqualTo("min");
        assertThat(map.putIfAbsent(0, "ignored")).isEqualTo("zero-v2");
        assertThat(map.putIfAbsent(123, "inserted")).isNull();
        assertThat(map.size()).isEqualTo(4);
        assertThat(map.get(0)).isEqualTo("zero-v2");
        assertThat(map.get(Integer.MIN_VALUE)).isEqualTo("min-v2");
        assertThat(map.get(123)).isEqualTo("inserted");

        assertThatThrownBy(() -> map.put(1, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void testRehashingAndCollisionsOverTwentyThousandEntries() {
        IntObjectHashMap<String> map = new IntObjectHashMap<>();
        final int count = 20_000;
        // Strided keys force frequent slot collisions before and across rehashes
        for (int i = 0; i < count; i++) {
            int key = i * 16 - 50_000;
            assertThat(map.put(key, "v-" + i)).isNull();
        }
        assertThat(map.size()).isEqualTo(count);

        for (int i = 0; i < count; i++) {
            int key = i * 16 - 50_000;
            assertThat(map.get(key)).isEqualTo("v-" + i);
            assertThat(map.get(key + 1)).isNull();
        }
    }

    @Test
    void testSingleProbeSlotApiAndPresizing() {
        IntObjectHashMap<String> map = new IntObjectHashMap<>(1024);
        assertThat(new IntObjectHashMap<>(-5).size()).isZero();
        assertThat(new IntObjectHashMap<>(0).size()).isZero();

        for (int i = 0; i < 1500; i++) {
            int key = i * 31 - 700;
            int slot = map.findSlot(key);
            assertThat(slot).isNegative();
            map.insertAtEmptySlot(~slot, key, "init-" + i);
        }
        assertThat(map.size()).isEqualTo(1500);

        for (int i = 0; i < 1500; i++) {
            int key = i * 31 - 700;
            int slot = map.findSlot(key);
            assertThat(slot).isNotNegative();
            assertThat(map.valueAt(slot)).isEqualTo("init-" + i);
            map.setValueAt(slot, "upd-" + i);
            assertThat(map.get(key)).isEqualTo("upd-" + i);
        }
    }
}
