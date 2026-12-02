// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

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
        List<XsltInstruction> children,
        AttributeValueTemplate langTemplate,
        AttributeValueTemplate orderTemplate,
        AttributeValueTemplate collationTemplate,
        AttributeValueTemplate dataTypeTemplate,
        AttributeValueTemplate caseOrderTemplate
) {
    public MergeKeyDefinition(String select, XPathNode selectAst, String lang, String order, String collation, String dataType, String caseOrder, List<XsltInstruction> children) {
        this(select, selectAst, lang, order, collation, dataType, caseOrder, children, null, null, null, null, null);
    }

    public MergeKeyDefinition(String select, String lang, String order, String collation, String dataType, String caseOrder, List<XsltInstruction> children) {
        this(select, null, lang, order, collation, dataType, caseOrder, children, null, null, null, null, null);
    }

    public MergeKeyDefinition(String select, String lang, String order, String collation, String dataType, List<XsltInstruction> children) {
        this(select, null, lang, order, collation, dataType, null, children, null, null, null, null, null);
    }
}
