// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CharSequenceSliceTest {

    @Test
    void testBasicOperations() {
        char[] chars = "Hello, World!".toCharArray();
        CharSequenceSlice slice = new CharSequenceSlice(chars, 7, 5); // "World"

        assertThat(slice.length()).isEqualTo(5);
        assertThat(slice.charAt(0)).isEqualTo('W');
        assertThat(slice.charAt(4)).isEqualTo('d');
        assertThat(slice.toString()).isEqualTo("World");

        assertThatThrownBy(() -> slice.charAt(-1))
                .isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> slice.charAt(5))
                .isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test
    void testSubSequence() {
        char[] chars = "abcdefgh".toCharArray();
        CharSequenceSlice slice = new CharSequenceSlice(chars, 2, 5); // "cdefg"

        CharSequence sub = slice.subSequence(1, 4); // "def"
        assertThat(sub.toString()).isEqualTo("def");
        assertThat(sub.length()).isEqualTo(3);
        assertThat(slice.subSequence(0, 5)).isSameAs(slice);
    }

    @Test
    void testEqualsAndHashCode() {
        char[] buf1 = "prefix_value_suffix".toCharArray();
        char[] buf2 = "value".toCharArray();

        CharSequenceSlice slice1 = new CharSequenceSlice(buf1, 7, 5);
        CharSequenceSlice slice2 = new CharSequenceSlice(buf2, 0, 5);

        assertThat(slice1.equals(slice2)).isTrue();
        assertThat(slice1.equals("value")).isTrue();
        assertThat(slice1.hashCode()).isEqualTo(slice2.hashCode());
        assertThat(slice1.hashCode()).isEqualTo("value".hashCode());

        assertThat(slice1.equals("other")).isFalse();
        assertThat(slice1.equals(null)).isFalse();
    }

    @Test
    void testCompareTo() {
        char[] b1 = "apple".toCharArray();
        char[] b2 = "banana".toCharArray();

        CharSequenceSlice s1 = new CharSequenceSlice(b1, 0, 5);
        CharSequenceSlice s2 = new CharSequenceSlice(b2, 0, 6);

        assertThat(s1.compareTo(s2)).isNegative();
        assertThat(s2.compareTo(s1)).isPositive();
        assertThat(s1.compareToCharSequence("apple")).isZero();
    }

    @Test
    void testWriteTo() throws IOException {
        char[] chars = "0123456789".toCharArray();
        CharSequenceSlice slice = new CharSequenceSlice(chars, 3, 4); // "3456"

        StringBuilder sb = new StringBuilder();
        slice.writeTo(sb);
        assertThat(sb.toString()).isEqualTo("3456");

        StringWriter sw = new StringWriter();
        slice.writeTo(sw);
        assertThat(sw.toString()).isEqualTo("3456");
    }
}
