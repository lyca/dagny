package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:on-empty>} instruction.
 */
public record OnEmptyInstruction(
        String select,
        List<XsltInstruction> children
) implements XsltInstruction {
    public OnEmptyInstruction(String select) {
        this(select, List.of());
    }
}
