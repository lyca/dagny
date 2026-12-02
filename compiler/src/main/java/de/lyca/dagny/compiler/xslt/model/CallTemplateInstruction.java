// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:call-template>} invocation instruction.
 */
public record CallTemplateInstruction(
        String name,
        List<WithParamInstruction> withParams
) implements XsltInstruction {

    public CallTemplateInstruction(String name) {
        this(name, List.of());
    }
}
