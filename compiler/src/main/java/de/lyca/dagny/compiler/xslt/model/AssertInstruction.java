package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:assert>} instruction.
 */
public record AssertInstruction(
        String test,
        String errorCodeAvt,
        String select,
        List<XsltInstruction> children
) implements XsltInstruction {
    public AssertInstruction(String test, String errorCodeAvt, String select) {
        this(test, errorCodeAvt, select, List.of());
    }
}
