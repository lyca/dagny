// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:processing-instruction>} instruction.
 */
public record ProcessingInstructionInstruction(
        String nameAvt,
        String select,
        XPathNode selectAst,
        List<XsltInstruction> children,
        AttributeValueTemplate nameTemplate
) implements XsltInstruction {
    public ProcessingInstructionInstruction(String nameAvt, String select, XPathNode selectAst, List<XsltInstruction> children) {
        this(nameAvt, select, selectAst, children, null);
    }

    public ProcessingInstructionInstruction(String nameAvt, String select, List<XsltInstruction> children) {
        this(nameAvt, select, null, children, null);
    }

    public ProcessingInstructionInstruction(String nameAvt, String select) {
        this(nameAvt, select, null, List.of(), null);
    }
}
