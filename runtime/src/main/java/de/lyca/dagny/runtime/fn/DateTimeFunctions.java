package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Date, time, and temporal formatting functions extracted from {@link BuiltInFunctions}.
 */
public final class DateTimeFunctions {

    private DateTimeFunctions() {}

    private static final Pattern TZ_PATTERN = Pattern.compile("(Z|[+-](?:0[0-9]|1[0-3]):[0-5][0-9]|[+-]14:00)$");

    public static Sequence dateTime(Sequence dateSeq, Sequence timeSeq) {
        if (dateSeq == null || dateSeq.isEmpty() || timeSeq == null || timeSeq.isEmpty()) {
            return Sequence.empty();
        }
        Item dItem = dateSeq.head();
        Item tItem = timeSeq.head();
        DateValue dVal;
        if (dItem instanceof DateValue dv) {
            dVal = dv;
        } else {
            dVal = DateValue.of(dItem.stringValue());
        }
        TimeValue tVal;
        if (tItem instanceof TimeValue tv) {
            tVal = tv;
        } else {
            tVal = TimeValue.of(tItem.stringValue());
        }

        LocalDate ld = dVal.asLocalDate();
        LocalTime lt = tVal.asLocalTime();

        String dTz = extractTimezone(dVal.rawString());
        String tTz = extractTimezone(tVal.rawString());

        if (dTz != null && tTz != null) {
            if (!normalizeTz(dTz).equals(normalizeTz(tTz))) {
                throw new XsltDynamicError("FORG0008", "dateTime(): Incompatible timezones: " + dTz + " and " + tTz);
            }
        }

        String tz = (tTz != null) ? tTz : ((dTz != null) ? dTz : "");
        if ("+00:00".equals(tz) || "-00:00".equals(tz)) {
            tz = "Z";
        }
        String iso = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE.format(ld) + "T"
                + java.time.format.DateTimeFormatter.ISO_LOCAL_TIME.format(lt) + tz;
        return DateTimeValue.of(iso);
    }

    private static String extractTimezone(String raw) {
        if (raw == null) return null;
        Matcher m = TZ_PATTERN.matcher(raw.trim());
        return m.find() ? m.group(1) : null;
    }

    private static String normalizeTz(String tz) {
        if (tz == null) return "";
        if ("Z".equals(tz) || "+00:00".equals(tz) || "-00:00".equals(tz)) return "+00:00";
        return tz;
    }

    public static Sequence adjustDateTimeToTimezone(Sequence dtSeq, Sequence tzSeq) {
        if (dtSeq == null || dtSeq.isEmpty()) return Sequence.empty();
        Item head = dtSeq.head();
        LocalDateTime ldt;
        boolean hasTz = false;
        int currentOffsetSecs = 0;
        if (head instanceof DateTimeValue dtv) {
            ldt = dtv.asLocalDateTime();
            if (dtv.offset() != null) {
                hasTz = true;
                currentOffsetSecs = dtv.offset().getTotalSeconds();
            }
        } else {
            String raw = head.stringValue().trim();
            ldt = java.time.format.DateTimeFormatter.ISO_DATE_TIME.parse(raw, LocalDateTime::from);
            if (raw.endsWith("Z")) {
                hasTz = true;
                currentOffsetSecs = 0;
            } else {
                Matcher m = Pattern.compile("([+-])(\\d\\d):(\\d\\d)$").matcher(raw);
                if (m.find()) {
                    hasTz = true;
                    int sign = m.group(1).equals("-") ? -1 : 1;
                    currentOffsetSecs = sign * (Integer.parseInt(m.group(2)) * 3600 + Integer.parseInt(m.group(3)) * 60);
                }
            }
        }

        if (tzSeq == null || tzSeq.isEmpty()) {
            if (hasTz) {
                return DateTimeValue.of(ldt);
            }
            return head instanceof DateTimeValue ? (DateTimeValue) head : DateTimeValue.of(ldt);
        }

        Item tzItem = tzSeq.head();
        DurationValue dur;
        if (tzItem instanceof DurationValue dv) {
            dur = dv;
        } else {
            dur = DurationValue.parse(tzItem.stringValue(), AtomicType.DAY_TIME_DURATION);
        }
        int targetSecs = (int) Math.round(dur.totalSeconds());
        if (Math.abs(targetSecs) > 14 * 3600 || targetSecs % 60 != 0) {
            throw new XsltDynamicError("FODT0003", "Timezone duration exceeds 14 hours or not whole minutes: " + dur);
        }
        ZoneOffset newOffset = ZoneOffset.ofTotalSeconds(targetSecs);

        LocalDateTime newLdt;
        if (hasTz) {
            int diffSecs = targetSecs - currentOffsetSecs;
            newLdt = ldt.plusSeconds(diffSecs);
        } else {
            newLdt = ldt;
        }
        String tzStr = DateValue.formatOffset(newOffset);
        String baseStr = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(newLdt);
        return new DateTimeValue(newLdt, newOffset, baseStr + tzStr);
    }

    public static Sequence adjustDateToTimezone(Sequence dSeq, Sequence tzSeq) {
        if (dSeq == null || dSeq.isEmpty()) return Sequence.empty();
        Item head = dSeq.head();
        LocalDate ld;
        boolean hasTz = false;
        int currentOffsetSecs = 0;
        if (head instanceof DateValue dv) {
            ld = dv.asLocalDate();
            if (dv.offset() != null) {
                hasTz = true;
                currentOffsetSecs = dv.offset().getTotalSeconds();
            }
        } else {
            String raw = head.stringValue().trim();
            ld = java.time.format.DateTimeFormatter.ISO_DATE.parse(raw, LocalDate::from);
            if (raw.endsWith("Z")) {
                hasTz = true;
                currentOffsetSecs = 0;
            } else {
                Matcher m = Pattern.compile("([+-])(\\d\\d):(\\d\\d)$").matcher(raw);
                if (m.find()) {
                    hasTz = true;
                    int sign = m.group(1).equals("-") ? -1 : 1;
                    currentOffsetSecs = sign * (Integer.parseInt(m.group(2)) * 3600 + Integer.parseInt(m.group(3)) * 60);
                }
            }
        }

        if (tzSeq == null || tzSeq.isEmpty()) {
            if (hasTz) {
                return new DateValue(ld, null, ld.toString());
            }
            return head instanceof DateValue ? (DateValue) head : new DateValue(ld, null, ld.toString());
        }

        Item tzItem = tzSeq.head();
        DurationValue dur;
        if (tzItem instanceof DurationValue dv) {
            dur = dv;
        } else {
            dur = DurationValue.parse(tzItem.stringValue(), AtomicType.DAY_TIME_DURATION);
        }
        int targetSecs = (int) Math.round(dur.totalSeconds());
        if (Math.abs(targetSecs) > 14 * 3600 || targetSecs % 60 != 0) {
            throw new XsltDynamicError("FODT0003", "Timezone duration exceeds 14 hours or not whole minutes: " + dur);
        }
        ZoneOffset newOffset = ZoneOffset.ofTotalSeconds(targetSecs);

        LocalDate newLd;
        if (hasTz) {
            int diffSecs = targetSecs - currentOffsetSecs;
            LocalDateTime ldt = ld.atStartOfDay().plusSeconds(diffSecs);
            newLd = ldt.toLocalDate();
        } else {
            newLd = ld;
        }
        String tzStr = DateValue.formatOffset(newOffset);
        return new DateValue(newLd, newOffset, newLd.toString() + tzStr);
    }

    public static Sequence adjustTimeToTimezone(Sequence tSeq, Sequence tzSeq) {
        if (tSeq == null || tSeq.isEmpty()) return Sequence.empty();
        Item head = tSeq.head();
        LocalTime lt;
        boolean hasTz = false;
        int currentOffsetSecs = 0;
        if (head instanceof TimeValue tv) {
            lt = tv.asLocalTime();
            if (tv.offset() != null) {
                hasTz = true;
                currentOffsetSecs = tv.offset().getTotalSeconds();
            }
        } else {
            String raw = head.stringValue().trim();
            lt = java.time.format.DateTimeFormatter.ISO_TIME.parse(raw, LocalTime::from);
            if (raw.endsWith("Z")) {
                hasTz = true;
                currentOffsetSecs = 0;
            } else {
                Matcher m = Pattern.compile("([+-])(\\d\\d):(\\d\\d)$").matcher(raw);
                if (m.find()) {
                    hasTz = true;
                    int sign = m.group(1).equals("-") ? -1 : 1;
                    currentOffsetSecs = sign * (Integer.parseInt(m.group(2)) * 3600 + Integer.parseInt(m.group(3)) * 60);
                }
            }
        }

        if (tzSeq == null || tzSeq.isEmpty()) {
            if (hasTz) {
                return new TimeValue(lt, null, java.time.format.DateTimeFormatter.ISO_LOCAL_TIME.format(lt));
            }
            return head instanceof TimeValue ? (TimeValue) head : new TimeValue(lt, null, java.time.format.DateTimeFormatter.ISO_LOCAL_TIME.format(lt));
        }

        Item tzItem = tzSeq.head();
        DurationValue dur;
        if (tzItem instanceof DurationValue dv) {
            dur = dv;
        } else {
            dur = DurationValue.parse(tzItem.stringValue(), AtomicType.DAY_TIME_DURATION);
        }
        int targetSecs = (int) Math.round(dur.totalSeconds());
        if (Math.abs(targetSecs) > 14 * 3600 || targetSecs % 60 != 0) {
            throw new XsltDynamicError("FODT0003", "Timezone duration exceeds 14 hours or not whole minutes: " + dur);
        }
        String tzSign = targetSecs < 0 ? "-" : "+";
        int absSecs = Math.abs(targetSecs);
        int tzH = absSecs / 3600;
        int tzM = (absSecs % 3600) / 60;
        String tzStr = String.format("%s%02d:%02d", tzSign, tzH, tzM);

        LocalTime newLt;
        if (hasTz) {
            int diffSecs = targetSecs - currentOffsetSecs;
            newLt = lt.plusSeconds(diffSecs);
        } else {
            newLt = lt;
        }
        return new TimeValue(newLt, java.time.format.DateTimeFormatter.ISO_LOCAL_TIME.format(newLt) + tzStr);
    }

    public static Sequence formatDate(Sequence dateSeq, Sequence pictureSeq, Sequence languageSeq, Sequence calendarSeq, Sequence placeSeq) {
        return formatTemporal(dateSeq, pictureSeq, languageSeq, calendarSeq, placeSeq, TemporalKind.DATE);
    }

    public static Sequence formatTime(Sequence timeSeq, Sequence pictureSeq, Sequence languageSeq, Sequence calendarSeq, Sequence placeSeq) {
        return formatTemporal(timeSeq, pictureSeq, languageSeq, calendarSeq, placeSeq, TemporalKind.TIME);
    }

    public static Sequence formatDateTime(Sequence dateTimeSeq, Sequence pictureSeq, Sequence languageSeq, Sequence calendarSeq, Sequence placeSeq) {
        return formatTemporal(dateTimeSeq, pictureSeq, languageSeq, calendarSeq, placeSeq, TemporalKind.DATE_TIME);
    }

    private enum TemporalKind { DATE, TIME, DATE_TIME }

    private static Sequence formatTemporal(Sequence valueSeq, Sequence pictureSeq, Sequence langSeq, Sequence calSeq, Sequence placeSeq, TemporalKind kind) {
        if (valueSeq == null || valueSeq.isEmpty()) return Sequence.empty();
        if (pictureSeq == null || pictureSeq.isEmpty()) {
            throw new XsltDynamicError("XTDE1340", "Empty picture string");
        }
        String picture = pictureSeq.head().stringValue();

        String lang = (langSeq != null && !langSeq.isEmpty()) ? langSeq.head().stringValue().trim() : null;
        String cal = (calSeq != null && !calSeq.isEmpty()) ? calSeq.head().stringValue().trim() : null;

        LocalDate date = null;
        LocalTime time = null;
        String tzOffsetStr = null;

        Item head = valueSeq.head();
        String raw = null;
        if (head instanceof DateValue dv) {
            date = dv.asLocalDate();
            raw = dv.rawString();
            if (kind == TemporalKind.TIME) {
                throw new XsltDynamicError("XTDE1350", "Cannot format xs:date as time");
            }
        } else if (head instanceof TimeValue tv) {
            time = tv.asLocalTime();
            raw = tv.rawString();
            if (kind == TemporalKind.DATE) {
                throw new XsltDynamicError("XTDE1350", "Cannot format xs:time as date");
            }
        } else if (head instanceof DateTimeValue dtv) {
            date = dtv.asLocalDateTime().toLocalDate();
            time = dtv.asLocalDateTime().toLocalTime();
            raw = dtv.rawString();
        } else {
            String str = head.stringValue().trim();
            raw = str;
            if (kind == TemporalKind.DATE) {
                try {
                    date = LocalDate.parse(str.replaceFirst("Z|[+-].*$", ""));
                } catch (Exception e) {
                    throw new XsltDynamicError("FORG0001", "Invalid date: " + str);
                }
            } else if (kind == TemporalKind.TIME) {
                try {
                    time = LocalTime.parse(str.replaceFirst("Z|[+-].*$", ""));
                } catch (Exception e) {
                    throw new XsltDynamicError("FORG0001", "Invalid time: " + str);
                }
            } else {
                try {
                    LocalDateTime ldt = LocalDateTime.parse(str.replaceFirst("Z|[+-].*$", ""));
                    date = ldt.toLocalDate();
                    time = ldt.toLocalTime();
                } catch (Exception e) {
                    throw new XsltDynamicError("FORG0001", "Invalid dateTime: " + str);
                }
            }
        }
        ZoneOffset offFallback = null;
        if (head instanceof DateTimeValue dtv) offFallback = dtv.offset();
        else if (head instanceof DateValue dv) offFallback = dv.offset();
        else if (head instanceof TimeValue tv) offFallback = tv.offset();

        if (offFallback != null) {
            tzOffsetStr = DateValue.formatOffset(offFallback);
            if ("Z".equals(tzOffsetStr)) tzOffsetStr = "+00:00";
        } else if (raw != null) {
            if (raw.endsWith("Z")) {
                tzOffsetStr = "+00:00";
            } else {
                Matcher m = Pattern.compile("([+-]\\d\\d:\\d\\d)$").matcher(raw);
                if (m.find()) {
                    tzOffsetStr = m.group(1);
                }
            }
        }

        StringBuilder prefix = new StringBuilder();
        if (cal != null && !cal.isEmpty() && !cal.equalsIgnoreCase("AD") && !cal.equalsIgnoreCase("ISO")) {
            prefix.append("[Calendar: AD]");
        }
        if (lang != null && !lang.isEmpty() && !lang.equalsIgnoreCase("en")) {
            prefix.append("[Language: en]");
        }

        String formatted = formatPicture(date, time, tzOffsetStr, picture, kind, lang, cal);
        return StringValue.of(prefix + formatted);
    }

    private static String formatPicture(LocalDate date, LocalTime time, String tzOffsetStr, String picture,
                                         TemporalKind kind, String lang, String calendar) {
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
                    throw new XsltDynamicError("XTDE1340", "Unclosed variable marker '[' in picture: " + picture);
                }
                String marker = picture.substring(i + 1, close).trim();
                sb.append(evaluateDateComponent(date, time, tzOffsetStr, marker, kind, lang, calendar, hasEra));
                i = close + 1;
            } else if (c == ']') {
                if (i + 1 < len && picture.charAt(i + 1) == ']') {
                    sb.append(']');
                    i += 2;
                    continue;
                }
                throw new XsltDynamicError("XTDE1340", "Unescaped ']' in picture: " + picture);
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private static String evaluateDateComponent(LocalDate date, LocalTime time, String tzOffsetStr, String marker,
                                                TemporalKind kind, String lang, String calendar, boolean hasEra) {
        if (marker.isEmpty()) {
            throw new XsltDynamicError("XTDE1340", "Empty variable marker '[]'");
        }
        char comp = marker.charAt(0);
        String formatMod = marker.length() > 1 ? marker.substring(1).trim() : "";

        String formatToken = formatMod;
        int minWidth = 0;
        int maxWidth = Integer.MAX_VALUE;
        if (formatMod.contains(",")) {
            int commaIdx = formatMod.indexOf(',');
            formatToken = formatMod.substring(0, commaIdx).trim();
            String widthMod = formatMod.substring(commaIdx + 1).trim();
            if (!widthMod.isEmpty()) {
                if (widthMod.contains("-")) {
                    String[] parts = widthMod.split("-", -1);
                    try {
                        if (!parts[0].isEmpty() && !parts[0].equals("*")) {
                            minWidth = Integer.parseInt(parts[0]);
                        }
                        if (parts.length > 1 && !parts[1].isEmpty() && !parts[1].equals("*")) {
                            maxWidth = Integer.parseInt(parts[1]);
                        }
                    } catch (NumberFormatException ignored) {}
                } else if (!widthMod.equals("*")) {
                    try {
                        minWidth = Integer.parseInt(widthMod);
                    } catch (NumberFormatException ignored) {}
                }
            }
        }

        if (kind == TemporalKind.TIME) {
            if (comp == 'Y' || comp == 'M' || comp == 'D' || comp == 'd' || comp == 'F' || comp == 'W' || comp == 'w' || comp == 'E') {
                throw new XsltDynamicError("XTDE1350", "Date component '" + comp + "' not available for xs:time");
            }
        } else if (kind == TemporalKind.DATE) {
            if (comp == 'H' || comp == 'h' || comp == 'm' || comp == 's' || comp == 'f' || comp == 'P') {
                throw new XsltDynamicError("XTDE1350", "Time component '" + comp + "' not available for xs:date");
            }
        }

        switch (comp) {
            case 'Y' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'Y' not available");
                int year = hasEra ? Math.abs(date.getYear()) : date.getYear();
                return formatNumericComponent(year, formatToken, minWidth, maxWidth, 1);
            }
            case 'M' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'M' not available");
                int month = date.getMonthValue();
                if (formatToken.startsWith("N") || formatToken.startsWith("n")) {
                    String[] names = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"};
                    String name = names[month - 1];
                    String res;
                    if (formatToken.startsWith("Nn")) res = name;
                    else if (formatToken.startsWith("N")) res = name.toUpperCase();
                    else res = name.toLowerCase();

                    if (maxWidth != Integer.MAX_VALUE && res.length() > maxWidth) {
                        res = res.substring(0, maxWidth);
                    }
                    if (minWidth > 0 && res.length() < minWidth) {
                        res = res + " ".repeat(minWidth - res.length());
                    }
                    return res;
                }
                return formatNumericComponent(month, formatToken, minWidth, maxWidth, 1);
            }
            case 'D' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'D' not available");
                int day = date.getDayOfMonth();
                return formatNumericComponent(day, formatToken, minWidth, maxWidth, 1);
            }
            case 'd' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'd' not available");
                int dayOfYear = date.getDayOfYear();
                return formatNumericComponent(dayOfYear, formatToken, minWidth, maxWidth, 1);
            }
            case 'F' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'F' not available");
                java.time.DayOfWeek dow = date.getDayOfWeek();
                String[] days = {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"};
                String dayName = days[dow.getValue() - 1];
                if (formatToken.isEmpty() || formatToken.startsWith("N") || formatToken.startsWith("n")) {
                    String res;
                    if (formatToken.startsWith("Nn") || formatToken.isEmpty()) res = dayName;
                    else if (formatToken.startsWith("N")) res = dayName.toUpperCase();
                    else res = dayName.toLowerCase();

                    if (maxWidth != Integer.MAX_VALUE && res.length() > maxWidth) {
                        if (maxWidth >= 3 && minWidth <= 3) {
                            res = res.substring(0, 3);
                        } else {
                            res = res.substring(0, maxWidth);
                        }
                    }
                    if (minWidth > 0 && res.length() < minWidth) {
                        res = res + " ".repeat(minWidth - res.length());
                    }
                    return res;
                }
                return formatNumericComponent(dow.getValue(), formatToken, minWidth, maxWidth, 1);
            }
            case 'W' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'W' not available");
                int weekOfYear = date.get(java.time.temporal.WeekFields.ISO.weekOfWeekBasedYear());
                return formatNumericComponent(weekOfYear, formatToken, minWidth, maxWidth, 1);
            }
            case 'w' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'w' not available");
                int weekOfMonth = date.get(java.time.temporal.WeekFields.ISO.weekOfMonth());
                return formatNumericComponent(weekOfMonth, formatToken, minWidth, maxWidth, 1);
            }
            case 'H' -> {
                if (time == null) throw new XsltDynamicError("XTDE1350", "Time component 'H' not available");
                int hour = time.getHour();
                return formatNumericComponent(hour, formatToken, minWidth, maxWidth, 1);
            }
            case 'h' -> {
                if (time == null) throw new XsltDynamicError("XTDE1350", "Time component 'h' not available");
                int hour = time.getHour() % 12;
                if (hour == 0) hour = 12;
                return formatNumericComponent(hour, formatToken, minWidth, maxWidth, 1);
            }
            case 'P' -> {
                if (time == null) throw new XsltDynamicError("XTDE1350", "Time component 'P' not available");
                boolean pm = time.getHour() >= 12;
                String res;
                if ("Nn".equals(formatToken)) {
                    res = pm ? "Pm" : "Am";
                } else if ("N".equals(formatToken)) {
                    res = pm ? "PM" : "AM";
                } else if ("n".equals(formatToken)) {
                    res = pm ? "pm" : "am";
                } else if (formatToken != null && formatToken.startsWith("N")) {
                    res = pm ? "P.M." : "A.M.";
                } else {
                    res = pm ? "p.m." : "a.m.";
                }
                if (maxWidth != Integer.MAX_VALUE && res.length() > maxWidth) {
                    res = res.substring(0, maxWidth);
                }
                return res;
            }
            case 'm' -> {
                if (time == null) throw new XsltDynamicError("XTDE1350", "Time component 'm' not available");
                int minute = time.getMinute();
                return formatNumericComponent(minute, formatToken, minWidth, maxWidth, 2);
            }
            case 's' -> {
                if (time == null) throw new XsltDynamicError("XTDE1350", "Time component 's' not available");
                int sec = time.getSecond();
                return formatNumericComponent(sec, formatToken, minWidth, maxWidth, 2);
            }
            case 'f' -> {
                if (time == null) throw new XsltDynamicError("XTDE1350", "Time component 'f' not available");
                return formatFractionalSeconds(time, formatToken, minWidth, maxWidth);
            }
            case 'Z' -> {
                if (tzOffsetStr == null) return "";
                int hours = 0;
                int minutes = 0;
                String sign = "+";
                if (tzOffsetStr.length() >= 6) {
                    sign = tzOffsetStr.substring(0, 1);
                    hours = Integer.parseInt(tzOffsetStr.substring(1, 3));
                    minutes = Integer.parseInt(tzOffsetStr.substring(4, 6));
                }
                if (formatToken.contains("t") && hours == 0 && minutes == 0) {
                    return "Z";
                }
                if (formatToken.contains("0101")) {
                    return String.format("%s%02d%02d", sign, hours, minutes);
                }
                if (formatToken.contains("01")) {
                    if (minutes == 0) return String.format("%s%02d", sign, hours);
                    return String.format("%s%02d:%02d", sign, hours, minutes);
                }
                if (formatToken.contains("1")) {
                    if (minutes == 0) return String.format("%s%d", sign, hours);
                    return String.format("%s%d:%02d", sign, hours, minutes);
                }
                return String.format("%s%02d:%02d", sign, hours, minutes);
            }
            case 'z' -> {
                if (tzOffsetStr == null) return "";
                int hours = 0;
                int minutes = 0;
                String sign = "+";
                if (tzOffsetStr.length() >= 6) {
                    sign = tzOffsetStr.substring(0, 1);
                    hours = Integer.parseInt(tzOffsetStr.substring(1, 3));
                    minutes = Integer.parseInt(tzOffsetStr.substring(4, 6));
                }
                String offsetPart;
                if (formatToken.startsWith("0")) {
                    if (minutes == 0) {
                        offsetPart = sign + hours;
                    } else {
                        offsetPart = String.format("%s%d:%02d", sign, hours, minutes);
                    }
                } else if (minWidth == 2 && maxWidth == 2) {
                    if (minutes == 0) {
                        offsetPart = String.format("%s%02d", sign, hours);
                    } else {
                        offsetPart = String.format("%s%02d:%02d", sign, hours, minutes);
                    }
                } else {
                    offsetPart = String.format("%s%02d:%02d", sign, hours, minutes);
                }
                return "GMT" + offsetPart;
            }
            case 'C' -> {
                return calendar != null && !calendar.isEmpty() ? calendar : "ISO";
            }
            case 'E' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'E' not available");
                boolean ad = date.getYear() > 0;
                String res;
                if (formatToken.startsWith("n")) {
                    res = ad ? "ad" : "bc";
                } else {
                    res = ad ? "AD" : "BC";
                }
                if (maxWidth != Integer.MAX_VALUE && res.length() > maxWidth) {
                    res = res.substring(0, maxWidth);
                }
                return res;
            }
            default -> throw new XsltDynamicError("XTDE1340", "Invalid component specifier: " + comp);
        }
    }

    private static String formatFractionalSeconds(LocalTime time, String formatToken, int minWidth, int maxWidth) {
        int nano = time.getNano();
        String nanoStr = String.format("%09d", nano);
        int sigLen = 9;
        while (sigLen > 1 && nanoStr.charAt(sigLen - 1) == '0') {
            sigLen--;
        }

        int minDigits = 1;
        int maxDigits = 9;
        if (minWidth > 0 || maxWidth != Integer.MAX_VALUE) {
            if (minWidth > 0) minDigits = minWidth;
            if (maxWidth != Integer.MAX_VALUE) maxDigits = maxWidth;
        } else if (!formatToken.isEmpty()) {
            int zeroes = 0;
            for (char ch : formatToken.toCharArray()) {
                if (ch == '0' || ch == '1') zeroes++;
            }
            if (zeroes > 0) {
                minDigits = zeroes;
                maxDigits = zeroes;
            }
        }

        int len = Math.max(minDigits, Math.min(sigLen, maxDigits));
        if (len <= 9) {
            String sub = nanoStr.substring(0, len);
            if (sub.length() < minDigits) {
                sub = sub + "0".repeat(minDigits - sub.length());
            }
            return sub;
        } else {
            return nanoStr + "0".repeat(len - 9);
        }
    }

    private static String formatNumericComponent(int value, String formatToken, int minWidth, int maxWidth, int defaultMinDigits) {
        boolean isNegative = value < 0;
        int absVal = Math.abs(value);

        if (!formatToken.isEmpty()) {
            if (formatToken.startsWith("W") || formatToken.startsWith("w")) {
                boolean ordinal = formatToken.endsWith("o") || formatToken.endsWith("t");
                return toEnglishWords(absVal, ordinal, formatToken);
            }
            if (formatToken.startsWith("I")) {
                return toRomanNumeral(absVal).toUpperCase();
            }
            if (formatToken.startsWith("i")) {
                return toRomanNumeral(absVal).toLowerCase();
            }
            if (formatToken.equals("A") || formatToken.equals("a")) {
                return toAlpha(absVal, formatToken.equals("a"));
            }
        }

        boolean ordinal = formatToken.endsWith("o") || formatToken.endsWith("t");
        String numToken = ordinal ? formatToken.substring(0, formatToken.length() - 1) : formatToken;

        int zeroChar = '0';
        int tokenDigits = 0;
        for (int i = 0; i < numToken.length(); ) {
            int cp = numToken.codePointAt(i);
            if (Character.isDigit(cp)) {
                if (zeroChar == '0') {
                    zeroChar = cp - Character.getNumericValue(cp);
                }
                tokenDigits++;
            }
            i += Character.charCount(cp);
        }

        int minDigits = (minWidth > 0) ? minWidth : (tokenDigits > 0 ? tokenDigits : defaultMinDigits);
        int maxDigits = (maxWidth != Integer.MAX_VALUE) ? maxWidth : Integer.MAX_VALUE;

        if (tokenDigits > 1 && numToken.codePointAt(0) == zeroChar && minWidth == 0 && maxWidth == Integer.MAX_VALUE) {
            minDigits = tokenDigits;
            maxDigits = tokenDigits;
        }

        String res = String.valueOf(absVal);
        if (res.length() < minDigits) {
            res = "0".repeat(minDigits - res.length()) + res;
        }
        if (res.length() > maxDigits) {
            res = res.substring(res.length() - maxDigits);
        }

        if (zeroChar != '0') {
            StringBuilder digitsSb = new StringBuilder();
            for (char ch : res.toCharArray()) {
                if (ch >= '0' && ch <= '9') {
                    digitsSb.appendCodePoint(zeroChar + (ch - '0'));
                } else {
                    digitsSb.append(ch);
                }
            }
            res = digitsSb.toString();
        }

        if (ordinal) {
            res = res + getOrdinalSuffix(absVal);
        }
        if (isNegative) {
            res = "-" + res;
        }
        return res;
    }

    private static String getOrdinalSuffix(int val) {
        int rem100 = Math.abs(val) % 100;
        if (rem100 >= 11 && rem100 <= 13) {
            return "th";
        }
        return switch (Math.abs(val) % 10) {
            case 1 -> "st";
            case 2 -> "nd";
            case 3 -> "rd";
            default -> "th";
        };
    }

    private static String toAlpha(int n, boolean lower) {
        if (n <= 0) return "0";
        StringBuilder sb = new StringBuilder();
        while (n > 0) {
            n--;
            sb.append((char) ('A' + (n % 26)));
            n /= 26;
        }
        String s = sb.reverse().toString();
        return lower ? s.toLowerCase() : s;
    }

    private static final String[] UNITS = {
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"
    };
    private static final String[] TENS = {
            "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"
    };
    private static final String[] ORDINAL_UNITS = {
            "zeroth", "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth",
            "tenth", "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth", "eighteenth", "nineteenth"
    };
    private static final String[] ORDINAL_TENS = {
            "", "", "twentieth", "thirtieth", "fortieth", "fiftieth", "sixtieth", "seventieth", "eightieth", "ninetieth"
    };

    private static String toEnglishWords(int n, boolean ordinal, String caseMode) {
        if (n == 0) {
            return applyCase(ordinal ? "zeroth" : "zero", caseMode);
        }
        StringBuilder sb = new StringBuilder();
        int thousands = n / 1000;
        int rem = n % 1000;
        int hundreds = rem / 100;
        int rem2 = rem % 100;

        if (thousands > 0) {
            sb.append(UNITS[thousands]).append(" thousand");
            if (hundreds == 0 && rem2 == 0 && ordinal) {
                sb.setLength(sb.length() - 8);
                sb.append("thousandth");
            }
        }

        if (hundreds > 0) {
            if (thousands > 0) {
                sb.append(" ");
            }
            sb.append(UNITS[hundreds]).append(" hundred");
            if (rem2 == 0 && ordinal) {
                sb.setLength(sb.length() - 7);
                sb.append("hundredth");
            }
        }

        if (rem2 > 0) {
            if (thousands > 0 || hundreds > 0) {
                sb.append(" and ");
            }
            if (rem2 < 20) {
                sb.append(ordinal ? ORDINAL_UNITS[rem2] : UNITS[rem2]);
            } else {
                int t = rem2 / 10;
                int o = rem2 % 10;
                if (o == 0) {
                    sb.append(ordinal ? ORDINAL_TENS[t] : TENS[t]);
                } else {
                    sb.append(TENS[t]).append(" ").append(ordinal ? ORDINAL_UNITS[o] : UNITS[o]);
                }
            }
        }

        return applyCase(sb.toString(), caseMode);
    }

    private static String applyCase(String words, String caseMode) {
        if (caseMode == null || caseMode.isEmpty()) return words;
        if (caseMode.startsWith("Ww") || caseMode.startsWith("Nn")) {
            String[] parts = words.split(" ");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) sb.append(" ");
                String p = parts[i];
                if (p.isEmpty()) continue;
                if ("and".equalsIgnoreCase(p) && i > 0) {
                    sb.append("and");
                } else {
                    sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1).toLowerCase());
                }
            }
            return sb.toString();
        } else if (caseMode.startsWith("W") || caseMode.startsWith("N")) {
            return words.toUpperCase();
        } else {
            return words.toLowerCase();
        }
    }

    private static final int[] ROMAN_VALUES = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
    private static final String[] ROMAN_SYMBOLS = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};

    private static String toRomanNumeral(int n) {
        if (n <= 0 || n > 3999) return String.valueOf(n);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ROMAN_VALUES.length; i++) {
            while (n >= ROMAN_VALUES[i]) {
                sb.append(ROMAN_SYMBOLS[i]);
                n -= ROMAN_VALUES[i];
            }
        }
        return sb.toString();
    }

}
