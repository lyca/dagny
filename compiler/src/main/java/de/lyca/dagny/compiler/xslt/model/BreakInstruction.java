// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:break>} instruction in XSLT 3.0.
 */
public record BreakInstruction(
        String select,
        XPathNode selectAst,
        List<XsltInstruction> body
) implements XsltInstruction {
    public BreakInstruction(String select, List<XsltInstruction> body) {
        this(select, null, body);
    }
}
