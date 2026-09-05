package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record ApplyTemplatesInstruction(
        String select,
        XPathNode selectAst,
        String mode,
        List<WithParamInstruction> withParams
) implements XsltInstruction {

    public ApplyTemplatesInstruction(String select, XPathNode selectAst, String mode) {
        this(select, selectAst, mode, List.of());
    }
}
