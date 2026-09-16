package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record ValueOfInstruction(
        String select,
        XPathNode selectAst,
        boolean disableOutputEscaping,
        String separator,
        List<XsltInstruction> body
) implements XsltInstruction {

    public ValueOfInstruction(String select, XPathNode selectAst, boolean disableOutputEscaping, String separator) {
        this(select, selectAst, disableOutputEscaping, separator, List.of());
    }

    public ValueOfInstruction(String select, XPathNode selectAst, boolean disableOutputEscaping) {
        this(select, selectAst, disableOutputEscaping, " ", List.of());
    }
}
