// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:map-entry>} instruction.
 */
public record MapEntryInstruction(
        String key,
        XPathNode keyAst,
        String select,
        XPathNode selectAst,
        List<XsltInstruction> children
) implements XsltInstruction {

    public MapEntryInstruction(String key, XPathNode keyAst, String select, XPathNode selectAst) {
        this(key, keyAst, select, selectAst, List.of());
    }
}
