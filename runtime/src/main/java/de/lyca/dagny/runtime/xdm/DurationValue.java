package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An XDM xs:duration, xs:yearMonthDuration, or xs:dayTimeDuration atomic value.
 */
public record DurationValue(
        AtomicType durationType,
        int sign, // +1 or -1
        int years,
        int months,
        int days,
        int hours,
        int minutes,
        double seconds
) implements AtomicItem {

    private static final Pattern DURATION_PATTERN = Pattern.compile(
            "^(-)?P(?:([0-9]+)Y)?(?:([0-9]+)M)?(?:([0-9]+)D)?(?:T(?:([0-9]+)H)?(?:([0-9]+)M)?(?:([0-9]+(?:\\.[0-9]+)?)S)?)?$"
    );

    public DurationValue {
        if (sign == 0) sign = 1;
        if (durationType == null) durationType = AtomicType.DURATION;
    }

    public DurationValue(int sign, int years, int months, int days, int hours, int minutes, double seconds) {
        this(AtomicType.DURATION, sign, years, months, days, hours, minutes, seconds);
    }

    public static DurationValue of(int sign, int years, int months, int days, int hours, int minutes, double seconds) {
        return new DurationValue(sign, years, months, days, hours, minutes, seconds);
    }

    public static DurationValue of(AtomicType type, int sign, int years, int months, int days, int hours, int minutes, double seconds) {
        return new DurationValue(type, sign, years, months, days, hours, minutes, seconds);
    }

    public static DurationValue ofMonths(int totalMonths) {
        int s = totalMonths < 0 ? -1 : 1;
        int absMonths = Math.abs(totalMonths);
        return new DurationValue(AtomicType.YEAR_MONTH_DURATION, s, absMonths / 12, absMonths % 12, 0, 0, 0, 0);
    }

    public static DurationValue ofSeconds(double totalSecs) {
        int s = totalSecs < 0 ? -1 : 1;
        double absSecs = Math.abs(totalSecs);
        long totalWholeSecs = (long) Math.floor(absSecs);
        double frac = absSecs - totalWholeSecs;

        int days = (int) (totalWholeSecs / 86400);
        long rem = totalWholeSecs % 86400;
        int hours = (int) (rem / 3600);
        rem = rem % 3600;
        int minutes = (int) (rem / 60);
        double seconds = (rem % 60) + frac;
        return new DurationValue(AtomicType.DAY_TIME_DURATION, s, 0, 0, days, hours, minutes, seconds);
    }

    public static DurationValue parse(String text) {
        return parse(text, AtomicType.DURATION);
    }

    public static DurationValue parse(String text, AtomicType expectedType) {
        if (text == null || text.isBlank()) {
            throw new XsltDynamicError("FODT0001", "Invalid duration string: " + text);
        }
        String s = text.trim();
        Matcher m = DURATION_PATTERN.matcher(s);
        if (!m.matches()) {
            throw new XsltDynamicError("FODT0001", "Invalid duration string: " + text);
        }
        int sign = "-".equals(m.group(1)) ? -1 : 1;
        String yStr = m.group(2);
        String moStr = m.group(3);
        String dStr = m.group(4);
        String hStr = m.group(5);
        String miStr = m.group(6);
        String sStr = m.group(7);

        if (yStr == null && moStr == null && dStr == null && hStr == null && miStr == null && sStr == null) {
            throw new XsltDynamicError("FODT0001", "Invalid duration string without components: " + text);
        }

        if (expectedType == AtomicType.YEAR_MONTH_DURATION) {
            if (dStr != null || hStr != null || miStr != null || sStr != null) {
                throw new XsltDynamicError("FODT0001", "xs:yearMonthDuration cannot contain day or time components: " + text);
            }
        } else if (expectedType == AtomicType.DAY_TIME_DURATION) {
            if (yStr != null || moStr != null) {
                throw new XsltDynamicError("FODT0001", "xs:dayTimeDuration cannot contain year or month components: " + text);
            }
        }

        int years = yStr != null ? Integer.parseInt(yStr) : 0;
        int months = moStr != null ? Integer.parseInt(moStr) : 0;
        int days = dStr != null ? Integer.parseInt(dStr) : 0;
        int hours = hStr != null ? Integer.parseInt(hStr) : 0;
        int minutes = miStr != null ? Integer.parseInt(miStr) : 0;
        double seconds = sStr != null ? Double.parseDouble(sStr) : 0.0;

        return new DurationValue(expectedType != null ? expectedType : AtomicType.DURATION, sign, years, months, days, hours, minutes, seconds);
    }

    public int totalMonths() {
        return sign * (years * 12 + months);
    }

    public double totalSeconds() {
        return sign * (days * 86400.0 + hours * 3600.0 + minutes * 60.0 + seconds);
    }

    public DurationValue multiply(double factor) {
        if (years != 0 || months != 0) {
            double totalM = totalMonths() * factor;
            return DurationValue.ofMonths((int) Math.round(totalM));
        } else {
            double totalS = totalSeconds() * factor;
            return DurationValue.ofSeconds(totalS);
        }
    }

    public DurationValue add(DurationValue other) {
        int m = totalMonths() + other.totalMonths();
        double sec = totalSeconds() + other.totalSeconds();
        if (m != 0 && sec == 0) {
            return DurationValue.ofMonths(m);
        } else if (m == 0) {
            return DurationValue.ofSeconds(sec);
        } else {
            int s = m < 0 || sec < 0 ? -1 : 1;
            int absM = Math.abs(m);
            double absS = Math.abs(sec);
            long totalWholeSecs = (long) Math.floor(absS);
            double frac = absS - totalWholeSecs;
            int d = (int) (totalWholeSecs / 86400);
            long rem = totalWholeSecs % 86400;
            int h = (int) (rem / 3600);
            rem = rem % 3600;
            int min = (int) (rem / 60);
            double sSec = (rem % 60) + frac;
            return new DurationValue(s, absM / 12, absM % 12, d, h, min, sSec);
        }
    }

    public LocalDate addToDate(LocalDate date) {
        if (totalMonths() != 0) {
            date = date.plusMonths(totalMonths());
        }
        if (totalSeconds() != 0) {
            long daysToAdd = (long) (totalSeconds() / 86400.0);
            date = date.plusDays(daysToAdd);
        }
        return date;
    }

    public LocalDateTime addToDateTime(LocalDateTime dt) {
        if (totalMonths() != 0) {
            dt = dt.plusMonths(totalMonths());
        }
        if (totalSeconds() != 0) {
            long wholeSecs = (long) totalSeconds();
            long nanos = (long) ((totalSeconds() - wholeSecs) * 1_000_000_000);
            dt = dt.plusSeconds(wholeSecs).plusNanos(nanos);
        }
        return dt;
    }

    public LocalTime addToTime(LocalTime time) {
        if (totalSeconds() != 0) {
            long wholeSecs = (long) totalSeconds();
            long nanos = (long) ((totalSeconds() - wholeSecs) * 1_000_000_000);
            time = time.plusSeconds(wholeSecs).plusNanos(nanos);
        }
        return time;
    }

    @Override
    public AtomicType atomicType() {
        return durationType != null ? durationType : AtomicType.DURATION;
    }

    @Override
    public String stringValue() {
        StringBuilder sb = new StringBuilder();
        if (sign < 0) {
            sb.append('-');
        }
        sb.append('P');
        boolean hasDate = false;
        if (years != 0) {
            sb.append(years).append('Y');
            hasDate = true;
        }
        if (months != 0) {
            sb.append(months).append('M');
            hasDate = true;
        }
        if (days != 0) {
            sb.append(days).append('D');
            hasDate = true;
        }
        boolean hasTime = hours != 0 || minutes != 0 || seconds != 0;
        if (hasTime) {
            sb.append('T');
            if (hours != 0) {
                sb.append(hours).append('H');
            }
            if (minutes != 0) {
                sb.append(minutes).append('M');
            }
            if (seconds != 0) {
                if (seconds == (long) seconds) {
                    sb.append((long) seconds).append('S');
                } else {
                    sb.append(BigDecimal.valueOf(seconds).stripTrailingZeros().toPlainString()).append('S');
                }
            }
        }
        if (!hasDate && !hasTime) {
            sb.append("T0S");
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
