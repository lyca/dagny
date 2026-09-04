package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record VariableInstruction(
        String name,
        String select,
        XPathNode selectAst,
        List<XsltInstruction> body
) implements XsltInstruction {
}
