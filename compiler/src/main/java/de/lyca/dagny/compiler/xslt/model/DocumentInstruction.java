// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:document>} instruction.
 */
public record DocumentInstruction(
        String validation,
        String type,
        List<XsltInstruction> children
) implements XsltInstruction {

    public DocumentInstruction(List<XsltInstruction> children) {
        this(null, null, children);
    }
}
