package de.lyca.dagny.compiler.xslt.model;

/**
 * Represents an {@code <xsl:number>} instruction in XSLT 3.0.
 */
public record NumberInstruction(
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
) implements XsltInstruction {
}
