// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

/**
 * Represents an {@code <xsl:copy-of>} deep copy instruction.
 */
public record CopyOfInstruction(
        String select,
        XPathNode selectAst,
        boolean copyNamespaces,
        boolean copyAccumulators
) implements XsltInstruction {
    public CopyOfInstruction(String select) {
        this(select, null, true, false);
    }

    public CopyOfInstruction(String select, XPathNode selectAst, boolean copyNamespaces) {
        this(select, selectAst, copyNamespaces, false);
    }
}
