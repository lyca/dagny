package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record ValueOfInstruction(
        String select,
        XPathNode selectAst,
        boolean disableOutputEscaping,
        String separator,
        List<XsltInstruction> body,
        String defaultCollation
) implements XsltInstruction {

    public ValueOfInstruction(String select, XPathNode selectAst, boolean disableOutputEscaping, String separator, List<XsltInstruction> body) {
        this(select, selectAst, disableOutputEscaping, separator, body, null);
    }

    public ValueOfInstruction(String select, XPathNode selectAst, boolean disableOutputEscaping, String separator) {
        this(select, selectAst, disableOutputEscaping, separator, List.of(), null);
    }

    public ValueOfInstruction(String select, XPathNode selectAst, boolean disableOutputEscaping) {
        this(select, selectAst, disableOutputEscaping, " ", List.of(), null);
    }
}
