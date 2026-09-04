package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record ChooseInstruction(
        List<WhenClause> whenClauses,
        List<XsltInstruction> otherwise
) implements XsltInstruction {

    public record WhenClause(
            String test,
            XPathNode testAst,
            List<XsltInstruction> body
    ) {}
}
