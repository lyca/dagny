package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record ApplyTemplatesInstruction(
        String select,
        XPathNode selectAst,
        String mode,
        List<WithParamInstruction> withParams,
        List<SortInstruction> sorts,
        String defaultCollation
) implements XsltInstruction {

    public ApplyTemplatesInstruction(String select, XPathNode selectAst, String mode, List<WithParamInstruction> withParams, List<SortInstruction> sorts) {
        this(select, selectAst, mode, withParams, sorts, null);
    }

    public ApplyTemplatesInstruction(String select, XPathNode selectAst, String mode, List<WithParamInstruction> withParams) {
        this(select, selectAst, mode, withParams, List.of(), null);
    }

    public ApplyTemplatesInstruction(String select, XPathNode selectAst, String mode) {
        this(select, selectAst, mode, List.of(), List.of(), null);
    }
}
