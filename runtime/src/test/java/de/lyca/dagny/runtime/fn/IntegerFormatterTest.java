// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IntegerFormatterTest {

    private static String fmt(long value, String picture) {
        return IntegerFormatter.formatInteger(IntegerValue.of(value), StringValue.of(picture), null)
                .head().stringValue();
    }

    private static String fmt(long value, String picture, String lang) {
        return IntegerFormatter.formatInteger(IntegerValue.of(value), StringValue.of(picture), StringValue.of(lang))
                .head().stringValue();
    }

    @Test
    void testEmptyAndRadix() {
        assertThat(IntegerFormatter.formatInteger(Sequence.empty(), StringValue.of("1"), null))
                .isEqualTo(StringValue.EMPTY);

        assertThat(fmt(255, "16^0000")).isEqualTo("00ff");
        assertThat(fmt(255, "16^A")).isEqualTo("FF");
        assertThat(fmt(255, "16^a")).isEqualTo("ff");
        assertThat(fmt(10, "2^0000_0000")).isEqualTo("0000_1010");
        assertThat(fmt(8, "8^0")).isEqualTo("10");
        assertThat(fmt(35, "36^a")).isEqualTo("z");
    }

    @Test
    void testDecimalFamiliesAndGrouping() {
        assertThat(fmt(1500000, "#,###,000")).isEqualTo("1,500,000");
        assertThat(fmt(602347826, "#(000)000-000")).isEqualTo("(602)347-826");
        assertThat(fmt(1234, "#;##1;")).isEqualTo("1;234");
        assertThat(fmt(1234567, "#\uD800\uDD00000")).isEqualTo("1\uD800\uDD00234\uD800\uDD00567");
        assertThat(fmt(12, "\u0669")).isEqualTo("\u0661\u0662");
        assertThat(fmt(123, "#,\uD801\uDCA0\uD801\uDCA0\uD801\uDCA0")).isEqualTo("\uD801\uDCA1\uD801\uDCA2\uD801\uDCA3");
    }

    @Test
    void testWordsOrdinalsAndSequences() {
        assertThat(fmt(1, "1;o")).isEqualTo("1st");
        assertThat(fmt(2, "1;o(-er)")).isEqualTo("2nd");
        assertThat(fmt(21, "Ww;o")).isEqualTo("Twenty-First");
        assertThat(fmt(2, "Ww;o", "fr")).isEqualTo("Deuxi\u00E8me");
        assertThat(fmt(2025, "\u4E00")).isEqualTo("\u4E8C\u5343\u4E8C\u5341\u4E94");
        assertThat(fmt(3, "\u2460")).isEqualTo("\u2462");
        assertThat(fmt(1, "\u0391")).isEqualTo("\u0391");
        assertThat(fmt(1234, "()Ww;o")).isEqualTo("1234th");
        assertThat(IntegerFormatter.format(BigInteger.valueOf(12), "a", null)).isEqualTo("l");
        assertThat(IntegerFormatter.format(BigInteger.valueOf(14), "I", null)).isEqualTo("XIV");

        assertThat(FunctionRegistry.standard().lookup(FunctionRegistry.FN_URI, "format-integer", 2)).isNotNull();
        assertThat(FunctionRegistry.standard().lookup(FunctionRegistry.FN_URI, "format-integer", 3)).isNotNull();
    }

    @Test
    void testErrors() {
        assertThatThrownBy(() -> IntegerFormatter.formatInteger(
                Sequence.of(IntegerValue.of(1), IntegerValue.of(2)), StringValue.of("1"), null))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XPTY0004");

        for (String bad : new String[]{"", ";", "0#", ",0", "0,", "1,,0", "0\u0660", "1^0", "37^0", "1;x"}) {
            assertThatThrownBy(() -> fmt(1, bad))
                    .as("Expected FODF1310 for: " + bad)
                    .isInstanceOf(XsltDynamicError.class)
                    .hasMessageContaining("FODF1310");
        }
    }
}
