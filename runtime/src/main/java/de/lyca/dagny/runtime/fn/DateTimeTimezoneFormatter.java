// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Formats timezone components ({@code [Z...]} and {@code [z...]}) for XPath 3.1
 * {@code fn:format-date}, {@code fn:format-time}, and {@code fn:format-dateTime}.
 */
final class DateTimeTimezoneFormatter {

    private DateTimeTimezoneFormatter() {}

    static String formatTimezone(
            char comp,
            String formatToken,
            int minWidth,
            int maxWidth,
            ZoneOffset offset,
            ZoneId zoneId,
            LocalDate date,
            LocalTime time
    ) {
        if ("Z".equals(formatToken)) {
            return formatMilitary(offset);
        }
        if (offset == null) {
            return "";
        }
        String token = formatToken == null ? "" : formatToken;
        boolean utcAsZ = false;
        if (token.endsWith("t")) {
            utcAsZ = true;
            token = token.substring(0, token.length() - 1);
        }

        if ("N".equals(token) || "n".equals(token) || "Nn".equals(token)) {
            return formatZoneName(comp, token, offset, zoneId, date, time);
        }

        int totalSecs = offset.getTotalSeconds();
        String sign = totalSecs < 0 ? "-" : "+";
        int absSecs = Math.abs(totalSecs);
        int hours = absSecs / 3600;
        int minutes = (absSecs % 3600) / 60;

        if (utcAsZ && hours == 0 && minutes == 0) {
            return comp == 'z' ? "GMT" : "Z";
        }

        String prefix = comp == 'z' ? "GMT" : "";
        if (token.isEmpty()) {
            int hMin = (minWidth == 1 && (maxWidth == 1 || maxWidth == Integer.MAX_VALUE)) ? 1 : 2;
            if (minutes == 0 && maxWidth == 2 && minWidth == 2 && comp == 'z') {
                return prefix + sign + formatDigits(hours, 2, '0');
            }
            return prefix + sign + formatDigits(hours, hMin, '0') + ":" + formatDigits(minutes, 2, '0');
        }

        ParsedTzPattern pat = parseTzPattern(token);
        String hourStr = formatDigits(hours, pat.hourDigits, pat.zeroCp);
        if (pat.omitMinutesIfZero && minutes == 0) {
            return prefix + sign + hourStr;
        }
        String minStr = formatDigits(minutes, 2, pat.zeroCp);
        return prefix + sign + hourStr + pat.separator + minStr;
    }

    private static String formatMilitary(ZoneOffset offset) {
        if (offset == null) {
            return "J";
        }
        int totalSecs = offset.getTotalSeconds();
        if (totalSecs % 3600 != 0) {
            return formatNumericOffsetDefault(offset);
        }
        int hours = totalSecs / 3600;
        if (hours == 0) {
            return "Z";
        }
        if (hours >= 1 && hours <= 9) {
            return String.valueOf((char) ('A' + hours - 1));
        }
        if (hours >= 10 && hours <= 12) {
            return String.valueOf((char) ('A' + hours)); // skips 'J'
        }
        if (hours <= -1 && hours >= -12) {
            return String.valueOf((char) ('N' + (-hours) - 1));
        }
        return formatNumericOffsetDefault(offset);
    }

    private static String formatNumericOffsetDefault(ZoneOffset offset) {
        int totalSecs = offset.getTotalSeconds();
        String sign = totalSecs < 0 ? "-" : "+";
        int abs = Math.abs(totalSecs);
        return String.format("%s%02d:%02d", sign, abs / 3600, (abs % 3600) / 60);
    }

    private static String formatZoneName(
            char comp, String token, ZoneOffset offset, ZoneId zoneId, LocalDate date, LocalTime time
    ) {
        String name;
        if (zoneId != null) {
            LocalDate d = date != null ? date : LocalDate.of(2015, 1, 1);
            LocalTime t = time != null ? time : LocalTime.NOON;
            ZonedDateTime zdt = ZonedDateTime.of(d, t, zoneId);
            name = DateTimeFormatter.ofPattern("zzz", Locale.ENGLISH).format(zdt);
        } else {
            name = (comp == 'z' ? "GMT" : "") + formatNumericOffsetDefault(offset);
        }
        if ("n".equals(token)) {
            return name.toLowerCase(Locale.ROOT);
        }
        return name;
    }

    private record ParsedTzPattern(int hourDigits, String separator, boolean omitMinutesIfZero, int zeroCp) {}

    private static ParsedTzPattern parseTzPattern(String token) {
        int zeroCp = '0';
        StringBuilder sep = new StringBuilder();
        int firstGroupDigits = 0;
        int secondGroupDigits = 0;
        boolean inSecondGroup = false;
        boolean sawFirstDigit = false;

        for (int i = 0; i < token.length(); ) {
            int cp = token.codePointAt(i);
            if (Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER) {
                if (!sawFirstDigit) {
                    zeroCp = cp - Character.getNumericValue(cp);
                    sawFirstDigit = true;
                }
                if (inSecondGroup) {
                    secondGroupDigits++;
                } else {
                    firstGroupDigits++;
                }
            } else {
                if (sawFirstDigit && secondGroupDigits == 0) {
                    inSecondGroup = true;
                    sep.appendCodePoint(cp);
                }
            }
            i += Character.charCount(cp);
        }

        if (sep.length() > 0) {
            int hDigits = Math.max(1, firstGroupDigits);
            return new ParsedTzPattern(hDigits, sep.toString(), false, zeroCp);
        }
        if (firstGroupDigits <= 2) {
            return new ParsedTzPattern(Math.max(1, firstGroupDigits), ":", true, zeroCp);
        }
        if (firstGroupDigits == 3) {
            return new ParsedTzPattern(1, "", false, zeroCp);
        }
        return new ParsedTzPattern(2, "", false, zeroCp);
    }

    private static String formatDigits(int value, int minDigits, int zeroCp) {
        String raw = String.valueOf(value);
        if (raw.length() < minDigits) {
            raw = "0".repeat(minDigits - raw.length()) + raw;
        }
        if (zeroCp == '0') {
            return raw;
        }
        StringBuilder sb = new StringBuilder(raw.length() * 2);
        for (int i = 0; i < raw.length(); i++) {
            sb.appendCodePoint(zeroCp + (raw.charAt(i) - '0'));
        }
        return sb.toString();
    }
}
