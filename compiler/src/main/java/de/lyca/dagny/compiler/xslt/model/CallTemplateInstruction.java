package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.Map;

public record CallTemplateInstruction(
        String name,
        Map<String, XPathNode> params
) implements XsltInstruction {
}
