// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import java.util.List;

/**
 * Represents an {@code <xsl:analyze-string>} instruction.
 */
public record AnalyzeStringInstruction(
        String select,
        XPathNode selectAst,
        String regexAvt,
        String flagsAvt,
        List<XsltInstruction> matchingSubstring,
        List<XsltInstruction> nonMatchingSubstring,
        List<XsltInstruction> fallbacks,
        AttributeValueTemplate regexTemplate,
        AttributeValueTemplate flagsTemplate
) implements XsltInstruction {
    public AnalyzeStringInstruction(
            String select,
            XPathNode selectAst,
            String regexAvt,
            String flagsAvt,
            List<XsltInstruction> matchingSubstring,
            List<XsltInstruction> nonMatchingSubstring,
            List<XsltInstruction> fallbacks
    ) {
        this(select, selectAst, regexAvt, flagsAvt, matchingSubstring, nonMatchingSubstring, fallbacks, null, null);
    }
}
