// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;

import java.math.BigDecimal;
import java.math.MathContext;

/**
 * Runtime implementations for XPath 3.1 dateTime, date, time, and duration component extraction functions.
 */
public final class DateTimeComponentFunctions {
    private DateTimeComponentFunctions() {}

    private static DateTimeValue toDateTimeValue(Sequence arg, String fnName) {
        if (arg == null || arg.isEmpty()) return null;
        Item head = arg.head();
        if (head instanceof DateTimeValue dtv) return dtv;
        if (head instanceof UntypedAtomic ua) return DateTimeValue.of(ua.stringValue());
        throw new XsltTypeError("XPTY0004", fnName + " requires xs:dateTime?, got " + head.getClass().getSimpleName());
    }

    private static DateValue toDateValue(Sequence arg, String fnName) {
        if (arg == null || arg.isEmpty()) return null;
        Item head = arg.head();
        if (head instanceof DateValue dv) return dv;
        if (head instanceof UntypedAtomic ua) return DateValue.of(ua.stringValue());
        throw new XsltTypeError("XPTY0004", fnName + " requires xs:date?, got " + head.getClass().getSimpleName());
    }

    private static TimeValue toTimeValue(Sequence arg, String fnName) {
        if (arg == null || arg.isEmpty()) return null;
        Item head = arg.head();
        if (head instanceof TimeValue tv) return tv;
        if (head instanceof UntypedAtomic ua) return TimeValue.of(ua.stringValue());
        throw new XsltTypeError("XPTY0004", fnName + " requires xs:time?, got " + head.getClass().getSimpleName());
    }

    private static DurationValue toDurationValue(Sequence arg, String fnName) {
        if (arg == null || arg.isEmpty()) return null;
        Item head = arg.head();
        if (head instanceof DurationValue dur) return dur;
        if (head instanceof UntypedAtomic ua) return DurationValue.parse(ua.stringValue(), AtomicType.DURATION);
        throw new XsltTypeError("XPTY0004", fnName + " requires xs:duration?, got " + head.getClass().getSimpleName());
    }

    public static Sequence yearFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:year-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getYear());
    }

    public static Sequence monthFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:month-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getMonthValue());
    }

    public static Sequence dayFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:day-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getDayOfMonth());
    }

    public static Sequence hoursFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:hours-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getHour());
    }

    public static Sequence minutesFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:minutes-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getMinute());
    }

    public static Sequence secondsFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:seconds-from-dateTime");
        if (dtv == null) return Sequence.empty();
        int sec = dtv.asLocalDateTime().getSecond();
        int nano = dtv.asLocalDateTime().getNano();
        if (nano == 0) return DecimalValue.of(BigDecimal.valueOf(sec));
        BigDecimal frac = BigDecimal.valueOf(nano).divide(BigDecimal.valueOf(1_000_000_000L), MathContext.DECIMAL128).stripTrailingZeros();
        return DecimalValue.of(BigDecimal.valueOf(sec).add(frac));
    }

    public static Sequence timezoneFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:timezone-from-dateTime");
        if (dtv == null || dtv.offset() == null) return Sequence.empty();
        return DurationValue.ofSeconds(dtv.offset().getTotalSeconds());
    }

    public static Sequence yearFromDate(Sequence arg) {
        DateValue dv = toDateValue(arg, "fn:year-from-date");
        return dv == null ? Sequence.empty() : IntegerValue.of(dv.asLocalDate().getYear());
    }

    public static Sequence monthFromDate(Sequence arg) {
        DateValue dv = toDateValue(arg, "fn:month-from-date");
        return dv == null ? Sequence.empty() : IntegerValue.of(dv.asLocalDate().getMonthValue());
    }

    public static Sequence dayFromDate(Sequence arg) {
        DateValue dv = toDateValue(arg, "fn:day-from-date");
        return dv == null ? Sequence.empty() : IntegerValue.of(dv.asLocalDate().getDayOfMonth());
    }

    public static Sequence timezoneFromDate(Sequence arg) {
        DateValue dv = toDateValue(arg, "fn:timezone-from-date");
        if (dv == null || dv.offset() == null) return Sequence.empty();
        return DurationValue.ofSeconds(dv.offset().getTotalSeconds());
    }

    public static Sequence hoursFromTime(Sequence arg) {
        TimeValue tv = toTimeValue(arg, "fn:hours-from-time");
        return tv == null ? Sequence.empty() : IntegerValue.of(tv.asLocalTime().getHour());
    }

    public static Sequence minutesFromTime(Sequence arg) {
        TimeValue tv = toTimeValue(arg, "fn:minutes-from-time");
        return tv == null ? Sequence.empty() : IntegerValue.of(tv.asLocalTime().getMinute());
    }

    public static Sequence secondsFromTime(Sequence arg) {
        TimeValue tv = toTimeValue(arg, "fn:seconds-from-time");
        if (tv == null) return Sequence.empty();
        int sec = tv.asLocalTime().getSecond();
        int nano = tv.asLocalTime().getNano();
        if (nano == 0) return DecimalValue.of(BigDecimal.valueOf(sec));
        BigDecimal frac = BigDecimal.valueOf(nano).divide(BigDecimal.valueOf(1_000_000_000L), MathContext.DECIMAL128).stripTrailingZeros();
        return DecimalValue.of(BigDecimal.valueOf(sec).add(frac));
    }

    public static Sequence timezoneFromTime(Sequence arg) {
        TimeValue tv = toTimeValue(arg, "fn:timezone-from-time");
        if (tv == null || tv.offset() == null) return Sequence.empty();
        return DurationValue.ofSeconds(tv.offset().getTotalSeconds());
    }

    public static Sequence yearsFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:years-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.years());
    }

    public static Sequence monthsFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:months-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.months());
    }

    public static Sequence daysFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:days-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.days());
    }

    public static Sequence hoursFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:hours-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.hours());
    }

    public static Sequence minutesFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:minutes-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.minutes());
    }

    public static Sequence secondsFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:seconds-from-duration");
        if (dur == null) return Sequence.empty();
        double s = dur.sign() * dur.seconds();
        return DecimalValue.of(BigDecimal.valueOf(s).stripTrailingZeros());
    }
}
