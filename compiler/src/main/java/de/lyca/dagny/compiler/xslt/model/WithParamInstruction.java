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
        SequenceType asType
) implements XsltInstruction {

    public WithParamInstruction(String name, String select, XPathNode selectAst, boolean tunnel, List<XsltInstruction> body) {
        this(name, select, selectAst, tunnel, body, null);
    }

    public WithParamInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body) {
        this(name, select, selectAst, false, body, null);
    }
}
