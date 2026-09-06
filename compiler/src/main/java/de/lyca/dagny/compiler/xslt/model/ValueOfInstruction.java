package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

public record ValueOfInstruction(
        String select,
        XPathNode selectAst,
        boolean disableOutputEscaping,
        String separator
) implements XsltInstruction {

    public ValueOfInstruction(String select, XPathNode selectAst, boolean disableOutputEscaping) {
        this(select, selectAst, disableOutputEscaping, " ");
    }
}
