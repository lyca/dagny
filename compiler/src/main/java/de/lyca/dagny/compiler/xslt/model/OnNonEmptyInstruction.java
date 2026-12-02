// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:on-non-empty>} instruction.
 */
public record OnNonEmptyInstruction(
        String select,
        XPathNode selectAst,
        List<XsltInstruction> children
) implements XsltInstruction {
    public OnNonEmptyInstruction(String select, List<XsltInstruction> children) {
        this(select, null, children);
    }

    public OnNonEmptyInstruction(String select) {
        this(select, null, List.of());
    }
}
