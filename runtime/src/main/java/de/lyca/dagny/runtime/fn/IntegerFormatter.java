// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.format.NumberFormatter;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Implements XPath 3.1 {@code fn:format-integer($value as xs:integer?, $picture as xs:string[, $lang as xs:string?]) as xs:string}
 * according to XPath and XQuery Functions and Operators 3.1 §4.6.1.
 */
public final class IntegerFormatter {

    private static final Pattern MODIFIER_PATTERN = Pattern.compile("^(?:([co])(?:\\(([^()]*)\\))?([at])?|([at]))$");
    private static final Pattern RADIX_PATTERN = Pattern.compile("^([0-9]+)\\^(.*)$");
    private static final Pattern LANG_PATTERN = Pattern.compile("^[A-Za-z]{1,8}(?:-[A-Za-z0-9]{1,8})*$");

    private static final char[] GREEK_UPPER = "ΑΒΓΔΕΖΗΘΙΚΛΜΝΞΟΠΡΣΤΥΦΧΨΩ".toCharArray();
    private static final char[] GREEK_LOWER = "αβγδεζηθικλμνξοπρστυφχψω".toCharArray();
    private static final char[] KANJI_DIGITS = "〇一二三四五六七八九".toCharArray();

    private IntegerFormatter() {}

    public static Sequence formatInteger(Sequence valueSeq, Sequence pictureSeq, Sequence langSeq) {
        String picture = extractPicture(pictureSeq);
        String lang = extractLanguage(langSeq);

        if (valueSeq == null || valueSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        if (valueSeq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "First argument of fn:format-integer() cannot contain more than one item");
        }
        BigInteger value = extractInteger(valueSeq.head());
        return StringValue.of(format(value, picture, lang));
    }

    public static String format(BigInteger value, String picture, String lang) {
        if (picture == null || picture.isEmpty()) {
            throw new XsltDynamicError("FODF1310", "Picture string in fn:format-integer() must not be empty");
        }

        String primary = picture;
        boolean ordinal = false;
        String modifierArg = null;
        int lastSemi = picture.lastIndexOf(';');
        if (lastSemi >= 0) {
            primary = picture.substring(0, lastSemi);
            String mod = picture.substring(lastSemi + 1);
            if (!mod.isEmpty()) {
                Matcher mm = MODIFIER_PATTERN.matcher(mod);
                if (!mm.matches()) {
                    throw new XsltDynamicError("FODF1310", "Invalid format modifier in fn:format-integer(): '" + mod + "'");
                }
                if ("o".equals(mm.group(1))) {
                    ordinal = true;
                    modifierArg = mm.group(2);
                }
            }
        }

        if (primary.isEmpty()) {
            throw new XsltDynamicError("FODF1310", "Primary format token in fn:format-integer() must not be empty");
        }

        Matcher rm = RADIX_PATTERN.matcher(primary);
        if (rm.matches()) {
            int radix = Integer.parseInt(rm.group(1));
            if (radix < 2 || radix > 36) {
                throw new XsltDynamicError("FODF1310", "Invalid radix in fn:format-integer(): " + radix);
            }
            return formatRadix(value, radix, rm.group(2));
        }

        if (containsDecimalDigit(primary)) {
            String formatted = formatDecimalPattern(value, primary);
            return ordinal ? appendNumericOrdinal(formatted, value, lang) : formatted;
        }

        return formatPrimarySequence(value, primary, ordinal, modifierArg, lang);
    }

    private static String formatRadix(BigInteger value, int radix, String token) {
        if (token.isEmpty()) {
            throw new XsltDynamicError("FODF1310", "Missing format token after radix prefix");
        }
        boolean negative = value.signum() < 0;
        BigInteger abs = value.abs();
        String raw = abs.toString(radix);
        if ("A".equals(token)) {
            return (negative ? "-" : "") + raw.toUpperCase(Locale.ROOT);
        }
        if ("a".equals(token)) {
            return (negative ? "-" : "") + raw.toLowerCase(Locale.ROOT);
        }
        String res = applyRadixPattern(raw, token);
        return negative ? "-" + res : res;
    }

    private static String applyRadixPattern(String rawDigits, String token) {
        int[] cps = token.codePoints().toArray();
        boolean seenDigit = false;
        int minDigits = 0;
        List<Integer> sepPositions = new ArrayList<>();
        List<Integer> sepChars = new ArrayList<>();
        int digitsFromRight = 0;

        for (int i = cps.length - 1; i >= 0; i--) {
            int cp = cps[i];
            if (cp == '#') {
                seenDigit = true;
                digitsFromRight++;
            } else if (Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER) {
                if (seenDigit) {
                    throw new XsltDynamicError("FODF1310", "Optional digit '#' cannot appear after mandatory digit");
                }
                minDigits++;
                digitsFromRight++;
            } else {
                if (i == 0 || i == cps.length - 1 || !isDigitOrHash(cps[i - 1])) {
                    throw new XsltDynamicError("FODF1310", "Invalid grouping separator in radix pattern: " + token);
                }
                sepPositions.add(digitsFromRight);
                sepChars.add(cp);
            }
        }
        if (minDigits == 0) {
            minDigits = 1;
        }
        return applySeparatorsAndSign(rawDigits, false, minDigits, '0', sepPositions, sepChars, cps);
    }

    private static boolean containsDecimalDigit(String s) {
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    private static String formatDecimalPattern(BigInteger value, String pattern) {
        int[] cps = pattern.codePoints().toArray();
        int zeroDigit = -1;
        boolean seenMandatory = false;
        int minDigits = 0;

        for (int i = 0; i < cps.length; i++) {
            int cp = cps[i];
            if (cp == '#') {
                if (seenMandatory) {
                    throw new XsltDynamicError("FODF1310", "Optional digit '#' cannot follow mandatory digit in '" + pattern + "'");
                }
            } else if (Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER) {
                seenMandatory = true;
                int familyZero = cp - Character.getNumericValue(cp);
                if (zeroDigit == -1) {
                    zeroDigit = familyZero;
                } else if (zeroDigit != familyZero) {
                    throw new XsltDynamicError("FODF1310", "Mixed decimal digit families in '" + pattern + "'");
                }
                minDigits++;
            } else {
                if (i == 0 || i == cps.length - 1) {
                    throw new XsltDynamicError("FODF1310", "Leading or trailing grouping separator in '" + pattern + "'");
                }
                int prev = cps[i - 1];
                int next = cps[i + 1];
                if (!isDigitOrHash(prev) || !isDigitOrHash(next)) {
                    throw new XsltDynamicError("FODF1310", "Consecutive grouping separators in '" + pattern + "'");
                }
            }
        }

        List<Integer> sepPositions = new ArrayList<>();
        List<Integer> sepChars = new ArrayList<>();
        int digitsFromRight = 0;
        for (int i = cps.length - 1; i >= 0; i--) {
            int cp = cps[i];
            if (cp == '#' || Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER) {
                digitsFromRight++;
            } else {
                sepPositions.add(digitsFromRight);
                sepChars.add(cp);
            }
        }

        boolean negative = value.signum() < 0;
        String rawDigits = value.abs().toString();
        return applySeparatorsAndSign(rawDigits, negative, minDigits, zeroDigit, sepPositions, sepChars, cps);
    }

    private static boolean isDigitOrHash(int cp) {
        return cp == '#' || Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER;
    }

    private static String applySeparatorsAndSign(
            String rawDigits, boolean negative, int minDigits, int zeroDigit,
            List<Integer> sepPositions, List<Integer> sepChars, int[] patternCps) {
        String padded = rawDigits.length() < minDigits
                ? "0".repeat(minDigits - rawDigits.length()) + rawDigits
                : rawDigits;

        boolean regular = isRegularGrouping(sepPositions, sepChars, patternCps);
        StringBuilder sb = new StringBuilder();
        if (negative) {
            sb.append('-');
        }

        int len = padded.length();
        if (regular) {
            int period = sepPositions.get(0);
            int sepCp = sepChars.get(0);
            for (int i = 0; i < len; i++) {
                int posFromRight = len - i;
                if (i > 0 && posFromRight % period == 0) {
                    sb.appendCodePoint(sepCp);
                }
                appendMappedDigit(sb, padded.charAt(i), zeroDigit);
            }
        } else {
            for (int i = 0; i < len; i++) {
                int posFromRight = len - i;
                int sepCp = findSeparatorAt(sepPositions, sepChars, posFromRight);
                if (sepCp != -1) {
                    sb.appendCodePoint(sepCp);
                }
                appendMappedDigit(sb, padded.charAt(i), zeroDigit);
            }
        }
        return sb.toString();
    }

    private static boolean isRegularGrouping(List<Integer> sepPositions, List<Integer> sepChars, int[] patternCps) {
        if (sepPositions.isEmpty()) {
            return false;
        }
        int period = sepPositions.get(0);
        if (period <= 0) {
            return false;
        }
        int sepCp = sepChars.get(0);
        for (int i = 0; i < sepPositions.size(); i++) {
            if (sepChars.get(i) != sepCp || sepPositions.get(i) != (i + 1) * period) {
                return false;
            }
        }
        int leftDigits = 0;
        for (int cp : patternCps) {
            if (cp == sepCp) {
                break;
            }
            if (isDigitOrHash(cp)) {
                leftDigits++;
            }
        }
        return leftDigits <= period;
    }

    private static int findSeparatorAt(List<Integer> sepPositions, List<Integer> sepChars, int pos) {
        for (int i = 0; i < sepPositions.size(); i++) {
            if (sepPositions.get(i) == pos) {
                return sepChars.get(i);
            }
        }
        return -1;
    }

    private static void appendMappedDigit(StringBuilder sb, char ch, int zeroDigit) {
        if (ch >= '0' && ch <= '9' && zeroDigit != '0') {
            sb.appendCodePoint(zeroDigit + (ch - '0'));
        } else {
            sb.append(ch);
        }
    }

    private static String formatPrimarySequence(
            BigInteger value, String primary, boolean ordinal, String modifierArg, String lang) {
        boolean negative = value.signum() < 0;
        BigInteger abs = value.abs();

        switch (primary) {
            case "w", "W", "Ww" -> {
                String effLang = lang != null ? lang : "en";
                String words = formatLanguageWords(abs, primary, effLang, ordinal, modifierArg);
                return negative ? "-" + words : words;
            }
            case "a" -> {
                if (value.signum() == 0) return "0";
                return (negative ? "-" : "") + NumberFormatter.toAlphabetic(abs.longValue(), false);
            }
            case "A" -> {
                if (value.signum() == 0) return "0";
                return (negative ? "-" : "") + NumberFormatter.toAlphabetic(abs.longValue(), true);
            }
            case "i" -> {
                if (value.signum() == 0) return "0";
                return (negative ? "-" : "") + NumberFormatter.toRoman(abs.longValue(), false);
            }
            case "I" -> {
                if (value.signum() == 0) return "0";
                return (negative ? "-" : "") + NumberFormatter.toRoman(abs.longValue(), true);
            }
            case "\u2460", "\u2474", "\u2488" -> {
                char base = primary.charAt(0);
                if (abs.compareTo(BigInteger.ONE) >= 0 && abs.compareTo(BigInteger.valueOf(20)) <= 0) {
                    return (negative ? "-" : "") + (char) (base + abs.intValue() - 1);
                }
                return value.toString();
            }
            case "\u0391" -> {
                if (value.signum() == 0) return "0";
                return (negative ? "-" : "") + toGreek(abs, GREEK_UPPER);
            }
            case "\u03B1" -> {
                if (value.signum() == 0) return "0";
                return (negative ? "-" : "") + toGreek(abs, GREEK_LOWER);
            }
            case "\u4E00" -> {
                return (negative ? "-" : "") + toKanji(abs);
            }
            default -> {
                // Fallback to "1" per F&O 3.1 §4.6.1
                String base = value.toString();
                return ordinal ? appendNumericOrdinal(base, value, lang) : base;
            }
        }
    }

    private static String formatLanguageWords(
            BigInteger abs, String tok, String lang, boolean ordinal, String modifierArg) {
        if ("fr".equalsIgnoreCase(lang) && ordinal) {
            return NumberFormatter.applyCase(formatFrenchOrdinal(abs), tok);
        }
        String ordFlag = ordinal ? (modifierArg != null && !modifierArg.isEmpty() ? modifierArg : "yes") : null;
        return NumberFormatter.formatWords(abs, tok, lang, ordFlag);
    }

    private static String formatFrenchOrdinal(BigInteger abs) {
        return switch (abs.compareTo(BigInteger.TEN) <= 0 ? abs.intValue() : -1) {
            case 1 -> "premier";
            case 2 -> "deuxi\u00E8me";
            case 3 -> "troisi\u00E8me";
            case 4 -> "quatri\u00E8me";
            case 5 -> "cinqui\u00E8me";
            case 6 -> "sixi\u00E8me";
            case 7 -> "septi\u00E8me";
            case 8 -> "huiti\u00E8me";
            case 9 -> "neuvi\u00E8me";
            case 10 -> "dixi\u00E8me";
            default -> abs + "e";
        };
    }

    private static String appendNumericOrdinal(String formatted, BigInteger value, String lang) {
        if (lang != null && !"en".equalsIgnoreCase(lang) && !lang.toLowerCase(Locale.ROOT).startsWith("en-")) {
            return formatted;
        }
        BigInteger abs = value.abs();
        long mod100 = abs.remainder(BigInteger.valueOf(100)).longValue();
        long mod10 = abs.remainder(BigInteger.TEN).longValue();
        String suffix = (mod100 >= 11 && mod100 <= 13) ? "th"
                : mod10 == 1 ? "st" : mod10 == 2 ? "nd" : mod10 == 3 ? "rd" : "th";
        return formatted + suffix;
    }

    private static String toGreek(BigInteger abs, char[] alphabet) {
        if (abs.signum() <= 0) {
            return abs.toString();
        }
        StringBuilder sb = new StringBuilder();
        BigInteger base = BigInteger.valueOf(alphabet.length);
        BigInteger val = abs;
        while (val.signum() > 0) {
            BigInteger[] qr = val.subtract(BigInteger.ONE).divideAndRemainder(base);
            sb.append(alphabet[qr[1].intValue()]);
            val = qr[0];
        }
        return sb.reverse().toString();
    }

    private static String toKanji(BigInteger abs) {
        if (abs.signum() == 0) {
            return "\u3007";
        }
        if (abs.compareTo(BigInteger.valueOf(1_0000_0000L)) >= 0) {
            return abs.toString();
        }
        long n = abs.longValue();
        StringBuilder sb = new StringBuilder();
        long man = n / 10000;
        long rem = n % 10000;
        if (man > 0) {
            sb.append(toKanjiUnder10000(man)).append('\u4E07');
        }
        if (rem > 0) {
            sb.append(toKanjiUnder10000(rem));
        }
        return sb.toString();
    }

    private static String toKanjiUnder10000(long n) {
        StringBuilder sb = new StringBuilder();
        int[] units = {1000, 100, 10, 1};
        char[] unitChars = {'\u5343', '\u767E', '\u5341', '\0'};
        for (int i = 0; i < units.length; i++) {
            int d = (int) (n / units[i]);
            n %= units[i];
            if (d > 0) {
                if (unitChars[i] == '\0' || d > 1) {
                    sb.append(KANJI_DIGITS[d]);
                }
                if (unitChars[i] != '\0') {
                    sb.append(unitChars[i]);
                }
            }
        }
        return sb.toString();
    }

    private static String extractPicture(Sequence seq) {
        if (seq == null || seq.isEmpty() || seq.size() > 1) throw new XsltTypeError("XPTY0004", "Picture argument of fn:format-integer() must be a single xs:string");
        return BuiltInFunctions.requireStringOrUntyped(seq);
    }

    private static String extractLanguage(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return null;
        }
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Language argument of fn:format-integer() cannot contain more than one item");
        }
        String raw = BuiltInFunctions.requireStringOrUntyped(seq).trim();
        if (!LANG_PATTERN.matcher(raw).matches()) {
            return null;
        }
        int dash = raw.indexOf('-');
        return dash > 0 ? raw.substring(0, dash) : raw;
    }

    private static BigInteger extractInteger(Item item) {
        if (item instanceof IntegerItem ii) return ii.asBigInteger();
        if (item instanceof UntypedAtomic || item instanceof XdmNode) {
            try {
                return new BigInteger(item.stringValue().trim());
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("FORG0001", "Cannot convert value to xs:integer: '" + item.stringValue() + "'", e);
            }
        }
        throw new XsltTypeError("XPTY0004", "Expected xs:integer in fn:format-integer(), got " + item.getClass().getSimpleName());
    }
}
