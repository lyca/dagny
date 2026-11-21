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
            "^(-)?P(?=\\d|T\\d)(?:(\\d+)Y)?(?:(\\d+)M)?(?:(\\d+)D)?(?:T(?=\\d)(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:\\.\\d+)?)S)?)?$"
    );
    private static final Pattern YEAR_MONTH_DURATION_PATTERN = Pattern.compile(
            "^(-)?P(?=\\d)(?:(\\d+)Y)?(?:(\\d+)M)?$"
    );
    private static final Pattern DAY_TIME_DURATION_PATTERN = Pattern.compile(
            "^(-)?P(?=\\d|T\\d)(?:(\\d+)D)?(?:T(?=\\d)(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:\\.\\d+)?)S)?)?$"
    );

    public DurationValue {
        if (sign == 0) sign = 1;
        if (durationType == null) durationType = AtomicType.DURATION;

        if (months >= 12) {
            years += months / 12;
            months %= 12;
        }
        if (hours >= 24 || minutes >= 60 || seconds >= 60.0 || (days > 0 && (hours != 0 || minutes != 0 || seconds != 0))) {
            BigDecimal dSec = BigDecimal.valueOf(days).multiply(BigDecimal.valueOf(86400));
            BigDecimal hSec = BigDecimal.valueOf(hours).multiply(BigDecimal.valueOf(3600));
            BigDecimal mSec = BigDecimal.valueOf(minutes).multiply(BigDecimal.valueOf(60));
            BigDecimal sSec = BigDecimal.valueOf(seconds);
            BigDecimal totalSec = dSec.add(hSec).add(mSec).add(sSec);

            long totalWholeSecs = totalSec.longValue();
            BigDecimal frac = totalSec.subtract(BigDecimal.valueOf(totalWholeSecs));

            long dLong = totalWholeSecs / 86400;
            if (dLong > Integer.MAX_VALUE) {
                throw new XsltDynamicError("FODT0002", "Day component overflow in duration: " + dLong);
            }
            days = (int) dLong;
            long rem = totalWholeSecs % 86400;
            hours = (int) (rem / 3600);
            rem = rem % 3600;
            minutes = (int) (rem / 60);
            seconds = (rem % 60) + frac.doubleValue();
        }
        if (years == 0 && months == 0 && days == 0 && hours == 0 && minutes == 0 && seconds == 0.0) {
            sign = 1;
        }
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
        BigDecimal absSecs = BigDecimal.valueOf(Math.abs(totalSecs));
        long totalWholeSecs = absSecs.longValue();
        BigDecimal frac = absSecs.subtract(BigDecimal.valueOf(totalWholeSecs));

        long dLong = totalWholeSecs / 86400;
        if (dLong > Integer.MAX_VALUE) {
            throw new XsltDynamicError("FODT0002", "Day component overflow in duration: " + dLong);
        }
        int days = (int) dLong;
        long rem = totalWholeSecs % 86400;
        int hours = (int) (rem / 3600);
        rem = rem % 3600;
        int minutes = (int) (rem / 60);
        double seconds = (rem % 60) + frac.doubleValue();
        return new DurationValue(AtomicType.DAY_TIME_DURATION, s, 0, 0, days, hours, minutes, seconds);
    }

    public static DurationValue parse(String text) {
        return parse(text, AtomicType.DURATION);
    }

    public static DurationValue parse(String text, AtomicType expectedType) {
        if (text == null || text.isBlank()) {
            throw new XsltDynamicError("FORG0001", "Invalid duration string: " + text);
        }
        String s = text.trim();
        Pattern pattern = switch (expectedType != null ? expectedType : AtomicType.DURATION) {
            case YEAR_MONTH_DURATION -> YEAR_MONTH_DURATION_PATTERN;
            case DAY_TIME_DURATION -> DAY_TIME_DURATION_PATTERN;
            default -> DURATION_PATTERN;
        };
        Matcher m = pattern.matcher(s);
        if (!m.matches()) {
            throw new XsltDynamicError("FORG0001", "Invalid duration string does not match W3C lexical space: " + text);
        }
        try {
            int sign = "-".equals(m.group(1)) ? -1 : 1;
            int years = 0;
            int months = 0;
            int days = 0;
            int hours = 0;
            int minutes = 0;
            double seconds = 0.0;

            if (expectedType == AtomicType.YEAR_MONTH_DURATION) {
                String yStr = m.group(2);
                String moStr = m.group(3);
                if (yStr != null) years = Integer.parseInt(yStr);
                if (moStr != null) months = Integer.parseInt(moStr);
            } else if (expectedType == AtomicType.DAY_TIME_DURATION) {
                String dStr = m.group(2);
                String hStr = m.group(3);
                String miStr = m.group(4);
                String sStr = m.group(5);
                if (dStr != null) {
                    long dl = Long.parseLong(dStr);
                    if (dl > Integer.MAX_VALUE) throw new XsltDynamicError("FODT0002", "Day component overflow in: " + text);
                    days = (int) dl;
                }
                if (hStr != null) {
                    long hl = Long.parseLong(hStr);
                    if (hl > Integer.MAX_VALUE) throw new XsltDynamicError("FODT0002", "Hour component overflow in: " + text);
                    hours = (int) hl;
                }
                if (miStr != null) {
                    long ml = Long.parseLong(miStr);
                    if (ml > Integer.MAX_VALUE) throw new XsltDynamicError("FODT0002", "Minute component overflow in: " + text);
                    minutes = (int) ml;
                }
                if (sStr != null) seconds = Double.parseDouble(sStr);
            } else {
                String yStr = m.group(2);
                String moStr = m.group(3);
                String dStr = m.group(4);
                String hStr = m.group(5);
                String miStr = m.group(6);
                String sStr = m.group(7);
                if (yStr != null) years = Integer.parseInt(yStr);
                if (moStr != null) months = Integer.parseInt(moStr);
                if (dStr != null) {
                    long dl = Long.parseLong(dStr);
                    if (dl > Integer.MAX_VALUE) throw new XsltDynamicError("FODT0002", "Day component overflow in: " + text);
                    days = (int) dl;
                }
                if (hStr != null) {
                    long hl = Long.parseLong(hStr);
                    if (hl > Integer.MAX_VALUE) throw new XsltDynamicError("FODT0002", "Hour component overflow in: " + text);
                    hours = (int) hl;
                }
                if (miStr != null) {
                    long ml = Long.parseLong(miStr);
                    if (ml > Integer.MAX_VALUE) throw new XsltDynamicError("FODT0002", "Minute component overflow in: " + text);
                    minutes = (int) ml;
                }
                if (sStr != null) seconds = Double.parseDouble(sStr);
            }
            return new DurationValue(expectedType != null ? expectedType : AtomicType.DURATION, sign, years, months, days, hours, minutes, seconds);
        } catch (XsltDynamicError e) {
            throw e;
        } catch (NumberFormatException e) {
            throw new XsltDynamicError("FODT0002", "Duration component overflow in: " + text, e);
        } catch (Exception e) {
            throw new XsltDynamicError("FORG0001", "Invalid duration string: " + text, e);
        }
    }

    public int totalMonths() {
        return sign * (years * 12 + months);
    }

    public double totalSeconds() {
        return sign * (days * 86400.0 + hours * 3600.0 + minutes * 60.0 + seconds);
    }

    public DurationValue multiply(double factor) {
        if (years != 0 || months != 0) {
            BigDecimal totalM = BigDecimal.valueOf(totalMonths()).multiply(BigDecimal.valueOf(factor));
            return DurationValue.ofMonths((int) Math.round(totalM.doubleValue()));
        } else {
            BigDecimal totalS = BigDecimal.valueOf(totalSeconds()).multiply(BigDecimal.valueOf(factor));
            return DurationValue.ofSeconds(totalS.doubleValue());
        }
    }

    public DurationValue divide(double divisor) {
        if (divisor == 0.0) {
            throw new XsltDynamicError("FOAR0001", "Division by zero");
        }
        if (years != 0 || months != 0) {
            BigDecimal totalM = BigDecimal.valueOf(totalMonths()).divide(BigDecimal.valueOf(divisor), java.math.MathContext.DECIMAL128);
            return DurationValue.ofMonths((int) Math.round(totalM.doubleValue()));
        } else {
            BigDecimal totalS = BigDecimal.valueOf(totalSeconds()).divide(BigDecimal.valueOf(divisor), java.math.MathContext.DECIMAL128);
            return DurationValue.ofSeconds(totalS.doubleValue());
        }
    }

    public DurationValue add(DurationValue other) {
        int m = totalMonths() + other.totalMonths();
        BigDecimal s1 = BigDecimal.valueOf(totalSeconds());
        BigDecimal s2 = BigDecimal.valueOf(other.totalSeconds());
        BigDecimal sec = s1.add(s2);
        AtomicType t = (durationType == other.durationType) ? durationType : AtomicType.DURATION;
        if (m == 0 && sec.signum() == 0) {
            return t == AtomicType.YEAR_MONTH_DURATION ? DurationValue.ofMonths(0) : DurationValue.ofSeconds(0.0);
        }
        if (m != 0 && sec.signum() == 0) {
            return DurationValue.ofMonths(m);
        } else if (m == 0) {
            return DurationValue.ofSeconds(sec.doubleValue());
        } else {
            int s = (m < 0 || sec.signum() < 0) ? -1 : 1;
            int absM = Math.abs(m);
            BigDecimal absSec = sec.abs();
            long totalWholeSecs = absSec.longValue();
            BigDecimal frac = absSec.subtract(BigDecimal.valueOf(totalWholeSecs));
            int d = (int) (totalWholeSecs / 86400);
            long rem = totalWholeSecs % 86400;
            int h = (int) (rem / 3600);
            rem = rem % 3600;
            int min = (int) (rem / 60);
            double sSec = (rem % 60) + frac.doubleValue();
            return new DurationValue(t, s, absM / 12, absM % 12, d, h, min, sSec);
        }
    }

    public DurationValue subtract(DurationValue other) {
        int m = totalMonths() - other.totalMonths();
        BigDecimal s1 = BigDecimal.valueOf(totalSeconds());
        BigDecimal s2 = BigDecimal.valueOf(other.totalSeconds());
        BigDecimal sec = s1.subtract(s2);
        AtomicType t = (durationType == other.durationType) ? durationType : AtomicType.DURATION;
        if (m == 0 && sec.signum() == 0) {
            return t == AtomicType.YEAR_MONTH_DURATION ? DurationValue.ofMonths(0) : DurationValue.ofSeconds(0.0);
        }
        if (m != 0 && sec.signum() == 0) {
            return DurationValue.ofMonths(m);
        } else if (m == 0) {
            return DurationValue.ofSeconds(sec.doubleValue());
        } else {
            int s = (m < 0 || sec.signum() < 0) ? -1 : 1;
            int absM = Math.abs(m);
            BigDecimal absSec = sec.abs();
            long totalWholeSecs = absSec.longValue();
            BigDecimal frac = absSec.subtract(BigDecimal.valueOf(totalWholeSecs));
            int d = (int) (totalWholeSecs / 86400);
            long rem = totalWholeSecs % 86400;
            int h = (int) (rem / 3600);
            rem = rem % 3600;
            int min = (int) (rem / 60);
            double sSec = (rem % 60) + frac.doubleValue();
            return new DurationValue(t, s, absM / 12, absM % 12, d, h, min, sSec);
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
            long nanos = Math.round((totalSeconds() - wholeSecs) * 1_000_000_000.0);
            dt = dt.plusSeconds(wholeSecs).plusNanos(nanos);
        }
        return dt;
    }

    public LocalTime addToTime(LocalTime time) {
        if (totalSeconds() != 0) {
            long wholeSecs = (long) totalSeconds();
            long nanos = Math.round((totalSeconds() - wholeSecs) * 1_000_000_000.0);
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
            if (durationType == AtomicType.YEAR_MONTH_DURATION) {
                sb.append("0M");
            } else {
                sb.append("T0S");
            }
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
