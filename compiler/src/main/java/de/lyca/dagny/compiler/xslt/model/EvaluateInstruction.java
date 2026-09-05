package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record EvaluateInstruction(
        String xpath,
        XPathNode xpathAst,
        String contextItem,
        XPathNode contextItemAst,
        List<WithParamInstruction> withParams
) implements XsltInstruction {
    public EvaluateInstruction {
        withParams = withParams == null ? List.of() : List.copyOf(withParams);
    }
}
