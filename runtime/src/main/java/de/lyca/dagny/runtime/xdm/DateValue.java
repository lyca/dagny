package de.lyca.dagny.runtime.xdm;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * An XDM xs:date atomic value backed by {@link LocalDate}.
 */
public record DateValue(LocalDate asLocalDate, String rawString) implements AtomicItem {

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
        LocalDate date = DateTimeFormatter.ISO_DATE.parse(isoDate, LocalDate::from);
        return new DateValue(date, isoDate);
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
