// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.TimeValue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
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
        DateValue dVal = (dItem instanceof DateValue dv) ? dv : DateValue.of(dItem.stringValue());
        TimeValue tVal = (tItem instanceof TimeValue tv) ? tv : TimeValue.of(tItem.stringValue());

        LocalDate ld = dVal.asLocalDate();
        LocalTime lt = tVal.asLocalTime();

        String dTz = extractTimezone(dVal.rawString());
        String tTz = extractTimezone(tVal.rawString());

        if (dTz != null && tTz != null && !normalizeTz(dTz).equals(normalizeTz(tTz))) {
            throw new XsltDynamicError("FORG0008", "dateTime(): Incompatible timezones: " + dTz + " and " + tTz);
        }

        String tz = (tTz != null) ? tTz : ((dTz != null) ? dTz : "");
        if ("+00:00".equals(tz) || "-00:00".equals(tz)) {
            tz = "Z";
        }
        String iso = DateTimeFormatter.ISO_LOCAL_DATE.format(ld) + "T"
                + DateTimeFormatter.ISO_LOCAL_TIME.format(lt) + tz;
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
            ldt = DateTimeFormatter.ISO_DATE_TIME.parse(raw, LocalDateTime::from);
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

        int targetSecs = parseTimezoneDurationSeconds(tzSeq.head());
        ZoneOffset newOffset = ZoneOffset.ofTotalSeconds(targetSecs);
        LocalDateTime newLdt = hasTz ? ldt.plusSeconds(targetSecs - currentOffsetSecs) : ldt;
        String tzStr = DateValue.formatOffset(newOffset);
        String baseStr = DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(newLdt);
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
            ld = DateTimeFormatter.ISO_DATE.parse(raw, LocalDate::from);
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

        int targetSecs = parseTimezoneDurationSeconds(tzSeq.head());
        ZoneOffset newOffset = ZoneOffset.ofTotalSeconds(targetSecs);
        LocalDate newLd = hasTz
                ? ld.atStartOfDay().plusSeconds(targetSecs - currentOffsetSecs).toLocalDate()
                : ld;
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
            lt = DateTimeFormatter.ISO_TIME.parse(raw, LocalTime::from);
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
                return new TimeValue(lt, null, DateTimeFormatter.ISO_LOCAL_TIME.format(lt));
            }
            return head instanceof TimeValue ? (TimeValue) head : new TimeValue(lt, null, DateTimeFormatter.ISO_LOCAL_TIME.format(lt));
        }

        int targetSecs = parseTimezoneDurationSeconds(tzSeq.head());
        String tzSign = targetSecs < 0 ? "-" : "+";
        int absSecs = Math.abs(targetSecs);
        String tzStr = String.format("%s%02d:%02d", tzSign, absSecs / 3600, (absSecs % 3600) / 60);
        LocalTime newLt = hasTz ? lt.plusSeconds(targetSecs - currentOffsetSecs) : lt;
        return new TimeValue(newLt, DateTimeFormatter.ISO_LOCAL_TIME.format(newLt) + tzStr);
    }

    private static int parseTimezoneDurationSeconds(Item tzItem) {
        DurationValue dur = (tzItem instanceof DurationValue dv)
                ? dv
                : DurationValue.parse(tzItem.stringValue(), AtomicType.DAY_TIME_DURATION);
        BigDecimal total = dur.totalSecondsBigDecimal();
        BigDecimal abs = total.abs();
        if (abs.compareTo(BigDecimal.valueOf(50400)) > 0
                || abs.remainder(BigDecimal.valueOf(60)).signum() != 0) {
            throw new XsltDynamicError("FODT0003", "Timezone duration exceeds 14 hours or not whole minutes: " + dur);
        }
        return total.intValueExact();
    }

    public static Sequence formatDate(Sequence dateSeq, Sequence pictureSeq, Sequence languageSeq, Sequence calendarSeq, Sequence placeSeq) {
        return DateTimePictureFormatter.formatTemporal(
                dateSeq, pictureSeq, languageSeq, calendarSeq, placeSeq, DateTimePictureFormatter.TemporalKind.DATE);
    }

    public static Sequence formatTime(Sequence timeSeq, Sequence pictureSeq, Sequence languageSeq, Sequence calendarSeq, Sequence placeSeq) {
        return DateTimePictureFormatter.formatTemporal(
                timeSeq, pictureSeq, languageSeq, calendarSeq, placeSeq, DateTimePictureFormatter.TemporalKind.TIME);
    }

    public static Sequence formatDateTime(Sequence dateTimeSeq, Sequence pictureSeq, Sequence languageSeq, Sequence calendarSeq, Sequence placeSeq) {
        return DateTimePictureFormatter.formatTemporal(
                dateTimeSeq, pictureSeq, languageSeq, calendarSeq, placeSeq, DateTimePictureFormatter.TemporalKind.DATE_TIME);
    }
}
