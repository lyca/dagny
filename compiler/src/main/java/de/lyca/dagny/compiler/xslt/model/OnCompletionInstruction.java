package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:on-completion>} instruction in XSLT 3.0.
 */
public record OnCompletionInstruction(
        String select,
        XPathNode selectAst,
        List<XsltInstruction> body
) implements XsltInstruction {
    public OnCompletionInstruction(String select, List<XsltInstruction> body) {
        this(select, null, body);
    }
}
