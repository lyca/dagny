package de.lyca.dagny.runtime.xdm;

import org.junit.jupiter.api.Test;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    void testInvalidDateThrowsFODT0001() {
        assertThatThrownBy(() -> DateValue.of("invalid-date"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FODT0001");
    }

    @Test
    void testInvalidDateTimeThrowsFODT0001() {
        assertThatThrownBy(() -> DateTimeValue.of("invalid-dateTime"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FODT0001");
    }

    @Test
    void testInvalidTimeThrowsFODT0001() {
        assertThatThrownBy(() -> TimeValue.of("invalid-time"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FODT0001");
    }

    @Test
    void testInvalidDurationThrowsFODT0001() {
        assertThatThrownBy(() -> DurationValue.parse("invalid-duration"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FODT0001");
    }
}
