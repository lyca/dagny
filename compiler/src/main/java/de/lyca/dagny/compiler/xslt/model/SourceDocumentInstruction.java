package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

public record SourceDocumentInstruction(
        String hrefAvt,
        String baseUri,
        String streamable,
        String useAccumulators,
        String validation,
        String type,
        List<XsltInstruction> children,
        List<XsltInstruction> fallbacks,
        AttributeValueTemplate hrefTemplate
) implements XsltInstruction {
    public SourceDocumentInstruction(
            String hrefAvt,
            String baseUri,
            String streamable,
            String useAccumulators,
            String validation,
            String type,
            List<XsltInstruction> children,
            List<XsltInstruction> fallbacks
    ) {
        this(hrefAvt, baseUri, streamable, useAccumulators, validation, type, children, fallbacks, null);
    }
}
