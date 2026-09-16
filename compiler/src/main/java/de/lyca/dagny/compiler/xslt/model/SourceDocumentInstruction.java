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
        List<XsltInstruction> fallbacks
) implements XsltInstruction {
}
