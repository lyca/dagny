package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Map;

public record EvaluateInstruction(
        int id,
        String xpath,
        XPathNode xpathAst,
        String contextItem,
        XPathNode contextItemAst,
        String withParamsExpr,
        XPathNode withParamsAst,
        String as,
        SequenceType asType,
        String namespaceContext,
        XPathNode namespaceContextAst,
        String baseUriAvt,
        String schemaAwareAvt,
        List<WithParamInstruction> withParams,
        Map<String, String> staticNamespaces,
        String xpathDefaultNamespace,
        String defaultCollation
) implements XsltInstruction {
    public EvaluateInstruction {
        withParams = withParams == null ? List.of() : List.copyOf(withParams);
        staticNamespaces = staticNamespaces == null ? Map.of() : Map.copyOf(staticNamespaces);
    }
}
