// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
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
    private static final BigDecimal SECONDS_PER_DAY = BigDecimal.valueOf(86400);
    private static final BigDecimal MAX_INT_BD = BigDecimal.valueOf(Integer.MAX_VALUE);

    public DurationValue {
        if (sign == 0) sign = 1;
        if (durationType == null) durationType = AtomicType.DURATION;
        if (Double.isNaN(seconds) || Double.isInfinite(seconds)) {
            throw new XsltDynamicError("FODT0002", "Seconds component overflow in duration");
        }

        if (months >= 12) {
            try {
                years = Math.addExact(years, months / 12);
                months %= 12;
            } catch (ArithmeticException e) {
                throw new XsltDynamicError("FODT0002", "Year component overflow in duration", e);
            }
        }
        if (hours >= 24 || minutes >= 60 || seconds >= 60.0 || (days > 0 && (hours != 0 || minutes != 0 || seconds != 0))) {
            BigDecimal dSec = BigDecimal.valueOf(days).multiply(SECONDS_PER_DAY);
            BigDecimal hSec = BigDecimal.valueOf(hours).multiply(BigDecimal.valueOf(3600));
            BigDecimal mSec = BigDecimal.valueOf(minutes).multiply(BigDecimal.valueOf(60));
            BigDecimal sSec = BigDecimal.valueOf(seconds);
            BigDecimal totalSec = dSec.add(hSec).add(mSec).add(sSec);

            BigDecimal[] divRem = totalSec.divideAndRemainder(SECONDS_PER_DAY);
            if (divRem[0].compareTo(MAX_INT_BD) > 0) {
                throw new XsltDynamicError("FODT0002", "Day component overflow in duration: " + divRem[0]);
            }
            days = divRem[0].intValue();
            long rem = divRem[1].longValue();
            BigDecimal frac = divRem[1].subtract(BigDecimal.valueOf(rem));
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
        return ofMonths((long) totalMonths);
    }

    public static DurationValue ofMonths(long totalMonths) {
        if (totalMonths == Long.MIN_VALUE) {
            throw new XsltDynamicError("FODT0002", "Month component overflow in duration");
        }
        int s = totalMonths < 0 ? -1 : 1;
        long absMonths = Math.abs(totalMonths);
        long y = absMonths / 12;
        if (y > Integer.MAX_VALUE) {
            throw new XsltDynamicError("FODT0002", "Year component overflow in duration: " + y);
        }
        return new DurationValue(AtomicType.YEAR_MONTH_DURATION, s, (int) y, (int) (absMonths % 12), 0, 0, 0, 0);
    }

    public static DurationValue ofSeconds(double totalSecs) {
        if (!Double.isFinite(totalSecs)) {
            throw new XsltDynamicError("FODT0002", "Duration seconds overflow/NaN: " + totalSecs);
        }
        return ofSeconds(BigDecimal.valueOf(totalSecs));
    }

    public static DurationValue ofSeconds(BigDecimal totalSecs) {
        if (totalSecs == null) {
            return new DurationValue(AtomicType.DAY_TIME_DURATION, 1, 0, 0, 0, 0, 0, 0.0);
        }
        BigDecimal rounded = totalSecs.setScale(18, RoundingMode.HALF_UP).stripTrailingZeros();
        if (rounded.signum() == 0) {
            return new DurationValue(AtomicType.DAY_TIME_DURATION, 1, 0, 0, 0, 0, 0, 0.0);
        }
        int s = rounded.signum() < 0 ? -1 : 1;
        BigDecimal absSecs = rounded.abs();
        BigDecimal[] divRem = absSecs.divideAndRemainder(SECONDS_PER_DAY);
        if (divRem[0].compareTo(MAX_INT_BD) > 0) {
            throw new XsltDynamicError("FODT0002", "Day component overflow in duration: " + divRem[0]);
        }
        int days = divRem[0].intValue();
        long rem = divRem[1].longValue();
        BigDecimal frac = divRem[1].subtract(BigDecimal.valueOf(rem));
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

    public long totalMonthsLong() {
        return (long) sign * ((long) years * 12L + months);
    }

    public int totalMonths() {
        try {
            return Math.toIntExact(totalMonthsLong());
        } catch (ArithmeticException e) {
            throw new XsltDynamicError("FODT0002", "Month component overflow in duration", e);
        }
    }

    public BigDecimal totalSecondsBigDecimal() {
        BigDecimal total = BigDecimal.valueOf(days).multiply(SECONDS_PER_DAY)
                .add(BigDecimal.valueOf(hours).multiply(BigDecimal.valueOf(3600)))
                .add(BigDecimal.valueOf(minutes).multiply(BigDecimal.valueOf(60)))
                .add(BigDecimal.valueOf(seconds));
        return sign < 0 ? total.negate() : total;
    }

    public double totalSeconds() {
        return sign * (days * 86400.0 + hours * 3600.0 + minutes * 60.0 + seconds);
    }

    public DurationValue negate() {
        if (years == 0 && months == 0 && days == 0 && hours == 0 && minutes == 0 && seconds == 0.0) {
            return this;
        }
        return new DurationValue(durationType, -sign, years, months, days, hours, minutes, seconds);
    }

    private static DurationValue roundMonthsToDuration(BigDecimal totalM) {
        BigInteger monthsBi = totalM.add(new BigDecimal("0.5")).setScale(0, RoundingMode.FLOOR).toBigIntegerExact();
        BigInteger absYears = monthsBi.abs().divide(BigInteger.valueOf(12));
        if (absYears.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0) {
            throw new XsltDynamicError("FODT0002", "YearMonthDuration overflow: " + monthsBi);
        }
        return DurationValue.ofMonths(monthsBi.longValueExact());
    }

    public DurationValue multiply(double factor) {
        if (Double.isNaN(factor)) {
            throw new XsltDynamicError("FOCA0005", "Cannot multiply duration by NaN");
        }
        if (durationType == AtomicType.YEAR_MONTH_DURATION || (years != 0 || months != 0)) {
            long m = totalMonthsLong();
            if (Double.isInfinite(factor)) {
                if (m == 0) {
                    throw new XsltDynamicError("FOCA0005", "Cannot multiply zero duration by INF");
                }
                throw new XsltDynamicError("FODT0002", "YearMonthDuration overflow on multiply by INF");
            }
            BigDecimal totalM = BigDecimal.valueOf(m).multiply(BigDecimal.valueOf(factor));
            return roundMonthsToDuration(totalM);
        } else {
            BigDecimal sec = totalSecondsBigDecimal();
            if (Double.isInfinite(factor)) {
                if (sec.signum() == 0) {
                    throw new XsltDynamicError("FOCA0005", "Cannot multiply zero duration by INF");
                }
                throw new XsltDynamicError("FODT0002", "DayTimeDuration overflow on multiply by INF");
            }
            return DurationValue.ofSeconds(sec.multiply(BigDecimal.valueOf(factor)));
        }
    }

    public DurationValue divide(double divisor) {
        if (Double.isNaN(divisor)) {
            throw new XsltDynamicError("FOCA0005", "Cannot divide duration by NaN");
        }
        if (divisor == 0.0) {
            throw new XsltDynamicError("FODT0002", "Duration division by zero");
        }
        if (Double.isInfinite(divisor)) {
            return durationType == AtomicType.YEAR_MONTH_DURATION ? DurationValue.ofMonths(0) : DurationValue.ofSeconds(0.0);
        }
        if (durationType == AtomicType.YEAR_MONTH_DURATION || (years != 0 || months != 0)) {
            BigDecimal totalM = BigDecimal.valueOf(totalMonthsLong()).divide(BigDecimal.valueOf(divisor), MathContext.DECIMAL128);
            return roundMonthsToDuration(totalM);
        } else {
            BigDecimal totalS = totalSecondsBigDecimal().divide(BigDecimal.valueOf(divisor), MathContext.DECIMAL128);
            return DurationValue.ofSeconds(totalS);
        }
    }

    public DurationValue add(DurationValue other) {
        long m;
        try {
            m = Math.addExact(totalMonthsLong(), other.totalMonthsLong());
        } catch (ArithmeticException e) {
            throw new XsltDynamicError("FODT0002", "YearMonthDuration overflow on addition", e);
        }
        BigDecimal sec = totalSecondsBigDecimal().add(other.totalSecondsBigDecimal());
        return combineDurationComponents(m, sec, (durationType == other.durationType) ? durationType : AtomicType.DURATION);
    }

    public DurationValue subtract(DurationValue other) {
        long m;
        try {
            m = Math.subtractExact(totalMonthsLong(), other.totalMonthsLong());
        } catch (ArithmeticException e) {
            throw new XsltDynamicError("FODT0002", "YearMonthDuration overflow on subtraction", e);
        }
        BigDecimal sec = totalSecondsBigDecimal().subtract(other.totalSecondsBigDecimal());
        return combineDurationComponents(m, sec, (durationType == other.durationType) ? durationType : AtomicType.DURATION);
    }

    private static DurationValue combineDurationComponents(long m, BigDecimal sec, AtomicType t) {
        if (m == 0 && sec.signum() == 0) {
            return t == AtomicType.YEAR_MONTH_DURATION ? DurationValue.ofMonths(0) : DurationValue.ofSeconds(0.0);
        }
        if (m != 0 && sec.signum() == 0) {
            return DurationValue.ofMonths(m);
        }
        if (m == 0) {
            return DurationValue.ofSeconds(sec);
        }
        long absM = Math.abs(m);
        long y = absM / 12;
        if (y > Integer.MAX_VALUE) {
            throw new XsltDynamicError("FODT0002", "Year component overflow in duration: " + y);
        }
        int s = (m < 0 || sec.signum() < 0) ? -1 : 1;
        BigDecimal absSec = sec.abs();
        BigDecimal[] divRem = absSec.divideAndRemainder(SECONDS_PER_DAY);
        if (divRem[0].compareTo(MAX_INT_BD) > 0) {
            throw new XsltDynamicError("FODT0002", "Day component overflow in duration: " + divRem[0]);
        }
        int d = divRem[0].intValue();
        long rem = divRem[1].longValue();
        BigDecimal frac = divRem[1].subtract(BigDecimal.valueOf(rem));
        int h = (int) (rem / 3600);
        rem = rem % 3600;
        int min = (int) (rem / 60);
        double sSec = (rem % 60) + frac.doubleValue();
        return new DurationValue(t, s, (int) y, (int) (absM % 12), d, h, min, sSec);
    }

    public LocalDate addToDate(LocalDate date) {
        try {
            long m = totalMonthsLong();
            if (m != 0) {
                date = date.plusMonths(m);
            }
            BigDecimal sec = totalSecondsBigDecimal();
            if (sec.signum() != 0) {
                date = addSecondsToDateTime(date.atStartOfDay(), sec).toLocalDate();
            }
            return date;
        } catch (DateTimeException | ArithmeticException e) {
            throw new XsltDynamicError("FODT0001", "Date arithmetic overflow/underflow", e);
        }
    }

    public LocalDateTime addToDateTime(LocalDateTime dt) {
        try {
            long m = totalMonthsLong();
            if (m != 0) {
                dt = dt.plusMonths(m);
            }
            BigDecimal sec = totalSecondsBigDecimal();
            if (sec.signum() != 0) {
                dt = addSecondsToDateTime(dt, sec);
            }
            return dt;
        } catch (DateTimeException | ArithmeticException e) {
            throw new XsltDynamicError("FODT0001", "DateTime arithmetic overflow/underflow", e);
        }
    }

    public LocalTime addToTime(LocalTime time) {
        try {
            BigDecimal sec = totalSecondsBigDecimal();
            if (sec.signum() != 0) {
                long wholeSecs = sec.longValue();
                long nanos = sec.subtract(BigDecimal.valueOf(wholeSecs))
                        .multiply(BigDecimal.valueOf(1_000_000_000L))
                        .setScale(0, RoundingMode.HALF_UP)
                        .longValue();
                time = time.plusSeconds(wholeSecs).plusNanos(nanos);
            }
            return time;
        } catch (DateTimeException | ArithmeticException e) {
            throw new XsltDynamicError("FODT0001", "Time arithmetic overflow/underflow", e);
        }
    }

    private static LocalDateTime addSecondsToDateTime(LocalDateTime dt, BigDecimal sec) {
        long wholeSecs = sec.longValue();
        long nanos = sec.subtract(BigDecimal.valueOf(wholeSecs))
                .multiply(BigDecimal.valueOf(1_000_000_000L))
                .setScale(0, RoundingMode.HALF_UP)
                .longValue();
        return dt.plusSeconds(wholeSecs).plusNanos(nanos);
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
