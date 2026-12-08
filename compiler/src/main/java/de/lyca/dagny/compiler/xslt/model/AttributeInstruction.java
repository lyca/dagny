// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;
import java.util.Map;

/**
 * Represents an {@code <xsl:attribute>} dynamic attribute constructor instruction.
 */
public record AttributeInstruction(
        int id,
        String nameAvt,
        String namespaceAvt,
        Map<String, String> inScopeNamespaces,
        String select,
        XPathNode selectAst,
        List<XsltInstruction> children,
        String separator,
        AttributeValueTemplate nameTemplate,
        AttributeValueTemplate namespaceTemplate,
        AttributeValueTemplate separatorTemplate,
        String baseUri
) implements XsltInstruction {
    public AttributeInstruction(int id, String nameAvt, String namespaceAvt, Map<String, String> inScopeNamespaces, String select, XPathNode selectAst, List<XsltInstruction> children, String separator, AttributeValueTemplate nameTemplate, AttributeValueTemplate namespaceTemplate, AttributeValueTemplate separatorTemplate) {
        this(id, nameAvt, namespaceAvt, inScopeNamespaces, select, selectAst, children, separator, nameTemplate, namespaceTemplate, separatorTemplate, null);
    }

    public AttributeInstruction(int id, String nameAvt, String namespaceAvt, Map<String, String> inScopeNamespaces, String select, XPathNode selectAst, List<XsltInstruction> children, String separator) {
        this(id, nameAvt, namespaceAvt, inScopeNamespaces, select, selectAst, children, separator, null, null, null, null);
    }

    public AttributeInstruction(int id, String nameAvt, String namespaceAvt, Map<String, String> inScopeNamespaces, String select, XPathNode selectAst, List<XsltInstruction> children) {
        this(id, nameAvt, namespaceAvt, inScopeNamespaces, select, selectAst, children, " ", null, null, null, null);
    }

    public AttributeInstruction(int id, String nameAvt, String namespaceAvt, Map<String, String> inScopeNamespaces, String select, List<XsltInstruction> children) {
        this(id, nameAvt, namespaceAvt, inScopeNamespaces, select, null, children, " ", null, null, null, null);
    }

    public AttributeInstruction(String nameAvt, String namespaceAvt, String select, List<XsltInstruction> children) {
        this(0, nameAvt, namespaceAvt, Map.of(), select, null, children, " ", null, null, null, null);
    }

    public AttributeInstruction withChildren(List<XsltInstruction> newChildren) {
        return new AttributeInstruction(id, nameAvt, namespaceAvt, inScopeNamespaces, select, selectAst,
                newChildren, separator, nameTemplate, namespaceTemplate, separatorTemplate, baseUri);
    }
}
