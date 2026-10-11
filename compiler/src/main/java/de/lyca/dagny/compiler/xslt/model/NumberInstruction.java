package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

/**
 * Represents an {@code <xsl:number>} instruction in XSLT 3.0.
 */
public record NumberInstruction(
        String value,
        XPathNode valueAst,
        String select,
        XPathNode selectAst,
        String level,
        String count,
        String from,
        String formatAvt,
        String langAvt,
        String letterValueAvt,
        String ordinalAvt,
        String startAtAvt,
        String groupingSeparatorAvt,
        String groupingSizeAvt,
        boolean backwardsCompatible
) implements XsltInstruction {
    public NumberInstruction(
            String value,
            String select,
            String level,
            String count,
            String from,
            String formatAvt,
            String langAvt,
            String letterValueAvt,
            String ordinalAvt,
            String startAtAvt,
            String groupingSeparatorAvt,
            String groupingSizeAvt,
            boolean backwardsCompatible
    ) {
        this(value, null, select, null, level, count, from, formatAvt, langAvt, letterValueAvt, ordinalAvt, startAtAvt, groupingSeparatorAvt, groupingSizeAvt, backwardsCompatible);
    }
}
