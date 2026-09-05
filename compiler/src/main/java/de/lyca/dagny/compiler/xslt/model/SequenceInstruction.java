package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:sequence>} instruction.
 */
public record SequenceInstruction(
        String select,
        XPathNode selectAst,
        List<XsltInstruction> children
) implements XsltInstruction {

    public SequenceInstruction(String select) {
        this(select, null, List.of());
    }
}
