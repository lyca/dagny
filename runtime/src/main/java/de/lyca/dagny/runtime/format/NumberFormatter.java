// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.format;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * Formats lists of numbers for {@code <xsl:number>} according to XSLT 3.0 specification §13.
 */
public final class NumberFormatter {

    private static final int[] ROMAN_VALUES = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
    private static final String[] ROMAN_LITERALS = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};

    private static final String[] EN_UNITS = {
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"
    };
    private static final String[] EN_ORDINAL_UNITS = {
            "zeroth", "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth",
            "tenth", "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth", "eighteenth", "nineteenth"
    };
    private static final String[] EN_TENS = {
            "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"
    };
    private static final String[] EN_ORDINAL_TENS = {
            "", "", "twentieth", "thirtieth", "fortieth", "fiftieth", "sixtieth", "seventieth", "eightieth", "ninetieth"
    };

    private static final String[] DE_UNITS = {
            "", "ein", "zwei", "drei", "vier", "fünf", "sechs", "sieben", "acht", "neun"
    };
    private static final String[] DE_TEENS = {
            "zehn", "elf", "zwölf", "dreizehn", "vierzehn", "fünfzehn", "sechzehn", "siebzehn", "achtzehn", "neunzehn"
    };
    private static final String[] DE_TENS = {
            "", "", "zwanzig", "dreißig", "vierzig", "fünfzig", "sechzig", "siebzig", "achtzig", "neunzig"
    };

    private static final String[] IT_ORD_MASC = {
            "primo", "secondo", "terzo", "quarto", "quinto", "sesto", "settimo", "ottavo", "nono", "decimo"
    };
    private static final String[] IT_ORD_FEM = {
            "prima", "seconda", "terza", "quarta", "quinta", "sesta", "settima", "ottava", "nona", "decima"
    };

    private NumberFormatter() {}

    public static String formatNumbers(List<BigInteger> numbers, String format, String startAt,
                                       String lang, String letterValue, String ordinal,
                                       String groupingSep, String groupingSize) {
        String fmt = (format != null && !format.isEmpty()) ? format : "1";
        List<String> formatTokens = new ArrayList<>();
        List<String> separators = new ArrayList<>();
        String leadingSep = "";
        String trailingSep = "";

        int len = fmt.length();
        int firstAlpha = -1;
        for (int i = 0; i < len; i++) {
            if (isTokenChar(fmt.charAt(i))) {
                firstAlpha = i;
                break;
            }
        }
        if (firstAlpha == -1) {
            leadingSep = fmt;
            trailingSep = fmt;
            formatTokens.add("1");
        } else {
            leadingSep = fmt.substring(0, firstAlpha);
            int idx = firstAlpha;
            while (idx < len) {
                int tokenStart = idx;
                while (idx < len && isTokenChar(fmt.charAt(idx))) {
                    idx++;
                }
                formatTokens.add(fmt.substring(tokenStart, idx));

                int sepStart = idx;
                while (idx < len && !isTokenChar(fmt.charAt(idx))) {
                    idx++;
                }
                if (idx < len) {
                    separators.add(fmt.substring(sepStart, idx));
                } else if (sepStart < len) {
                    trailingSep = fmt.substring(sepStart, len);
                }
            }
        }

        if (numbers == null || numbers.isEmpty()) {
            return leadingSep + trailingSep;
        }

        List<BigInteger> adjusted = new ArrayList<>(numbers);
        if (startAt != null && !startAt.isBlank()) {
            String[] parts = startAt.trim().split("\\s+");
            List<BigInteger> startAts = new ArrayList<>();
            for (String p : parts) {
                try {
                    startAts.add(new BigInteger(p));
                } catch (NumberFormatException ignored) {}
            }
            if (!startAts.isEmpty()) {
                for (int i = 0; i < adjusted.size(); i++) {
                    BigInteger st = (i < startAts.size()) ? startAts.get(i) : startAts.get(startAts.size() - 1);
                    adjusted.set(i, adjusted.get(i).add(st).subtract(BigInteger.ONE));
                }
            }
        }

        StringBuilder out = new StringBuilder();
        out.append(leadingSep);
        for (int i = 0; i < adjusted.size(); i++) {
            if (i > 0) {
                String sep = ".";
                if (!separators.isEmpty()) {
                    sep = (i - 1 < separators.size()) ? separators.get(i - 1) : separators.get(separators.size() - 1);
                }
                out.append(sep);
            }
            String tok = "1";
            if (!formatTokens.isEmpty()) {
                tok = (i < formatTokens.size()) ? formatTokens.get(i) : formatTokens.get(formatTokens.size() - 1);
            }
            out.append(formatSingle(adjusted.get(i), tok, lang, letterValue, ordinal, groupingSep, groupingSize));
        }
        out.append(trailingSep);
        return out.toString();
    }

    private static boolean isTokenChar(char ch) {
        if (Character.isLetterOrDigit(ch)) {
            return true;
        }
        int type = Character.getType(ch);
        return type == Character.OTHER_NUMBER || type == Character.LETTER_NUMBER;
    }

    private static String formatSingle(BigInteger val, String tok, String lang, String letterValue,
                                       String ordinal, String groupingSep, String groupingSize) {
        if (tok.isEmpty()) return val.toString();
        if ("w".equals(tok) || "W".equals(tok) || "Ww".equals(tok)) {
            return formatWords(val, tok, lang, ordinal);
        }
        char c = tok.charAt(0);
        if (c == '\u2460') {
            int n = val.intValue();
            if (n >= 1 && n <= 20) return String.valueOf((char) ('\u2460' + n - 1));
            return val.toString();
        } else if (c == '\u2474') {
            int n = val.intValue();
            if (n >= 1 && n <= 20) return String.valueOf((char) ('\u2474' + n - 1));
            return val.toString();
        } else if (c == '\u2488') {
            int n = val.intValue();
            if (n >= 1 && n <= 20) return String.valueOf((char) ('\u2488' + n - 1));
            return val.toString();
        } else if (c == 'a') {
            return toAlphabetic(val.longValue(), false);
        } else if (c == 'A') {
            return toAlphabetic(val.longValue(), true);
        } else if (c == 'i') {
            return toRoman(val.longValue(), false);
        } else if (c == 'I') {
            return toRoman(val.longValue(), true);
        } else {
            return toDecimal(val, tok, lang, ordinal, groupingSep, groupingSize);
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

    public static String toDecimal(BigInteger val, String token, String lang, String ordinal,
                                   String groupingSep, String groupingSizeStr) {
        boolean negative = val.signum() < 0;
        BigInteger abs = val.abs();
        String s = abs.toString();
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

        // Map ASCII digits '0'-'9' to Unicode zero-digit if token starts with a non-ASCII digit
        char firstChar = token.charAt(0);
        int zeroDigit = firstChar - Character.digit(firstChar, 10);
        if (zeroDigit != '0') {
            StringBuilder ub = new StringBuilder();
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                if (ch >= '0' && ch <= '9') {
                    ub.append((char) (zeroDigit + (ch - '0')));
                } else {
                    ub.append(ch);
                }
            }
            s = ub.toString();
        }

        String res = negative ? "-" + s : s;
        if (ordinal != null && !ordinal.isEmpty()) {
            if (lang == null || "en".equalsIgnoreCase(lang) || "yes".equalsIgnoreCase(ordinal)) {
                BigInteger mod100 = abs.remainder(BigInteger.valueOf(100));
                BigInteger mod10 = abs.remainder(BigInteger.TEN);
                String suffix = "th";
                if (mod100.compareTo(BigInteger.valueOf(11)) >= 0 && mod100.compareTo(BigInteger.valueOf(13)) <= 0) {
                    suffix = "th";
                } else if (mod10.equals(BigInteger.ONE)) {
                    suffix = "st";
                } else if (mod10.equals(BigInteger.valueOf(2))) {
                    suffix = "nd";
                } else if (mod10.equals(BigInteger.valueOf(3))) {
                    suffix = "rd";
                }
                res = res + suffix;
            }
        }
        return res;
    }

    public static String formatWords(BigInteger val, String tok, String lang, String ordinal) {
        if (lang != null && "it".equalsIgnoreCase(lang)) {
            if (ordinal != null && !ordinal.isEmpty()) {
                int v = val.intValue();
                if (v >= 1 && v <= 10) {
                    boolean fem = ordinal.contains("feminine") || ordinal.endsWith("-a");
                    String res = fem ? IT_ORD_FEM[v - 1] : IT_ORD_MASC[v - 1];
                    return applyCase(res, tok);
                }
            }
        }
        if (lang != null && "de".equalsIgnoreCase(lang)) {
            String words = formatGermanWords(val, ordinal);
            return applyCase(words, tok);
        }
        // Default to English
        boolean isOrdinal = ordinal != null && ("yes".equalsIgnoreCase(ordinal) || ordinal.startsWith("%spellout-ordinal"));
        String words = isOrdinal ? formatEnglishOrdinal(val) : formatEnglishCardinal(val);
        return applyCase(words, tok);
    }

    public static String applyCase(String text, String tok) {
        if ("W".equals(tok)) return text.toUpperCase();
        if ("Ww".equals(tok)) {
            char[] chars = text.toCharArray();
            boolean capNext = true;
            for (int i = 0; i < chars.length; i++) {
                if (Character.isLetter(chars[i])) {
                    if (capNext) {
                        chars[i] = Character.toUpperCase(chars[i]);
                        capNext = false;
                    } else {
                        chars[i] = Character.toLowerCase(chars[i]);
                    }
                } else {
                    capNext = true;
                }
            }
            return new String(chars);
        }
        return text.toLowerCase();
    }

    private static String formatEnglishCardinal(BigInteger val) {
        if (val.signum() < 0) {
            return "minus " + formatEnglishCardinal(val.negate());
        }
        if (val.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            return val.toString();
        }
        long n = val.longValue();
        if (n < 20) {
            return EN_UNITS[(int) n];
        }
        if (n < 100) {
            int tens = (int) (n / 10);
            int rem = (int) (n % 10);
            return rem == 0 ? EN_TENS[tens] : EN_TENS[tens] + "-" + EN_UNITS[rem];
        }
        if (n < 1000) {
            int h = (int) (n / 100);
            long rem = n % 100;
            return rem == 0 ? EN_UNITS[h] + " hundred" : EN_UNITS[h] + " hundred " + formatEnglishCardinal(BigInteger.valueOf(rem));
        }
        if (n < 1_000_000) {
            long k = n / 1000;
            long rem = n % 1000;
            return rem == 0 ? formatEnglishCardinal(BigInteger.valueOf(k)) + " thousand"
                    : formatEnglishCardinal(BigInteger.valueOf(k)) + " thousand " + formatEnglishCardinal(BigInteger.valueOf(rem));
        }
        if (n < 1_000_000_000L) {
            long m = n / 1_000_000;
            long rem = n % 1_000_000;
            return rem == 0 ? formatEnglishCardinal(BigInteger.valueOf(m)) + " million"
                    : formatEnglishCardinal(BigInteger.valueOf(m)) + " million " + formatEnglishCardinal(BigInteger.valueOf(rem));
        }
        long b = n / 1_000_000_000L;
        long rem = n % 1_000_000_000L;
        return rem == 0 ? formatEnglishCardinal(BigInteger.valueOf(b)) + " billion"
                : formatEnglishCardinal(BigInteger.valueOf(b)) + " billion " + formatEnglishCardinal(BigInteger.valueOf(rem));
    }

    private static String formatEnglishOrdinal(BigInteger val) {
        if (val.signum() < 0) {
            return "minus " + formatEnglishOrdinal(val.negate());
        }
        if (val.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            return val.toString();
        }
        long n = val.longValue();
        if (n < 20) {
            return EN_ORDINAL_UNITS[(int) n];
        }
        if (n < 100) {
            int tens = (int) (n / 10);
            int rem = (int) (n % 10);
            return rem == 0 ? EN_ORDINAL_TENS[tens] : EN_TENS[tens] + "-" + EN_ORDINAL_UNITS[rem];
        }
        if (n < 1000) {
            int h = (int) (n / 100);
            long rem = n % 100;
            return rem == 0 ? EN_UNITS[h] + " hundredth" : EN_UNITS[h] + " hundred " + formatEnglishOrdinal(BigInteger.valueOf(rem));
        }
        if (n < 1_000_000) {
            long k = n / 1000;
            long rem = n % 1000;
            return rem == 0 ? formatEnglishCardinal(BigInteger.valueOf(k)) + " thousandth"
                    : formatEnglishCardinal(BigInteger.valueOf(k)) + " thousand " + formatEnglishOrdinal(BigInteger.valueOf(rem));
        }
        if (n < 1_000_000_000L) {
            long m = n / 1_000_000;
            long rem = n % 1_000_000;
            return rem == 0 ? formatEnglishCardinal(BigInteger.valueOf(m)) + " millionth"
                    : formatEnglishCardinal(BigInteger.valueOf(m)) + " million " + formatEnglishOrdinal(BigInteger.valueOf(rem));
        }
        long b = n / 1_000_000_000L;
        long rem = n % 1_000_000_000L;
        return rem == 0 ? formatEnglishCardinal(BigInteger.valueOf(b)) + " billionth"
                : formatEnglishCardinal(BigInteger.valueOf(b)) + " billion " + formatEnglishOrdinal(BigInteger.valueOf(rem));
    }

    private static String formatGermanWords(BigInteger val, String ordinal) {
        if (ordinal != null && !ordinal.isEmpty()) {
            String suffix = "e";
            if (ordinal.startsWith("-")) {
                suffix = ordinal.substring(1);
            } else if ("yes".equalsIgnoreCase(ordinal) || "%spellout-ordinal".equalsIgnoreCase(ordinal)) {
                suffix = "e";
            }
            return formatGermanOrdinal(val.longValue(), suffix);
        } else {
            return formatGermanCardinal(val.longValue(), true);
        }
    }

    private static String formatGermanCardinal(long n, boolean standalone) {
        if (n == 0) return "null";
        if (n < 0) return "minus " + formatGermanCardinal(-n, standalone);
        if (n == 1) return standalone ? "eins" : "ein";
        if (n < 10) return DE_UNITS[(int) n];
        if (n < 20) return DE_TEENS[(int) (n - 10)];
        if (n < 100) {
            int tens = (int) (n / 10);
            int rem = (int) (n % 10);
            if (rem == 0) return DE_TENS[tens];
            return DE_UNITS[rem] + "und" + DE_TENS[tens];
        }
        if (n < 1000) {
            int h = (int) (n / 100);
            long rem = n % 100;
            String prefix = (h == 1 ? "einhundert" : DE_UNITS[h] + "hundert");
            if (rem == 0) return prefix;
            return prefix + formatGermanCardinal(rem, standalone);
        }
        if (n < 1_000_000) {
            long k = n / 1000;
            long rem = n % 1000;
            String prefix = (k == 1 ? "eintausend" : formatGermanCardinal(k, false) + "tausend");
            if (rem == 0) return prefix;
            return prefix + formatGermanCardinal(rem, standalone);
        }
        long m = n / 1_000_000;
        long rem = n % 1_000_000;
        String prefix = (m == 1 ? "eine Million " : formatGermanCardinal(m, false) + " Millionen ");
        if (rem == 0) return prefix.trim();
        return prefix + formatGermanCardinal(rem, standalone);
    }

    private static String formatGermanOrdinal(long n, String suffix) {
        if (n <= 0) return String.valueOf(n);
        if (n == 1) return "erst" + suffix;
        if (n == 2) return "zweit" + suffix;
        if (n == 3) return "dritt" + suffix;
        if (n == 4) return "viert" + suffix;
        if (n == 5) return "fünft" + suffix;
        if (n == 6) return "sechst" + suffix;
        if (n == 7) return "siebt" + suffix;
        if (n == 8) return "acht" + suffix;
        if (n == 9) return "neunt" + suffix;
        if (n == 10) return "zehnt" + suffix;
        if (n == 11) return "elft" + suffix;
        if (n == 12) return "zwölft" + suffix;
        if (n < 20) return DE_TEENS[(int) (n - 10)] + "t" + suffix;
        if (n < 100) {
            int tens = (int) (n / 10);
            int rem = (int) (n % 10);
            if (rem == 0) return DE_TENS[tens] + "st" + suffix;
            return DE_UNITS[rem] + "und" + DE_TENS[tens] + "st" + suffix;
        }
        if (n < 1000) {
            int h = (int) (n / 100);
            long rem = n % 100;
            String prefix = (h == 1 ? "einhundert" : DE_UNITS[h] + "hundert");
            if (rem == 0) return prefix + "st" + suffix;
            return prefix + formatGermanOrdinal(rem, suffix);
        }
        if (n < 1_000_000) {
            long k = n / 1000;
            long rem = n % 1000;
            String prefix = (k == 1 ? "eintausend" : formatGermanCardinal(k, false) + "tausend");
            if (rem == 0) return prefix + "st" + suffix;
            return prefix + formatGermanOrdinal(rem, suffix);
        }
        long m = n / 1_000_000;
        long rem = n % 1_000_000;
        String prefix = (m == 1 ? "eine Million " : formatGermanCardinal(m, false) + " Millionen ");
        if (rem == 0) return (m == 1 ? "eine Millionst" : formatGermanCardinal(m, false) + " Millionst") + suffix;
        return prefix + formatGermanOrdinal(rem, suffix);
    }
}
