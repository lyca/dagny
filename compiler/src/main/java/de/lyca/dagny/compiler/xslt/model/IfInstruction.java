// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record IfInstruction(
        String test,
        XPathNode testAst,
        List<XsltInstruction> body,
        Boolean backwardsCompatible
) implements XsltInstruction {
    public IfInstruction(String test, XPathNode testAst, List<XsltInstruction> body) {
        this(test, testAst, body, null);
    }
}
