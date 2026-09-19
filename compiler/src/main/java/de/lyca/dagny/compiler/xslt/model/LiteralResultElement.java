package de.lyca.dagny.compiler.xslt.model;

import java.util.List;
import java.util.Map;

public record LiteralResultElement(
        String prefix,
        String localName,
        String uri,
        List<String> useAttributeSets,
        Map<String, AttributeValueTemplate> attributes,
        Map<String, String> inScopeNamespaces,
        List<XsltInstruction> children,
        String defaultCollation
) implements XsltInstruction {
    public LiteralResultElement(String prefix, String localName, String uri, List<String> useAttributeSets, Map<String, AttributeValueTemplate> attributes, Map<String, String> inScopeNamespaces, List<XsltInstruction> children) {
        this(prefix, localName, uri, useAttributeSets, attributes, inScopeNamespaces, children, null);
    }

    public LiteralResultElement(String prefix, String localName, String uri, List<String> useAttributeSets, Map<String, AttributeValueTemplate> attributes, List<XsltInstruction> children) {
        this(prefix, localName, uri, useAttributeSets, attributes, Map.of(), children, null);
    }

    public LiteralResultElement(String prefix, String localName, String uri, Map<String, AttributeValueTemplate> attributes, List<XsltInstruction> children) {
        this(prefix, localName, uri, List.of(), attributes, Map.of(), children, null);
    }
}
