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
        List<XsltInstruction> fallbacks
) implements XsltInstruction {
}
