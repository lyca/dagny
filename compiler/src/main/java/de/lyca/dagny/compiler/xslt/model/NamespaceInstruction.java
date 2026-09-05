package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

public record NamespaceInstruction(
        String nameAvt,
        String select,
        List<XsltInstruction> children
) implements XsltInstruction {
    public NamespaceInstruction(String nameAvt, String select) {
        this(nameAvt, select, List.of());
    }
}
