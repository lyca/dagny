// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.runtime.fn.DecimalFormatSymbolsDefinition;

/**
 * Definition of an xsl:decimal-format declaration.
 */
public record DecimalFormatDefinition(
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
        String exponentSeparator,
        int importPrecedence
) {
    public static final DecimalFormatDefinition DEFAULT = new DecimalFormatDefinition(
            null, ".", ",", "Infinity", "-", "NaN", "%", "\u2030", "0", "#", ";", "e", 0
    );

    public boolean isDefault() {
        return name == null || name.isEmpty();
    }

    public DecimalFormatSymbolsDefinition toSymbolsDefinition() {
        return new DecimalFormatSymbolsDefinition(
                name,
                decimalSeparator,
                groupingSeparator,
                infinity,
                minusSign,
                nan,
                percent,
                perMille,
                zeroDigit,
                digit,
                patternSeparator,
                exponentSeparator
        );
    }
}
