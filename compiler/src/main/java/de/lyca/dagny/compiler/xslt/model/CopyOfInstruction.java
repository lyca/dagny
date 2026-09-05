package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

/**
 * Represents an {@code <xsl:copy-of>} deep copy instruction.
 */
public record CopyOfInstruction(
        String select,
        XPathNode selectAst,
        boolean copyNamespaces
) implements XsltInstruction {
    public CopyOfInstruction(String select) {
        this(select, null, true);
    }
}
