// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.DynamicError;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An XDM xs:date atomic value backed by {@link LocalDate} and optional {@link ZoneOffset}.
 */
public record DateValue(LocalDate asLocalDate, ZoneOffset offset, String rawString) implements AtomicItem {

    private static final Pattern DATE_PATTERN = Pattern.compile(
            "^(-?(?:0[0-9]{3}|[1-9][0-9]{3,}))-(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])(Z|(?:[+-](?:0[0-9]|1[0-3]):[0-5][0-9])|(?:[+-]14:00))?$"
    );

    public static final Pattern OFFSET_SUFFIX_PATTERN = Pattern.compile("([+-])(\\d\\d):(\\d\\d)$");

    public DateValue(LocalDate asLocalDate, String rawString) {
        this(asLocalDate, parseOffset(rawString), rawString);
    }

    public DateValue(LocalDate asLocalDate) {
        this(asLocalDate, null, null);
    }

    public DateValue {
        Objects.requireNonNull(asLocalDate, "asLocalDate must not be null");
    }

    public static DateValue of(LocalDate date) {
        return new DateValue(date, null, null);
    }

    public static DateValue of(LocalDate date, ZoneOffset offset) {
        return new DateValue(date, offset, null);
    }

    public static DateValue of(String isoDate) {
        if (isoDate == null || isoDate.isBlank()) {
            throw new DynamicError("FORG0001", "Invalid xs:date: '" + isoDate + "'");
        }
        String s = isoDate.trim();
        Matcher m = DATE_PATTERN.matcher(s);
        if (!m.matches()) {
            throw new DynamicError("FORG0001", "Invalid xs:date does not match W3C lexical space: '" + isoDate + "'");
        }
        String yStr = m.group(1);
        try {
            long longYear = Long.parseLong(yStr);
            if (longYear > 999_999_999L || longYear < -999_999_999L) {
                throw new DynamicError("FODT0001", "Year overflow/underflow in xs:date: " + yStr);
            }
            int year = (int) longYear;
            int month = Integer.parseInt(m.group(2));
            int day = Integer.parseInt(m.group(3));
            LocalDate date = LocalDate.of(year, month, day);
            ZoneOffset offset = parseOffset(m.group(4));
            return new DateValue(date, offset, s);
        } catch (DynamicError e) {
            throw e;
        } catch (NumberFormatException e) {
            throw new DynamicError("FODT0001", "Year overflow/underflow in xs:date: " + yStr, e);
        } catch (Exception e) {
            throw new DynamicError("FORG0001", "Invalid xs:date: '" + isoDate + "'", e);
        }
    }

    public static ZoneOffset parseOffset(String tzStr) {
        if (tzStr == null || tzStr.isEmpty()) return null;
        if ("Z".equals(tzStr)) return ZoneOffset.UTC;
        Matcher m = OFFSET_SUFFIX_PATTERN.matcher(tzStr);
        if (m.find()) {
            int sign = "-".equals(m.group(1)) ? -1 : 1;
            int h = Integer.parseInt(m.group(2));
            int min = Integer.parseInt(m.group(3));
            return ZoneOffset.ofTotalSeconds(sign * (h * 3600 + min * 60));
        }
        return null;
    }

    public static String formatOffset(ZoneOffset offset) {
        if (offset == null) return "";
        if (offset.equals(ZoneOffset.UTC) || offset.getTotalSeconds() == 0) return "Z";
        int totalSecs = offset.getTotalSeconds();
        char sign = totalSecs < 0 ? '-' : '+';
        int absSecs = Math.abs(totalSecs);
        int h = absSecs / 3600;
        int m = (absSecs % 3600) / 60;
        return String.format("%c%02d:%02d", sign, h, m);
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.DATE;
    }

    @Override
    public String stringValue() {
        int year = asLocalDate.getYear();
        String yPart = (year < 0 ? String.format("-%04d", -year) : String.format("%04d", year));
        String mPart = String.format("%02d", asLocalDate.getMonthValue());
        String dPart = String.format("%02d", asLocalDate.getDayOfMonth());
        String tzPart = formatOffset(offset);
        return yPart + "-" + mPart + "-" + dPart + tzPart;
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
