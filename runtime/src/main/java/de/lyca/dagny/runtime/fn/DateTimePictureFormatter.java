// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.WeekFields;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Formats {@code xs:date}, {@code xs:time}, and {@code xs:dateTime} values according to
 * XPath 3.1 F&O Section 9.8.4 picture syntax, calendar validation, width specifiers,
 * and IANA {@code $place} timezone adjustment.
 */
final class DateTimePictureFormatter {

    enum TemporalKind { DATE, TIME, DATE_TIME }

    private static final Pattern TZ_SUFFIX = Pattern.compile("(Z|[+-]\\d\\d:\\d\\d)$");
    private static final Pattern EQNAME_PATTERN = Pattern.compile("^Q\\{([^}]*)\\}(.+)$");
    private static final Set<String> KNOWN_FO_CALENDARS = Set.of(
            "AD", "AH", "AM", "AP", "AS", "BE", "CB", "CE", "CL", "CS", "EE", "FE",
            "ISO", "JE", "KE", "KY", "ME", "MS", "NS", "OS", "RS", "SE", "SH", "SS", "TE", "VE", "VS"
    );

    private static final String[] MONTH_NAMES = {
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
    };
    private static final String[] DAY_NAMES = {
            "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"
    };

    private DateTimePictureFormatter() {}

    static Sequence formatTemporal(
            Sequence valueSeq,
            Sequence pictureSeq,
            Sequence langSeq,
            Sequence calSeq,
            Sequence placeSeq,
            TemporalKind kind
    ) {
        if (valueSeq == null || valueSeq.isEmpty()) {
            return Sequence.empty();
        }
        if (pictureSeq == null || pictureSeq.isEmpty()) {
            throw new XsltDynamicError("FOFD1340", "Empty picture string");
        }
        String picture = pictureSeq.head().stringValue();
        String lang = (langSeq != null && !langSeq.isEmpty()) ? langSeq.head().stringValue().trim() : null;
        String calRaw = (calSeq != null && !calSeq.isEmpty()) ? calSeq.head().stringValue().trim() : null;
        String place = (placeSeq != null && !placeSeq.isEmpty()) ? placeSeq.head().stringValue().trim() : null;

        TemporalParts parts = extractTemporalParts(valueSeq.head(), kind);
        ZoneId resolvedZoneId = null;

        if (place != null && !place.isEmpty()) {
            ZoneId targetZone = resolvePlaceZone(place);
            if (targetZone != null && parts.offset != null) {
                resolvedZoneId = targetZone;
                parts = adjustToZone(parts, targetZone, kind);
            }
        }

        CalendarResolution calRes = resolveCalendar(calRaw);
        StringBuilder prefix = new StringBuilder();
        if (calRes.fallbackPrefix) {
            prefix.append("[Calendar: AD]");
        }
        if (lang != null && !lang.isEmpty() && !lang.equalsIgnoreCase("en")) {
            prefix.append("[Language: en]");
        }

        String formatted = formatPicture(parts.date, parts.time, parts.offset, resolvedZoneId, picture, kind, calRes.effectiveName);
        return StringValue.of(prefix + formatted);
    }

    private record TemporalParts(LocalDate date, LocalTime time, ZoneOffset offset) {}

    private static TemporalParts extractTemporalParts(Item head, TemporalKind kind) {
        LocalDate date = null;
        LocalTime time = null;
        ZoneOffset offset = null;
        String raw = null;

        if (head instanceof DateValue dv) {
            if (kind == TemporalKind.TIME) {
                throw new XsltDynamicError("FOFD1350", "Cannot format xs:date as time");
            }
            date = dv.asLocalDate();
            offset = dv.offset();
            raw = dv.rawString();
        } else if (head instanceof TimeValue tv) {
            if (kind == TemporalKind.DATE) {
                throw new XsltDynamicError("FOFD1350", "Cannot format xs:time as date");
            }
            time = tv.asLocalTime();
            offset = tv.offset();
            raw = tv.rawString();
        } else if (head instanceof DateTimeValue dtv) {
            date = dtv.asLocalDateTime().toLocalDate();
            time = dtv.asLocalDateTime().toLocalTime();
            offset = dtv.offset();
            raw = dtv.rawString();
        } else {
            String str = head.stringValue().trim();
            raw = str;
            String noTz = str.replaceFirst("(Z|[+-]\\d\\d:\\d\\d)$", "");
            try {
                if (kind == TemporalKind.DATE) {
                    date = LocalDate.parse(noTz);
                } else if (kind == TemporalKind.TIME) {
                    time = LocalTime.parse(noTz);
                } else {
                    LocalDateTime ldt = LocalDateTime.parse(noTz);
                    date = ldt.toLocalDate();
                    time = ldt.toLocalTime();
                }
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Invalid temporal value: " + str);
            }
        }

        if (offset == null && raw != null) {
            Matcher m = TZ_SUFFIX.matcher(raw.trim());
            if (m.find()) {
                String tz = m.group(1);
                offset = "Z".equals(tz) ? ZoneOffset.UTC : ZoneOffset.of(tz);
            }
        }
        return new TemporalParts(date, time, offset);
    }

    private static ZoneId resolvePlaceZone(String place) {
        if (ZoneId.getAvailableZoneIds().contains(place)) {
            return ZoneId.of(place);
        }
        if (place.contains("/")) {
            try {
                return ZoneId.of(place);
            } catch (DateTimeException ignored) {
                return null;
            }
        }
        return null;
    }

    private static TemporalParts adjustToZone(TemporalParts parts, ZoneId targetZone, TemporalKind kind) {
        if (kind == TemporalKind.DATE_TIME && parts.date != null && parts.time != null) {
            ZonedDateTime zdt = ZonedDateTime.of(parts.date, parts.time, parts.offset).withZoneSameInstant(targetZone);
            return new TemporalParts(zdt.toLocalDate(), zdt.toLocalTime(), zdt.getOffset());
        }
        if (kind == TemporalKind.DATE && parts.date != null) {
            ZonedDateTime zdt = ZonedDateTime.of(parts.date, LocalTime.MIDNIGHT, parts.offset).withZoneSameInstant(targetZone);
            return new TemporalParts(zdt.toLocalDate(), null, zdt.getOffset());
        }
        if (kind == TemporalKind.TIME && parts.time != null) {
            ZonedDateTime zdt = ZonedDateTime.of(LocalDate.of(1972, 12, 31), parts.time, parts.offset).withZoneSameInstant(targetZone);
            return new TemporalParts(null, zdt.toLocalTime(), zdt.getOffset());
        }
        return parts;
    }

    private record CalendarResolution(String effectiveName, boolean fallbackPrefix) {}

    private static CalendarResolution resolveCalendar(String calRaw) {
        if (calRaw == null || calRaw.isEmpty()) {
            return new CalendarResolution("ISO", false);
        }
        String uri = "";
        String local = calRaw;
        Matcher eq = EQNAME_PATTERN.matcher(calRaw);
        if (eq.matches()) {
            uri = eq.group(1);
            local = eq.group(2);
            if (!isValidNCName(local)) {
                throw new XsltDynamicError("FOFD1340", "Invalid calendar EQName: " + calRaw);
            }
        } else if (calRaw.contains("{") || calRaw.contains("}")) {
            throw new XsltDynamicError("FOFD1340", "Malformed calendar EQName: " + calRaw);
        } else {
            int colon = calRaw.indexOf(':');
            if (colon >= 0) {
                String prefix = calRaw.substring(0, colon);
                String name = calRaw.substring(colon + 1);
                if (!isValidNCName(prefix) || !isValidNCName(name)) {
                    throw new XsltDynamicError("FOFD1340", "Invalid calendar QName: " + calRaw);
                }
                local = name;
            } else if (!isValidNCName(calRaw)) {
                throw new XsltDynamicError("FOFD1340", "Invalid calendar NCName: " + calRaw);
            }
        }

        if (uri.isEmpty()) {
            if (!KNOWN_FO_CALENDARS.contains(local)) {
                throw new XsltDynamicError("FOFD1340", "Unknown calendar designator: " + calRaw);
            }
            if ("AD".equals(local) || "ISO".equals(local)) {
                return new CalendarResolution(local, false);
            }
            return new CalendarResolution("AD", true);
        }
        return new CalendarResolution("AD", true);
    }

    private static boolean isValidNCName(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        int cp0 = s.codePointAt(0);
        if (!Character.isLetter(cp0) && cp0 != '_') {
            return false;
        }
        for (int i = Character.charCount(cp0); i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (!Character.isLetterOrDigit(cp) && cp != '_' && cp != '-' && cp != '.') {
                return false;
            }
            i += Character.charCount(cp);
        }
        return true;
    }

    private static String formatPicture(
            LocalDate date,
            LocalTime time,
            ZoneOffset offset,
            ZoneId zoneId,
            String picture,
            TemporalKind kind,
            String calendar
    ) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        int len = picture.length();
        boolean hasEra = picture.contains("[E") || picture.contains("[e");
        while (i < len) {
            char c = picture.charAt(i);
            if (c == '[') {
                if (i + 1 < len && picture.charAt(i + 1) == '[') {
                    sb.append('[');
                    i += 2;
                    continue;
                }
                int close = picture.indexOf(']', i);
                if (close < 0) {
                    throw new XsltDynamicError("FOFD1340", "Unclosed variable marker '[' in picture: " + picture);
                }
                String rawMarker = stripXmlWhitespace(picture.substring(i + 1, close));
                sb.append(evaluateComponent(date, time, offset, zoneId, rawMarker, kind, calendar, hasEra));
                i = close + 1;
            } else if (c == ']') {
                if (i + 1 < len && picture.charAt(i + 1) == ']') {
                    sb.append(']');
                    i += 2;
                    continue;
                }
                throw new XsltDynamicError("FOFD1340", "Unescaped ']' in picture: " + picture);
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private static String stripXmlWhitespace(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != ' ' && c != '\t' && c != '\n' && c != '\r') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String evaluateComponent(
            LocalDate date,
            LocalTime time,
            ZoneOffset offset,
            ZoneId zoneId,
            String marker,
            TemporalKind kind,
            String calendar,
            boolean hasEra
    ) {
        if (marker.isEmpty()) {
            throw new XsltDynamicError("FOFD1340", "Empty variable marker '[]'");
        }
        char comp = marker.charAt(0);
        String formatMod = marker.length() > 1 ? marker.substring(1) : "";

        String formatToken = formatMod;
        int minWidth = 0;
        int maxWidth = Integer.MAX_VALUE;
        boolean hasWidth = false;

        int lastComma = formatMod.lastIndexOf(',');
        if (lastComma >= 0) {
            hasWidth = true;
            formatToken = formatMod.substring(0, lastComma);
            String widthMod = formatMod.substring(lastComma + 1);
            int[] parsedWidth = parseWidthModifier(widthMod);
            minWidth = parsedWidth[0];
            maxWidth = parsedWidth[1];
        }

        validateComponentKind(comp, kind);

        return switch (comp) {
            case 'Y' -> {
                if (date == null) throw new XsltDynamicError("FOFD1350", "Date component 'Y' not available");
                int year = hasEra ? Math.abs(date.getYear()) : date.getYear();
                yield DateTimeDecimalFormatter.formatNumericComponent(year, formatToken, minWidth, maxWidth, 1);
            }
            case 'M' -> {
                if (date == null) throw new XsltDynamicError("FOFD1350", "Date component 'M' not available");
                int month = date.getMonthValue();
                if (formatToken.startsWith("N") || formatToken.startsWith("n")) {
                    yield formatNamedComponent(MONTH_NAMES[month - 1], formatToken, minWidth, maxWidth, false);
                }
                yield DateTimeDecimalFormatter.formatNumericComponent(month, formatToken, minWidth, maxWidth, 1);
            }
            case 'D' -> {
                if (date == null) throw new XsltDynamicError("FOFD1350", "Date component 'D' not available");
                yield DateTimeDecimalFormatter.formatNumericComponent(date.getDayOfMonth(), formatToken, minWidth, maxWidth, 1);
            }
            case 'd' -> {
                if (date == null) throw new XsltDynamicError("FOFD1350", "Date component 'd' not available");
                yield DateTimeDecimalFormatter.formatNumericComponent(date.getDayOfYear(), formatToken, minWidth, maxWidth, 1);
            }
            case 'F' -> {
                if (date == null) throw new XsltDynamicError("FOFD1350", "Date component 'F' not available");
                DayOfWeek dow = date.getDayOfWeek();
                if (formatToken.isEmpty() || formatToken.startsWith("N") || formatToken.startsWith("n")) {
                    String effectiveTok = formatToken.isEmpty() ? "Nn" : formatToken;
                    yield formatNamedComponent(DAY_NAMES[dow.getValue() - 1], effectiveTok, minWidth, maxWidth, true);
                }
                yield DateTimeDecimalFormatter.formatNumericComponent(dow.getValue(), formatToken, minWidth, maxWidth, 1);
            }
            case 'W' -> {
                if (date == null) throw new XsltDynamicError("FOFD1350", "Date component 'W' not available");
                yield DateTimeDecimalFormatter.formatNumericComponent(
                        date.get(WeekFields.ISO.weekOfWeekBasedYear()), formatToken, minWidth, maxWidth, 1);
            }
            case 'w' -> {
                if (date == null) throw new XsltDynamicError("FOFD1350", "Date component 'w' not available");
                yield DateTimeDecimalFormatter.formatNumericComponent(
                        computeIsoWeekOfMonth(date), formatToken, minWidth, maxWidth, 1);
            }
            case 'H' -> {
                if (time == null) throw new XsltDynamicError("FOFD1350", "Time component 'H' not available");
                yield DateTimeDecimalFormatter.formatNumericComponent(time.getHour(), formatToken, minWidth, maxWidth, 1);
            }
            case 'h' -> {
                if (time == null) throw new XsltDynamicError("FOFD1350", "Time component 'h' not available");
                int h = time.getHour() % 12;
                yield DateTimeDecimalFormatter.formatNumericComponent(h == 0 ? 12 : h, formatToken, minWidth, maxWidth, 1);
            }
            case 'P' -> {
                if (time == null) throw new XsltDynamicError("FOFD1350", "Time component 'P' not available");
                boolean pm = time.getHour() >= 12;
                String res = switch (formatToken) {
                    case "Nn" -> pm ? "Pm" : "Am";
                    case "N" -> pm ? "PM" : "AM";
                    case "n" -> pm ? "pm" : "am";
                    default -> formatToken.startsWith("N") ? (pm ? "P.M." : "A.M.") : (pm ? "p.m." : "a.m.");
                };
                if (maxWidth != Integer.MAX_VALUE && res.length() > maxWidth) {
                    res = res.substring(0, maxWidth);
                }
                yield res;
            }
            case 'm' -> {
                if (time == null) throw new XsltDynamicError("FOFD1350", "Time component 'm' not available");
                yield DateTimeDecimalFormatter.formatNumericComponent(time.getMinute(), formatToken, minWidth, maxWidth, 2);
            }
            case 's' -> {
                if (time == null) throw new XsltDynamicError("FOFD1350", "Time component 's' not available");
                yield DateTimeDecimalFormatter.formatNumericComponent(time.getSecond(), formatToken, minWidth, maxWidth, 2);
            }
            case 'f' -> {
                if (time == null) throw new XsltDynamicError("FOFD1350", "Time component 'f' not available");
                yield DateTimeDecimalFormatter.formatFractionalSeconds(time, formatToken, hasWidth, minWidth, maxWidth);
            }
            case 'Z', 'z' -> DateTimeTimezoneFormatter.formatTimezone(
                    comp, formatToken, minWidth, maxWidth, offset, zoneId, date, time);
            case 'C' -> calendar != null && !calendar.isEmpty() ? calendar : "ISO";
            case 'E' -> {
                if (date == null) throw new XsltDynamicError("FOFD1350", "Date component 'E' not available");
                boolean ad = date.getYear() > 0;
                String res = formatToken.startsWith("n") ? (ad ? "ad" : "bc") : (ad ? "AD" : "BC");
                if (maxWidth != Integer.MAX_VALUE && res.length() > maxWidth) {
                    res = res.substring(0, maxWidth);
                }
                yield res;
            }
            default -> throw new XsltDynamicError("FOFD1340", "Invalid component specifier: " + comp);
        };
    }

    private static int computeIsoWeekOfMonth(LocalDate date) {
        int w = date.get(WeekFields.ISO.weekOfMonth());
        if (w > 0) {
            return w;
        }
        LocalDate prevEnd = date.withDayOfMonth(1).minusDays(1);
        int firstDowZeroBased = prevEnd.withDayOfMonth(1).getDayOfWeek().getValue() - 1;
        return (prevEnd.getDayOfMonth() - 1 + firstDowZeroBased) / 7 + 1;
    }

    private static void validateComponentKind(char comp, TemporalKind kind) {
        if (kind == TemporalKind.TIME) {
            if ("YMDdFWwE".indexOf(comp) >= 0) {
                throw new XsltDynamicError("FOFD1350", "Date component '" + comp + "' not available for xs:time");
            }
        } else if (kind == TemporalKind.DATE) {
            if ("HhmsfP".indexOf(comp) >= 0) {
                throw new XsltDynamicError("FOFD1350", "Time component '" + comp + "' not available for xs:date");
            }
        }
    }

    private static int[] parseWidthModifier(String widthMod) {
        if (widthMod.isEmpty()) {
            throw new XsltDynamicError("FOFD1340", "Empty width modifier");
        }
        int dash = widthMod.indexOf('-');
        if (dash >= 0) {
            if (widthMod.indexOf('-', dash + 1) >= 0) {
                throw new XsltDynamicError("FOFD1340", "Invalid width modifier: " + widthMod);
            }
            String minStr = widthMod.substring(0, dash);
            String maxStr = widthMod.substring(dash + 1);
            if (minStr.isEmpty() || maxStr.isEmpty()) {
                throw new XsltDynamicError("FOFD1340", "Invalid width modifier: " + widthMod);
            }
            int min = "*".equals(minStr) ? 0 : parsePositiveWidth(minStr);
            int max = "*".equals(maxStr) ? Integer.MAX_VALUE : parsePositiveWidth(maxStr);
            if (min > 0 && max != Integer.MAX_VALUE && min > max) {
                throw new XsltDynamicError("FOFD1340", "Minimum width exceeds maximum width: " + widthMod);
            }
            return new int[]{min, max};
        }
        if ("*".equals(widthMod)) {
            return new int[]{0, Integer.MAX_VALUE};
        }
        return new int[]{parsePositiveWidth(widthMod), Integer.MAX_VALUE};
    }

    private static int parsePositiveWidth(String s) {
        try {
            int v = Integer.parseInt(s);
            if (v <= 0) {
                throw new XsltDynamicError("FOFD1340", "Width must be positive: " + s);
            }
            return v;
        } catch (NumberFormatException e) {
            throw new XsltDynamicError("FOFD1340", "Invalid width integer: " + s);
        }
    }

    private static String formatNamedComponent(
            String baseName, String formatToken, int minWidth, int maxWidth, boolean abbrThree
    ) {
        String res;
        if (formatToken.startsWith("Nn")) {
            res = baseName;
        } else if (formatToken.startsWith("N")) {
            res = baseName.toUpperCase();
        } else {
            res = baseName.toLowerCase();
        }
        if (maxWidth != Integer.MAX_VALUE && res.length() > maxWidth) {
            res = (abbrThree && maxWidth >= 3 && minWidth <= 3) ? res.substring(0, 3) : res.substring(0, maxWidth);
        }
        if (minWidth > 0 && res.length() < minWidth) {
            res = res + " ".repeat(minWidth - res.length());
        }
        return res;
    }
}
