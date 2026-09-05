package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.xdm.*;

import java.util.regex.Pattern;

/**
 * Pure, stateless implementations of XPath 3.1 / F&amp;O functions.
 */
public final class BuiltInFunctions {

    private BuiltInFunctions() {}

    // --- String Functions ---

    public static Sequence string(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return StringValue.EMPTY;
        }
        return StringValue.of(seq.head().stringValue());
    }

    public static Sequence concat(Sequence... seqs) {
        StringBuilder sb = new StringBuilder();
        for (Sequence seq : seqs) {
            if (seq != null && !seq.isEmpty()) {
                sb.append(seq.head().stringValue());
            }
        }
        return StringValue.of(sb.toString());
    }

    public static Sequence substring(Sequence strSeq, Sequence startSeq) {
        return substring(strSeq, startSeq, null);
    }

    public static Sequence substring(Sequence strSeq, Sequence startSeq, Sequence lenSeq) {
        String str = toString(strSeq);
        int start = (int) Math.round(toDouble(startSeq)) - 1; // 1-based XPath indexing
        if (start < 0) start = 0;
        if (start >= str.length()) return StringValue.EMPTY;

        if (lenSeq == null) {
            return StringValue.of(str.substring(start));
        }

        int len = (int) Math.round(toDouble(lenSeq));
        if (len <= 0) return StringValue.EMPTY;
        int end = Math.min(start + len, str.length());
        return StringValue.of(str.substring(start, end));
    }

    public static Sequence stringLength(Sequence seq) {
        String str = toString(seq);
        return IntegerValue.of(str.length());
    }

    public static Sequence normalizeSpace(Sequence seq) {
        String str = toString(seq).strip();
        String normalized = str.replaceAll("\\s+", " ");
        return StringValue.of(normalized);
    }

    public static Sequence contains(Sequence sourceSeq, Sequence subSeq) {
        String source = toString(sourceSeq);
        String sub = toString(subSeq);
        return BooleanValue.of(source.contains(sub));
    }

    public static Sequence startsWith(Sequence sourceSeq, Sequence prefixSeq) {
        String source = toString(sourceSeq);
        String prefix = toString(prefixSeq);
        return BooleanValue.of(source.startsWith(prefix));
    }

    public static Sequence endsWith(Sequence sourceSeq, Sequence suffixSeq) {
        String source = toString(sourceSeq);
        String suffix = toString(suffixSeq);
        return BooleanValue.of(source.endsWith(suffix));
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
        double d = toDouble(seq);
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

    public static Sequence sum(Sequence seq) {
        return sum(seq, IntegerValue.ZERO);
    }

    public static Sequence sum(Sequence seq, Sequence zero) {
        if (seq == null || seq.isEmpty()) {
            return zero != null ? zero : IntegerValue.ZERO;
        }
        double sum = 0.0;
        boolean allInt = true;
        for (int i = 0; i < seq.size(); i++) {
            Item item = seq.itemAt(i);
            String str = item.stringValue().trim();
            try {
                double val = Double.parseDouble(str);
                sum += val;
                if (str.contains(".") || str.contains("e") || str.contains("E")) {
                    allInt = false;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (allInt && sum == (long) sum) {
            return IntegerValue.of((long) sum);
        }
        return DoubleValue.of(sum);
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
