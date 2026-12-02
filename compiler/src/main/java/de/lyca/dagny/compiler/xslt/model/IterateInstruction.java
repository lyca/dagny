// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:iterate>} instruction in XSLT 3.0.
 */
public record IterateInstruction(
        String select,
        XPathNode selectAst,
        List<ParamInstruction> params,
        List<XsltInstruction> body,
        OnCompletionInstruction onCompletion
) implements XsltInstruction {
    public IterateInstruction(String select, List<ParamInstruction> params, List<XsltInstruction> body, OnCompletionInstruction onCompletion) {
        this(select, null, params, body, onCompletion);
    }
}
