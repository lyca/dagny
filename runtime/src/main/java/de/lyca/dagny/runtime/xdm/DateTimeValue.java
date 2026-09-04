package de.lyca.dagny.runtime.xdm;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * An XDM xs:dateTime atomic value backed by {@link LocalDateTime}.
 */
public record DateTimeValue(LocalDateTime asLocalDateTime) implements AtomicItem {

    public DateTimeValue {
        Objects.requireNonNull(asLocalDateTime, "asLocalDateTime must not be null");
    }

    public static DateTimeValue of(LocalDateTime dateTime) {
        return new DateTimeValue(dateTime);
    }

    public static DateTimeValue of(String isoDateTime) {
        return new DateTimeValue(LocalDateTime.parse(isoDateTime));
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.DATE_TIME;
    }

    @Override
    public String stringValue() {
        return DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(asLocalDateTime);
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
