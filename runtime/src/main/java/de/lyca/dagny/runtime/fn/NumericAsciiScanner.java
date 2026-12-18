// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.CharSequenceSlice;
import de.lyca.dagny.runtime.xdm.XsCastHelper;

/**
 * Zero-allocation ASCII scanner for converting untyped numeric text values
 * (e.g. from {@code fn:sum} and {@code fn:avg}) directly to IEEE-754 {@code double}
 * without intermediate {@link String} allocations or {@code FloatingDecimal} overhead.
 * <p>
 * Only values that are guaranteed to be bit-identical to IEEE-754 decimal-to-binary64
 * rounding are handled on the fast path (at most 15 decimal digits and at most 15
 * fractional digits, where both the integer mantissa {@code < 10^15 < 2^53} and
 * {@code 10^fracDigits <= 10^15 < 2^53} are exact {@code double} values so a single
 * IEEE-754 division is correctly rounded). All other inputs delegate to the full
 * XPath 3.1 {@code xs:double} lexical fallback.
 */
final class NumericAsciiScanner {

    private static final double[] POW10 = {
        1e0, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7,
        1e8, 1e9, 1e10, 1e11, 1e12, 1e13, 1e14, 1e15
    };

    private NumericAsciiScanner() {
    }

    static double parseSumDouble(CharSequence raw) {
        if (raw instanceof CharSequenceSlice slice) {
            return parseSumDoubleChars(slice.buffer(), slice.offset(), slice.length());
        }
        return parseSumDoubleSequence(raw);
    }

    static double parseSumDoubleChars(char[] buf, int off, int len) {
        if (buf == null || len == 0) {
            return parseSumDoubleFallback("");
        }
        if (len <= 9) {
            int d0 = buf[off] - '0';
            if ((char) d0 <= 9) {
                if (len == 1) {
                    return d0;
                }
                int d1 = buf[off + 1] - '0';
                if ((char) d1 <= 9) {
                    int acc = d0 * 10 + d1;
                    if (len == 2) {
                        return acc;
                    }
                    int i = off + 2;
                    int end = off + len;
                    while (true) {
                        int d = buf[i] - '0';
                        if ((char) d > 9) {
                            break;
                        }
                        acc = acc * 10 + d;
                        if (++i == end) {
                            return acc;
                        }
                    }
                }
            }
        }
        int start = off;
        int end = off + len;
        while (start < end && isXmlWhitespace(buf[start])) {
            start++;
        }
        while (end > start && isXmlWhitespace(buf[end - 1])) {
            end--;
        }
        if (start == end) {
            return fallbackChars(buf, off, len);
        }
        int i = start;
        boolean negative = false;
        char first = buf[i];
        if (first == '-') {
            negative = true;
            i++;
        } else if (first == '+') {
            i++;
        }
        if (i == end) {
            return fallbackChars(buf, off, len);
        }
        long mantissa = 0L;
        int totalDigits = 0;
        int fracDigits = 0;
        boolean seenDot = false;
        for (; i < end; i++) {
            char c = buf[i];
            int d = c - '0';
            if ((char) d <= 9) {
                if (++totalDigits > 15) {
                    return fallbackChars(buf, off, len);
                }
                mantissa = mantissa * 10L + d;
                if (seenDot) {
                    fracDigits++;
                }
            } else if (c == '.' && !seenDot) {
                seenDot = true;
            } else {
                return fallbackChars(buf, off, len);
            }
        }
        if (totalDigits == 0) {
            return fallbackChars(buf, off, len);
        }
        double value = fracDigits == 0 ? (double) mantissa : ((double) mantissa) / POW10[fracDigits];
        return negative ? -value : value;
    }

    private static double parseSumDoubleSequence(CharSequence raw) {
        if (raw == null) {
            return parseSumDoubleFallback("");
        }
        int start = 0;
        int end = raw.length();
        while (start < end && isXmlWhitespace(raw.charAt(start))) {
            start++;
        }
        while (end > start && isXmlWhitespace(raw.charAt(end - 1))) {
            end--;
        }
        if (start == end) {
            return fallbackSeq(raw);
        }
        int i = start;
        boolean negative = false;
        char first = raw.charAt(i);
        if (first == '-') {
            negative = true;
            i++;
        } else if (first == '+') {
            i++;
        }
        if (i == end) {
            return fallbackSeq(raw);
        }
        long mantissa = 0L;
        int totalDigits = 0;
        int fracDigits = 0;
        boolean seenDot = false;
        for (; i < end; i++) {
            char c = raw.charAt(i);
            int d = c - '0';
            if ((char) d <= 9) {
                if (++totalDigits > 15) {
                    return fallbackSeq(raw);
                }
                mantissa = mantissa * 10L + d;
                if (seenDot) {
                    fracDigits++;
                }
            } else if (c == '.' && !seenDot) {
                seenDot = true;
            } else {
                return fallbackSeq(raw);
            }
        }
        if (totalDigits == 0) {
            return fallbackSeq(raw);
        }
        double value = fracDigits == 0 ? (double) mantissa : ((double) mantissa) / POW10[fracDigits];
        return negative ? -value : value;
    }

    private static boolean isXmlWhitespace(char c) {
        return c <= ' ' && (c == ' ' || c == '\t' || c == '\r' || c == '\n');
    }

    private static double fallbackChars(char[] buf, int off, int len) {
        return parseSumDoubleFallback(new String(buf, off, len));
    }

    private static double fallbackSeq(CharSequence raw) {
        return parseSumDoubleFallback(raw.toString());
    }

    private static double parseSumDoubleFallback(String raw) {
        String str = XsCastHelper.trimXmlWhitespace(raw);
        if ("INF".equals(str) || "+INF".equals(str)) {
            return Double.POSITIVE_INFINITY;
        }
        if ("-INF".equals(str)) {
            return Double.NEGATIVE_INFINITY;
        }
        if ("NaN".equals(str)) {
            return Double.NaN;
        }
        if (!XsCastHelper.isValidFloatDoubleLexical(str)) {
            throw new DynamicError("FORG0001", "Cannot convert untypedAtomic to double: " + raw);
        }
        try {
            return Double.parseDouble(str);
        } catch (NumberFormatException e) {
            throw new DynamicError("FORG0001", "Cannot convert untypedAtomic to double: " + raw);
        }
    }
}
