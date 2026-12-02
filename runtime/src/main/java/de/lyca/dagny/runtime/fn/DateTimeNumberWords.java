// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

/**
 * Number-to-words, ordinal suffix, alphabetic, and Roman numeral formatters
 * used by {@link DateTimePictureFormatter}.
 */
final class DateTimeNumberWords {

    private static final String[] UNITS = {
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"
    };
    private static final String[] TENS = {
            "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"
    };
    private static final String[] ORDINAL_UNITS = {
            "zeroth", "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth",
            "tenth", "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth", "eighteenth", "nineteenth"
    };
    private static final String[] ORDINAL_TENS = {
            "", "", "twentieth", "thirtieth", "fortieth", "fiftieth", "sixtieth", "seventieth", "eightieth", "ninetieth"
    };
    private static final int[] ROMAN_VALUES = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
    private static final String[] ROMAN_SYMBOLS = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};

    private DateTimeNumberWords() {}

    static String padNonDecimal(String value, int minWidth) {
        if (minWidth > 0 && value.length() < minWidth) {
            return value + " ".repeat(minWidth - value.length());
        }
        return value;
    }

    static String getOrdinalSuffix(int val) {
        int rem100 = Math.abs(val) % 100;
        if (rem100 >= 11 && rem100 <= 13) {
            return "th";
        }
        return switch (Math.abs(val) % 10) {
            case 1 -> "st";
            case 2 -> "nd";
            case 3 -> "rd";
            default -> "th";
        };
    }

    static String toAlpha(int n, boolean lower) {
        if (n <= 0) {
            return "0";
        }
        StringBuilder sb = new StringBuilder();
        while (n > 0) {
            n--;
            sb.append((char) ('A' + (n % 26)));
            n /= 26;
        }
        String s = sb.reverse().toString();
        return lower ? s.toLowerCase() : s;
    }

    static String toRomanNumeral(int n) {
        if (n <= 0 || n > 3999) {
            return String.valueOf(n);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ROMAN_VALUES.length; i++) {
            while (n >= ROMAN_VALUES[i]) {
                sb.append(ROMAN_SYMBOLS[i]);
                n -= ROMAN_VALUES[i];
            }
        }
        return sb.toString();
    }

    static String toEnglishWords(int n, boolean ordinal, String caseMode) {
        if (n == 0) {
            return applyCase(ordinal ? "zeroth" : "zero", caseMode);
        }
        StringBuilder sb = new StringBuilder();
        int thousands = n / 1000;
        int rem = n % 1000;
        int hundreds = rem / 100;
        int rem2 = rem % 100;

        if (thousands > 0) {
            sb.append(UNITS[thousands]).append(" thousand");
            if (hundreds == 0 && rem2 == 0 && ordinal) {
                sb.setLength(sb.length() - 8);
                sb.append("thousandth");
            }
        }
        if (hundreds > 0) {
            if (thousands > 0) {
                sb.append(" ");
            }
            sb.append(UNITS[hundreds]).append(" hundred");
            if (rem2 == 0 && ordinal) {
                sb.setLength(sb.length() - 7);
                sb.append("hundredth");
            }
        }
        if (rem2 > 0) {
            if (thousands > 0 || hundreds > 0) {
                sb.append(" and ");
            }
            if (rem2 < 20) {
                sb.append(ordinal ? ORDINAL_UNITS[rem2] : UNITS[rem2]);
            } else {
                int t = rem2 / 10;
                int o = rem2 % 10;
                if (o == 0) {
                    sb.append(ordinal ? ORDINAL_TENS[t] : TENS[t]);
                } else {
                    sb.append(TENS[t]).append(" ").append(ordinal ? ORDINAL_UNITS[o] : UNITS[o]);
                }
            }
        }
        return applyCase(sb.toString(), caseMode);
    }

    private static String applyCase(String words, String caseMode) {
        if (caseMode == null || caseMode.isEmpty()) {
            return words;
        }
        if (caseMode.startsWith("Ww") || caseMode.startsWith("Nn")) {
            String[] parts = words.split(" ");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) {
                    sb.append(" ");
                }
                String p = parts[i];
                if (p.isEmpty()) {
                    continue;
                }
                if ("and".equalsIgnoreCase(p) && i > 0) {
                    sb.append("and");
                } else {
                    sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1).toLowerCase());
                }
            }
            return sb.toString();
        } else if (caseMode.startsWith("W") || caseMode.startsWith("N")) {
            return words.toUpperCase();
        }
        return words.toLowerCase();
    }
}
