package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;

public record VariableInstruction(
        String name,
        String select,
        XPathNode selectAst,
        List<XsltInstruction> body,
        SequenceType asType
) implements XsltInstruction {

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body) {
        this(name, select, selectAst, body, null);
    }
}
