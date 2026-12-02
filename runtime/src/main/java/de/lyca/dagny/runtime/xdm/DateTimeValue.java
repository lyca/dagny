// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An XDM xs:dateTime (or derived xs:dateTimeStamp) atomic value backed by
 * {@link LocalDateTime} and optional {@link ZoneOffset}.
 */
public record DateTimeValue(LocalDateTime asLocalDateTime, ZoneOffset offset, String rawString,
                            String schemaTypeName) implements AtomicItem {

    private static final Pattern DATE_TIME_PATTERN = Pattern.compile(
            "^(-?(?:0[0-9]{3}|[1-9][0-9]{3,}))-(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])T" +
            "(?:([01][0-9]|2[0-3]):([0-5][0-9]):([0-5][0-9])(?:\\.([0-9]+))?|24:00:00(?:\\.0+)?)" +
            "(Z|(?:[+-](?:0[0-9]|1[0-3]):[0-5][0-9])|(?:[+-]14:00))?$"
    );

    public DateTimeValue(LocalDateTime asLocalDateTime, ZoneOffset offset, String rawString) {
        this(asLocalDateTime, offset, rawString, null);
    }

    public DateTimeValue(LocalDateTime asLocalDateTime, String rawString) {
        this(asLocalDateTime, DateValue.parseOffset(rawString), rawString, null);
    }

    public DateTimeValue(LocalDateTime asLocalDateTime) {
        this(asLocalDateTime, null, null, null);
    }

    public DateTimeValue {
        Objects.requireNonNull(asLocalDateTime, "asLocalDateTime must not be null");
    }

    public static DateTimeValue of(LocalDateTime dateTime) {
        return new DateTimeValue(dateTime, null, null, null);
    }

    public static DateTimeValue of(LocalDateTime dateTime, ZoneOffset offset) {
        return new DateTimeValue(dateTime, offset, null, null);
    }

    public static DateTimeValue of(String isoDateTime) {
        if (isoDateTime == null || isoDateTime.isBlank()) {
            throw new XsltDynamicError("FORG0001", "Invalid xs:dateTime: '" + isoDateTime + "'");
        }
        String s = isoDateTime.trim();
        Matcher m = DATE_TIME_PATTERN.matcher(s);
        if (!m.matches()) {
            throw new XsltDynamicError("FORG0001", "Invalid xs:dateTime does not match W3C lexical space: '" + isoDateTime + "'");
        }
        String yStr = m.group(1);
        try {
            long longYear = Long.parseLong(yStr);
            if (longYear > 999_999_999L || longYear < -999_999_999L) {
                throw new XsltDynamicError("FODT0001", "Year overflow/underflow in xs:dateTime: " + yStr);
            }
            int year = (int) longYear;
            int month = Integer.parseInt(m.group(2));
            int day = Integer.parseInt(m.group(3));
            LocalDate date = LocalDate.of(year, month, day);
            LocalDateTime dt;
            String normalizedString = s;
            String tzStr = m.group(8);
            ZoneOffset offset = DateValue.parseOffset(tzStr);

            if (m.group(4) == null) {
                // Matched 24:00:00
                dt = date.plusDays(1).atStartOfDay();
                int nextYear = dt.getYear();
                String ny = (nextYear < 0 ? String.format("-%04d", -nextYear) : String.format("%04d", nextYear));
                normalizedString = ny + String.format("-%02d-%02dT00:00:00%s", dt.getMonthValue(), dt.getDayOfMonth(), tzStr != null ? tzStr : "");
            } else {
                int hour = Integer.parseInt(m.group(4));
                int minute = Integer.parseInt(m.group(5));
                int second = Integer.parseInt(m.group(6));
                int nano = 0;
                String frac = m.group(7);
                if (frac != null) {
                    if (frac.length() > 9) frac = frac.substring(0, 9);
                    else while (frac.length() < 9) frac += "0";
                    nano = Integer.parseInt(frac);
                }
                dt = LocalDateTime.of(date, LocalTime.of(hour, minute, second, nano));
            }
            return new DateTimeValue(dt, offset, normalizedString, null);
        } catch (XsltDynamicError e) {
            throw e;
        } catch (NumberFormatException e) {
            throw new XsltDynamicError("FODT0001", "Year overflow/underflow in xs:dateTime: " + yStr, e);
        } catch (Exception e) {
            throw new XsltDynamicError("FORG0001", "Invalid xs:dateTime: '" + isoDateTime + "'", e);
        }
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.DATE_TIME;
    }

    @Override
    public String stringValue() {
        int year = asLocalDateTime.getYear();
        String yPart = (year < 0 ? String.format("-%04d", -year) : String.format("%04d", year));
        String mPart = String.format("%02d", asLocalDateTime.getMonthValue());
        String dPart = String.format("%02d", asLocalDateTime.getDayOfMonth());
        String timePart = String.format("%02d:%02d:%02d", asLocalDateTime.getHour(), asLocalDateTime.getMinute(), asLocalDateTime.getSecond());
        int nano = asLocalDateTime.getNano();
        if (nano > 0) {
            String nanoStr = String.format("%09d", nano).replaceFirst("0+$", "");
            timePart += "." + nanoStr;
        }
        String tzPart = DateValue.formatOffset(offset);
        return yPart + "-" + mPart + "-" + dPart + "T" + timePart + tzPart;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DateTimeValue other)) return false;
        return Objects.equals(asLocalDateTime, other.asLocalDateTime)
                && Objects.equals(offset, other.offset)
                && Objects.equals(rawString, other.rawString);
    }

    @Override
    public int hashCode() {
        return Objects.hash(asLocalDateTime, offset, rawString);
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
