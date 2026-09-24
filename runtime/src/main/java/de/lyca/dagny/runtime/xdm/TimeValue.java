package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * An XDM xs:time atomic value backed by {@link LocalTime}.
 */
public record TimeValue(LocalTime asLocalTime, String rawString) implements AtomicItem {

    public TimeValue(LocalTime asLocalTime) {
        this(asLocalTime, null);
    }

    public TimeValue {
        Objects.requireNonNull(asLocalTime, "asLocalTime must not be null");
    }

    public static TimeValue of(LocalTime time) {
        return new TimeValue(time, null);
    }

    public static TimeValue of(String isoTime) {
        if (isoTime == null || isoTime.isBlank()) {
            throw new XsltDynamicError("FODT0001", "Invalid xs:time: '" + isoTime + "'");
        }
        try {
            LocalTime time = DateTimeFormatter.ISO_TIME.parse(isoTime.trim(), LocalTime::from);
            return new TimeValue(time, isoTime);
        } catch (Exception e) {
            throw new XsltDynamicError("FODT0001", "Invalid xs:time: '" + isoTime + "'", e);
        }
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.TIME;
    }

    @Override
    public String stringValue() {
        return rawString != null ? rawString : DateTimeFormatter.ISO_LOCAL_TIME.format(asLocalTime);
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
