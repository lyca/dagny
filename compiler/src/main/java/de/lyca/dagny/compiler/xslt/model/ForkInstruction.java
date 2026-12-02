// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:fork>} instruction.
 *
 * <p>Conceptually executes its prongs in parallel, forming a result sequence
 * by concatenating the results of the prongs in textual order.</p>
 */
public record ForkInstruction(
        List<XsltInstruction> children,
        List<XsltInstruction> fallbacks
) implements XsltInstruction {
    public ForkInstruction(List<XsltInstruction> children) {
        this(children, List.of());
    }
}
