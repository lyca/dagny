// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An XDM xs:time atomic value backed by {@link LocalTime} and optional {@link ZoneOffset}.
 */
public record TimeValue(LocalTime asLocalTime, ZoneOffset offset, String rawString) implements AtomicItem {

    private static final Pattern TIME_PATTERN = Pattern.compile(
            "^([01][0-9]|2[0-3]):([0-5][0-9]):([0-5][0-9])(?:\\.([0-9]+))?(Z|[+-](?:0[0-9]|1[0-3]):[0-5][0-9]|[+-]14:00)?$"
    );

    private static final Pattern TIME_24_PATTERN = Pattern.compile(
            "^24:00:00(?:\\.0+)?(Z|[+-](?:0[0-9]|1[0-3]):[0-5][0-9]|[+-]14:00)?$"
    );

    public TimeValue(LocalTime asLocalTime, String rawString) {
        this(asLocalTime, DateValue.parseOffset(rawString), rawString);
    }

    public TimeValue(LocalTime asLocalTime) {
        this(asLocalTime, null, null);
    }

    public TimeValue {
        Objects.requireNonNull(asLocalTime, "asLocalTime must not be null");
    }

    public static TimeValue of(LocalTime time) {
        return new TimeValue(time, null, null);
    }

    public static TimeValue of(LocalTime time, ZoneOffset offset) {
        return new TimeValue(time, offset, null);
    }

    public static TimeValue of(String isoTime) {
        if (isoTime == null || isoTime.isBlank()) {
            throw new XsltDynamicError("FORG0001", "Invalid xs:time: '" + isoTime + "'");
        }
        String s = isoTime.trim();
        Matcher m24 = TIME_24_PATTERN.matcher(s);
        if (m24.matches()) {
            String tzStr = m24.group(1);
            ZoneOffset offset = DateValue.parseOffset(tzStr);
            String norm = "00:00:00" + (tzStr != null ? tzStr : "");
            return new TimeValue(LocalTime.MIDNIGHT, offset, norm);
        }

        Matcher m = TIME_PATTERN.matcher(s);
        if (!m.matches()) {
            throw new XsltDynamicError("FORG0001", "Invalid xs:time: '" + isoTime + "'");
        }
        try {
            int hour = Integer.parseInt(m.group(1));
            int minute = Integer.parseInt(m.group(2));
            int second = Integer.parseInt(m.group(3));
            int nano = 0;
            String frac = m.group(4);
            if (frac != null) {
                if (frac.length() > 9) frac = frac.substring(0, 9);
                else while (frac.length() < 9) frac += "0";
                nano = Integer.parseInt(frac);
            }
            LocalTime time = LocalTime.of(hour, minute, second, nano);
            String tzStr = m.group(5);
            ZoneOffset offset = DateValue.parseOffset(tzStr);
            return new TimeValue(time, offset, s);
        } catch (Exception e) {
            throw new XsltDynamicError("FORG0001", "Invalid xs:time: '" + isoTime + "'", e);
        }
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.TIME;
    }

    @Override
    public String stringValue() {
        String timePart = String.format("%02d:%02d:%02d", asLocalTime.getHour(), asLocalTime.getMinute(), asLocalTime.getSecond());
        int nano = asLocalTime.getNano();
        if (nano > 0) {
            String nanoStr = String.format("%09d", nano).replaceFirst("0+$", "");
            timePart += "." + nanoStr;
        }
        String tzPart = DateValue.formatOffset(offset);
        return timePart + tzPart;
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
