package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

public record MergeKeyDefinition(
        String select,
        String lang,
        String order,
        String collation,
        String dataType,
        String caseOrder,
        List<XsltInstruction> children
) {
    public MergeKeyDefinition(String select, String lang, String order, String collation, String dataType, List<XsltInstruction> children) {
        this(select, lang, order, collation, dataType, null, children);
    }
}
