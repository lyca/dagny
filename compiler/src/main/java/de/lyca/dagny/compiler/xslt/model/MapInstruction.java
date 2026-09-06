package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:map>} instruction.
 */
public record MapInstruction(
        List<XsltInstruction> children
) implements XsltInstruction {
}
