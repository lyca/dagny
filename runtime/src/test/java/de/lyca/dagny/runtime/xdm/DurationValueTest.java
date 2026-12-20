// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.transform.TransformComparisonHelper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DurationValueTest {

    @Test
    void testParsingNormalizationFormattingAndInvalidStrings() {
        // Full xs:duration with normalization of months/hours/minutes/seconds and fractional seconds
        DurationValue d1 = DurationValue.parse("P1Y14M2DT25H70M70.5S");
        assertThat(d1.atomicType()).isEqualTo(AtomicType.DURATION);
        assertThat(d1.years()).isEqualTo(2);
        assertThat(d1.months()).isEqualTo(2);
        assertThat(d1.days()).isEqualTo(3);
        assertThat(d1.hours()).isEqualTo(2);
        assertThat(d1.minutes()).isEqualTo(11);
        assertThat(d1.seconds()).isEqualTo(10.5);
        assertThat(d1.stringValue()).isEqualTo("P2Y2M3DT2H11M10.5S");
        assertThat(d1.toString()).isEqualTo("P2Y2M3DT2H11M10.5S");

        // Negative durations & zero sign normalization
        DurationValue neg = DurationValue.parse("-P1Y2M3DT4H5M6S");
        assertThat(neg.sign()).isEqualTo(-1);
        assertThat(neg.stringValue()).isEqualTo("-P1Y2M3DT4H5M6S");
        assertThat(neg.negate().stringValue()).isEqualTo("P1Y2M3DT4H5M6S");

        DurationValue zeroDur = DurationValue.parse("-PT0S");
        assertThat(zeroDur.sign()).isEqualTo(1);
        assertThat(zeroDur.stringValue()).isEqualTo("PT0S");
        assertThat(zeroDur.negate()).isSameAs(zeroDur);

        // xs:yearMonthDuration & xs:dayTimeDuration parsing & zero forms
        DurationValue ym = DurationValue.parse("P2Y15M", AtomicType.YEAR_MONTH_DURATION);
        assertThat(ym.stringValue()).isEqualTo("P3Y3M");
        assertThat(ym.totalMonths()).isEqualTo(39);
        assertThat(DurationValue.parse("-P0M", AtomicType.YEAR_MONTH_DURATION).stringValue()).isEqualTo("P0M");

        DurationValue dt = DurationValue.parse("-P1DT2H3M4.25S", AtomicType.DAY_TIME_DURATION);
        assertThat(dt.atomicType()).isEqualTo(AtomicType.DAY_TIME_DURATION);
        assertThat(dt.stringValue()).isEqualTo("-P1DT2H3M4.25S");
        assertThat(dt.totalSeconds()).isEqualTo(-(86400.0 + 7200.0 + 180.0 + 4.25));
        assertThat(DurationValue.ofSeconds((BigDecimal) null).stringValue()).isEqualTo("PT0S");
        assertThat(DurationValue.ofSeconds(BigDecimal.ZERO).stringValue()).isEqualTo("PT0S");
        assertThat(DurationValue.of(0, 0, 0, 0, 0, 0, 0.0).stringValue()).isEqualTo("PT0S");

        // Invalid lexical forms -> FORG0001
        for (String bad : new String[]{"", "   ", "P", "PT", "1Y", "P1D1Y", "P-1Y", "PT1.S"}) {
            assertThatThrownBy(() -> DurationValue.parse(bad))
                    .as("Expected FORG0001 for: " + bad)
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        }
        assertThatThrownBy(() -> DurationValue.parse(null))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> DurationValue.parse("P1D", AtomicType.YEAR_MONTH_DURATION))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> DurationValue.parse("P1Y", AtomicType.DAY_TIME_DURATION))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
    }

    @Test
    void testYearMonthAndDayTimeArithmeticAndComparisons() {
        DurationValue ym1 = DurationValue.ofMonths(14); // P1Y2M
        DurationValue ym2 = DurationValue.ofMonths(10); // P10M
        assertThat(ym1.add(ym2).stringValue()).isEqualTo("P2Y");
        assertThat(ym1.subtract(ym2).stringValue()).isEqualTo("P4M");
        assertThat(ym1.subtract(ym1).stringValue()).isEqualTo("P0M");
        assertThat(ym1.multiply(1.5).stringValue()).isEqualTo("P1Y9M");
        assertThat(ym1.divide(2.0).stringValue()).isEqualTo("P7M");
        assertThat(ym1.divide(Double.POSITIVE_INFINITY).stringValue()).isEqualTo("P0M");

        DurationValue dt1 = DurationValue.ofSeconds(90.5); // PT1M30.5S
        DurationValue dt2 = DurationValue.ofSeconds(30.5); // PT30.5S
        assertThat(dt1.add(dt2).stringValue()).isEqualTo("PT2M1S");
        assertThat(dt1.subtract(dt2).stringValue()).isEqualTo("PT1M");
        assertThat(dt1.subtract(dt1).stringValue()).isEqualTo("PT0S");
        assertThat(dt1.multiply(2.0).stringValue()).isEqualTo("PT3M1S");
        assertThat(dt1.divide(2.0).stringValue()).isEqualTo("PT45.25S");
        assertThat(dt1.divide(Double.NEGATIVE_INFINITY).stringValue()).isEqualTo("PT0S");

        // Mixed xs:duration addition/subtraction preserves both year-month and day-time parts
        DurationValue mixed = ym1.add(dt1);
        assertThat(mixed.stringValue()).isEqualTo("P1Y2MT1M30.5S");
        assertThat(mixed.negate().add(DurationValue.parse("-P1MT10S")).stringValue())
                .isEqualTo("-P1Y3MT1M40.5S");

        // Value equality & ordering comparisons across duration subtypes
        assertThat(TransformComparisonHelper.valueEqualAtomic(
                DurationValue.parse("P1Y", AtomicType.YEAR_MONTH_DURATION),
                DurationValue.parse("P12M", AtomicType.DURATION), null)).isTrue();
        assertThat(TransformComparisonHelper.valueEqualAtomic(
                DurationValue.parse("PT60S", AtomicType.DAY_TIME_DURATION),
                DurationValue.parse("PT1M", AtomicType.DAY_TIME_DURATION), null)).isTrue();
        assertThat(TransformComparisonHelper.compareAtomicForSort(
                DurationValue.ofMonths(11), DurationValue.ofMonths(12), null)).isLessThan(0);
        assertThat(TransformComparisonHelper.compareAtomicForSort(
                DurationValue.ofSeconds(120), DurationValue.ofSeconds(60), null)).isGreaterThan(0);
    }

    @Test
    void testDurationOverflowDivisionByZeroAndTemporalArithmeticFodt0001Fodt0002() {
        DurationValue ym = DurationValue.ofMonths(12);
        DurationValue dt = DurationValue.ofSeconds(60.0);

        // Division by zero -> FODT0002; multiply/divide by NaN or zero * INF -> FOCA0005; non-zero * INF -> FODT0002
        assertThatThrownBy(() -> ym.divide(0.0)).isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");
        assertThatThrownBy(() -> dt.divide(0.0)).isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");
        assertThatThrownBy(() -> ym.multiply(Double.NaN)).isInstanceOf(DynamicError.class).hasMessageContaining("FOCA0005");
        assertThatThrownBy(() -> dt.divide(Double.NaN)).isInstanceOf(DynamicError.class).hasMessageContaining("FOCA0005");
        assertThatThrownBy(() -> DurationValue.ofMonths(0).multiply(Double.POSITIVE_INFINITY))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOCA0005");
        assertThatThrownBy(() -> DurationValue.ofSeconds(0.0).multiply(Double.POSITIVE_INFINITY))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOCA0005");
        assertThatThrownBy(() -> ym.multiply(Double.POSITIVE_INFINITY))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");
        assertThatThrownBy(() -> dt.multiply(Double.POSITIVE_INFINITY))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");

        // Construction & parse overflows -> FODT0002
        assertThatThrownBy(() -> DurationValue.of(1, 0, 0, 0, 0, 0, Double.NaN))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");
        assertThatThrownBy(() -> DurationValue.of(1, Integer.MAX_VALUE, 12, 0, 0, 0, 0.0))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");
        assertThatThrownBy(() -> DurationValue.ofMonths(Long.MIN_VALUE))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");
        assertThatThrownBy(() -> DurationValue.ofMonths((long) Integer.MAX_VALUE * 12L + 12L))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");
        assertThatThrownBy(() -> DurationValue.ofSeconds(Double.POSITIVE_INFINITY))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");
        assertThatThrownBy(() -> DurationValue.ofSeconds(BigDecimal.valueOf(Integer.MAX_VALUE).add(BigDecimal.TEN).multiply(BigDecimal.valueOf(86400))))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");
        assertThatThrownBy(() -> DurationValue.parse("P9999999999D", AtomicType.DAY_TIME_DURATION))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");
        assertThatThrownBy(() -> DurationValue.parse("PT9999999999H", AtomicType.DAY_TIME_DURATION))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");
        assertThatThrownBy(() -> DurationValue.parse("PT9999999999M", AtomicType.DAY_TIME_DURATION))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");
        assertThatThrownBy(() -> DurationValue.parse("P99999999999Y"))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");
        assertThatThrownBy(() -> DurationValue.of(1, Integer.MAX_VALUE, 0, 0, 0, 0, 0.0).totalMonths())
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0002");

        // Temporal arithmetic: addToDate, addToDateTime, addToTime + overflow FODT0001
        assertThat(DurationValue.parse("P1Y2M3D").addToDate(LocalDate.of(2025, 1, 15)))
                .isEqualTo(LocalDate.of(2026, 3, 18));
        assertThat(DurationValue.parse("P1MT2H30M1.5S").addToDateTime(LocalDateTime.of(2025, 1, 1, 10, 0, 0)))
                .isEqualTo(LocalDateTime.of(2025, 2, 1, 12, 30, 1, 500_000_000));
        assertThat(DurationValue.parse("PT1H15M0.25S").addToTime(LocalTime.of(10, 0, 0)))
                .isEqualTo(LocalTime.of(11, 15, 0, 250_000_000));

        assertThatThrownBy(() -> DurationValue.parse("P1000000000Y").addToDate(LocalDate.of(999_000_000, 1, 1)))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0001");
        assertThatThrownBy(() -> DurationValue.parse("P1000000000Y").addToDateTime(LocalDateTime.of(999_000_000, 1, 1, 0, 0)))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0001");
    }
}
