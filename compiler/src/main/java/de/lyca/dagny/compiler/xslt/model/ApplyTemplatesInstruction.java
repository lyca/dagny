package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

public record ApplyTemplatesInstruction(
        String select,
        XPathNode selectAst,
        String mode
) implements XsltInstruction {
}
