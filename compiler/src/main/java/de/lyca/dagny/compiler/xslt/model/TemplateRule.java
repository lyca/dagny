// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Map;

public record TemplateRule(
        String matchPattern,
        XPathNode patternAst,
        double priority,
        String mode,
        String name,
        List<XsltInstruction> body,
        int importPrecedence,
        int minImportPrecedence,
        int declarationId,
        SequenceType asType,
        String xpathDefaultNamespace,
        String visibility,
        boolean contextItemAbsent,
        String contextItemUse,
        SequenceType contextItemAs,
        String defaultCollation,
        String baseUri,
        boolean backwardsCompatible,
        Object declaringStylesheet,
        boolean explicitPriority,
        Map<String, String> inScopeNamespaces,
        int elementDeclarationId
) implements de.lyca.dagny.runtime.transform.TemplateRule {
    public TemplateRule {
        inScopeNamespaces = inScopeNamespaces != null ? Map.copyOf(inScopeNamespaces) : Map.of();
    }
    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, int minImportPrecedence, int declarationId, SequenceType asType, String xpathDefaultNamespace, String visibility, boolean contextItemAbsent, String contextItemUse, SequenceType contextItemAs, String defaultCollation, String baseUri, boolean backwardsCompatible, Object declaringStylesheet, boolean explicitPriority, Map<String, String> inScopeNamespaces) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, minImportPrecedence, declarationId, asType, xpathDefaultNamespace, visibility, contextItemAbsent, contextItemUse, contextItemAs, defaultCollation, baseUri, backwardsCompatible, declaringStylesheet, explicitPriority, inScopeNamespaces, declarationId);
    }
    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, int minImportPrecedence, int declarationId, SequenceType asType, String xpathDefaultNamespace, String visibility, boolean contextItemAbsent, String contextItemUse, SequenceType contextItemAs, String defaultCollation, String baseUri, boolean backwardsCompatible, Object declaringStylesheet, boolean explicitPriority) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, minImportPrecedence, declarationId, asType, xpathDefaultNamespace, visibility, contextItemAbsent, contextItemUse, contextItemAs, defaultCollation, baseUri, backwardsCompatible, declaringStylesheet, explicitPriority, Map.of(), declarationId);
    }
    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, int minImportPrecedence, int declarationId, SequenceType asType, String xpathDefaultNamespace, String visibility, boolean contextItemAbsent, String contextItemUse, SequenceType contextItemAs, String defaultCollation, String baseUri, boolean backwardsCompatible, Object declaringStylesheet) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, minImportPrecedence, declarationId, asType, xpathDefaultNamespace, visibility, contextItemAbsent, contextItemUse, contextItemAs, defaultCollation, baseUri, backwardsCompatible, declaringStylesheet, !Double.isNaN(priority), Map.of(), declarationId);
    }
    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, int minImportPrecedence, int declarationId, SequenceType asType, String xpathDefaultNamespace, String visibility, boolean contextItemAbsent, String contextItemUse, SequenceType contextItemAs, String defaultCollation, String baseUri, boolean backwardsCompatible) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, minImportPrecedence, declarationId, asType, xpathDefaultNamespace, visibility, contextItemAbsent, contextItemUse, contextItemAs, defaultCollation, baseUri, backwardsCompatible, null);
    }
    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, int minImportPrecedence, int declarationId, SequenceType asType, String xpathDefaultNamespace, String visibility, boolean contextItemAbsent, String contextItemUse, SequenceType contextItemAs, String defaultCollation, String baseUri) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, minImportPrecedence, declarationId, asType, xpathDefaultNamespace, visibility, contextItemAbsent, contextItemUse, contextItemAs, defaultCollation, baseUri, false);
    }
    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, int minImportPrecedence, int declarationId, SequenceType asType, String xpathDefaultNamespace, String visibility, boolean contextItemAbsent, String contextItemUse, SequenceType contextItemAs, String defaultCollation) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, minImportPrecedence, declarationId, asType, xpathDefaultNamespace, visibility, contextItemAbsent, contextItemUse, contextItemAs, defaultCollation, null, false);
    }
    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, int minImportPrecedence, int declarationId, SequenceType asType, String xpathDefaultNamespace, String visibility, boolean contextItemAbsent, String contextItemUse, SequenceType contextItemAs) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, minImportPrecedence, declarationId, asType, xpathDefaultNamespace, visibility, contextItemAbsent, contextItemUse, contextItemAs, null, null, false);
    }
    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, int minImportPrecedence, int declarationId, SequenceType asType, String xpathDefaultNamespace, String visibility, boolean contextItemAbsent) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, minImportPrecedence, declarationId, asType, xpathDefaultNamespace, visibility, contextItemAbsent, null, null, null, null, false);
    }
    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, int minImportPrecedence, SequenceType asType, String xpathDefaultNamespace, String visibility, boolean contextItemAbsent) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, minImportPrecedence, 0, asType, xpathDefaultNamespace, visibility, contextItemAbsent);
    }

    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, int minImportPrecedence, SequenceType asType, String xpathDefaultNamespace, String visibility) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, minImportPrecedence, 0, asType, xpathDefaultNamespace, visibility, false);
    }

    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, SequenceType asType, String xpathDefaultNamespace, String visibility) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, importPrecedence, 0, asType, xpathDefaultNamespace, visibility, false);
    }

    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, SequenceType asType, String xpathDefaultNamespace) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, importPrecedence, 0, asType, xpathDefaultNamespace, "private", false);
    }

    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence, SequenceType asType) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, importPrecedence, 0, asType, null, "private", false);
    }

    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body, int importPrecedence) {
        this(matchPattern, patternAst, priority, mode, name, body, importPrecedence, importPrecedence, 0, null, null, "private", false);
    }

    public TemplateRule(String matchPattern, XPathNode patternAst, double priority, String mode, String name, List<XsltInstruction> body) {
        this(matchPattern, patternAst, priority, mode, name, body, 0, 0, 0, null, null, "private", false);
    }

    public TemplateRule withBody(List<XsltInstruction> newBody) {
        return new TemplateRule(matchPattern, patternAst, priority, mode, name, newBody, importPrecedence, minImportPrecedence, declarationId, asType, xpathDefaultNamespace, visibility, contextItemAbsent, contextItemUse, contextItemAs, defaultCollation, baseUri, backwardsCompatible, declaringStylesheet, explicitPriority, inScopeNamespaces, elementDeclarationId);
    }
}
