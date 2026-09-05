package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

public record ResultDocumentInstruction(
        String hrefAvt,
        String format,
        String method,
        String indent,
        String omitXmlDeclaration,
        String encoding,
        List<XsltInstruction> children
) implements XsltInstruction {
    public ResultDocumentInstruction(String hrefAvt, String format, List<XsltInstruction> children) {
        this(hrefAvt, format, null, null, null, null, children);
    }
}
