// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record ChooseInstruction(
        List<WhenClause> whenClauses,
        List<XsltInstruction> otherwise,
        String otherwiseDefaultCollation
) implements XsltInstruction {

    public ChooseInstruction(List<WhenClause> whenClauses, List<XsltInstruction> otherwise) {
        this(whenClauses, otherwise, null);
    }

    public record WhenClause(
            String test,
            XPathNode testAst,
            List<XsltInstruction> body,
            String defaultCollation
    ) {
        public WhenClause(String test, XPathNode testAst, List<XsltInstruction> body) {
            this(test, testAst, body, null);
        }
    }
}
