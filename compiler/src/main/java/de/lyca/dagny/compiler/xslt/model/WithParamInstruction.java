// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;

public record WithParamInstruction(
        String name,
        String select,
        XPathNode selectAst,
        boolean tunnel,
        List<XsltInstruction> body,
        SequenceType asType,
        int slotIndex
) implements XsltInstruction {

    public WithParamInstruction(String name, String select, XPathNode selectAst, boolean tunnel, List<XsltInstruction> body, SequenceType asType) {
        this(name, select, selectAst, tunnel, body, asType, -1);
    }

    public WithParamInstruction(String name, String select, XPathNode selectAst, boolean tunnel, List<XsltInstruction> body) {
        this(name, select, selectAst, tunnel, body, null, -1);
    }

    public WithParamInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body) {
        this(name, select, selectAst, false, body, null, -1);
    }

    public WithParamInstruction withSlotIndex(int slotIndex) {
        return new WithParamInstruction(name, select, selectAst, tunnel, body, asType, slotIndex);
    }
}
