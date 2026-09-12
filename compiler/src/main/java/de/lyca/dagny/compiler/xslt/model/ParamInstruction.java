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
        SequenceType asType
) implements XsltInstruction {

    public ParamInstruction(String name, String select, XPathNode selectAst, boolean tunnel, List<XsltInstruction> body, SequenceType asType) {
        this(name, select, selectAst, tunnel, false, body, asType);
    }

    public ParamInstruction(String name, String select, XPathNode selectAst, boolean tunnel, List<XsltInstruction> body) {
        this(name, select, selectAst, tunnel, false, body, null);
    }

    public ParamInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body) {
        this(name, select, selectAst, false, false, body, null);
    }
}
