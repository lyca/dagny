// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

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
        int conflictGroupId,
        DispatchResult dispatchResult
) {
    public RuleEntry {
        Objects.requireNonNull(rule, "rule must not be null");
        if (dispatchResult == null) {
            dispatchResult = DispatchResult.userRule(rule);
        }
    }

    public RuleEntry(int templateIndex, TemplateRule rule, XPathNode patternAst, int importPrecedence, double priority, int declarationOrder, int conflictGroupId) {
        this(templateIndex, rule, patternAst, importPrecedence, priority, declarationOrder, conflictGroupId, null);
    }

    public RuleEntry(int templateIndex, TemplateRule rule, XPathNode patternAst, int importPrecedence, double priority, int declarationOrder) {
        this(templateIndex, rule, patternAst, importPrecedence, priority, declarationOrder, -1, null);
    }

    public RuleEntry(int templateIndex, TemplateRule rule, int declarationOrder) {
        this(templateIndex, rule, rule != null ? rule.patternAst() : null,
                rule != null ? rule.importPrecedence() : 0,
                rule != null ? rule.priority() : 0.0,
                declarationOrder, -1, null);
    }

    public boolean hasConflict() {
        return conflictGroupId >= 0;
    }

    public RuleEntry withConflictGroupId(int id) {
        if (this.conflictGroupId == id) {
            return this;
        }
        return new RuleEntry(templateIndex, rule, patternAst, importPrecedence, priority, declarationOrder, id, dispatchResult);
    }

    /**
     * Determines whether two rule entries originated from the same template rule declaration
     * (e.g. split union patterns like match="a | b").
     */
    public boolean isSameDeclaration(RuleEntry other) {
        if (other == null) {
            return false;
        }
        if (this == other) {
            return true;
        }
        if (this.rule == other.rule) {
            return true;
        }
        if (this.rule.declarationId() > 0 && this.rule.declarationId() == other.rule.declarationId()) {
            return true;
        }
        return this.rule.body() != null && this.rule.body() == other.rule.body();
    }

    /**
     * Checks if this rule entry can conflict with another rule entry under XTDE0540.
     * Rules conflict if they both have conflict metadata, share the same conflict group,
     * and originate from different template declarations.
     */
    public boolean conflictsWith(RuleEntry other) {
        if (other == null) {
            return false;
        }
        if (!this.hasConflict() || !other.hasConflict()) {
            return false;
        }
        if (this.conflictGroupId != other.conflictGroupId) {
            return false;
        }
        return !isSameDeclaration(other);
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
