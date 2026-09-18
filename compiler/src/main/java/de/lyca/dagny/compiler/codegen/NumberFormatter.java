package de.lyca.dagny.compiler.codegen;

import java.util.ArrayList;
import java.util.List;

/**
 * Formats lists of numbers for {@code <xsl:number>} according to XSLT 3.0 specification §13.
 */
public final class NumberFormatter {

    private static final int[] ROMAN_VALUES = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
    private static final String[] ROMAN_LITERALS = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};

    private NumberFormatter() {}

    public static String formatNumbers(List<Long> numbers, String format, String startAt, String groupingSep, String groupingSize) {
        if (numbers == null || numbers.isEmpty()) {
            return "";
        }
        List<Long> adjusted = new ArrayList<>(numbers);
        if (startAt != null && !startAt.isBlank()) {
            String[] parts = startAt.trim().split("\\s+");
            List<Long> startAts = new ArrayList<>();
            for (String p : parts) {
                try {
                    startAts.add(Long.parseLong(p));
                } catch (NumberFormatException ignored) {}
            }
            if (!startAts.isEmpty()) {
                for (int i = 0; i < adjusted.size(); i++) {
                    long st = (i < startAts.size()) ? startAts.get(i) : startAts.get(startAts.size() - 1);
                    adjusted.set(i, adjusted.get(i) + (st - 1));
                }
            }
        }

        String fmt = (format != null && !format.isEmpty()) ? format : "1";
        List<String> formatTokens = new ArrayList<>();
        List<String> separators = new ArrayList<>();
        String leadingSep = "";
        String trailingSep = "";

        int len = fmt.length();
        int firstAlpha = -1;
        for (int i = 0; i < len; i++) {
            if (Character.isLetterOrDigit(fmt.charAt(i))) {
                firstAlpha = i;
                break;
            }
        }
        if (firstAlpha == -1) {
            formatTokens.add("1");
        } else {
            leadingSep = fmt.substring(0, firstAlpha);
            int idx = firstAlpha;
            while (idx < len) {
                int tokenStart = idx;
                while (idx < len && Character.isLetterOrDigit(fmt.charAt(idx))) {
                    idx++;
                }
                formatTokens.add(fmt.substring(tokenStart, idx));

                int sepStart = idx;
                while (idx < len && !Character.isLetterOrDigit(fmt.charAt(idx))) {
                    idx++;
                }
                if (idx < len) {
                    separators.add(fmt.substring(sepStart, idx));
                } else if (sepStart < len) {
                    trailingSep = fmt.substring(sepStart, len);
                }
            }
        }

        StringBuilder out = new StringBuilder();
        out.append(leadingSep);
        for (int i = 0; i < adjusted.size(); i++) {
            if (i > 0) {
                String sep = ".";
                if (!separators.isEmpty()) {
                    sep = (i - 1 < separators.size()) ? separators.get(i - 1) : (!trailingSep.isEmpty() ? trailingSep : separators.get(separators.size() - 1));
                } else if (!trailingSep.isEmpty()) {
                    sep = trailingSep;
                }
                out.append(sep);
            }
            String tok = "1";
            if (!formatTokens.isEmpty()) {
                tok = (i < formatTokens.size()) ? formatTokens.get(i) : formatTokens.get(formatTokens.size() - 1);
            }
            out.append(formatSingle(adjusted.get(i), tok, groupingSep, groupingSize));
        }
        out.append(trailingSep);
        return out.toString();
    }

    private static String formatSingle(long val, String tok, String groupingSep, String groupingSize) {
        if (tok.isEmpty()) return String.valueOf(val);
        char c = tok.charAt(0);
        if (c == 'a') {
            return toAlphabetic(val, false);
        } else if (c == 'A') {
            return toAlphabetic(val, true);
        } else if (c == 'i') {
            return toRoman(val, false);
        } else if (c == 'I') {
            return toRoman(val, true);
        } else {
            return toDecimal(val, tok, groupingSep, groupingSize);
        }
    }

    public static String toRoman(long n, boolean upper) {
        if (n < 1 || n > 4999) return String.valueOf(n);
        StringBuilder sb = new StringBuilder();
        int val = (int) n;
        for (int i = 0; i < ROMAN_VALUES.length; i++) {
            while (val >= ROMAN_VALUES[i]) {
                sb.append(ROMAN_LITERALS[i]);
                val -= ROMAN_VALUES[i];
            }
        }
        String s = sb.toString();
        return upper ? s : s.toLowerCase();
    }

    public static String toAlphabetic(long n, boolean upper) {
        if (n <= 0) return String.valueOf(n);
        StringBuilder sb = new StringBuilder();
        char base = upper ? 'A' : 'a';
        long val = n;
        while (val > 0) {
            long rem = (val - 1) % 26;
            sb.append((char) (base + rem));
            val = (val - 1) / 26;
        }
        return sb.reverse().toString();
    }

    public static String toDecimal(long n, String token, String groupingSep, String groupingSizeStr) {
        boolean negative = n < 0;
        long abs = Math.abs(n);
        String s = String.valueOf(abs);
        int minDigits = token.length();
        if (s.length() < minDigits) {
            s = "0".repeat(minDigits - s.length()) + s;
        }
        if (groupingSep != null && !groupingSep.isEmpty() && groupingSizeStr != null && !groupingSizeStr.isEmpty()) {
            try {
                int size = Integer.parseInt(groupingSizeStr.trim());
                if (size > 0 && s.length() > size) {
                    StringBuilder grouped = new StringBuilder();
                    int count = 0;
                    for (int i = s.length() - 1; i >= 0; i--) {
                        if (count > 0 && count % size == 0) {
                            grouped.insert(0, groupingSep);
                        }
                        grouped.insert(0, s.charAt(i));
                        count++;
                    }
                    s = grouped.toString();
                }
            } catch (NumberFormatException ignored) {}
        }
        return negative ? "-" + s : s;
    }
}
