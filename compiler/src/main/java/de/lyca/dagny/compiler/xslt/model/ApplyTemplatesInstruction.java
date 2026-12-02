// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record ApplyTemplatesInstruction(
        String select,
        XPathNode selectAst,
        String mode,
        List<WithParamInstruction> withParams,
        List<SortInstruction> sorts,
        String defaultCollation,
        boolean backwardsCompatible
) implements XsltInstruction {

    public ApplyTemplatesInstruction(String select, XPathNode selectAst, String mode, List<WithParamInstruction> withParams, List<SortInstruction> sorts, String defaultCollation) {
        this(select, selectAst, mode, withParams, sorts, defaultCollation, false);
    }

    public ApplyTemplatesInstruction(String select, XPathNode selectAst, String mode, List<WithParamInstruction> withParams, List<SortInstruction> sorts) {
        this(select, selectAst, mode, withParams, sorts, null, false);
    }

    public ApplyTemplatesInstruction(String select, XPathNode selectAst, String mode, List<WithParamInstruction> withParams) {
        this(select, selectAst, mode, withParams, List.of(), null, false);
    }

    public ApplyTemplatesInstruction(String select, XPathNode selectAst, String mode) {
        this(select, selectAst, mode, List.of(), List.of(), null, false);
    }
}
