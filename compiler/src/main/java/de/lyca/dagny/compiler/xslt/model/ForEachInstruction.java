// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record ForEachInstruction(
        String select,
        XPathNode selectAst,
        List<SortInstruction> sorts,
        List<XsltInstruction> body,
        String xpathDefaultNamespace,
        String defaultCollation,
        boolean isPerformSort
) implements XsltInstruction {

    public ForEachInstruction(String select, XPathNode selectAst, List<SortInstruction> sorts, List<XsltInstruction> body, String xpathDefaultNamespace, String defaultCollation) {
        this(select, selectAst, sorts, body, xpathDefaultNamespace, defaultCollation, false);
    }

    public ForEachInstruction(String select, XPathNode selectAst, List<SortInstruction> sorts, List<XsltInstruction> body, String xpathDefaultNamespace) {
        this(select, selectAst, sorts, body, xpathDefaultNamespace, null, false);
    }

    public ForEachInstruction(String select, XPathNode selectAst, List<SortInstruction> sorts, List<XsltInstruction> body) {
        this(select, selectAst, sorts, body, null, null, false);
    }

    public ForEachInstruction(String select, XPathNode selectAst, List<XsltInstruction> body) {
        this(select, selectAst, List.of(), body, null, null, false);
    }
}
