package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;

public record VariableInstruction(
        String name,
        String select,
        XPathNode selectAst,
        List<XsltInstruction> body,
        SequenceType asType,
        String visibility,
        String asTypeStr,
        boolean contextItemAbsent,
        String baseUri,
        boolean backwardsCompatible,
        boolean required,
        boolean isParam
) implements XsltInstruction {

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType, String visibility, String asTypeStr, boolean contextItemAbsent, String baseUri, boolean backwardsCompatible) {
        this(name, select, selectAst, body, asType, visibility, asTypeStr, contextItemAbsent, baseUri, backwardsCompatible, false, false);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType, String visibility, String asTypeStr, boolean contextItemAbsent, String baseUri) {
        this(name, select, selectAst, body, asType, visibility, asTypeStr, contextItemAbsent, baseUri, false, false, false);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType, String visibility, String asTypeStr, boolean contextItemAbsent) {
        this(name, select, selectAst, body, asType, visibility, asTypeStr, contextItemAbsent, null, false);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType, String visibility, String asTypeStr) {
        this(name, select, selectAst, body, asType, visibility, asTypeStr, false, null, false);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType, String visibility) {
        this(name, select, selectAst, body, asType, visibility, null, false, null, false);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType) {
        this(name, select, selectAst, body, asType, "private", null, false, null, false);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body) {
        this(name, select, selectAst, body, null, "private", null, false, null, false);
    }
}
