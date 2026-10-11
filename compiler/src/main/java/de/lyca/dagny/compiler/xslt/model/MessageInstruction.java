package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:message>} instruction in XSLT 3.0.
 */
public record MessageInstruction(
        String select,
        XPathNode selectAst,
        String terminateAvt,
        String errorCodeAvt,
        List<XsltInstruction> body
) implements XsltInstruction {
    public MessageInstruction(String select, String terminateAvt, String errorCodeAvt, List<XsltInstruction> body) {
        this(select, null, terminateAvt, errorCodeAvt, body);
    }
}
