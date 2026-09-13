package de.lyca.dagny.runtime.xdm;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * An XDM xs:time atomic value backed by {@link LocalTime}.
 */
public record TimeValue(LocalTime asLocalTime) implements AtomicItem {

    public TimeValue {
        Objects.requireNonNull(asLocalTime, "asLocalTime must not be null");
    }

    public static TimeValue of(LocalTime time) {
        return new TimeValue(time);
    }

    public static TimeValue of(String isoTime) {
        return new TimeValue(LocalTime.parse(isoTime));
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.TIME;
    }

    @Override
    public String stringValue() {
        return DateTimeFormatter.ISO_LOCAL_TIME.format(asLocalTime);
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
