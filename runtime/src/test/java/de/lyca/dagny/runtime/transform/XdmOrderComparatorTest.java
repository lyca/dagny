// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.collation.CodepointCollation;
import de.lyca.dagny.runtime.collation.HtmlAsciiCaseInsensitiveCollation;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.BinaryValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.GregorianValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XdmOrderComparatorTest {

    @Test
    void testExactNumericOrderingAndNaNSmallest() {
        IntegerValue i1 = IntegerValue.of(1_000_000_000_000_000_001L);
        IntegerValue i2 = IntegerValue.of(1_000_000_000_000_000_002L);
        assertThat(XdmOrderComparator.compareOrder(i1, i2, CodepointCollation.INSTANCE, "XTDE1030")).isNegative();
        assertThat(XdmOrderComparator.compareOrder(i2, i1, CodepointCollation.INSTANCE, "XTDE1030")).isPositive();

        BigIntegerValue big1 = BigIntegerValue.of(new BigInteger("999999999999999999999999999991"));
        BigIntegerValue big2 = BigIntegerValue.of(new BigInteger("999999999999999999999999999992"));
        assertThat(XdmOrderComparator.compareOrder(big1, big2, CodepointCollation.INSTANCE, "XTDE1030")).isNegative();

        DecimalValue d1 = DecimalValue.of("1.000000000000000001");
        DecimalValue d2 = DecimalValue.of("1.000000000000000002");
        assertThat(XdmOrderComparator.compareOrder(d1, d2, CodepointCollation.INSTANCE, "XTDE1030")).isNegative();
        assertThat(XdmOrderComparator.compareOrder(DecimalValue.of("1000000000000000001"), i1, CodepointCollation.INSTANCE, "XTDE1030")).isZero();

        assertThat(XdmOrderComparator.compareOrder(DoubleValue.NaN, FloatValue.NaN, CodepointCollation.INSTANCE, "XTDE1030")).isZero();
        assertThat(XdmOrderComparator.compareOrder(DoubleValue.NaN, DoubleValue.of(Double.NEGATIVE_INFINITY), CodepointCollation.INSTANCE, "XTDE1030")).isNegative();
        assertThat(XdmOrderComparator.compareOrder(DoubleValue.of(Double.NEGATIVE_INFINITY), FloatValue.NaN, CodepointCollation.INSTANCE, "XTDE1030")).isPositive();
    }

    @Test
    void testTemporalTimezoneNormalization() {
        Controller plusTwo = new Controller();
        plusTwo.setDynamicContext(DynamicContext.of(OffsetDateTime.now(ZoneOffset.ofHours(2)), ZoneOffset.ofHours(2), null));
        plusTwo.run(() -> {
            // 2025-05-01T00:00:00+02:00 is 2025-04-30T22:00:00Z, which is earlier than 2025-05-01T00:00:00Z
            DateValue noTz = DateValue.of("2025-05-01");
            DateValue utc = DateValue.of("2025-05-01Z");
            assertThat(XdmOrderComparator.compareOrder(noTz, utc, CodepointCollation.INSTANCE, "XTDE1030")).isNegative();

            // 10:00:00+02:00 is 08:00:00Z < 09:00:00Z
            TimeValue tNoTz = TimeValue.of("10:00:00");
            TimeValue tUtc = TimeValue.of("09:00:00Z");
            assertThat(XdmOrderComparator.compareOrder(tNoTz, tUtc, CodepointCollation.INSTANCE, "XTDE1030")).isNegative();

            DateTimeValue dt1 = DateTimeValue.of("2025-01-01T12:00:00+02:00");
            DateTimeValue dt2 = DateTimeValue.of("2025-01-01T10:00:00Z");
            assertThat(XdmOrderComparator.compareOrder(dt1, dt2, CodepointCollation.INSTANCE, "XTDE1030")).isZero();
        });
    }

    @Test
    void testDurationOverflowSafeAndFractionalPrecision() {
        DurationValue ym1 = DurationValue.parse("P200000000Y", AtomicType.YEAR_MONTH_DURATION);
        DurationValue ym2 = DurationValue.parse("P200000000Y1M", AtomicType.YEAR_MONTH_DURATION);
        assertThat(XdmOrderComparator.compareOrder(ym1, ym2, CodepointCollation.INSTANCE, "XTDE1030")).isNegative();

        DurationValue dt1 = DurationValue.parse("P100000000DT0.000000001S", AtomicType.DAY_TIME_DURATION);
        DurationValue dt2 = DurationValue.parse("P100000000DT0.000000002S", AtomicType.DAY_TIME_DURATION);
        assertThat(XdmOrderComparator.compareOrder(dt1, dt2, CodepointCollation.INSTANCE, "XTDE1030")).isNegative();

        assertThatThrownBy(() -> XdmOrderComparator.compareOrder(ym1, dt1, CodepointCollation.INSTANCE, "XTDE1030"))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).getErrorCode())
                .isEqualTo("XTDE1030");

        DurationValue plainDur = DurationValue.parse("P1Y", AtomicType.DURATION);
        assertThatThrownBy(() -> XdmOrderComparator.compareOrder(plainDur, plainDur, CodepointCollation.INSTANCE, "XTTE2230"))
                .isInstanceOf(TypeError.class)
                .extracting(e -> ((TypeError) e).getErrorCode())
                .isEqualTo("XTTE2230");
    }

    @Test
    void testStringsBinaryBooleanAndIncompatibleTypes() {
        assertThat(XdmOrderComparator.compareOrder(
                AnyUriValue.of("Abc"),
                DoeStringValue.of("abc"),
                HtmlAsciiCaseInsensitiveCollation.INSTANCE,
                "XTDE1030")).isZero();

        assertThat(XdmOrderComparator.compareOrder(BooleanValue.FALSE, BooleanValue.TRUE, CodepointCollation.INSTANCE, "XTDE1030")).isNegative();

        BinaryValue hexLow = BinaryValue.parseHex("7F");
        BinaryValue hexHigh = BinaryValue.parseHex("80");
        assertThat(XdmOrderComparator.compareOrder(hexLow, hexHigh, CodepointCollation.INSTANCE, "XTDE1030")).isNegative();

        // base64Binary: '/w==' (0xFF) > 'AA==' (0x00) in unsigned byte order (unlike ASCII '/' < 'A')
        BinaryValue b64Zero = BinaryValue.parseBase64("AA==");
        BinaryValue b64FF = BinaryValue.parseBase64("/w==");
        assertThat(XdmOrderComparator.compareOrder(b64Zero, b64FF, CodepointCollation.INSTANCE, "XTDE1030")).isNegative();

        assertThatThrownBy(() -> XdmOrderComparator.compareOrder(hexLow, b64Zero, CodepointCollation.INSTANCE, "XTDE1030"))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).getErrorCode())
                .isEqualTo("XTDE1030");

        assertThatThrownBy(() -> XdmOrderComparator.compareOrder(BooleanValue.TRUE, StringValue.of("true"), CodepointCollation.INSTANCE, "XTDE1030"))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).getErrorCode())
                .isEqualTo("XTDE1030");

        assertThatThrownBy(() -> XdmOrderComparator.compareOrder(
                QNameValue.of("a", "urn:x", "b"),
                QNameValue.of("a", "urn:x", "c"),
                CodepointCollation.INSTANCE,
                "XTDE1030"))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).getErrorCode())
                .isEqualTo("XTDE1030");

        assertThatThrownBy(() -> XdmOrderComparator.compareOrder(
                GregorianValue.parse("2025", AtomicType.G_YEAR),
                GregorianValue.parse("2026", AtomicType.G_YEAR),
                CodepointCollation.INSTANCE,
                "XTDE1030"))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).getErrorCode())
                .isEqualTo("XTDE1030");
    }

    @Test
    void testUntypedAtomicPromotionFlag() {
        UntypedAtomic uaDate = UntypedAtomic.of("2025-05-01Z");
        DateValue dv = DateValue.of("2025-05-01Z");

        // Sort mode (promoteUntyped = false): untypedAtomic vs xs:date throws
        assertThatThrownBy(() -> XdmOrderComparator.compareOrder(uaDate, dv, CodepointCollation.INSTANCE, "XTDE1030", false))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).getErrorCode())
                .isEqualTo("XTDE1030");

        // Merge mode (promoteUntyped = true): untypedAtomic promoted to partner type
        assertThat(XdmOrderComparator.compareOrder(uaDate, dv, CodepointCollation.INSTANCE, "XTTE2230", true)).isZero();

        UntypedAtomic badDate = UntypedAtomic.of("not-a-date");
        assertThatThrownBy(() -> XdmOrderComparator.compareOrder(badDate, dv, CodepointCollation.INSTANCE, "XTTE2230", true))
                .isInstanceOf(TypeError.class)
                .extracting(e -> ((TypeError) e).getErrorCode())
                .isEqualTo("XTTE2230");
    }
}
