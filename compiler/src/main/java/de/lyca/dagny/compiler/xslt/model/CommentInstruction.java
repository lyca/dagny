package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:comment>} instruction.
 */
public record CommentInstruction(
        String select,
        List<XsltInstruction> children
) implements XsltInstruction {
    public CommentInstruction(String select) {
        this(select, List.of());
    }
}
