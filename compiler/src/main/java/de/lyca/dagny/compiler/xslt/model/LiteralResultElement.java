// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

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
        String defaultCollation,
        String baseUri,
        Boolean backwardsCompatible,
        boolean inheritNamespaces
) implements XsltInstruction {
    public LiteralResultElement(String prefix, String localName, String uri, List<String> useAttributeSets, Map<String, AttributeValueTemplate> attributes, Map<String, String> inScopeNamespaces, List<XsltInstruction> children, String defaultCollation, String baseUri, Boolean backwardsCompatible) {
        this(prefix, localName, uri, useAttributeSets, attributes, inScopeNamespaces, children, defaultCollation, baseUri, backwardsCompatible, true);
    }

    public LiteralResultElement(String prefix, String localName, String uri, List<String> useAttributeSets, Map<String, AttributeValueTemplate> attributes, Map<String, String> inScopeNamespaces, List<XsltInstruction> children, String defaultCollation, String baseUri) {
        this(prefix, localName, uri, useAttributeSets, attributes, inScopeNamespaces, children, defaultCollation, baseUri, null, true);
    }

    public LiteralResultElement(String prefix, String localName, String uri, List<String> useAttributeSets, Map<String, AttributeValueTemplate> attributes, Map<String, String> inScopeNamespaces, List<XsltInstruction> children, String defaultCollation) {
        this(prefix, localName, uri, useAttributeSets, attributes, inScopeNamespaces, children, defaultCollation, null, null, true);
    }

    public LiteralResultElement(String prefix, String localName, String uri, List<String> useAttributeSets, Map<String, AttributeValueTemplate> attributes, Map<String, String> inScopeNamespaces, List<XsltInstruction> children) {
        this(prefix, localName, uri, useAttributeSets, attributes, inScopeNamespaces, children, null, null, null, true);
    }

    public LiteralResultElement(String prefix, String localName, String uri, List<String> useAttributeSets, Map<String, AttributeValueTemplate> attributes, List<XsltInstruction> children) {
        this(prefix, localName, uri, useAttributeSets, attributes, Map.of(), children, null, null, null, true);
    }

    public LiteralResultElement(String prefix, String localName, String uri, Map<String, AttributeValueTemplate> attributes, List<XsltInstruction> children) {
        this(prefix, localName, uri, List.of(), attributes, Map.of(), children, null, null, null, true);
    }
}
