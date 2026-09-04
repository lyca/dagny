package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record TemplateRule(
        String matchPattern,
        XPathNode patternAst,
        double priority,
        String mode,
        String name,
        List<XsltInstruction> body
) {
}
