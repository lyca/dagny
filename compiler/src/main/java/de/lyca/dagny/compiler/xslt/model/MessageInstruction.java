// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:message>} instruction in XSLT 3.0.
 */
public record MessageInstruction(
        String select,
        XPathNode selectAst,
        String terminateAvt,
        String errorCodeAvt,
        List<XsltInstruction> body,
        AttributeValueTemplate terminateTemplate,
        AttributeValueTemplate errorCodeTemplate
) implements XsltInstruction {
    public MessageInstruction(String select, XPathNode selectAst, String terminateAvt, String errorCodeAvt, List<XsltInstruction> body) {
        this(select, selectAst, terminateAvt, errorCodeAvt, body, null, null);
    }

    public MessageInstruction(String select, String terminateAvt, String errorCodeAvt, List<XsltInstruction> body) {
        this(select, null, terminateAvt, errorCodeAvt, body, null, null);
    }
}
