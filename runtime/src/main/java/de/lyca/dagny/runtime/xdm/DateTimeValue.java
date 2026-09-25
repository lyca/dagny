package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An XDM xs:dateTime atomic value backed by {@link LocalDateTime}.
 */
public record DateTimeValue(LocalDateTime asLocalDateTime, String rawString) implements AtomicItem {

    private static final Pattern DATE_TIME_PATTERN = Pattern.compile(
            "^(-?[0-9]{4,})-(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])T" +
            "(?:([01][0-9]|2[0-3]):([0-5][0-9]):([0-5][0-9])(?:\\.[0-9]+)?|24:00:00(?:\\.0+)?)" +
            "(Z|(?:[+-](?:0[0-9]|1[0-3]):[0-5][0-9])|(?:[+-]14:00))?$"
    );

    public DateTimeValue(LocalDateTime asLocalDateTime) {
        this(asLocalDateTime, null);
    }

    public DateTimeValue {
        Objects.requireNonNull(asLocalDateTime, "asLocalDateTime must not be null");
    }

    public static DateTimeValue of(LocalDateTime dateTime) {
        return new DateTimeValue(dateTime, null);
    }

    public static DateTimeValue of(String isoDateTime) {
        if (isoDateTime == null || isoDateTime.isBlank()) {
            throw new XsltDynamicError("FODT0001", "Invalid xs:dateTime: '" + isoDateTime + "'");
        }
        String s = isoDateTime.trim();
        Matcher m = DATE_TIME_PATTERN.matcher(s);
        if (!m.matches()) {
            throw new XsltDynamicError("FODT0001", "Invalid xs:dateTime does not match W3C lexical space: '" + isoDateTime + "'");
        }
        try {
            int year = Integer.parseInt(m.group(1));
            int month = Integer.parseInt(m.group(2));
            int day = Integer.parseInt(m.group(3));
            LocalDate date = LocalDate.of(year, month, day);
            LocalDateTime dt;
            if (m.group(4) == null) {
                // Matched 24:00:00
                dt = date.plusDays(1).atStartOfDay();
            } else {
                int hour = Integer.parseInt(m.group(4));
                int minute = Integer.parseInt(m.group(5));
                int second = Integer.parseInt(m.group(6));
                int nano = 0;
                int dotIdx = s.indexOf('.', s.indexOf('T'));
                if (dotIdx > 0) {
                    int endDot = dotIdx + 1;
                    while (endDot < s.length() && Character.isDigit(s.charAt(endDot))) {
                        endDot++;
                    }
                    String frac = s.substring(dotIdx + 1, endDot);
                    if (frac.length() > 9) frac = frac.substring(0, 9);
                    else while (frac.length() < 9) frac += "0";
                    nano = Integer.parseInt(frac);
                }
                dt = LocalDateTime.of(date, LocalTime.of(hour, minute, second, nano));
            }
            return new DateTimeValue(dt, s);
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FODT0001", "Invalid xs:dateTime: '" + isoDateTime + "'", e);
        }
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.DATE_TIME;
    }

    @Override
    public String stringValue() {
        return rawString != null ? rawString : DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(asLocalDateTime);
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
