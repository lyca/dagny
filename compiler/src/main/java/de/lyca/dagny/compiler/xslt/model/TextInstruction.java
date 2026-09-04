package de.lyca.dagny.compiler.xslt.model;

/**
 * Represents an {@code <xsl:text>} instruction with optional disable-output-escaping.
 */
public record TextInstruction(
        String text,
        boolean disableOutputEscaping
) implements XsltInstruction {
}
