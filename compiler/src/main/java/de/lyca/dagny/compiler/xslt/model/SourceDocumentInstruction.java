package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

public record SourceDocumentInstruction(
        String href,
        String streamable,
        String useAccumulators,
        String validation,
        String type,
        List<XsltInstruction> children,
        List<XsltInstruction> fallbacks
) implements XsltInstruction {
}
