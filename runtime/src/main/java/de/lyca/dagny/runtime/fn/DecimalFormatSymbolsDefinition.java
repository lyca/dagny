// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

/**
 * Representation of symbols configured via xsl:decimal-format.
 */
public record DecimalFormatSymbolsDefinition(
        String name,
        String decimalSeparator,
        String groupingSeparator,
        String infinity,
        String minusSign,
        String nan,
        String percent,
        String perMille,
        String zeroDigit,
        String digit,
        String patternSeparator,
        String exponentSeparator
) {
    public static final DecimalFormatSymbolsDefinition DEFAULT = new DecimalFormatSymbolsDefinition(
            null, ".", ",", "Infinity", "-", "NaN", "%", "\u2030", "0", "#", ";", "e"
    );

    public DecimalFormatSymbolsDefinition {
        if (decimalSeparator == null) decimalSeparator = ".";
        if (groupingSeparator == null) groupingSeparator = ",";
        if (infinity == null) infinity = "Infinity";
        if (minusSign == null) minusSign = "-";
        if (nan == null) nan = "NaN";
        if (percent == null) percent = "%";
        if (perMille == null) perMille = "\u2030";
        if (zeroDigit == null) zeroDigit = "0";
        if (digit == null) digit = "#";
        if (patternSeparator == null) patternSeparator = ";";
        if (exponentSeparator == null) exponentSeparator = "e";
    }
}
