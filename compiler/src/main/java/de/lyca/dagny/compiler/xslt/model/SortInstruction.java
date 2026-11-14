package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import java.util.List;
import java.util.Map;

public record SortInstruction(
        String select,
        XPathNode selectAst,
        String order,
        String dataType,
        String caseOrder,
        String lang,
        String collation,
        List<XsltInstruction> body,
        Map<String, String> inScopeNamespaces,
        String xpathDefaultNamespace
) implements XsltInstruction {

    public SortInstruction {
        inScopeNamespaces = inScopeNamespaces != null ? Map.copyOf(inScopeNamespaces) : Map.of();
    }

    public SortInstruction(String select, XPathNode selectAst, String order, String dataType, String caseOrder, String lang, String collation, List<XsltInstruction> body) {
        this(select, selectAst, order, dataType, caseOrder, lang, collation, body, Map.of(), null);
    }

    public SortInstruction(String select, XPathNode selectAst, String order, String dataType, String caseOrder, String lang, String collation) {
        this(select, selectAst, order, dataType, caseOrder, lang, collation, List.of(), Map.of(), null);
    }

    public SortInstruction(String select, XPathNode selectAst, String order, String dataType) {
        this(select, selectAst, order, dataType, null, null, null, List.of(), Map.of(), null);
    }
}
