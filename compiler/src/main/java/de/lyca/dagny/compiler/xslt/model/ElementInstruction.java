package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:element>} dynamic element constructor instruction.
 */
public record ElementInstruction(
        String nameAvt,
        String namespaceAvt,
        List<XsltInstruction> children
) implements XsltInstruction {
}
