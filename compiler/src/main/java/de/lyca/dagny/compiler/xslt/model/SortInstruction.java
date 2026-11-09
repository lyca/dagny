package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import java.util.List;

public record SortInstruction(
        String select,
        XPathNode selectAst,
        String order,
        String dataType,
        String caseOrder,
        String lang,
        String collation,
        List<XsltInstruction> body
) implements XsltInstruction {

    public SortInstruction(String select, XPathNode selectAst, String order, String dataType, String caseOrder, String lang, String collation) {
        this(select, selectAst, order, dataType, caseOrder, lang, collation, List.of());
    }

    public SortInstruction(String select, XPathNode selectAst, String order, String dataType) {
        this(select, selectAst, order, dataType, null, null, null, List.of());
    }
}
