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
        AttributeValueTemplate separatorTemplate
) implements XsltInstruction {
    public AttributeInstruction(int id, String nameAvt, String namespaceAvt, Map<String, String> inScopeNamespaces, String select, XPathNode selectAst, List<XsltInstruction> children, String separator) {
        this(id, nameAvt, namespaceAvt, inScopeNamespaces, select, selectAst, children, separator, null, null, null);
    }

    public AttributeInstruction(int id, String nameAvt, String namespaceAvt, Map<String, String> inScopeNamespaces, String select, XPathNode selectAst, List<XsltInstruction> children) {
        this(id, nameAvt, namespaceAvt, inScopeNamespaces, select, selectAst, children, " ", null, null, null);
    }

    public AttributeInstruction(int id, String nameAvt, String namespaceAvt, Map<String, String> inScopeNamespaces, String select, List<XsltInstruction> children) {
        this(id, nameAvt, namespaceAvt, inScopeNamespaces, select, null, children, " ", null, null, null);
    }

    public AttributeInstruction(String nameAvt, String namespaceAvt, String select, List<XsltInstruction> children) {
        this(0, nameAvt, namespaceAvt, Map.of(), select, null, children, " ", null, null, null);
    }
}
