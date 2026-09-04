package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:attribute>} dynamic attribute constructor instruction.
 */
public record AttributeInstruction(
        String nameAvt,
        String namespaceAvt,
        String select,
        List<XsltInstruction> children
) implements XsltInstruction {
}
