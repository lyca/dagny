// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Implements XPath 3.1 {@code fn:parse-ietf-date($value as xs:string?) as xs:dateTime?}
 * according to XPath and XQuery Functions and Operators 3.1 §9.8.3.
 */
public final class IetfDateParser {

    private static final String S = "[ \\t\\r\\n]+";
    private static final String S_OPT = "[ \\t\\r\\n]*";
    private static final String DSEP = "(?:" + S + "|" + S_OPT + "-" + S_OPT + ")";
    private static final String DAY_NAME =
            "(?i:Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday|Mon|Tue|Wed|Thu|Fri|Sat|Sun)";
    private static final String DAY_PREFIX = "(?:" + DAY_NAME + "(?:," + S + "|" + S + "))?";
    private static final String MONTH = "(?i:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)";
    private static final String TZ_NAME = "(?i:UTC|UT|GMT|EST|EDT|CST|CDT|MST|MDT|PST|PDT|Z)";
    private static final String TZ_OFFSET = "([+-])([0-9]{2})(?:([0-9]{2})|:([0-9]{2})?)?";
    private static final String TIMEZONE =
            "(?:(" + TZ_NAME + ")|(?:" + TZ_OFFSET + "(?:" + S_OPT + "\\(" + S_OPT + TZ_NAME + S_OPT + "\\))?))";
    private static final String TIME =
            "([0-9]{2}):([0-9]{2})(?::([0-9]{2})(?:\\.([0-9]+))?)?(?:" + S_OPT + TIMEZONE + ")?";

    private static final Pattern DATESPEC_PATTERN = Pattern.compile(
            "^" + S_OPT + DAY_PREFIX + "([0-9]{1,2})" + DSEP + "(" + MONTH + ")" + DSEP + "([0-9]{4}|[0-9]{2})"
                    + S + TIME + S_OPT + "$"
    );

    private static final Pattern ASCTIME_PATTERN = Pattern.compile(
            "^" + S_OPT + DAY_PREFIX + "(" + MONTH + ")" + DSEP + "([0-9]{1,2})"
                    + S + TIME + S + "([0-9]{4}|[0-9]{2})" + S_OPT + "$"
    );

    private static final Map<String, Integer> MONTHS = Map.ofEntries(
            Map.entry("jan", 1), Map.entry("feb", 2), Map.entry("mar", 3),
            Map.entry("apr", 4), Map.entry("may", 5), Map.entry("jun", 6),
            Map.entry("jul", 7), Map.entry("aug", 8), Map.entry("sep", 9),
            Map.entry("oct", 10), Map.entry("nov", 11), Map.entry("dec", 12)
    );

    private static final Map<String, ZoneOffset> NAMED_ZONES = Map.ofEntries(
            Map.entry("ut", ZoneOffset.UTC),
            Map.entry("utc", ZoneOffset.UTC),
            Map.entry("gmt", ZoneOffset.UTC),
            Map.entry("z", ZoneOffset.UTC),
            Map.entry("est", ZoneOffset.ofHours(-5)),
            Map.entry("edt", ZoneOffset.ofHours(-4)),
            Map.entry("cst", ZoneOffset.ofHours(-6)),
            Map.entry("cdt", ZoneOffset.ofHours(-5)),
            Map.entry("mst", ZoneOffset.ofHours(-7)),
            Map.entry("mdt", ZoneOffset.ofHours(-6)),
            Map.entry("pst", ZoneOffset.ofHours(-8)),
            Map.entry("pdt", ZoneOffset.ofHours(-7))
    );

    private IetfDateParser() {}

    public static Sequence parseIetfDate(Sequence arg) {
        if (arg == null || arg.isEmpty()) {
            return Sequence.empty();
        }
        if (arg.size() > 1) {
            throw new XsltTypeError("XPTY0004", "fn:parse-ietf-date() argument cannot contain more than one item");
        }
        String input = BuiltInFunctions.requireStringOrUntyped(arg);
        if (input.isBlank()) {
            throw new XsltDynamicError("FORG0010", "Invalid IETF date: empty string");
        }

        Matcher m = DATESPEC_PATTERN.matcher(input);
        if (m.matches()) {
            return buildDateTime(
                    input,
                    m.group(1), m.group(2), m.group(3),
                    m.group(4), m.group(5), m.group(6), m.group(7),
                    m.group(8), m.group(9), m.group(10), m.group(11), m.group(12)
            );
        }

        m = ASCTIME_PATTERN.matcher(input);
        if (m.matches()) {
            return buildDateTime(
                    input,
                    m.group(2), m.group(1), m.group(12),
                    m.group(3), m.group(4), m.group(5), m.group(6),
                    m.group(7), m.group(8), m.group(9), m.group(10), m.group(11)
            );
        }

        throw new XsltDynamicError("FORG0010", "Invalid IETF date format: '" + input + "'");
    }

    private static DateTimeValue buildDateTime(
            String rawInput,
            String dayStr, String monthStr, String yearStr,
            String hourStr, String minStr, String secStr, String fracStr,
            String tzName, String tzSign, String tzHourStr, String tzMinCompact, String tzMinColon) {
        int day = Integer.parseInt(dayStr);
        Integer monthObj = MONTHS.get(monthStr.toLowerCase(Locale.ROOT));
        if (monthObj == null) {
            throw new XsltDynamicError("FORG0010", "Invalid month in IETF date: '" + monthStr + "'");
        }
        int month = monthObj;

        int year = Integer.parseInt(yearStr);
        if (yearStr.length() == 2) {
            year += 1900;
        }

        LocalDate date;
        try {
            date = LocalDate.of(year, month, day);
        } catch (DateTimeException e) {
            throw new XsltDynamicError("FORG0010", "Invalid calendar date in IETF date: '" + rawInput + "'", e);
        }

        int hour = Integer.parseInt(hourStr);
        int minute = Integer.parseInt(minStr);
        int second = secStr != null ? Integer.parseInt(secStr) : 0;
        int nano = parseNanos(fracStr);

        LocalDateTime ldt;
        if (hour == 24) {
            if (minute != 0 || second != 0 || nano != 0) {
                throw new XsltDynamicError("FORG0010", "Invalid time with hour 24 in IETF date: '" + rawInput + "'");
            }
            ldt = date.plusDays(1).atStartOfDay();
        } else {
            if (hour > 23 || minute > 59 || second > 59) {
                throw new XsltDynamicError("FORG0010", "Invalid time in IETF date: '" + rawInput + "'");
            }
            ldt = LocalDateTime.of(date, LocalTime.of(hour, minute, second, nano));
        }

        ZoneOffset offset = resolveOffset(rawInput, tzName, tzSign, tzHourStr, tzMinCompact, tzMinColon);
        return DateTimeValue.of(ldt, offset);
    }

    private static int parseNanos(String fracStr) {
        if (fracStr == null || fracStr.isEmpty()) {
            return 0;
        }
        String padded = fracStr.length() > 9
                ? fracStr.substring(0, 9)
                : fracStr + "0".repeat(9 - fracStr.length());
        return Integer.parseInt(padded);
    }

    private static ZoneOffset resolveOffset(
            String rawInput, String tzName, String tzSign,
            String tzHourStr, String tzMinCompact, String tzMinColon) {
        if (tzName != null) {
            ZoneOffset z = NAMED_ZONES.get(tzName.toLowerCase(Locale.ROOT));
            if (z == null) {
                throw new XsltDynamicError("FORG0010", "Unknown timezone in IETF date: '" + tzName + "'");
            }
            return z;
        }
        if (tzSign != null) {
            int tzHour = Integer.parseInt(tzHourStr);
            String tzMinStr = tzMinCompact != null ? tzMinCompact : tzMinColon;
            int tzMin = tzMinStr != null ? Integer.parseInt(tzMinStr) : 0;
            if (tzHour > 14 || tzMin > 59 || (tzHour == 14 && tzMin != 0)) {
                throw new XsltDynamicError("FORG0010", "Timezone offset out of range in IETF date: '" + rawInput + "'");
            }
            if (tzHour == 0 && tzMin == 0) {
                return ZoneOffset.UTC;
            }
            int sign = "-".equals(tzSign) ? -1 : 1;
            return ZoneOffset.ofHoursMinutes(sign * tzHour, sign * tzMin);
        }
        return ZoneOffset.UTC;
    }
}
