package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record IfInstruction(
        String test,
        XPathNode testAst,
        List<XsltInstruction> body
) implements XsltInstruction {
}
