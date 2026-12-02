// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:next-iteration>} instruction in XSLT 3.0.
 */
public record NextIterationInstruction(
        List<WithParamInstruction> withParams
) implements XsltInstruction {
}
