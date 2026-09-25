package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An XDM xs:date atomic value backed by {@link LocalDate}.
 */
public record DateValue(LocalDate asLocalDate, String rawString) implements AtomicItem {

    private static final Pattern DATE_PATTERN = Pattern.compile(
            "^(-?[0-9]{4,})-(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])(Z|(?:[+-](?:0[0-9]|1[0-3]):[0-5][0-9])|(?:[+-]14:00))?$"
    );

    public DateValue(LocalDate asLocalDate) {
        this(asLocalDate, null);
    }

    public DateValue {
        Objects.requireNonNull(asLocalDate, "asLocalDate must not be null");
    }

    public static DateValue of(LocalDate date) {
        return new DateValue(date, null);
    }

    public static DateValue of(String isoDate) {
        if (isoDate == null || isoDate.isBlank()) {
            throw new XsltDynamicError("FODT0001", "Invalid xs:date: '" + isoDate + "'");
        }
        String s = isoDate.trim();
        Matcher m = DATE_PATTERN.matcher(s);
        if (!m.matches()) {
            throw new XsltDynamicError("FODT0001", "Invalid xs:date does not match W3C lexical space: '" + isoDate + "'");
        }
        try {
            int year = Integer.parseInt(m.group(1));
            int month = Integer.parseInt(m.group(2));
            int day = Integer.parseInt(m.group(3));
            LocalDate date = LocalDate.of(year, month, day);
            return new DateValue(date, s);
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FODT0001", "Invalid xs:date: '" + isoDate + "'", e);
        }
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.DATE;
    }

    @Override
    public String stringValue() {
        return rawString != null ? rawString : DateTimeFormatter.ISO_LOCAL_DATE.format(asLocalDate);
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
