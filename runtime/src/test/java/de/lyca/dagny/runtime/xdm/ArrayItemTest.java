// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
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
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XPTY0004");

        assertThatThrownBy(() -> arr.invoke(List.of(Sequence.of(IntegerValue.of(1), IntegerValue.of(2)))))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XPTY0004");
    }

    @Test
    void testInvokeRejectsNonIntegerTypes() {
        ArrayItem arr = ArrayItem.of(StringValue.of("a"), StringValue.of("b"));

        assertThatThrownBy(() -> arr.invoke(List.of(DecimalValue.of("1.5"))))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XPTY0004");

        assertThatThrownBy(() -> arr.invoke(List.of(DoubleValue.of(1.0))))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XPTY0004");

        assertThatThrownBy(() -> arr.invoke(List.of(StringValue.of("1"))))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XPTY0004");

        assertThatThrownBy(() -> arr.invoke(List.of(UntypedAtomic.of("1.5"))))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORG0001");
    }

    @Test
    void testInvokeRejectsOutOfBoundsIncludingLargeIntegers() {
        ArrayItem arr = ArrayItem.of(StringValue.of("a"), StringValue.of("b"));

        assertThatThrownBy(() -> arr.invoke(List.of(IntegerValue.of(0))))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FOAY0001");

        assertThatThrownBy(() -> arr.invoke(List.of(IntegerValue.of(9_999_999_999_999L))))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FOAY0001");

        assertThatThrownBy(() -> arr.invoke(List.of(BigIntegerValue.of(new BigInteger("100000000000000000000")))))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FOAY0001");
    }
}
