// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;

public record ParamInstruction(
        String name,
        String select,
        XPathNode selectAst,
        boolean tunnel,
        boolean required,
        List<XsltInstruction> body,
        SequenceType asType,
        int slotIndex
) implements XsltInstruction {

    public ParamInstruction(String name, String select, XPathNode selectAst, boolean tunnel, boolean required, List<XsltInstruction> body, SequenceType asType) {
        this(name, select, selectAst, tunnel, required, body, asType, -1);
    }

    public ParamInstruction(String name, String select, XPathNode selectAst, boolean tunnel, List<XsltInstruction> body, SequenceType asType) {
        this(name, select, selectAst, tunnel, false, body, asType, -1);
    }

    public ParamInstruction(String name, String select, XPathNode selectAst, boolean tunnel, List<XsltInstruction> body) {
        this(name, select, selectAst, tunnel, false, body, null, -1);
    }

    public ParamInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body) {
        this(name, select, selectAst, false, false, body, null, -1);
    }

    public ParamInstruction withSlotIndex(int slotIndex) {
        return new ParamInstruction(name, select, selectAst, tunnel, required, body, asType, slotIndex);
    }
}
