package de.lyca.dagny.runtime.transform;

/**
 * Common runtime interface for XSLT accumulator definitions (xsl:accumulator).
 */
public interface AccumulatorDefinition {

    /**
     * The name of the accumulator.
     */
    String name();

    /**
     * The unique canonical QName key for accumulator caching and lookup.
     */
    String qnameKey();

    /**
     * Expected sequence type as declared, e.g. "xs:integer".
     */
    String asType();

    /**
     * Whether the accumulator is declared streamable.
     */
    boolean streamable();

    /**
     * Import precedence of the defining module.
     */
    int importPrecedence();
}
