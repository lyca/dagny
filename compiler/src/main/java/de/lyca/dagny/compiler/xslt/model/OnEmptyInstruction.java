// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:on-empty>} instruction.\n */
public record OnEmptyInstruction(
        String select,
        XPathNode selectAst,
        List<XsltInstruction> children
) implements XsltInstruction {
    public OnEmptyInstruction(String select, List<XsltInstruction> children) {
        this(select, null, children);
    }

    public OnEmptyInstruction(String select) {
        this(select, null, List.of());
    }
}
