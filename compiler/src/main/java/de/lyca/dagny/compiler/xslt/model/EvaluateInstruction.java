// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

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
        String defaultCollation,
        AttributeValueTemplate baseUriTemplate,
        AttributeValueTemplate schemaAwareTemplate
) implements XsltInstruction {
    public EvaluateInstruction {
        withParams = withParams == null ? List.of() : List.copyOf(withParams);
        staticNamespaces = staticNamespaces == null ? Map.of() : Map.copyOf(staticNamespaces);
    }

    public EvaluateInstruction(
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
    ) {
        this(id, xpath, xpathAst, contextItem, contextItemAst, withParamsExpr, withParamsAst, as, asType, namespaceContext, namespaceContextAst, baseUriAvt, schemaAwareAvt, withParams, staticNamespaces, xpathDefaultNamespace, defaultCollation, null, null);
    }
}
