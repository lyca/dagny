package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

public record SortInstruction(
        String select,
        XPathNode selectAst,
        String order,
        String dataType,
        String caseOrder,
        String lang,
        String collation
) implements XsltInstruction {

    public SortInstruction(String select, XPathNode selectAst, String order, String dataType) {
        this(select, selectAst, order, dataType, null, null, null);
    }
}
