package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * An XDM xs:dateTime atomic value backed by {@link LocalDateTime}.
 */
public record DateTimeValue(LocalDateTime asLocalDateTime, String rawString) implements AtomicItem {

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
        try {
            LocalDateTime dateTime = DateTimeFormatter.ISO_DATE_TIME.parse(isoDateTime.trim(), LocalDateTime::from);
            return new DateTimeValue(dateTime, isoDateTime);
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
