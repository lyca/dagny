package de.lyca.dagny.runtime.xdm;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * An XDM xs:date atomic value backed by {@link LocalDate}.
 */
public record DateValue(LocalDate asLocalDate) implements AtomicItem {

    public DateValue {
        Objects.requireNonNull(asLocalDate, "asLocalDate must not be null");
    }

    public static DateValue of(LocalDate date) {
        return new DateValue(date);
    }

    public static DateValue of(String isoDate) {
        return new DateValue(LocalDate.parse(isoDate));
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.DATE;
    }

    @Override
    public String stringValue() {
        return DateTimeFormatter.ISO_LOCAL_DATE.format(asLocalDate);
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
