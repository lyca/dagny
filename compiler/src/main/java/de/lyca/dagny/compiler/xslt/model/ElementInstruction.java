package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:element>} dynamic element constructor instruction.
 */
public record ElementInstruction(
        String nameAvt,
        String namespaceAvt,
        List<String> useAttributeSets,
        List<XsltInstruction> children
) implements XsltInstruction {
    public ElementInstruction(String nameAvt, String namespaceAvt, List<XsltInstruction> children) {
        this(nameAvt, namespaceAvt, List.of(), children);
    }
}
