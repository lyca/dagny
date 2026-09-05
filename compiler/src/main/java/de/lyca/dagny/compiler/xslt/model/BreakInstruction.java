package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:break>} instruction in XSLT 3.0.
 */
public record BreakInstruction(
        String select,
        List<XsltInstruction> body
) implements XsltInstruction {
}
