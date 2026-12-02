// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:comment>} instruction.
 */
public record CommentInstruction(
        String select,
        XPathNode selectAst,
        List<XsltInstruction> children
) implements XsltInstruction {
    public CommentInstruction(String select, List<XsltInstruction> children) {
        this(select, null, children);
    }

    public CommentInstruction(String select) {
        this(select, null, List.of());
    }
}
