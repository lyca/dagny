package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:on-non-empty>} instruction.
 */
public record OnNonEmptyInstruction(
        String select,
        List<XsltInstruction> children
) implements XsltInstruction {
    public OnNonEmptyInstruction(String select) {
        this(select, List.of());
    }
}
