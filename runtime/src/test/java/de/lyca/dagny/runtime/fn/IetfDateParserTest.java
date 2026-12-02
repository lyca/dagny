// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IetfDateParserTest {

    @Test
    void testValidFormats() {
        assertThat(IetfDateParser.parseIetfDate(Sequence.empty())).isEqualTo(Sequence.empty());

        DateTimeValue rfc1123 = (DateTimeValue) IetfDateParser.parseIetfDate(
                StringValue.of("Wed, 20 Aug 2014 19:36:01.25 GMT"));
        assertThat(rfc1123.stringValue()).isEqualTo("2014-08-20T19:36:01.25Z");

        DateTimeValue twoDigitYear = (DateTimeValue) IetfDateParser.parseIetfDate(
                StringValue.of("Aug 20 19:36:01 14"));
        assertThat(twoDigitYear.stringValue()).isEqualTo("1914-08-20T19:36:01Z");

        DateTimeValue offset = (DateTimeValue) IetfDateParser.parseIetfDate(
                StringValue.of("Wed, 20 Aug 2014 14:36:01 -05:00 (EST)"));
        assertThat(offset.stringValue()).isEqualTo("2014-08-20T14:36:01-05:00");

        DateTimeValue rollover = (DateTimeValue) IetfDateParser.parseIetfDate(
                StringValue.of("Wed, 20 Aug 2014 24:00:00 GMT"));
        assertThat(rollover.stringValue()).isEqualTo("2014-08-21T00:00:00Z");

        DateTimeValue leap = (DateTimeValue) IetfDateParser.parseIetfDate(
                StringValue.of("Mon, 29 Feb 2016 12:00:00 UTC"));
        assertThat(leap.stringValue()).isEqualTo("2016-02-29T12:00:00Z");

        assertThat(FunctionRegistry.standard().lookup(FunctionRegistry.FN_URI, "parse-ietf-date", 1)).isNotNull();
    }

    @Test
    void testErrors() {
        assertThatThrownBy(() -> IetfDateParser.parseIetfDate(
                Sequence.of(StringValue.of("Wed, 20 Aug 2014 19:36:01 GMT"), StringValue.of("x"))))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XPTY0004");

        for (String bad : new String[]{
                "",
                "2014-08-20T19:36:01Z",
                "Sat, 29 Feb 2014 19:36:01 GMT",
                "Wed, 20 Aug 2014 19:36:01 CET",
                "Wed, 20 Aug 2014 24:00:01 GMT",
                "Wed, 20 Aug 2014 12:00:00 +14:01"
        }) {
            assertThatThrownBy(() -> IetfDateParser.parseIetfDate(StringValue.of(bad)))
                    .as("Expected FORG0010 for: " + bad)
                    .isInstanceOf(XsltDynamicError.class)
                    .hasMessageContaining("FORG0010");
        }
    }
}
