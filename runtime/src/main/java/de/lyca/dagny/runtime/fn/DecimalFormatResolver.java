package de.lyca.dagny.runtime.fn;

import java.util.Map;

/**
 * Service-provider or lookup interface for xsl:decimal-format definitions.
 */
@FunctionalInterface
public interface DecimalFormatResolver {
    DecimalFormatSymbolsDefinition resolve(String name);
}
