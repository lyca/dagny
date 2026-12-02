// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

/**
 * Represents an {@code <xsl:text>} instruction with optional disable-output-escaping and AVT.
 */
public record TextInstruction(
        String text,
        boolean disableOutputEscaping,
        AttributeValueTemplate avt
) implements XsltInstruction {
    public TextInstruction(String text, boolean disableOutputEscaping) {
        this(text, disableOutputEscaping, null);
    }
}
