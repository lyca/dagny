// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.time.MonthDay;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Immutable XDM value for XML Schema partial Gregorian types:
 * {@code xs:gYear}, {@code xs:gYearMonth}, {@code xs:gMonth}, {@code xs:gMonthDay}, and {@code xs:gDay}.
 */
public record GregorianValue(
        AtomicType type,
        int year,
        int month,
        int day,
        ZoneOffset offset
) implements AtomicItem {

    private static final String TZ_REGEX = "(Z|(?:[+-](?:0[0-9]|1[0-3]):[0-5][0-9])|(?:[+-]14:00))?";
    private static final Pattern G_YEAR_PATTERN = Pattern.compile("^(-?(?:0\\d{3}|[1-9]\\d{3,}))" + TZ_REGEX + "$");
    private static final Pattern G_YEAR_MONTH_PATTERN = Pattern.compile("^(-?(?:0\\d{3}|[1-9]\\d{3,}))-(0[1-9]|1[0-2])" + TZ_REGEX + "$");
    private static final Pattern G_MONTH_PATTERN = Pattern.compile("^--(0[1-9]|1[0-2])" + TZ_REGEX + "$");
    private static final Pattern G_MONTH_DAY_PATTERN = Pattern.compile("^--(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])" + TZ_REGEX + "$");
    private static final Pattern G_DAY_PATTERN = Pattern.compile("^---(0[1-9]|[12][0-9]|3[01])" + TZ_REGEX + "$");

    public GregorianValue {
        if (type != AtomicType.G_YEAR
                && type != AtomicType.G_YEAR_MONTH
                && type != AtomicType.G_MONTH
                && type != AtomicType.G_MONTH_DAY
                && type != AtomicType.G_DAY) {
            throw new IllegalArgumentException("Invalid gregorian atomic type: " + type);
        }
    }

    public static GregorianValue parse(String raw, AtomicType targetType) {
        if (raw == null) {
            throw new XsltDynamicError("FORG0001", "Invalid " + targetType + ": null");
        }
        String s = raw.trim();
        return switch (targetType) {
            case G_YEAR -> {
                Matcher m = G_YEAR_PATTERN.matcher(s);
                if (!m.matches()) {
                    throw new XsltDynamicError("FORG0001", "Invalid xs:gYear: " + raw);
                }
                int yr = parseYear(m.group(1), raw);
                ZoneOffset off = normalizeOffset(DateValue.parseOffset(m.group(2)));
                yield new GregorianValue(AtomicType.G_YEAR, yr, 0, 0, off);
            }
            case G_YEAR_MONTH -> {
                Matcher m = G_YEAR_MONTH_PATTERN.matcher(s);
                if (!m.matches()) {
                    throw new XsltDynamicError("FORG0001", "Invalid xs:gYearMonth: " + raw);
                }
                int yr = parseYear(m.group(1), raw);
                int mo = Integer.parseInt(m.group(2));
                YearMonth.of(yr, mo);
                ZoneOffset off = normalizeOffset(DateValue.parseOffset(m.group(3)));
                yield new GregorianValue(AtomicType.G_YEAR_MONTH, yr, mo, 0, off);
            }
            case G_MONTH -> {
                Matcher m = G_MONTH_PATTERN.matcher(s);
                if (!m.matches()) {
                    throw new XsltDynamicError("FORG0001", "Invalid xs:gMonth: " + raw);
                }
                int mo = Integer.parseInt(m.group(1));
                ZoneOffset off = normalizeOffset(DateValue.parseOffset(m.group(2)));
                yield new GregorianValue(AtomicType.G_MONTH, 0, mo, 0, off);
            }
            case G_MONTH_DAY -> {
                Matcher m = G_MONTH_DAY_PATTERN.matcher(s);
                if (!m.matches()) {
                    throw new XsltDynamicError("FORG0001", "Invalid xs:gMonthDay: " + raw);
                }
                int mo = Integer.parseInt(m.group(1));
                int dy = Integer.parseInt(m.group(2));
                try {
                    MonthDay.of(mo, dy);
                } catch (Exception e) {
                    throw new XsltDynamicError("FORG0001", "Invalid day for month in xs:gMonthDay: " + raw, e);
                }
                ZoneOffset off = normalizeOffset(DateValue.parseOffset(m.group(3)));
                yield new GregorianValue(AtomicType.G_MONTH_DAY, 0, mo, dy, off);
            }
            case G_DAY -> {
                Matcher m = G_DAY_PATTERN.matcher(s);
                if (!m.matches()) {
                    throw new XsltDynamicError("FORG0001", "Invalid xs:gDay: " + raw);
                }
                int dy = Integer.parseInt(m.group(1));
                ZoneOffset off = normalizeOffset(DateValue.parseOffset(m.group(2)));
                yield new GregorianValue(AtomicType.G_DAY, 0, 0, dy, off);
            }
            default -> throw new IllegalArgumentException("Unsupported gregorian type: " + targetType);
        };
    }

    public static GregorianValue fromDate(DateValue dv, AtomicType targetType) {
        int yr = dv.asLocalDate().getYear();
        int mo = dv.asLocalDate().getMonthValue();
        int dy = dv.asLocalDate().getDayOfMonth();
        return fromFields(yr, mo, dy, normalizeOffset(dv.offset()), targetType);
    }

    public static GregorianValue fromDateTime(DateTimeValue dtv, AtomicType targetType) {
        int yr = dtv.asLocalDateTime().getYear();
        int mo = dtv.asLocalDateTime().getMonthValue();
        int dy = dtv.asLocalDateTime().getDayOfMonth();
        return fromFields(yr, mo, dy, normalizeOffset(dtv.offset()), targetType);
    }

    private static GregorianValue fromFields(int yr, int mo, int dy, ZoneOffset off, AtomicType targetType) {
        return switch (targetType) {
            case G_YEAR -> new GregorianValue(AtomicType.G_YEAR, yr, 0, 0, off);
            case G_YEAR_MONTH -> new GregorianValue(AtomicType.G_YEAR_MONTH, yr, mo, 0, off);
            case G_MONTH -> new GregorianValue(AtomicType.G_MONTH, 0, mo, 0, off);
            case G_MONTH_DAY -> new GregorianValue(AtomicType.G_MONTH_DAY, 0, mo, dy, off);
            case G_DAY -> new GregorianValue(AtomicType.G_DAY, 0, 0, dy, off);
            default -> throw new IllegalArgumentException("Unsupported gregorian type: " + targetType);
        };
    }

    private static int parseYear(String yStr, String raw) {
        try {
            long longYear = Long.parseLong(yStr);
            if (longYear == 0L) {
                throw new XsltDynamicError("FORG0001", "Year 0000 is invalid in XSD 1.0: " + raw);
            }
            if (longYear > 999_999_999L || longYear < -999_999_999L) {
                throw new XsltDynamicError("FODT0001", "Year overflow/underflow: " + yStr);
            }
            return (int) longYear;
        } catch (NumberFormatException e) {
            throw new XsltDynamicError("FODT0001", "Year overflow/underflow: " + yStr, e);
        }
    }

    private static ZoneOffset normalizeOffset(ZoneOffset off) {
        if (off == null) return null;
        return off.getTotalSeconds() == 0 ? ZoneOffset.UTC : off;
    }

    @Override
    public AtomicType atomicType() {
        return type;
    }

    @Override
    public String stringValue() {
        String tz = DateValue.formatOffset(offset);
        return switch (type) {
            case G_YEAR -> formatYear(year) + tz;
            case G_YEAR_MONTH -> formatYear(year) + String.format("-%02d", month) + tz;
            case G_MONTH -> String.format("--%02d", month) + tz;
            case G_MONTH_DAY -> String.format("--%02d-%02d", month, day) + tz;
            case G_DAY -> String.format("---%02d", day) + tz;
            default -> throw new IllegalStateException();
        };
    }

    private static String formatYear(int yr) {
        return yr < 0 ? String.format("-%04d", -yr) : String.format("%04d", yr);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof GregorianValue other)) return false;
        return type == other.type
                && year == other.year
                && month == other.month
                && day == other.day
                && Objects.equals(offset, other.offset);
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
