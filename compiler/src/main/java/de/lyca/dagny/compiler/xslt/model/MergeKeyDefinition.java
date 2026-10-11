package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import java.util.List;

public record MergeKeyDefinition(
        String select,
        XPathNode selectAst,
        String lang,
        String order,
        String collation,
        String dataType,
        String caseOrder,
        List<XsltInstruction> children
) {
    public MergeKeyDefinition(String select, String lang, String order, String collation, String dataType, String caseOrder, List<XsltInstruction> children) {
        this(select, null, lang, order, collation, dataType, caseOrder, children);
    }

    public MergeKeyDefinition(String select, String lang, String order, String collation, String dataType, List<XsltInstruction> children) {
        this(select, null, lang, order, collation, dataType, null, children);
    }
}
