// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import org.junit.jupiter.api.Test;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.fn.XPathFunction;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AtomicItemTest {

    @Test
    void testBooleanValue() {
        BooleanValue trueVal = BooleanValue.of(true);
        BooleanValue falseVal = BooleanValue.of(false);

        assertThat(trueVal.asBoolean()).isTrue();
        assertThat(trueVal.stringValue()).isEqualTo("true");
        assertThat(trueVal.atomicType()).isEqualTo(AtomicType.BOOLEAN);

        assertThat(falseVal.asBoolean()).isFalse();
        assertThat(falseVal.stringValue()).isEqualTo("false");

        // Singleton identity
        assertThat(BooleanValue.of(true)).isSameAs(BooleanValue.TRUE);
        assertThat(BooleanValue.of(false)).isSameAs(BooleanValue.FALSE);
    }

    @Test
    void testIntegerValue() {
        IntegerValue val1 = IntegerValue.of(42);
        IntegerValue val2 = IntegerValue.of(42);

        assertThat(val1.asLong()).isEqualTo(42L);
        assertThat(val1.asDouble()).isEqualTo(42.0);
        assertThat(val1.stringValue()).isEqualTo("42");
        assertThat(val1.atomicType()).isEqualTo(AtomicType.INTEGER);
        assertThat(val1).isEqualTo(val2);

        // Small integer cache (-128 to 127)
        assertThat(IntegerValue.of(10)).isSameAs(IntegerValue.of(10));
    }

    @Test
    void testDoubleAndFloatValues() {
        DoubleValue dVal = DoubleValue.of(3.14159);
        assertThat(dVal.asDouble()).isEqualTo(3.14159);
        assertThat(dVal.stringValue()).isEqualTo("3.14159");
        assertThat(dVal.atomicType()).isEqualTo(AtomicType.DOUBLE);

        FloatValue fVal = FloatValue.of(2.5f);
        assertThat(fVal.asFloat()).isEqualTo(2.5f);
        assertThat(fVal.stringValue()).isEqualTo("2.5");
        assertThat(fVal.atomicType()).isEqualTo(AtomicType.FLOAT);
    }

    @Test
    void testDecimalValue() {
        DecimalValue dec = DecimalValue.of("123.456");
        assertThat(dec.asBigDecimal()).isEqualTo(new BigDecimal("123.456"));
        assertThat(dec.stringValue()).isEqualTo("123.456");
        assertThat(dec.atomicType()).isEqualTo(AtomicType.DECIMAL);
    }

    @Test
    void testStringAndUntypedAtomic() {
        StringValue str = StringValue.of("hello");
        assertThat(str.stringValue()).isEqualTo("hello");
        assertThat(str.atomicType()).isEqualTo(AtomicType.STRING);

        UntypedAtomic untyped = UntypedAtomic.of("123");
        assertThat(untyped.stringValue()).isEqualTo("123");
        assertThat(untyped.atomicType()).isEqualTo(AtomicType.UNTYPED_ATOMIC);
    }

    @Test
    void testDateAndTimeValues() {
        LocalDate date = LocalDate.of(2026, 9, 4);
        DateValue dateVal = DateValue.of(date);
        assertThat(dateVal.asLocalDate()).isEqualTo(date);
        assertThat(dateVal.stringValue()).isEqualTo("2026-09-04");
        assertThat(dateVal.atomicType()).isEqualTo(AtomicType.DATE);

        LocalDateTime dateTime = LocalDateTime.of(2026, 9, 4, 23, 20, 0);
        DateTimeValue dtVal = DateTimeValue.of(dateTime);
        assertThat(dtVal.asLocalDateTime()).isEqualTo(dateTime);
        assertThat(dtVal.stringValue()).isEqualTo("2026-09-04T23:20:00");
        assertThat(dtVal.atomicType()).isEqualTo(AtomicType.DATE_TIME);
    }

    @Test
    void testValidDateLexicalSpace() {
        assertThat(DateValue.of("2002-09-24").asLocalDate()).isEqualTo(LocalDate.of(2002, 9, 24));
        assertThat(DateValue.of("2002-09-24Z").asLocalDate()).isEqualTo(LocalDate.of(2002, 9, 24));
        assertThat(DateValue.of("2002-09-24+05:00").asLocalDate()).isEqualTo(LocalDate.of(2002, 9, 24));
        assertThat(DateValue.of("2002-09-24-14:00").asLocalDate()).isEqualTo(LocalDate.of(2002, 9, 24));
        assertThat(DateValue.of("-0001-01-01").asLocalDate()).isEqualTo(LocalDate.of(-1, 1, 1));
    }

    @Test
    void testInvalidDateThrowsFORG0001() {
        String[] invalidDates = {
                "invalid-date",
                "2002-9-24",            // Month must have 2 digits
                "2002-09-4",             // Day must have 2 digits
                "02-09-24",              // Year must have at least 4 digits
                "2002-09-24T12:00:00",   // Date must not contain time component
                "2002-09-24+15:00",      // Timezone hour > 14
                "2002-09-24+14:01",      // Timezone > 14:00
                "2002-02-29",            // Non-leap year
                "2002-04-31",            // April has 30 days
        };
        for (String d : invalidDates) {
            assertThatThrownBy(() -> DateValue.of(d))
                    .as("Expected FORG0001 for invalid date: " + d)
                    .isInstanceOf(XsltDynamicError.class)
                    .hasMessageContaining("FORG0001");
        }
    }

    @Test
    void testValidDateTimeLexicalSpace() {
        assertThat(DateTimeValue.of("2002-09-24T12:30:00").asLocalDateTime())
                .isEqualTo(LocalDateTime.of(2002, 9, 24, 12, 30, 0));
        assertThat(DateTimeValue.of("2002-09-24T12:30:00Z").asLocalDateTime())
                .isEqualTo(LocalDateTime.of(2002, 9, 24, 12, 30, 0));
        assertThat(DateTimeValue.of("2002-09-24T12:30:00.500+05:00").asLocalDateTime())
                .isEqualTo(LocalDateTime.of(2002, 9, 24, 12, 30, 0, 500_000_000));
        // 24:00:00 represents midnight at end of day
        assertThat(DateTimeValue.of("2002-09-24T24:00:00").asLocalDateTime())
                .isEqualTo(LocalDateTime.of(2002, 9, 25, 0, 0, 0));
    }

    @Test
    void testInvalidDateTimeThrowsFORG0001() {
        String[] invalidDateTimes = {
                "invalid-dateTime",
                "2002-09-24T12:30",        // Seconds field is mandatory
                "2002-09-24 12:30:00",      // Missing 'T' separator
                "2002-09-24",               // Missing time component
                "12:30:00",                 // Missing date component
                "2002-09-24T12:60:00",      // Invalid minutes
                "2002-09-24T25:00:00",      // Invalid hours
                "2002-09-24T24:00:01",      // 24:xx:xx only allowed if 00:00
                "2002-09-24T12:30:00+15:00",// Timezone > 14:00
                "2002-02-29T12:00:00",      // 2002 is not a leap year
        };
        for (String dt : invalidDateTimes) {
            assertThatThrownBy(() -> DateTimeValue.of(dt))
                    .as("Expected FORG0001 for invalid dateTime: " + dt)
                    .isInstanceOf(XsltDynamicError.class)
                    .hasMessageContaining("FORG0001");
        }
    }

    @Test
    void testValidDurationLexicalSpace() {
        DurationValue d1 = DurationValue.parse("P1Y2M3DT4H5M6.5S");
        assertThat(d1.years()).isEqualTo(1);
        assertThat(d1.months()).isEqualTo(2);
        assertThat(d1.days()).isEqualTo(3);
        assertThat(d1.hours()).isEqualTo(4);
        assertThat(d1.minutes()).isEqualTo(5);
        assertThat(d1.seconds()).isEqualTo(6.5);

        DurationValue d2 = DurationValue.parse("-P1Y");
        assertThat(d2.sign()).isEqualTo(-1);
        assertThat(d2.years()).isEqualTo(1);

        DurationValue d3 = DurationValue.parse("PT1H");
        assertThat(d3.hours()).isEqualTo(1);
    }

    @Test
    void testInvalidDurationThrowsFORG0001() {
        String[] invalidDurations = {
                "invalid-duration",
                "P",           // No components
                "-P",          // No components
                "PT",          // No components after T
                "-PT",         // No components after T
                "P1YT",        // T must be followed by time components
                "P1D2Y",       // Incorrect order
                "P1.5Y",       // Only seconds can have fraction
                "PT1.5H",      // Only seconds can have fraction
                "PT-1S",       // Minus only allowed at the beginning of P
                "+P1Y",        // Plus sign not allowed in XML Schema duration
        };
        for (String d : invalidDurations) {
            assertThatThrownBy(() -> DurationValue.parse(d))
                    .as("Expected FORG0001 for invalid duration: " + d)
                    .isInstanceOf(XsltDynamicError.class)
                    .hasMessageContaining("FORG0001");
        }
    }

    @Test
    void testInvalidTimeThrowsFORG0001() {
        assertThatThrownBy(() -> TimeValue.of("invalid-time"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORG0001");
    }

    @Test
    void testFunctionRegistryAtomicConstructors() {
        FunctionRegistry registry = FunctionRegistry.standard();

        XPathFunction dateFn = registry.lookup(FunctionRegistry.XS_URI, "date", 1);
        assertThat(dateFn).isNotNull();
        assertThat(dateFn.call(new Sequence[]{StringValue.of("2026-09-04")}).head().stringValue()).isEqualTo("2026-09-04");
        assertThatThrownBy(() -> dateFn.call(new Sequence[]{StringValue.of("invalid-date")}))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORG0001");

        XPathFunction dtFn = registry.lookup(FunctionRegistry.XS_URI, "dateTime", 1);
        assertThat(dtFn).isNotNull();
        assertThatThrownBy(() -> dtFn.call(new Sequence[]{StringValue.of("2026-09-04T12:00")}))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORG0001");

        XPathFunction durFn = registry.lookup(FunctionRegistry.XS_URI, "duration", 1);
        assertThat(durFn).isNotNull();
        assertThat(durFn.call(new Sequence[]{StringValue.of("PT1H")}).head().stringValue()).isEqualTo("PT1H");
        assertThatThrownBy(() -> durFn.call(new Sequence[]{StringValue.of("P1YT")}))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORG0001");
    }

    @Test
    void testXdmCoercionCastAsThrowsFORG0001() {
        assertThatThrownBy(() -> XdmCoercion.castAs(StringValue.of("bad-date"), AtomicType.DATE))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORG0001");

        assertThatThrownBy(() -> XdmCoercion.castAs(StringValue.of("bad-dateTime"), AtomicType.DATE_TIME))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORG0001");

        assertThatThrownBy(() -> XdmCoercion.castAs(StringValue.of("bad-duration"), AtomicType.DURATION))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORG0001");
    }
}
