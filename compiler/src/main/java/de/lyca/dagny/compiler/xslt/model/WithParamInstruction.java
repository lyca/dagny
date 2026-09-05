package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record WithParamInstruction(
        String name,
        String select,
        XPathNode selectAst,
        boolean tunnel,
        List<XsltInstruction> body
) implements XsltInstruction {

    public WithParamInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body) {
        this(name, select, selectAst, false, body);
    }
}
