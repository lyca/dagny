// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:copy>} shallow copy instruction.
 */
public record CopyInstruction(
        String select,
        XPathNode selectAst,
        boolean copyNamespaces,
        boolean inheritNamespaces,
        boolean copyAccumulators,
        List<String> useAttributeSets,
        List<XsltInstruction> children
) implements XsltInstruction {
    public CopyInstruction(String select, List<XsltInstruction> children) {
        this(select, null, true, true, false, List.of(), children);
    }

    public CopyInstruction(String select, List<String> useAttributeSets, List<XsltInstruction> children) {
        this(select, null, true, true, false, useAttributeSets, children);
    }

    public CopyInstruction(String select, XPathNode selectAst, boolean copyNamespaces, boolean inheritNamespaces, List<String> useAttributeSets, List<XsltInstruction> children) {
        this(select, selectAst, copyNamespaces, inheritNamespaces, false, useAttributeSets, children);
    }
}
