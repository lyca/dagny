// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.error.SourceLocation;

import java.util.List;

/**
 * Represents an {@code <xsl:sequence>} instruction.
 */
public record SequenceInstruction(
        String select,
        XPathNode selectAst,
        List<XsltInstruction> children,
        SourceLocation location
) implements XsltInstruction {

    public SequenceInstruction(String select) {
        this(select, null, List.of(), SourceLocation.UNKNOWN);
    }

    public SequenceInstruction(String select, XPathNode selectAst, List<XsltInstruction> children) {
        this(select, selectAst, children, SourceLocation.UNKNOWN);
    }
}
