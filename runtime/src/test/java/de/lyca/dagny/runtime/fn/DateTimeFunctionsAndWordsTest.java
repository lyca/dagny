// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DateTimeFunctionsAndWordsTest {

    @Test
    void dateTimeDateAndTimeComponentExtractors() {
        DateTimeValue dt = DateTimeValue.of("2025-07-19T14:35:42.250+02:30");
        DateTimeValue dtWholeNoTz = DateTimeValue.of("2025-07-19T08:05:09");

        assertThat(DateTimeComponentFunctions.yearFromDateTime(dt).head().stringValue()).isEqualTo("2025");
        assertThat(DateTimeComponentFunctions.monthFromDateTime(dt).head().stringValue()).isEqualTo("7");
        assertThat(DateTimeComponentFunctions.dayFromDateTime(dt).head().stringValue()).isEqualTo("19");
        assertThat(DateTimeComponentFunctions.hoursFromDateTime(dt).head().stringValue()).isEqualTo("14");
        assertThat(DateTimeComponentFunctions.minutesFromDateTime(dt).head().stringValue()).isEqualTo("35");
        assertThat(DateTimeComponentFunctions.secondsFromDateTime(dt).head().stringValue()).isEqualTo("42.25");
        assertThat(DateTimeComponentFunctions.secondsFromDateTime(dtWholeNoTz).head().stringValue()).isEqualTo("9");
        assertThat(DateTimeComponentFunctions.timezoneFromDateTime(dt).head().stringValue()).isEqualTo("PT2H30M");
        assertThat(DateTimeComponentFunctions.timezoneFromDateTime(dtWholeNoTz).isEmpty()).isTrue();

        // UntypedAtomic coercion and empty inputs
        UntypedAtomic udt = UntypedAtomic.of("2024-02-29T23:59:58Z");
        assertThat(DateTimeComponentFunctions.yearFromDateTime(udt).head().stringValue()).isEqualTo("2024");
        assertThat(DateTimeComponentFunctions.yearFromDateTime(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.monthFromDateTime(null).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.dayFromDateTime(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.hoursFromDateTime(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.minutesFromDateTime(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.secondsFromDateTime(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.timezoneFromDateTime(Sequence.empty()).isEmpty()).isTrue();

        DateValue dTz = DateValue.of("2025-11-03-05:00");
        DateValue dNoTz = DateValue.of("2025-11-03");
        assertThat(DateTimeComponentFunctions.yearFromDate(dTz).head().stringValue()).isEqualTo("2025");
        assertThat(DateTimeComponentFunctions.monthFromDate(dTz).head().stringValue()).isEqualTo("11");
        assertThat(DateTimeComponentFunctions.dayFromDate(dTz).head().stringValue()).isEqualTo("3");
        assertThat(DateTimeComponentFunctions.timezoneFromDate(dTz).head().stringValue()).isEqualTo("-PT5H");
        assertThat(DateTimeComponentFunctions.timezoneFromDate(dNoTz).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.yearFromDate(UntypedAtomic.of("2020-01-02")).head().stringValue()).isEqualTo("2020");
        assertThat(DateTimeComponentFunctions.yearFromDate(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.monthFromDate(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.dayFromDate(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.timezoneFromDate(Sequence.empty()).isEmpty()).isTrue();

        TimeValue tFrac = TimeValue.of("09:15:30.500Z");
        TimeValue tWholeNoTz = TimeValue.of("09:15:30");
        assertThat(DateTimeComponentFunctions.hoursFromTime(tFrac).head().stringValue()).isEqualTo("9");
        assertThat(DateTimeComponentFunctions.minutesFromTime(tFrac).head().stringValue()).isEqualTo("15");
        assertThat(DateTimeComponentFunctions.secondsFromTime(tFrac).head().stringValue()).isEqualTo("30.5");
        assertThat(DateTimeComponentFunctions.secondsFromTime(tWholeNoTz).head().stringValue()).isEqualTo("30");
        assertThat(DateTimeComponentFunctions.timezoneFromTime(tFrac).head().stringValue()).isEqualTo("PT0S");
        assertThat(DateTimeComponentFunctions.timezoneFromTime(tWholeNoTz).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.hoursFromTime(UntypedAtomic.of("12:34:56")).head().stringValue()).isEqualTo("12");
        assertThat(DateTimeComponentFunctions.hoursFromTime(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.minutesFromTime(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.secondsFromTime(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.timezoneFromTime(Sequence.empty()).isEmpty()).isTrue();

        // Type errors for wrong argument types
        IntegerValue bad = IntegerValue.of(42);
        assertThatThrownBy(() -> DateTimeComponentFunctions.yearFromDateTime(bad))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> DateTimeComponentFunctions.yearFromDate(bad))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> DateTimeComponentFunctions.hoursFromTime(bad))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> DateTimeComponentFunctions.yearsFromDuration(bad))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
    }

    @Test
    void durationComponentExtractorsPositiveNegativeAndEmpty() {
        DurationValue pos = DurationValue.parse("P1Y2M3DT4H5M6.5S", AtomicType.DURATION);
        DurationValue neg = DurationValue.parse("-P2Y3M4DT5H6M7.25S", AtomicType.DURATION);

        assertThat(DateTimeComponentFunctions.yearsFromDuration(pos).head().stringValue()).isEqualTo("1");
        assertThat(DateTimeComponentFunctions.monthsFromDuration(pos).head().stringValue()).isEqualTo("2");
        assertThat(DateTimeComponentFunctions.daysFromDuration(pos).head().stringValue()).isEqualTo("3");
        assertThat(DateTimeComponentFunctions.hoursFromDuration(pos).head().stringValue()).isEqualTo("4");
        assertThat(DateTimeComponentFunctions.minutesFromDuration(pos).head().stringValue()).isEqualTo("5");
        assertThat(DateTimeComponentFunctions.secondsFromDuration(pos).head().stringValue()).isEqualTo("6.5");

        assertThat(DateTimeComponentFunctions.yearsFromDuration(neg).head().stringValue()).isEqualTo("-2");
        assertThat(DateTimeComponentFunctions.monthsFromDuration(neg).head().stringValue()).isEqualTo("-3");
        assertThat(DateTimeComponentFunctions.daysFromDuration(neg).head().stringValue()).isEqualTo("-4");
        assertThat(DateTimeComponentFunctions.hoursFromDuration(neg).head().stringValue()).isEqualTo("-5");
        assertThat(DateTimeComponentFunctions.minutesFromDuration(neg).head().stringValue()).isEqualTo("-6");
        assertThat(DateTimeComponentFunctions.secondsFromDuration(neg).head().stringValue()).isEqualTo("-7.25");

        assertThat(DateTimeComponentFunctions.daysFromDuration(UntypedAtomic.of("P10D")).head().stringValue()).isEqualTo("10");
        assertThat(DateTimeComponentFunctions.yearsFromDuration(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.monthsFromDuration(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.daysFromDuration(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.hoursFromDuration(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.minutesFromDuration(Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeComponentFunctions.secondsFromDuration(Sequence.empty()).isEmpty()).isTrue();
    }

    @Test
    void dateTimeConstructorAndTimezoneAdjustments() {
        // fn:dateTime
        assertThat(DateTimeFunctions.dateTime(Sequence.empty(), TimeValue.of("10:00:00")).isEmpty()).isTrue();
        assertThat(DateTimeFunctions.dateTime(DateValue.of("2025-05-01"), Sequence.empty()).isEmpty()).isTrue();
        assertThat(DateTimeFunctions.dateTime(DateValue.of("2025-05-01"), TimeValue.of("10:20:30")).head().stringValue())
                .isEqualTo("2025-05-01T10:20:30");
        assertThat(DateTimeFunctions.dateTime(DateValue.of("2025-05-01+00:00"), TimeValue.of("10:20:30Z")).head().stringValue())
                .isEqualTo("2025-05-01T10:20:30Z");
        assertThat(DateTimeFunctions.dateTime(StringValue.of("2025-05-01-00:00"), StringValue.of("10:20:30")).head().stringValue())
                .isEqualTo("2025-05-01T10:20:30Z");
        assertThat(DateTimeFunctions.dateTime(DateValue.of("2025-05-01"), TimeValue.of("10:20:30+02:00")).head().stringValue())
                .isEqualTo("2025-05-01T10:20:30+02:00");
        assertThatThrownBy(() -> DateTimeFunctions.dateTime(DateValue.of("2025-05-01+01:00"), TimeValue.of("10:20:30-05:00")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0008");

        // adjust-dateTime-to-timezone
        assertThat(DateTimeFunctions.adjustDateTimeToTimezone(Sequence.empty(), Sequence.empty()).isEmpty()).isTrue();
        DateTimeValue dtNoTz = DateTimeValue.of("2025-05-01T10:00:00");
        DateTimeValue dtUtc = DateTimeValue.of("2025-05-01T10:00:00Z");
        assertThat(DateTimeFunctions.adjustDateTimeToTimezone(dtNoTz, Sequence.empty())).isSameAs(dtNoTz);
        assertThat(DateTimeFunctions.adjustDateTimeToTimezone(dtUtc, Sequence.empty()).head().stringValue())
                .isEqualTo("2025-05-01T10:00:00");
        assertThat(DateTimeFunctions.adjustDateTimeToTimezone(dtUtc, DurationValue.parse("PT2H", AtomicType.DAY_TIME_DURATION)).head().stringValue())
                .isEqualTo("2025-05-01T12:00:00+02:00");
        assertThat(DateTimeFunctions.adjustDateTimeToTimezone(dtNoTz, StringValue.of("-PT5H")).head().stringValue())
                .isEqualTo("2025-05-01T10:00:00-05:00");
        assertThat(DateTimeFunctions.adjustDateTimeToTimezone(StringValue.of("2025-05-01T10:00:00Z"), StringValue.of("PT1H")).head().stringValue())
                .isEqualTo("2025-05-01T11:00:00+01:00");
        assertThat(DateTimeFunctions.adjustDateTimeToTimezone(StringValue.of("2025-05-01T10:00:00+02:00"), StringValue.of("-PT1H")).head().stringValue())
                .isEqualTo("2025-05-01T07:00:00-01:00");
        assertThat(DateTimeFunctions.adjustDateTimeToTimezone(StringValue.of("2025-05-01T10:00:00"), Sequence.empty()).head().stringValue())
                .isEqualTo("2025-05-01T10:00:00");

        // adjust-date-to-timezone
        assertThat(DateTimeFunctions.adjustDateToTimezone(Sequence.empty(), Sequence.empty()).isEmpty()).isTrue();
        DateValue dNoTz = DateValue.of("2025-05-01");
        DateValue dPlus2 = DateValue.of("2025-05-01+02:00");
        assertThat(DateTimeFunctions.adjustDateToTimezone(dNoTz, Sequence.empty())).isSameAs(dNoTz);
        assertThat(DateTimeFunctions.adjustDateToTimezone(dPlus2, Sequence.empty()).head().stringValue())
                .isEqualTo("2025-05-01");
        assertThat(DateTimeFunctions.adjustDateToTimezone(dPlus2, StringValue.of("-PT5H")).head().stringValue())
                .isEqualTo("2025-04-30-05:00");
        assertThat(DateTimeFunctions.adjustDateToTimezone(dNoTz, StringValue.of("PT0S")).head().stringValue())
                .isEqualTo("2025-05-01Z");
        assertThat(DateTimeFunctions.adjustDateToTimezone(StringValue.of("2025-05-01Z"), StringValue.of("-PT2H")).head().stringValue())
                .isEqualTo("2025-04-30-02:00");
        assertThat(DateTimeFunctions.adjustDateToTimezone(StringValue.of("2025-05-01-02:00"), StringValue.of("PT2H")).head().stringValue())
                .isEqualTo("2025-05-01+02:00");
        assertThat(DateTimeFunctions.adjustDateToTimezone(StringValue.of("2025-05-01"), Sequence.empty()).head().stringValue())
                .isEqualTo("2025-05-01");

        // adjust-time-to-timezone
        assertThat(DateTimeFunctions.adjustTimeToTimezone(Sequence.empty(), Sequence.empty()).isEmpty()).isTrue();
        TimeValue tNoTz = TimeValue.of("10:00:00");
        TimeValue tUtc = TimeValue.of("10:00:00Z");
        assertThat(DateTimeFunctions.adjustTimeToTimezone(tNoTz, Sequence.empty())).isSameAs(tNoTz);
        assertThat(DateTimeFunctions.adjustTimeToTimezone(tUtc, Sequence.empty()).head().stringValue())
                .isEqualTo("10:00:00");
        assertThat(DateTimeFunctions.adjustTimeToTimezone(tUtc, StringValue.of("-PT3H30M")).head().stringValue())
                .isEqualTo("06:30:00-03:30");
        assertThat(DateTimeFunctions.adjustTimeToTimezone(tNoTz, StringValue.of("PT2H")).head().stringValue())
                .isEqualTo("10:00:00+02:00");
        assertThat(DateTimeFunctions.adjustTimeToTimezone(StringValue.of("10:00:00Z"), StringValue.of("PT1H")).head().stringValue())
                .isEqualTo("11:00:00+01:00");
        assertThat(DateTimeFunctions.adjustTimeToTimezone(StringValue.of("10:00:00+02:00"), StringValue.of("PT0S")).head().stringValue())
                .isEqualTo("08:00:00Z");
        assertThat(DateTimeFunctions.adjustTimeToTimezone(StringValue.of("10:00:00"), Sequence.empty()).head().stringValue())
                .isEqualTo("10:00:00");

        // Invalid timezone durations -> FODT0003
        assertThatThrownBy(() -> DateTimeFunctions.adjustDateTimeToTimezone(dtUtc, StringValue.of("PT15H")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0003");
        assertThatThrownBy(() -> DateTimeFunctions.adjustDateToTimezone(dNoTz, StringValue.of("-PT14H1M")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0003");
        assertThatThrownBy(() -> DateTimeFunctions.adjustTimeToTimezone(tUtc, StringValue.of("PT1H30S")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODT0003");
    }

    @Test
    void numberWordsOrdinalsRomanAlphaAndFormatters() {
        // padNonDecimal
        assertThat(DateTimeNumberWords.padNonDecimal("IV", 5)).isEqualTo("IV   ");
        assertThat(DateTimeNumberWords.padNonDecimal("IV", 2)).isEqualTo("IV");
        assertThat(DateTimeNumberWords.padNonDecimal("IV", 0)).isEqualTo("IV");

        // getOrdinalSuffix
        assertThat(DateTimeNumberWords.getOrdinalSuffix(1)).isEqualTo("st");
        assertThat(DateTimeNumberWords.getOrdinalSuffix(2)).isEqualTo("nd");
        assertThat(DateTimeNumberWords.getOrdinalSuffix(3)).isEqualTo("rd");
        assertThat(DateTimeNumberWords.getOrdinalSuffix(4)).isEqualTo("th");
        assertThat(DateTimeNumberWords.getOrdinalSuffix(11)).isEqualTo("th");
        assertThat(DateTimeNumberWords.getOrdinalSuffix(12)).isEqualTo("th");
        assertThat(DateTimeNumberWords.getOrdinalSuffix(13)).isEqualTo("th");
        assertThat(DateTimeNumberWords.getOrdinalSuffix(21)).isEqualTo("st");
        assertThat(DateTimeNumberWords.getOrdinalSuffix(112)).isEqualTo("th");
        assertThat(DateTimeNumberWords.getOrdinalSuffix(-23)).isEqualTo("rd");

        // toAlpha
        assertThat(DateTimeNumberWords.toAlpha(0, false)).isEqualTo("0");
        assertThat(DateTimeNumberWords.toAlpha(1, false)).isEqualTo("A");
        assertThat(DateTimeNumberWords.toAlpha(26, true)).isEqualTo("z");
        assertThat(DateTimeNumberWords.toAlpha(27, false)).isEqualTo("AA");
        assertThat(DateTimeNumberWords.toAlpha(703, true)).isEqualTo("aaa");

        // toRomanNumeral
        assertThat(DateTimeNumberWords.toRomanNumeral(0)).isEqualTo("0");
        assertThat(DateTimeNumberWords.toRomanNumeral(4000)).isEqualTo("4000");
        assertThat(DateTimeNumberWords.toRomanNumeral(1994)).isEqualTo("MCMXCIV");
        assertThat(DateTimeNumberWords.toRomanNumeral(3999)).isEqualTo("MMMCMXCIX");

        // toEnglishWords: zero, units, tens, hundreds, thousands (cardinal + ordinal + all caseModes)
        assertThat(DateTimeNumberWords.toEnglishWords(0, false, "w")).isEqualTo("zero");
        assertThat(DateTimeNumberWords.toEnglishWords(0, true, "W")).isEqualTo("ZEROTH");
        assertThat(DateTimeNumberWords.toEnglishWords(0, false, null)).isEqualTo("zero");
        assertThat(DateTimeNumberWords.toEnglishWords(0, false, "")).isEqualTo("zero");
        assertThat(DateTimeNumberWords.toEnglishWords(19, false, "w")).isEqualTo("nineteen");
        assertThat(DateTimeNumberWords.toEnglishWords(19, true, "w")).isEqualTo("nineteenth");
        assertThat(DateTimeNumberWords.toEnglishWords(40, false, "w")).isEqualTo("forty");
        assertThat(DateTimeNumberWords.toEnglishWords(40, true, "W")).isEqualTo("FORTIETH");
        assertThat(DateTimeNumberWords.toEnglishWords(42, false, "Ww")).isEqualTo("Forty Two");
        assertThat(DateTimeNumberWords.toEnglishWords(42, true, "Nn")).isEqualTo("Forty Second");
        assertThat(DateTimeNumberWords.toEnglishWords(300, false, "w")).isEqualTo("three hundred");
        assertThat(DateTimeNumberWords.toEnglishWords(300, true, "w")).isEqualTo("three hundredth");
        assertThat(DateTimeNumberWords.toEnglishWords(2000, false, "w")).isEqualTo("two thousand");
        assertThat(DateTimeNumberWords.toEnglishWords(2000, true, "w")).isEqualTo("two thousandth");
        assertThat(DateTimeNumberWords.toEnglishWords(2300, true, "Ww")).isEqualTo("Two Thousand Three Hundredth");
        assertThat(DateTimeNumberWords.toEnglishWords(2025, false, "Ww")).isEqualTo("Two Thousand and Twenty Five");
        assertThat(DateTimeNumberWords.toEnglishWords(1984, true, "N")).isEqualTo("ONE THOUSAND NINE HUNDRED AND EIGHTY FOURTH");

        // format-date / format-time / format-dateTime wrappers
        assertThat(DateTimeFunctions.formatDate(
                DateValue.of("2025-07-04"), StringValue.of("[Dwo] [MNn] [YI]"),
                StringValue.of("en"), Sequence.empty(), Sequence.empty()).head().stringValue())
                .isEqualTo("fourth July MMXXV");
        assertThat(DateTimeFunctions.formatDate(
                DateValue.of("2025-07-04"), StringValue.of("[D1]. [MNn] [Y0001]"),
                StringValue.of("de"), Sequence.empty(), Sequence.empty()).head().stringValue())
                .contains("2025");
        assertThat(DateTimeFunctions.formatTime(
                TimeValue.of("14:05:09"), StringValue.of("[H01]:[m01]:[s01]"),
                Sequence.empty(), Sequence.empty(), Sequence.empty()).head().stringValue())
                .isEqualTo("14:05:09");
        assertThat(DateTimeFunctions.formatDateTime(
                DateTimeValue.of("2025-07-04T14:05:09Z"), StringValue.of("[Y0001]-[M01]-[D01] [H01]:[m01]"),
                Sequence.empty(), Sequence.empty(), Sequence.empty()).head().stringValue())
                .isEqualTo("2025-07-04 14:05");
    }
}
