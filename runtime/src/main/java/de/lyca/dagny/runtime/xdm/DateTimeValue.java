package de.lyca.dagny.runtime.xdm;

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
        LocalDateTime dateTime = DateTimeFormatter.ISO_DATE_TIME.parse(isoDateTime, LocalDateTime::from);
        return new DateTimeValue(dateTime, isoDateTime);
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
