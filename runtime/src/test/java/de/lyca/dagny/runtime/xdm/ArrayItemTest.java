// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import java.math.BigInteger;
import java.util.List;
import org.junit.jupiter.api.Test;

class ArrayItemTest {

    @Test
    void testInvokeValidIntegerAndUntypedAtomic() {
        ArrayItem arr = ArrayItem.of(StringValue.of("first"), StringValue.of("second"), StringValue.of("third"));
        assertThat(arr.invoke(List.of(IntegerValue.of(1))).head().stringValue()).isEqualTo("first");
        assertThat(arr.invoke(List.of(UntypedAtomic.of("2"))).head().stringValue()).isEqualTo("second");
        assertThat(arr.invoke(List.of(ArrayItem.of(IntegerValue.of(3)))).head().stringValue()).isEqualTo("third");
    }

    @Test
    void testInvokeRejectsEmptyOrMultiItemCardinality() {
        ArrayItem arr = ArrayItem.of(StringValue.of("a"), StringValue.of("b"));

        assertThatThrownBy(() -> arr.invoke(List.of(Sequence.empty())))
                .isInstanceOf(TypeError.class)
                .hasMessageContaining("XPTY0004");

        assertThatThrownBy(() -> arr.invoke(List.of(Sequence.of(IntegerValue.of(1), IntegerValue.of(2)))))
                .isInstanceOf(TypeError.class)
                .hasMessageContaining("XPTY0004");
    }

    @Test
    void testInvokeRejectsNonIntegerTypes() {
        ArrayItem arr = ArrayItem.of(StringValue.of("a"), StringValue.of("b"));

        assertThatThrownBy(() -> arr.invoke(List.of(DecimalValue.of("1.5"))))
                .isInstanceOf(TypeError.class)
                .hasMessageContaining("XPTY0004");

        assertThatThrownBy(() -> arr.invoke(List.of(DoubleValue.of(1.0))))
                .isInstanceOf(TypeError.class)
                .hasMessageContaining("XPTY0004");

        assertThatThrownBy(() -> arr.invoke(List.of(StringValue.of("1"))))
                .isInstanceOf(TypeError.class)
                .hasMessageContaining("XPTY0004");

        assertThatThrownBy(() -> arr.invoke(List.of(UntypedAtomic.of("1.5"))))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FORG0001");
    }

    @Test
    void testInvokeRejectsOutOfBoundsIncludingLargeIntegers() {
        ArrayItem arr = ArrayItem.of(StringValue.of("a"), StringValue.of("b"));

        assertThatThrownBy(() -> arr.invoke(List.of(IntegerValue.of(0))))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FOAY0001");

        assertThatThrownBy(() -> arr.invoke(List.of(IntegerValue.of(9_999_999_999_999L))))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FOAY0001");

        assertThatThrownBy(() -> arr.invoke(List.of(BigIntegerValue.of(new BigInteger("100000000000000000000")))))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FOAY0001");
    }

    @Test
    void testPersistentImmutabilityAcrossTrieBoundaries() {
        ArrayItem base = ArrayItem.EMPTY;
        for (int i = 0; i < 1100; i++) {
            ArrayItem next = base.append(IntegerValue.of(i));
            // Old version retains its exact length and tail element
            assertThat(base.arrayLength()).isEqualTo(i);
            if (i > 0) {
                assertThat(base.get(i)).isEqualTo(IntegerValue.of(i - 1));
            }
            base = next;
        }
        assertThat(base.arrayLength()).isEqualTo(1100);
        for (int i = 0; i < 1100; i++) {
            assertThat(base.get(i + 1)).isEqualTo(IntegerValue.of(i));
        }

        // Put leaves original array untouched
        ArrayItem updated = base.put(1, IntegerValue.of(-1)).put(500, IntegerValue.of(-500)).put(1100, IntegerValue.of(-1100));
        assertThat(base.get(1)).isEqualTo(IntegerValue.of(0));
        assertThat(base.get(500)).isEqualTo(IntegerValue.of(499));
        assertThat(base.get(1100)).isEqualTo(IntegerValue.of(1099));
        assertThat(updated.get(1)).isEqualTo(IntegerValue.of(-1));
        assertThat(updated.get(500)).isEqualTo(IntegerValue.of(-500));
        assertThat(updated.get(1100)).isEqualTo(IntegerValue.of(-1100));

        // insertBefore & remove preserve previous snapshots
        ArrayItem inserted = base.insertBefore(33, IntegerValue.of(9999));
        assertThat(inserted.arrayLength()).isEqualTo(1101);
        assertThat(inserted.get(33)).isEqualTo(IntegerValue.of(9999));
        assertThat(inserted.get(34)).isEqualTo(IntegerValue.of(32));
        assertThat(base.arrayLength()).isEqualTo(1100);

        ArrayItem removedMid = inserted.remove(33);
        assertThat(removedMid).isEqualTo(base);
        assertThat(removedMid.hashCode()).isEqualTo(base.hashCode());

        // Pop across trie shrink boundaries (1057 -> 1056 -> ... -> 33 -> 32 -> 0)
        ArrayItem shrinking = base;
        for (int i = 1100; i >= 1; i--) {
            assertThat(shrinking.get(i)).isEqualTo(IntegerValue.of(i - 1));
            shrinking = shrinking.remove(i);
            assertThat(shrinking.arrayLength()).isEqualTo(i - 1);
        }
        assertThat(shrinking.isEmptyArray()).isTrue();
        // Original base still intact
        assertThat(base.arrayLength()).isEqualTo(1100);
    }

    @Test
    void testSubarrayAndOfItemsAndMembersView() {
        ArrayItem arr = ArrayItem.ofItems(RangeSequence.of(1, 100));
        assertThat(arr.arrayLength()).isEqualTo(100);
        assertThat(arr.members()).hasSize(100);
        assertThat(arr.members().get(0)).isEqualTo(IntegerValue.of(1));
        assertThat(arr.members().get(99)).isEqualTo(IntegerValue.of(100));

        ArrayItem sub = arr.subarray(30, 40);
        assertThat(sub.arrayLength()).isEqualTo(40);
        for (int i = 0; i < 40; i++) {
            assertThat(sub.get(i + 1)).isEqualTo(IntegerValue.of(30 + i));
        }
        assertThat(arr.subarray(1, 0).isEmptyArray()).isTrue();
        assertThat(arr.subarray(1, 100)).isSameAs(arr);
    }

    @Test
    void testAppendAndPut50kScalingPerformance() {
        final int count = 50_000;
        IntegerValue[] initial = new IntegerValue[count];
        IntegerValue[] updated = new IntegerValue[count];
        for (int i = 0; i < count; i++) {
            initial[i] = IntegerValue.of(i);
            updated[i] = IntegerValue.of(i + 10);
        }

        // Warmup to ensure C2 JIT compilation before timing
        ArrayItem warmup = ArrayItem.EMPTY;
        for (int i = 0; i < 10_000; i++) {
            warmup = warmup.append(initial[i]).put(i + 1, updated[i]);
        }
        assertThat(warmup.arrayLength()).isEqualTo(10_000);

        long startAppendNanos = System.nanoTime();
        ArrayItem arr = ArrayItem.EMPTY;
        for (int i = 0; i < count; i++) {
            arr = arr.append(initial[i]);
        }
        long appendMs = (System.nanoTime() - startAppendNanos) / 1_000_000L;

        long startPutNanos = System.nanoTime();
        for (int i = 0; i < count; i++) {
            arr = arr.put(i + 1, updated[i]);
        }
        long putMs = (System.nanoTime() - startPutNanos) / 1_000_000L;

        assertThat(arr.arrayLength()).isEqualTo(count);
        assertThat(arr.get(1)).isEqualTo(IntegerValue.of(10));
        assertThat(arr.get(32_769)).isEqualTo(IntegerValue.of(32_778));
        assertThat(arr.get(count)).isEqualTo(IntegerValue.of(count + 9));
        assertThat(appendMs).isLessThan(1_000L);
        assertThat(putMs).isLessThan(1_000L);
    }
}
