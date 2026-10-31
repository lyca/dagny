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
        String separator
) implements XsltInstruction {
    public AttributeInstruction(int id, String nameAvt, String namespaceAvt, Map<String, String> inScopeNamespaces, String select, XPathNode selectAst, List<XsltInstruction> children) {
        this(id, nameAvt, namespaceAvt, inScopeNamespaces, select, selectAst, children, " ");
    }

    public AttributeInstruction(int id, String nameAvt, String namespaceAvt, Map<String, String> inScopeNamespaces, String select, List<XsltInstruction> children) {
        this(id, nameAvt, namespaceAvt, inScopeNamespaces, select, null, children, " ");
    }

    public AttributeInstruction(String nameAvt, String namespaceAvt, String select, List<XsltInstruction> children) {
        this(0, nameAvt, namespaceAvt, Map.of(), select, null, children, " ");
    }
}
