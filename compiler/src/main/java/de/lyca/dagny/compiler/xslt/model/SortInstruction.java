// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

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
        String stable,
        List<XsltInstruction> body,
        Map<String, String> inScopeNamespaces,
        String xpathDefaultNamespace,
        AttributeValueTemplate orderTemplate,
        AttributeValueTemplate dataTypeTemplate,
        AttributeValueTemplate caseOrderTemplate,
        AttributeValueTemplate langTemplate,
        AttributeValueTemplate collationTemplate,
        AttributeValueTemplate stableTemplate
) implements XsltInstruction {

    public SortInstruction {
        inScopeNamespaces = inScopeNamespaces != null ? Map.copyOf(inScopeNamespaces) : Map.of();
    }

    public SortInstruction(String select, XPathNode selectAst, String order, String dataType, String caseOrder, String lang, String collation, List<XsltInstruction> body, Map<String, String> inScopeNamespaces, String xpathDefaultNamespace) {
        this(select, selectAst, order, dataType, caseOrder, lang, collation, null, body, inScopeNamespaces, xpathDefaultNamespace, null, null, null, null, null, null);
    }

    public SortInstruction(String select, XPathNode selectAst, String order, String dataType, String caseOrder, String lang, String collation, List<XsltInstruction> body) {
        this(select, selectAst, order, dataType, caseOrder, lang, collation, null, body, Map.of(), null, null, null, null, null, null, null);
    }

    public SortInstruction(String select, XPathNode selectAst, String order, String dataType, String caseOrder, String lang, String collation) {
        this(select, selectAst, order, dataType, caseOrder, lang, collation, null, List.of(), Map.of(), null, null, null, null, null, null, null);
    }

    public SortInstruction(String select, XPathNode selectAst, String order, String dataType) {
        this(select, selectAst, order, dataType, null, null, null, null, List.of(), Map.of(), null, null, null, null, null, null, null);
    }
}
