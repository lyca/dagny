// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:where-populated>} instruction.
 */
public record WherePopulatedInstruction(
        List<XsltInstruction> children
) implements XsltInstruction {
    public WherePopulatedInstruction() {
        this(List.of());
    }
}
