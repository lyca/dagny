// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;
import java.util.Map;

/**
 * Represents an {@code <xsl:element>} dynamic element constructor instruction.
 */
public record ElementInstruction(
        int id,
        String nameAvt,
        String namespaceAvt,
        Map<String, String> inScopeNamespaces,
        String defaultNamespace,
        List<String> useAttributeSets,
        List<XsltInstruction> children,
        AttributeValueTemplate nameTemplate,
        AttributeValueTemplate namespaceTemplate,
        boolean inheritNamespaces
) implements XsltInstruction {
    public ElementInstruction(int id, String nameAvt, String namespaceAvt, Map<String, String> inScopeNamespaces, String defaultNamespace, List<String> useAttributeSets, List<XsltInstruction> children, AttributeValueTemplate nameTemplate, AttributeValueTemplate namespaceTemplate) {
        this(id, nameAvt, namespaceAvt, inScopeNamespaces, defaultNamespace, useAttributeSets, children, nameTemplate, namespaceTemplate, true);
    }

    public ElementInstruction(int id, String nameAvt, String namespaceAvt, Map<String, String> inScopeNamespaces, String defaultNamespace, List<String> useAttributeSets, List<XsltInstruction> children) {
        this(id, nameAvt, namespaceAvt, inScopeNamespaces, defaultNamespace, useAttributeSets, children, null, null, true);
    }

    public ElementInstruction(String nameAvt, String namespaceAvt, List<String> useAttributeSets, List<XsltInstruction> children) {
        this(0, nameAvt, namespaceAvt, Map.of(), null, useAttributeSets, children, null, null, true);
    }

    public ElementInstruction(String nameAvt, String namespaceAvt, List<XsltInstruction> children) {
        this(0, nameAvt, namespaceAvt, Map.of(), null, List.of(), children, null, null, true);
    }
}
