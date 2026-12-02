// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Formats numeric and fractional-second components ({@code [f...]} and decimal tokens
 * with optional grouping separators and non-ASCII digit families) for {@link DateTimePictureFormatter}.
 */
final class DateTimeDecimalFormatter {

    private DateTimeDecimalFormatter() {}

    static String formatFractionalSeconds(
            LocalTime time, String formatToken, boolean hasWidth, int minWidth, int maxWidth
    ) {
        DecimalPattern pat = parseDecimalPattern(formatToken, true);
        int minDigits;
        int maxDigits;
        if (hasWidth) {
            minDigits = minWidth > 0 ? minWidth : 1;
            maxDigits = maxWidth != Integer.MAX_VALUE ? maxWidth : Math.max(9, minDigits);
        } else if (formatToken.isEmpty() || (pat.mandDigits == 1 && pat.optDigits == 0 && pat.isSingleOne)) {
            minDigits = 1;
            maxDigits = 9;
        } else {
            minDigits = pat.mandDigits;
            maxDigits = pat.mandDigits + pat.optDigits;
        }

        // F&O 3.1 Section 9.8.4.5: fractional seconds exceeding max-width are truncated on the right.
        BigDecimal frac = BigDecimal.valueOf(time.getNano(), 9).setScale(maxDigits, RoundingMode.DOWN);
        String plain = frac.toPlainString();
        int dot = plain.indexOf('.');
        String digits = dot >= 0 ? plain.substring(dot + 1) : "";
        if (digits.length() < maxDigits) {
            digits = digits + "0".repeat(maxDigits - digits.length());
        }
        int trimLen = digits.length();
        while (trimLen > minDigits && digits.charAt(trimLen - 1) == '0') {
            trimLen--;
        }
        digits = digits.substring(0, trimLen);
        return translateDigits(digits, pat.zeroCp);
    }

    static String formatNumericComponent(
            int value, String formatToken, int minWidth, int maxWidth, int defaultMinDigits
    ) {
        boolean isNegative = value < 0;
        int absVal = Math.abs(value);

        if (!formatToken.isEmpty()) {
            if (formatToken.startsWith("W") || formatToken.startsWith("w")) {
                boolean ordinal = formatToken.endsWith("o") || formatToken.endsWith("t");
                return DateTimeNumberWords.padNonDecimal(
                        DateTimeNumberWords.toEnglishWords(absVal, ordinal, formatToken), minWidth);
            }
            if (formatToken.startsWith("I")) {
                return DateTimeNumberWords.padNonDecimal(
                        DateTimeNumberWords.toRomanNumeral(absVal).toUpperCase(), minWidth);
            }
            if (formatToken.startsWith("i")) {
                return DateTimeNumberWords.padNonDecimal(
                        DateTimeNumberWords.toRomanNumeral(absVal).toLowerCase(), minWidth);
            }
            if ("A".equals(formatToken) || "a".equals(formatToken)) {
                return DateTimeNumberWords.padNonDecimal(
                        DateTimeNumberWords.toAlpha(absVal, "a".equals(formatToken)), minWidth);
            }
        }

        boolean ordinal = !formatToken.isEmpty() && (formatToken.endsWith("o") || formatToken.endsWith("t"));
        String numToken = ordinal ? formatToken.substring(0, formatToken.length() - 1) : formatToken;
        DecimalPattern pat = parseDecimalPattern(numToken, false);

        int minDigits = (minWidth > 0) ? minWidth : (pat.mandDigits > 0 ? pat.mandDigits : defaultMinDigits);
        int maxDigits = (maxWidth != Integer.MAX_VALUE) ? maxWidth : Integer.MAX_VALUE;
        if (pat.mandDigits > 1 && pat.optDigits == 0 && pat.separators.isEmpty() && pat.startsWithZero
                && minWidth == 0 && maxWidth == Integer.MAX_VALUE) {
            minDigits = pat.mandDigits;
            maxDigits = pat.mandDigits;
        }

        String res = String.valueOf(absVal);
        if (res.length() < minDigits) {
            res = "0".repeat(minDigits - res.length()) + res;
        }
        if (res.length() > maxDigits) {
            res = res.substring(res.length() - maxDigits);
        }

        if (!pat.separators.isEmpty()) {
            res = insertGroupingSeparators(res, pat.separators);
        }
        res = translateDigits(res, pat.zeroCp);
        if (ordinal) {
            res = res + DateTimeNumberWords.getOrdinalSuffix(absVal);
        }
        return isNegative ? ("-" + res) : res;
    }

    private record SeparatorSpec(int posFromRight, int codePoint) {}

    private record DecimalPattern(
            int zeroCp,
            int mandDigits,
            int optDigits,
            boolean startsWithZero,
            boolean isSingleOne,
            List<SeparatorSpec> separators
    ) {}

    private static DecimalPattern parseDecimalPattern(String token, boolean fractional) {
        if (token == null || token.isEmpty()) {
            return new DecimalPattern('0', 0, 0, false, false, List.of());
        }
        int zeroCp = -1;
        int mand = 0;
        int opt = 0;
        boolean startsZero = false;
        boolean sawMand = false;
        boolean sawOpt = false;
        boolean prevWasSep = false;
        List<int[]> rawSeps = new ArrayList<>();

        int totalSlots = 0;
        for (int i = 0; i < token.length(); ) {
            int cp = token.codePointAt(i);
            if (Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER) {
                int numVal = Character.getNumericValue(cp);
                int famZero = cp - numVal;
                if (zeroCp == -1) {
                    zeroCp = famZero;
                    startsZero = (numVal == 0 && !sawOpt);
                } else if (zeroCp != famZero) {
                    throw new XsltDynamicError("FOFD1340", "Mixed digit families in format token: " + token);
                }
                if (fractional && sawOpt) {
                    throw new XsltDynamicError("FOFD1340", "Mandatory digit after '#' in fractional seconds: " + token);
                }
                sawMand = true;
                mand++;
                totalSlots++;
                prevWasSep = false;
            } else if (cp == '#') {
                if (!fractional && sawMand) {
                    throw new XsltDynamicError("FOFD1340", "Optional digit '#' after mandatory digit in: " + token);
                }
                sawOpt = true;
                opt++;
                totalSlots++;
                prevWasSep = false;
            } else {
                if (totalSlots == 0 || prevWasSep) {
                    throw new XsltDynamicError("FOFD1340", "Invalid grouping separator placement in: " + token);
                }
                rawSeps.add(new int[]{totalSlots, cp});
                prevWasSep = true;
            }
            i += Character.charCount(cp);
        }

        if (prevWasSep || mand == 0) {
            throw new XsltDynamicError("FOFD1340", "Invalid decimal format token: " + token);
        }

        List<SeparatorSpec> seps = new ArrayList<>(rawSeps.size());
        for (int[] rs : rawSeps) {
            seps.add(new SeparatorSpec(totalSlots - rs[0], rs[1]));
        }
        boolean isSingleOne = (mand == 1 && opt == 0 && rawSeps.isEmpty() && token.codePointAt(0) == zeroCp + 1);
        return new DecimalPattern(zeroCp, mand, opt, startsZero, isSingleOne, seps);
    }

    private static String insertGroupingSeparators(String digits, List<SeparatorSpec> seps) {
        StringBuilder sb = new StringBuilder(digits.length() + seps.size());
        int len = digits.length();
        for (int i = 0; i < len; i++) {
            int posFromRight = len - i;
            if (i > 0) {
                for (SeparatorSpec spec : seps) {
                    if (spec.posFromRight == posFromRight) {
                        sb.appendCodePoint(spec.codePoint);
                    }
                }
            }
            sb.append(digits.charAt(i));
        }
        return sb.toString();
    }

    private static String translateDigits(String asciiDigits, int zeroCp) {
        if (zeroCp == '0') {
            return asciiDigits;
        }
        StringBuilder sb = new StringBuilder(asciiDigits.length() * 2);
        for (int i = 0; i < asciiDigits.length(); i++) {
            char ch = asciiDigits.charAt(i);
            if (ch >= '0' && ch <= '9') {
                sb.appendCodePoint(zeroCp + (ch - '0'));
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }
}
