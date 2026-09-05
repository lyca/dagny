package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record ForEachInstruction(
        String select,
        XPathNode selectAst,
        List<SortInstruction> sorts,
        List<XsltInstruction> body
) implements XsltInstruction {

    public ForEachInstruction(String select, XPathNode selectAst, List<XsltInstruction> body) {
        this(select, selectAst, List.of(), body);
    }
}
