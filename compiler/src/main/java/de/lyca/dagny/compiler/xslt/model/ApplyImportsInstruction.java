package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

public record ApplyImportsInstruction(
        List<WithParamInstruction> withParams
) implements XsltInstruction {
    public ApplyImportsInstruction() {
        this(List.of());
    }
}
