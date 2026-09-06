package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:processing-instruction>} instruction.
 */
public record ProcessingInstructionInstruction(
        String nameAvt,
        String select,
        List<XsltInstruction> children
) implements XsltInstruction {
    public ProcessingInstructionInstruction(String nameAvt, String select) {
        this(nameAvt, select, List.of());
    }
}
