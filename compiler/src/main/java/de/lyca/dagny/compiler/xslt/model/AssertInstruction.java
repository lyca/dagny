package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:assert>} instruction.
 */
public record AssertInstruction(
        String test,
        XPathNode testAst,
        String errorCodeAvt,
        String select,
        XPathNode selectAst,
        List<XsltInstruction> children
) implements XsltInstruction {
    public AssertInstruction(String test, String errorCodeAvt, String select, List<XsltInstruction> children) {
        this(test, null, errorCodeAvt, select, null, children);
    }

    public AssertInstruction(String test, String errorCodeAvt, String select) {
        this(test, null, errorCodeAvt, select, null, List.of());
    }

    public AssertInstruction(String test, XPathNode testAst, String errorCodeAvt, String select, List<XsltInstruction> children) {
        this(test, testAst, errorCodeAvt, select, null, children);
    }
}
