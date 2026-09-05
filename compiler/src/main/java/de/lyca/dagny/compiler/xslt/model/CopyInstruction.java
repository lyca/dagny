package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:copy>} shallow copy instruction.
 */
public record CopyInstruction(
        String select,
        List<XsltInstruction> children
) implements XsltInstruction {
}
