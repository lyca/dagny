// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:assert>} instruction.
 */
public record AssertInstruction(
        String test,
        XPathNode testAst,
        String errorCodeAvt,
        String select,
        XPathNode selectAst,
        List<XsltInstruction> children,
        AttributeValueTemplate errorCodeTemplate
) implements XsltInstruction {
    public AssertInstruction(String test, String errorCodeAvt, String select, List<XsltInstruction> children) {
        this(test, null, errorCodeAvt, select, null, children, null);
    }

    public AssertInstruction(String test, String errorCodeAvt, String select) {
        this(test, null, errorCodeAvt, select, null, List.of(), null);
    }

    public AssertInstruction(String test, XPathNode testAst, String errorCodeAvt, String select, List<XsltInstruction> children) {
        this(test, testAst, errorCodeAvt, select, null, children, null);
    }

    public AssertInstruction(String test, XPathNode testAst, String errorCodeAvt, String select, XPathNode selectAst, List<XsltInstruction> children) {
        this(test, testAst, errorCodeAvt, select, selectAst, children, null);
    }
}
