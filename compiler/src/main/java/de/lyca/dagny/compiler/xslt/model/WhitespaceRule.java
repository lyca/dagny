// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.Objects;

/**
 * Represents a parsed rule from an {@code xsl:strip-space} or {@code xsl:preserve-space} declaration.
 *
 * @param strip true if strip-space, false if preserve-space
 * @param namespaceUri null matches any namespace (* or *:local), empty string matches no-namespace, or specific URI
 * @param localName null matches any local name (* or prefix:*), or specific local name
 * @param priority default priority (-0.5 for *, -0.25 for prefix:* / *:local, 0.0 for QName)
 * @param importPrecedence import precedence of the containing stylesheet module
 * @param declarationOrder relative order of declaration in the stylesheet
 */
public record WhitespaceRule(
        boolean strip,
        String namespaceUri,
        String localName,
        double priority,
        int importPrecedence,
        int declarationOrder
) {
    public boolean matches(String uri, String local) {
        if (uri == null) uri = "";
        if (namespaceUri != null && !namespaceUri.equals(uri)) {
            return false;
        }
        if (localName != null && !Objects.equals(localName, local)) {
            return false;
        }
        return true;
    }
}
