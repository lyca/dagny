package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import java.util.List;

public record NamespaceInstruction(
        String nameAvt,
        String select,
        XPathNode selectAst,
        List<XsltInstruction> children
) implements XsltInstruction {
    public NamespaceInstruction(String nameAvt, String select, List<XsltInstruction> children) {
        this(nameAvt, select, null, children);
    }

    public NamespaceInstruction(String nameAvt, String select) {
        this(nameAvt, select, null, List.of());
    }
}
