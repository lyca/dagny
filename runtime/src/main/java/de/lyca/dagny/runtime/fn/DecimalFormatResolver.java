// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;


/**
 * Service-provider or lookup interface for xsl:decimal-format definitions.
 */
@FunctionalInterface
public interface DecimalFormatResolver {
    DecimalFormatSymbolsDefinition resolve(String name);
}
