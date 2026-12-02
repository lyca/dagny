// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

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
        XPathNode countAst,
        String from,
        XPathNode fromAst,
        String formatAvt,
        String langAvt,
        String letterValueAvt,
        String ordinalAvt,
        String startAtAvt,
        String groupingSeparatorAvt,
        String groupingSizeAvt,
        boolean backwardsCompatible,
        AttributeValueTemplate formatTemplate,
        AttributeValueTemplate langTemplate,
        AttributeValueTemplate letterValueTemplate,
        AttributeValueTemplate ordinalTemplate,
        AttributeValueTemplate startAtTemplate,
        AttributeValueTemplate groupingSeparatorTemplate,
        AttributeValueTemplate groupingSizeTemplate
) implements XsltInstruction {
    public NumberInstruction(
            String value,
            XPathNode valueAst,
            String select,
            XPathNode selectAst,
            String level,
            String count,
            XPathNode countAst,
            String from,
            XPathNode fromAst,
            String formatAvt,
            String langAvt,
            String letterValueAvt,
            String ordinalAvt,
            String startAtAvt,
            String groupingSeparatorAvt,
            String groupingSizeAvt,
            boolean backwardsCompatible
    ) {
        this(value, valueAst, select, selectAst, level, count, countAst, from, fromAst, formatAvt, langAvt, letterValueAvt, ordinalAvt, startAtAvt, groupingSeparatorAvt, groupingSizeAvt, backwardsCompatible, null, null, null, null, null, null, null);
    }

    public NumberInstruction(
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
    ) {
        this(value, valueAst, select, selectAst, level, count, null, from, null, formatAvt, langAvt, letterValueAvt, ordinalAvt, startAtAvt, groupingSeparatorAvt, groupingSizeAvt, backwardsCompatible, null, null, null, null, null, null, null);
    }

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
        this(value, null, select, null, level, count, null, from, null, formatAvt, langAvt, letterValueAvt, ordinalAvt, startAtAvt, groupingSeparatorAvt, groupingSizeAvt, backwardsCompatible, null, null, null, null, null, null, null);
    }
}
