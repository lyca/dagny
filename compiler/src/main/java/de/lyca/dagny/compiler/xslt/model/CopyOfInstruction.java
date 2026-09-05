package de.lyca.dagny.compiler.xslt.model;

/**
 * Represents an {@code <xsl:copy-of>} deep copy instruction.
 */
public record CopyOfInstruction(
        String select
) implements XsltInstruction {
}
