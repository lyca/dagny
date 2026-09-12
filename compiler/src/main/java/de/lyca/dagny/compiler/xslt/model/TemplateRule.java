package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;

public record TemplateRule(
        String matchPattern,
        XPathNode patternAst,
        double priority,
        String mode,
        String name,
        List<XsltInstruction> body,
        int importPrecedence,
        SequenceType asType,
        String xpathDefaultNamespace,
        String visibility
) {
    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, SequenceType asType, String xpathDefaultNamespace) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, asType, xpathDefaultNamespace, "private");
    }

    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, SequenceType asType) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, asType, null, "private");
    }

    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, null, null, "private");
    }

    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body) {
        this(matchPattern, patternAst, priority, mode, name, body, 0, null, null, "private");
    }
}
