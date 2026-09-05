package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.xdm.*;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * High-performance implementations of W3C XPath 3.1 built-in functions (fn:*).
 */
public final class BuiltInFunctions {

    private static final Pattern WHITESPACE_COLLAPSER = Pattern.compile("\\s+");

    private BuiltInFunctions() {}

    // --- String Functions ---

    public static Sequence string(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return StringValue.EMPTY;
        }
        Item head = seq.head();
        return StringValue.of(head.stringValue());
    }

    public static Sequence concat(Sequence... args) {
        if (args == null || args.length == 0) {
            return StringValue.EMPTY;
        }
        StringBuilder sb = new StringBuilder();
        for (Sequence arg : args) {
            if (arg != null && !arg.isEmpty()) {
                Item item = arg.head();
                sb.append(item.stringValue());
            }
        }
        return StringValue.of(sb.toString());
    }

    public static Sequence substring(Sequence strSeq, Sequence startSeq, Sequence lengthSeq) {
        if (strSeq == null || strSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String str = strSeq.head().stringValue();
        if (str.isEmpty()) {
            return StringValue.EMPTY;
        }

        double start = toDouble(startSeq);
        if (Double.isNaN(start)) {
            return StringValue.EMPTY;
        }

        long roundedStart = Math.round(start);
        long roundedLength;
        if (lengthSeq != null && !lengthSeq.isEmpty()) {
            double length = toDouble(lengthSeq);
            if (Double.isNaN(length) || length <= 0) {
                return StringValue.EMPTY;
            }
            roundedLength = Math.round(length);
        } else {
            roundedLength = Long.MAX_VALUE / 2;
        }

        long strLen = str.length();
        long startIndex = Math.max(1, roundedStart);
        long endIndex = Math.min(strLen + 1, roundedStart + roundedLength);

        if (startIndex >= endIndex || startIndex > strLen) {
            return StringValue.EMPTY;
        }

        int jStart = (int) (startIndex - 1);
        int jEnd = (int) (endIndex - 1);
        return StringValue.of(str.substring(jStart, jEnd));
    }

    public static Sequence substring(Sequence strSeq, Sequence startSeq) {
        return substring(strSeq, startSeq, null);
    }

    public static Sequence stringLength(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return IntegerValue.of(0);
        }
        return IntegerValue.of(seq.head().stringValue().length());
    }

    public static Sequence normalizeSpace(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String str = seq.head().stringValue().trim();
        if (str.isEmpty()) {
            return StringValue.EMPTY;
        }
        return StringValue.of(WHITESPACE_COLLAPSER.matcher(str).replaceAll(" "));
    }

    public static Sequence contains(Sequence strSeq, Sequence substrSeq) {
        String str = toString(strSeq);
        String substr = toString(substrSeq);
        return BooleanValue.of(str.contains(substr));
    }

    public static Sequence startsWith(Sequence strSeq, Sequence prefixSeq) {
        String str = toString(strSeq);
        String prefix = toString(prefixSeq);
        return BooleanValue.of(str.startsWith(prefix));
    }

    public static Sequence endsWith(Sequence strSeq, Sequence suffixSeq) {
        String str = toString(strSeq);
        String suffix = toString(suffixSeq);
        return BooleanValue.of(str.endsWith(suffix));
    }

    public static Sequence matches(Sequence inputSeq, Sequence patternSeq) {
        String input = toString(inputSeq);
        String regex = toString(patternSeq);
        return BooleanValue.of(Pattern.compile(regex).matcher(input).find());
    }

    public static Sequence replace(Sequence inputSeq, Sequence patternSeq, Sequence replaceSeq) {
        String input = toString(inputSeq);
        String regex = toString(patternSeq);
        String replacement = toString(replaceSeq);
        return StringValue.of(Pattern.compile(regex).matcher(input).replaceAll(replacement));
    }

    public static Sequence upperCase(Sequence seq) {
        return StringValue.of(toString(seq).toUpperCase());
    }

    public static Sequence lowerCase(Sequence seq) {
        return StringValue.of(toString(seq).toLowerCase());
    }

    // --- Boolean Functions ---

    public static Sequence booleanFn(Sequence seq) {
        return BooleanValue.of(XdmCoercion.effectiveBooleanValue(seq));
    }

    public static Sequence not(Sequence seq) {
        return BooleanValue.of(!XdmCoercion.effectiveBooleanValue(seq));
    }

    public static Sequence trueFn() {
        return BooleanValue.TRUE;
    }

    public static Sequence falseFn() {
        return BooleanValue.FALSE;
    }

    // --- Sequence Functions ---

    public static Sequence count(Sequence seq) {
        return IntegerValue.of(seq != null ? seq.size() : 0);
    }

    public static Sequence empty(Sequence seq) {
        return BooleanValue.of(seq == null || seq.isEmpty());
    }

    public static Sequence exists(Sequence seq) {
        return BooleanValue.of(seq != null && !seq.isEmpty());
    }

    public static Sequence head(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        return seq.head();
    }

    public static Sequence tail(Sequence seq) {
        if (seq == null || seq.size() <= 1) {
            return Sequence.empty();
        }
        Sequence.Builder builder = Sequence.builder();
        for (int i = 1; i < seq.size(); i++) {
            builder.add(seq.itemAt(i));
        }
        return builder.build();
    }

    // --- Numeric Functions ---

    public static Sequence number(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return DoubleValue.of(Double.NaN);
        }
        try {
            return DoubleValue.of(Double.parseDouble(seq.head().stringValue().trim()));
        } catch (NumberFormatException e) {
            return DoubleValue.of(Double.NaN);
        }
    }

    public static Sequence abs(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        Item item = seq.head();
        if (item instanceof IntegerValue iv) {
            return IntegerValue.of(Math.abs(iv.asLong()));
        }
        if (item instanceof DoubleValue dv) {
            return DoubleValue.of(Math.abs(dv.asDouble()));
        }
        if (item instanceof FloatValue fv) {
            return FloatValue.of(Math.abs(fv.asFloat()));
        }
        if (item instanceof DecimalValue dec) {
            return DecimalValue.of(dec.asBigDecimal().abs());
        }
        double d = Double.parseDouble(item.stringValue());
        return DoubleValue.of(Math.abs(d));
    }

    public static Sequence round(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        double d = toDouble(seq);
        return DoubleValue.of(Math.round(d));
    }

    public static Sequence floor(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        double d = toDouble(seq);
        return DoubleValue.of(Math.floor(d));
    }

    public static Sequence ceiling(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        double d = toDouble(seq);
        return DoubleValue.of(Math.ceil(d));
    }

    // --- Helpers ---

    private static String toString(Sequence seq) {
        if (seq == null || seq.isEmpty()) return "";
        return seq.head().stringValue();
    }

    private static double toDouble(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Double.NaN;
        Item item = seq.head();
        if (item instanceof AtomicItem ai) {
            return ai.asDouble();
        }
        return Double.parseDouble(item.stringValue());
    }
}
