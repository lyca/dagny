// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * XPath 3.1 / XSLT 3.0 compliant decimal formatter.
 */
public final class XsltDecimalFormatter {

    private XsltDecimalFormatter() {}

    private record ParsedPicture(SubPicture pos, SubPicture neg) {}

    public static void validatePicture(String picture, DecimalFormatSymbolsDefinition symbols) {
        if (symbols == null) {
            symbols = DecimalFormatSymbolsDefinition.DEFAULT;
        }
        parsePicture(picture, symbols);
    }

    public static String format(double value, String picture, DecimalFormatSymbolsDefinition symbols) {
        return formatDouble(value, picture, symbols);
    }

    public static String formatDouble(double value, String picture, DecimalFormatSymbolsDefinition symbols) {
        if (symbols == null) {
            symbols = DecimalFormatSymbolsDefinition.DEFAULT;
        }
        ParsedPicture parsed = parsePicture(picture, symbols);

        // Special values
        if (Double.isNaN(value)) {
            return symbols.nan();
        }

        boolean isNegative = (value < 0) || (value == 0.0 && Double.doubleToRawLongBits(value) < 0);
        SubPicture subPicToUse = (isNegative && parsed.neg() != null) ? parsed.neg() : parsed.pos();

        if (subPicToUse.hasPercent) {
            value *= 100.0;
        } else if (subPicToUse.hasPerMille) {
            value *= 1000.0;
        }

        if (Double.isInfinite(value)) {
            return formatInfiniteSubPic(isNegative, parsed, symbols);
        }

        BigDecimal num = toBigDecimal(value);
        if (num.signum() < 0) {
            num = num.negate();
        }
        return formatParsed(num, isNegative, parsed, subPicToUse, symbols);
    }

    public static String formatFloat(float value, String picture, DecimalFormatSymbolsDefinition symbols) {
        if (symbols == null) {
            symbols = DecimalFormatSymbolsDefinition.DEFAULT;
        }
        ParsedPicture parsed = parsePicture(picture, symbols);

        if (Float.isNaN(value)) {
            return symbols.nan();
        }

        boolean isNegative = (value < 0) || (value == 0.0f && Float.floatToRawIntBits(value) < 0);
        SubPicture subPicToUse = (isNegative && parsed.neg() != null) ? parsed.neg() : parsed.pos();

        if (subPicToUse.hasPercent) {
            value *= 100.0f;
        } else if (subPicToUse.hasPerMille) {
            value *= 1000.0f;
        }

        if (Float.isInfinite(value)) {
            return formatInfiniteSubPic(isNegative, parsed, symbols);
        }

        BigDecimal num = toBigDecimal((double) value);
        if (num.signum() < 0) {
            num = num.negate();
        }
        return formatParsed(num, isNegative, parsed, subPicToUse, symbols);
    }

    private static BigDecimal toBigDecimal(double value) {
        BigDecimal num;
        try {
            num = BigDecimal.valueOf(value);
        } catch (Exception e) {
            num = new BigDecimal(Double.toString(value));
        }
        return num;
    }

    public static String formatInfinite(double value, String picture, DecimalFormatSymbolsDefinition symbols) {
        if (symbols == null) {
            symbols = DecimalFormatSymbolsDefinition.DEFAULT;
        }
        ParsedPicture parsed = parsePicture(picture, symbols);
        return formatInfiniteSubPic(value < 0, parsed, symbols);
    }

    private static String formatInfiniteSubPic(boolean isNegative, ParsedPicture parsed, DecimalFormatSymbolsDefinition symbols) {
        if (isNegative) {
            if (parsed.neg() != null) {
                return parsed.neg().prefix + symbols.infinity() + parsed.neg().suffix;
            } else {
                return symbols.minusSign() + parsed.pos().prefix + symbols.infinity() + parsed.pos().suffix;
            }
        } else {
            return parsed.pos().prefix + symbols.infinity() + parsed.pos().suffix;
        }
    }

    private static ParsedPicture parsePicture(String picture, DecimalFormatSymbolsDefinition symbols) {
        if (picture == null) {
            throw new XsltDynamicError("FODF1310", "Null picture in format-number");
        }
        String patternSep = symbols.patternSeparator();
        String[] subPics = picture.split(Pattern.quote(patternSep), -1);
        if (subPics.length > 2) {
            throw new XsltDynamicError("FODF1310", "Picture contains more than one pattern separator: " + picture);
        }
        String posPic = subPics[0];
        String negPic = subPics.length > 1 ? subPics[1] : null;
        SubPicture parsedPos = parseSubPicture(posPic, symbols);
        SubPicture parsedNeg = negPic != null ? parseSubPicture(negPic, symbols) : null;
        return new ParsedPicture(parsedPos, parsedNeg);
    }

    public static String format(BigDecimal num, String picture, DecimalFormatSymbolsDefinition symbols) {
        if (symbols == null) {
            symbols = DecimalFormatSymbolsDefinition.DEFAULT;
        }
        ParsedPicture parsed = parsePicture(picture, symbols);

        boolean isNegative = num.signum() < 0;
        // In XPath, if negative, use negative sub-picture if available
        SubPicture subPicToUse = (isNegative && parsed.neg() != null) ? parsed.neg() : parsed.pos();

        BigDecimal multiplier = BigDecimal.ONE;
        if (subPicToUse.hasPercent) {
            multiplier = new BigDecimal(100);
        } else if (subPicToUse.hasPerMille) {
            multiplier = new BigDecimal(1000);
        }

        num = num.multiply(multiplier);

        if (num.signum() < 0) {
            num = num.negate();
        }

        return formatParsed(num, isNegative, parsed, subPicToUse, symbols);
    }

    private static String formatParsed(BigDecimal absNum, boolean isNegative, ParsedPicture parsed, SubPicture subPicToUse, DecimalFormatSymbolsDefinition symbols) {
        // Format according to subPicToUse
        String formattedNumber;
        if (subPicToUse.isExponential) {
            formattedNumber = formatExponential(absNum, subPicToUse, symbols);
        } else {
            formattedNumber = formatStandard(absNum, subPicToUse, symbols);
        }

        boolean addMinus = isNegative && parsed.neg() == null;

        return (addMinus ? symbols.minusSign() : "") + subPicToUse.prefix + formattedNumber + subPicToUse.suffix;
    }

    private static String formatIntegerPart(String integerPart, SubPicture pic, DecimalFormatSymbolsDefinition symbols) {
        while (integerPart.length() < pic.integerMinDigits) {
            integerPart = "0" + integerPart;
        }
        StringBuilder sbInt = new StringBuilder();
        if (pic.explicitGroupingPositions == null || pic.explicitGroupingPositions.isEmpty()) {
            sbInt.append(integerPart);
        } else {
            int len = integerPart.length();
            for (int k = 0; k < len; k++) {
                int distFromRight = len - k;
                if (k > 0) {
                    boolean insert;
                    if (pic.isGroupingRegular) {
                        insert = (distFromRight % pic.regularGroupingInterval == 0);
                    } else {
                        insert = pic.explicitGroupingPositions.contains(distFromRight);
                    }
                    if (insert) {
                        sbInt.append(symbols.groupingSeparator());
                    }
                }
                sbInt.append(integerPart.charAt(k));
            }
        }
        return mapDigits(sbInt.toString(), symbols.zeroDigit());
    }

    private static String formatFractionPart(String fractionPart, SubPicture pic, DecimalFormatSymbolsDefinition symbols) {
        if (fractionPart.isEmpty()) {
            return "";
        }
        StringBuilder sbFrac = new StringBuilder();
        if (pic.fracGroupingPositions == null || pic.fracGroupingPositions.isEmpty()) {
            sbFrac.append(fractionPart);
        } else {
            int len = fractionPart.length();
            for (int k = 0; k < len; k++) {
                sbFrac.append(fractionPart.charAt(k));
                int digitPos = k + 1;
                if (digitPos < len && pic.fracGroupingPositions.contains(digitPos)) {
                    sbFrac.append(symbols.groupingSeparator());
                }
            }
        }
        return mapDigits(sbFrac.toString(), symbols.zeroDigit());
    }

    private static String formatStandard(BigDecimal num, SubPicture pic, DecimalFormatSymbolsDefinition symbols) {
        // Round to pic.fractionMaxDigits
        BigDecimal rounded = num.setScale(pic.fractionMaxDigits, RoundingMode.HALF_EVEN);

        String plain = rounded.toPlainString();
        String integerPart;
        String fractionPart;
        int dotIdx = plain.indexOf('.');
        if (dotIdx >= 0) {
            integerPart = plain.substring(0, dotIdx);
            fractionPart = plain.substring(dotIdx + 1);
        } else {
            integerPart = plain;
            fractionPart = "";
        }

        // Strip trailing zeros beyond fractionMinDigits
        while (fractionPart.length() > pic.fractionMinDigits && fractionPart.endsWith("0")) {
            fractionPart = fractionPart.substring(0, fractionPart.length() - 1);
        }
        // Pad with zeros up to fractionMinDigits
        while (fractionPart.length() < pic.fractionMinDigits) {
            fractionPart += "0";
        }

        if (pic.integerMinDigits == 0 && "0".equals(integerPart) && !fractionPart.isEmpty()) {
            integerPart = "";
        }

        // Map digits to zeroDigit
        String resInt = formatIntegerPart(integerPart, pic, symbols);
        String resFrac = formatFractionPart(fractionPart, pic, symbols);

        if (resFrac.isEmpty()) {
            return resInt;
        } else {
            return resInt + symbols.decimalSeparator() + resFrac;
        }
    }

    private static String formatExponential(BigDecimal num, SubPicture pic, DecimalFormatSymbolsDefinition symbols) {
        // Exponent calculation
        int exponent = 0;
        BigDecimal mantissa = num;
        if (num.signum() != 0) {
            int scale = num.precision() - num.scale() - 1;
            int exp = scale - (pic.exponentScalingFactor - 1);
            mantissa = num.movePointLeft(exp);
            exponent = exp;
        }

        BigDecimal roundedMantissa = mantissa.setScale(pic.fractionMaxDigits, RoundingMode.HALF_EVEN);
        String plain = roundedMantissa.toPlainString();
        String integerPart;
        String fractionPart;
        int dotIdx = plain.indexOf('.');
        if (dotIdx >= 0) {
            integerPart = plain.substring(0, dotIdx);
            fractionPart = plain.substring(dotIdx + 1);
        } else {
            integerPart = plain;
            fractionPart = "";
        }

        while (fractionPart.length() > pic.fractionMinDigits && fractionPart.endsWith("0")) {
            fractionPart = fractionPart.substring(0, fractionPart.length() - 1);
        }
        while (fractionPart.length() < pic.fractionMinDigits) {
            fractionPart += "0";
        }
        if (pic.integerMinDigits == 0 && "0".equals(integerPart) && !fractionPart.isEmpty()) {
            integerPart = "";
        }

        String resInt = formatIntegerPart(integerPart, pic, symbols);
        String resFrac = formatFractionPart(fractionPart, pic, symbols);
        String expStr = String.valueOf(Math.abs(exponent));
        while (expStr.length() < pic.exponentMinDigits) {
            expStr = "0" + expStr;
        }
        expStr = (exponent < 0 ? symbols.minusSign() : "") + mapDigits(expStr, symbols.zeroDigit());

        String mantissaStr = resFrac.isEmpty() ? resInt : resInt + symbols.decimalSeparator() + resFrac;
        return mantissaStr + symbols.exponentSeparator() + expStr;
    }

    private static String mapDigits(String s, String zeroDigitStr) {
        int zeroCp = zeroDigitStr.codePointAt(0);
        if (zeroCp == '0') return s;

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                int digitVal = c - '0';
                sb.appendCodePoint(zeroCp + digitVal);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static class SubPicture {
        String prefix = "";
        String suffix = "";
        int integerMinDigits = 0;
        int integerMaxDigits = 0;
        int exponentScalingFactor = 0;
        int fractionMinDigits = 0;
        int fractionMaxDigits = 0;
        int exponentMinDigits = 0;
        boolean isExponential = false;
        boolean hasPercent = false;
        boolean hasPerMille = false;
        boolean isGroupingRegular = false;
        int regularGroupingInterval = 0;
        Set<Integer> explicitGroupingPositions = null;
        Set<Integer> fracGroupingPositions = null;
    }

    private static boolean isDecimalDigit(int cp, int zeroCp) {
        return cp >= zeroCp && cp <= zeroCp + 9;
    }

    private static SubPicture parseSubPicture(String pic, DecimalFormatSymbolsDefinition symbols) {
        SubPicture sp = new SubPicture();
        if (pic == null || pic.isEmpty()) {
            throw new XsltDynamicError("FODF1310", "Empty sub-picture in format-number");
        }

        String decSep = symbols.decimalSeparator();
        String expSep = symbols.exponentSeparator();
        int decCp = decSep.codePointAt(0);
        int grpCp = symbols.groupingSeparator().codePointAt(0);
        int zeroCp = symbols.zeroDigit().codePointAt(0);
        int digCp = symbols.digit().codePointAt(0);
        int pctCp = symbols.percent().codePointAt(0);
        int pmCp = symbols.perMille().codePointAt(0);

        int firstActive = -1;
        int lastActive = -1;
        int pctCount = 0;
        int pmCount = 0;

        int i = 0;
        while (i < pic.length()) {
            int cp = pic.codePointAt(i);
            int charLen = Character.charCount(cp);
            if (isDecimalDigit(cp, zeroCp) || cp == digCp || cp == decCp || cp == grpCp) {
                if (firstActive == -1) firstActive = i;
                lastActive = i + charLen;
            } else if (cp == pctCp) {
                pctCount++;
            } else if (cp == pmCp) {
                pmCount++;
            }
            i += charLen;
        }

        if (firstActive == -1) {
            throw new XsltDynamicError("FODF1310", "No digit, zero-digit, or decimal separator in picture: " + pic);
        }

        if (pctCount > 1 || pmCount > 1 || (pctCount > 0 && pmCount > 0)) {
            throw new XsltDynamicError("FODF1310", "Invalid percent or per-mille in picture: " + pic);
        }

        sp.prefix = pic.substring(0, firstActive);
        sp.suffix = pic.substring(lastActive);
        sp.hasPercent = pctCount > 0;
        sp.hasPerMille = pmCount > 0;

        String activePart = pic.substring(firstActive, lastActive);

        // Check for exponent separator
        String expPart = null;
        int expIdx = activePart.indexOf(expSep);
        if (expIdx >= 0) {
            if (sp.hasPercent || sp.hasPerMille) {
                throw new XsltDynamicError("FODF1310", "Exponential picture cannot contain percent or per-mille: " + pic);
            }
            sp.isExponential = true;
            expPart = activePart.substring(expIdx + expSep.length());
            activePart = activePart.substring(0, expIdx);

            int expZero = 0;
            int k = 0;
            while (k < expPart.length()) {
                int cp = expPart.codePointAt(k);
                int charLen = Character.charCount(cp);
                if (isDecimalDigit(cp, zeroCp)) {
                    expZero++;
                } else {
                    throw new XsltDynamicError("FODF1310", "Invalid character in exponent picture: " + expPart);
                }
                k += charLen;
            }
            if (expZero == 0) {
                throw new XsltDynamicError("FODF1310", "Exponent picture must contain at least one digit");
            }
            sp.exponentMinDigits = expZero;
        }

        // Split activePart by decimal separator
        int decIdx = activePart.indexOf(decSep);
        String intPart;
        String fracPart;
        if (decIdx >= 0) {
            intPart = activePart.substring(0, decIdx);
            fracPart = activePart.substring(decIdx + decSep.length());
            if (fracPart.indexOf(decSep) >= 0) {
                throw new XsltDynamicError("FODF1310", "Multiple decimal separators in picture: " + pic);
            }
        } else {
            intPart = activePart;
            fracPart = null;
        }

        boolean seenZero = false;
        int intZeroCount = 0;
        int intOptCount = 0;
        int lastGrpEndIdx = -1;
        List<Integer> grpDigitOffsets = new ArrayList<>();

        int j = 0;
        while (j < intPart.length()) {
            int cp = intPart.codePointAt(j);
            int charLen = Character.charCount(cp);
            if (cp == grpCp) {
                if (j == 0 && intPart.length() == charLen) {
                    throw new XsltDynamicError("FODF1310", "Grouping separator cannot be the only character");
                }
                if (lastGrpEndIdx == j) {
                    throw new XsltDynamicError("FODF1310", "Adjacent grouping separators: " + pic);
                }
                grpDigitOffsets.add(intZeroCount + intOptCount);
                j += charLen;
                lastGrpEndIdx = j;
                if (j == intPart.length()) {
                    throw new XsltDynamicError("FODF1310", "Grouping separator cannot be the last character of integer part: " + pic);
                }
            } else if (isDecimalDigit(cp, zeroCp)) {
                seenZero = true;
                intZeroCount++;
                j += charLen;
            } else if (cp == digCp) {
                if (seenZero) {
                    throw new XsltDynamicError("FODF1310", "Optional digit '#' follows mandatory digit '0' in integer part: " + pic);
                }
                intOptCount++;
                j += charLen;
            } else {
                throw new XsltDynamicError("FODF1310", "Unexpected character in integer picture: " + intPart);
            }
        }

        // Grouping positions from right
        int totalIntDigits = intZeroCount + intOptCount;
        if (!grpDigitOffsets.isEmpty()) {
            List<Integer> groupingPositions = new ArrayList<>(grpDigitOffsets.size());
            for (int k = grpDigitOffsets.size() - 1; k >= 0; k--) {
                groupingPositions.add(totalIntDigits - grpDigitOffsets.get(k));
            }
            int n = groupingPositions.get(0);
            boolean regular = n > 0;
            for (int k = 0; k < groupingPositions.size(); k++) {
                if (groupingPositions.get(k) != (k + 1) * n) {
                    regular = false;
                    break;
                }
            }
            sp.isGroupingRegular = regular;
            sp.regularGroupingInterval = n;
            sp.explicitGroupingPositions = new HashSet<>(groupingPositions);
        }

        sp.integerMinDigits = intZeroCount;
        sp.integerMaxDigits = intZeroCount + intOptCount;
        sp.exponentScalingFactor = sp.integerMinDigits;

        // Parse fraction part
        if (fracPart != null) {
            boolean seenOptInFrac = false;
            int fracZeroCount = 0;
            int fracOptCount = 0;
            int lastFracGrpEndIdx = -1;
            Set<Integer> fracGrps = null;
            int fj = 0;
            while (fj < fracPart.length()) {
                int cp = fracPart.codePointAt(fj);
                int charLen = Character.charCount(cp);
                if (cp == grpCp) {
                    if (fj == 0) {
                        throw new XsltDynamicError("FODF1310", "Grouping separator cannot immediately follow decimal separator: " + pic);
                    }
                    if (lastFracGrpEndIdx == fj) {
                        throw new XsltDynamicError("FODF1310", "Adjacent grouping separators in fraction part: " + pic);
                    }
                    if (fracGrps == null) fracGrps = new HashSet<>();
                    fracGrps.add(fracZeroCount + fracOptCount);
                    fj += charLen;
                    lastFracGrpEndIdx = fj;
                    if (fj == fracPart.length()) {
                        throw new XsltDynamicError("FODF1310", "Grouping separator cannot be the last character of fraction part: " + pic);
                    }
                } else if (isDecimalDigit(cp, zeroCp)) {
                    if (seenOptInFrac) {
                        throw new XsltDynamicError("FODF1310", "Mandatory digit '0' follows optional digit '#' in fraction part: " + pic);
                    }
                    fracZeroCount++;
                    fj += charLen;
                } else if (cp == digCp) {
                    seenOptInFrac = true;
                    fracOptCount++;
                    fj += charLen;
                } else {
                    throw new XsltDynamicError("FODF1310", "Unexpected character in fraction picture: " + fracPart);
                }
            }
            sp.fractionMinDigits = fracZeroCount;
            sp.fractionMaxDigits = fracZeroCount + fracOptCount;
            sp.fracGroupingPositions = fracGrps;
        }

        if (sp.integerMaxDigits + sp.fractionMaxDigits == 0) {
            throw new XsltDynamicError("FODF1310", "Picture contains neither digit nor zero-digit: " + pic);
        }

        if (sp.isExponential) {
            if (sp.integerMinDigits == 0) {
                if (sp.integerMaxDigits > 0) {
                    sp.integerMinDigits = 1;
                    if (sp.fractionMaxDigits == 0) {
                        sp.fractionMinDigits = 1;
                        sp.fractionMaxDigits = 1;
                    }
                } else if (sp.fractionMinDigits == 0) {
                    sp.fractionMinDigits = 1;
                }
            }
        } else if (sp.integerMinDigits == 0 && sp.fractionMinDigits == 0) {
            if (sp.fractionMaxDigits > 0) {
                sp.fractionMinDigits = 1;
            } else {
                sp.integerMinDigits = 1;
            }
        }

        return sp;
    }
}
