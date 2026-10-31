package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * XPath 3.1 / XSLT 3.0 compliant decimal formatter.
 */
public final class XsltDecimalFormatter {

    private XsltDecimalFormatter() {}

    public static String format(double value, String picture, DecimalFormatSymbolsDefinition symbols) {
        if (symbols == null) {
            symbols = DecimalFormatSymbolsDefinition.DEFAULT;
        }

        // Special values
        if (Double.isNaN(value)) {
            return symbols.nan();
        }

        String patternSep = symbols.patternSeparator();
        String[] subPics = picture.split(java.util.regex.Pattern.quote(patternSep), -1);
        if (subPics.length > 2) {
            throw new XsltDynamicError("FODF1310", "Picture contains more than one pattern separator: " + picture);
        }

        String posPic = subPics[0];
        String negPic = subPics.length > 1 ? subPics[1] : null;

        SubPicture parsedPos = parseSubPicture(posPic, symbols);
        SubPicture parsedNeg = negPic != null ? parseSubPicture(negPic, symbols) : null;

        if (Double.isInfinite(value)) {
            if (value < 0) {
                if (parsedNeg != null) {
                    return parsedNeg.prefix + symbols.infinity() + parsedNeg.suffix;
                } else {
                    return symbols.minusSign() + parsedPos.prefix + symbols.infinity() + parsedPos.suffix;
                }
            } else {
                return parsedPos.prefix + symbols.infinity() + parsedPos.suffix;
            }
        }

        // Handle scaling (% or ‰)
        // Check if positive sub-picture contains percent or per-mille
        BigDecimal num;
        try {
            num = BigDecimal.valueOf(value);
        } catch (Exception e) {
            num = new BigDecimal(Double.toString(value));
        }

        boolean isNegative = num.signum() < 0;
        // In XPath, if negative, use negative sub-picture if available
        SubPicture subPicToUse = (isNegative && parsedNeg != null) ? parsedNeg : parsedPos;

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

        // Format according to subPicToUse
        String formattedNumber;
        if (subPicToUse.isExponential) {
            formattedNumber = formatExponential(num, subPicToUse, symbols);
        } else {
            formattedNumber = formatStandard(num, subPicToUse, symbols);
        }

        // Check if value was negative, but rounded to zero:
        // XPath rule: negative zero uses negative pattern or minus sign if negative sub-picture exists or format allows
        boolean addMinus = isNegative && parsedNeg == null;

        return (addMinus ? symbols.minusSign() : "") + subPicToUse.prefix + formattedNumber + subPicToUse.suffix;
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

        // Pad integer part up to integerMinDigits
        while (integerPart.length() < pic.integerMinDigits) {
            integerPart = "0" + integerPart;
        }

        // Insert grouping separators in integer part
        StringBuilder sbInt = new StringBuilder();
        if (pic.groupingIntervals.isEmpty()) {
            sbInt.append(integerPart);
        } else {
            int len = integerPart.length();
            int primaryGroup = pic.groupingIntervals.get(pic.groupingIntervals.size() - 1);
            int secondaryGroup = pic.groupingIntervals.size() > 1 ? pic.groupingIntervals.get(pic.groupingIntervals.size() - 2) : primaryGroup;

            int firstGroup = (pic.groupingIntervals.size() > 1) ? primaryGroup : primaryGroup;

            // Let's count from the right of integerPart
            int pos = len;
            int currentInterval = firstGroup;
            while (pos > 0) {
                int start = Math.max(0, pos - currentInterval);
                String chunk = integerPart.substring(start, pos);
                if (sbInt.length() > 0) {
                    sbInt.insert(0, symbols.groupingSeparator());
                }
                sbInt.insert(0, chunk);
                pos = start;
                currentInterval = secondaryGroup;
            }
        }

        // Map digits to zeroDigit
        String resInt = mapDigits(sbInt.toString(), symbols.zeroDigit());
        String resFrac = mapDigits(fractionPart, symbols.zeroDigit());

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
            // Find power of 10
            int scale = num.precision() - num.scale() - 1;
            // Align with integerMinDigits
            int exp = scale - (pic.integerMinDigits - 1);
            BigDecimal factor = BigDecimal.TEN.pow(Math.abs(exp));
            if (exp >= 0) {
                mantissa = num.divide(factor, pic.fractionMaxDigits + 10, RoundingMode.HALF_EVEN);
            } else {
                mantissa = num.multiply(factor);
            }
            exponent = exp;
        }

        // Round mantissa to fractionMaxDigits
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
        while (integerPart.length() < pic.integerMinDigits) {
            integerPart = "0" + integerPart;
        }

        String resInt = mapDigits(integerPart, symbols.zeroDigit());
        String resFrac = mapDigits(fractionPart, symbols.zeroDigit());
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
        int fractionMinDigits = 0;
        int fractionMaxDigits = 0;
        int exponentMinDigits = 0;
        boolean isExponential = false;
        boolean hasPercent = false;
        boolean hasPerMille = false;
        List<Integer> groupingIntervals = new ArrayList<>();
    }

    private static SubPicture parseSubPicture(String pic, DecimalFormatSymbolsDefinition symbols) {
        SubPicture sp = new SubPicture();
        if (pic == null || pic.isEmpty()) {
            throw new XsltDynamicError("FODF1310", "Empty sub-picture in format-number");
        }

        String decSep = symbols.decimalSeparator();
        String grpSep = symbols.groupingSeparator();
        String zeroDig = symbols.zeroDigit();
        String dig = symbols.digit();
        String percent = symbols.percent();
        String perMille = symbols.perMille();
        String expSep = symbols.exponentSeparator();

        // 1. Find prefix and suffix (characters before first digit/zero-digit/decSep and after last digit/zero-digit/decSep)
        int firstActive = -1;
        int lastActive = -1;

        int i = 0;
        while (i < pic.length()) {
            if (pic.startsWith(zeroDig, i) || pic.startsWith(dig, i) || pic.startsWith(decSep, i)) {
                if (firstActive == -1) firstActive = i;
                lastActive = i + (pic.startsWith(decSep, i) ? decSep.length() : 1);
            }
            i++;
        }

        if (firstActive == -1) {
            throw new XsltDynamicError("FODF1310", "No digit, zero-digit, or decimal separator in picture: " + pic);
        }

        sp.prefix = pic.substring(0, firstActive);
        sp.suffix = pic.substring(lastActive);

        // Check percent / per-mille in prefix, suffix or active part
        if (pic.contains(percent)) {
            sp.hasPercent = true;
        }
        if (pic.contains(perMille)) {
            if (sp.hasPercent) {
                throw new XsltDynamicError("FODF1310", "Picture contains both percent and per-mille: " + pic);
            }
            sp.hasPerMille = true;
        }

        String activePart = pic.substring(firstActive, lastActive);

        // Check for exponent separator
        String expPart = null;
        int expIdx = activePart.indexOf(expSep);
        if (expIdx >= 0) {
            sp.isExponential = true;
            expPart = activePart.substring(expIdx + expSep.length());
            activePart = activePart.substring(0, expIdx);

            // Parse exponent digits
            int expZero = 0;
            int expDig = 0;
            for (int k = 0; k < expPart.length(); k++) {
                if (expPart.startsWith(zeroDig, k)) {
                    expZero++;
                } else if (expPart.startsWith(dig, k)) {
                    expDig++;
                } else {
                    throw new XsltDynamicError("FODF1310", "Invalid character in exponent picture: " + expPart);
                }
            }
            if (expZero + expDig == 0) {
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

        // Parse integer part: count mandatory (zero-digit) and optional (digit), validate order
        boolean seenZero = false;
        int intZeroCount = 0;
        int intOptCount = 0;
        int lastGrpPos = -1;
        int intDigitsSeen = 0;

        int j = 0;
        while (j < intPart.length()) {
            if (intPart.startsWith(grpSep, j)) {
                if (intDigitsSeen == 0) {
                    // Grouping separator at start of integer part is allowed in XPath or treated as prefix?
                }
                sp.groupingIntervals.add(intDigitsSeen - (lastGrpPos == -1 ? 0 : lastGrpPos));
                lastGrpPos = intDigitsSeen;
                j += grpSep.length();
            } else if (intPart.startsWith(zeroDig, j)) {
                seenZero = true;
                intZeroCount++;
                intDigitsSeen++;
                j += zeroDig.length();
            } else if (intPart.startsWith(dig, j)) {
                if (seenZero) {
                    throw new XsltDynamicError("FODF1310", "Optional digit '#' follows mandatory digit '0' in integer part: " + pic);
                }
                intOptCount++;
                intDigitsSeen++;
                j += dig.length();
            } else {
                throw new XsltDynamicError("FODF1310", "Unexpected character in integer picture: " + intPart);
            }
        }

        if (lastGrpPos != -1 && intDigitsSeen > lastGrpPos) {
            sp.groupingIntervals.add(intDigitsSeen - lastGrpPos);
        }

        sp.integerMinDigits = intZeroCount;
        sp.integerMaxDigits = intZeroCount + intOptCount;

        // Parse fraction part
        if (fracPart != null) {
            boolean seenOptInFrac = false;
            int fracZeroCount = 0;
            int fracOptCount = 0;
            int fj = 0;
            while (fj < fracPart.length()) {
                if (fracPart.startsWith(grpSep, fj)) {
                    // Grouping in fraction part
                    fj += grpSep.length();
                } else if (fracPart.startsWith(zeroDig, fj)) {
                    if (seenOptInFrac) {
                        throw new XsltDynamicError("FODF1310", "Mandatory digit '0' follows optional digit '#' in fraction part: " + pic);
                    }
                    fracZeroCount++;
                    fj += zeroDig.length();
                } else if (fracPart.startsWith(dig, fj)) {
                    seenOptInFrac = true;
                    fracOptCount++;
                    fj += dig.length();
                } else {
                    throw new XsltDynamicError("FODF1310", "Unexpected character in fraction picture: " + fracPart);
                }
            }
            sp.fractionMinDigits = fracZeroCount;
            sp.fractionMaxDigits = fracZeroCount + fracOptCount;
        }

        if (sp.integerMaxDigits + sp.fractionMaxDigits == 0) {
            throw new XsltDynamicError("FODF1310", "Picture contains neither digit nor zero-digit: " + pic);
        }
        if (sp.isExponential && sp.integerMaxDigits == 0) {
            throw new XsltDynamicError("FODF1310", "Exponent picture must contain at least one integer digit: " + pic);
        }

        return sp;
    }
}
