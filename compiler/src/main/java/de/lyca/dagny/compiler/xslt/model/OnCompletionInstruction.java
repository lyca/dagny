package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:on-completion>} instruction in XSLT 3.0.
 */
public record OnCompletionInstruction(
        String select,
        List<XsltInstruction> body
) implements XsltInstruction {
}
