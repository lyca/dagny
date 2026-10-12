package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;

import java.util.Comparator;
import java.util.Objects;

/**
 * Encapsulates an indexed template rule, its parsed pattern AST, precedence, priority,
 * declaration order, and conflict metadata for indexed dispatch.
 */
public record RuleEntry(
        int templateIndex,
        TemplateRule rule,
        XPathNode patternAst,
        int importPrecedence,
        double priority,
        int declarationOrder,
        int conflictGroupId
) {
    public RuleEntry {
        Objects.requireNonNull(rule, "rule must not be null");
    }

    public RuleEntry(int templateIndex, TemplateRule rule, XPathNode patternAst, int importPrecedence, double priority, int declarationOrder) {
        this(templateIndex, rule, patternAst, importPrecedence, priority, declarationOrder, -1);
    }

    public RuleEntry(int templateIndex, TemplateRule rule, int declarationOrder) {
        this(templateIndex, rule, rule != null ? rule.patternAst() : null,
                rule != null ? rule.importPrecedence() : 0,
                rule != null ? rule.priority() : 0.0,
                declarationOrder, -1);
    }

    public boolean hasConflict() {
        return conflictGroupId >= 0;
    }

    public RuleEntry withConflictGroupId(int id) {
        return new RuleEntry(templateIndex, rule, patternAst, importPrecedence, priority, declarationOrder, id);
    }

    /**
     * Standard XSLT rule order comparator:
     * (importPrecedence DESC, priority DESC, declarationOrder DESC).
     */
    public static final Comparator<RuleEntry> COMPARATOR = Comparator
            .comparingInt(RuleEntry::importPrecedence)
            .thenComparingDouble(RuleEntry::priority)
            .thenComparingInt(RuleEntry::declarationOrder)
            .reversed();
}
