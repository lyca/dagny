// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code xsl:next-match} instruction.
 */
public record NextMatchInstruction(
        List<WithParamInstruction> withParams,
        List<XsltInstruction> fallbacks
) implements XsltInstruction {
    public NextMatchInstruction(List<WithParamInstruction> withParams) {
        this(withParams, List.of());
    }
    public NextMatchInstruction() {
        this(List.of(), List.of());
    }
}
