package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Resolves template rules for XDM nodes based on modes, pattern matching, import precedence, priorities, and declaration order.
 */
public final class TemplateDispatcher {

    private static final Comparator<IndexedRule> RULE_ORDER = Comparator
            .<IndexedRule>comparingInt(ir -> ir.rule().importPrecedence())
            .thenComparingDouble(ir -> ir.rule().priority())
            .thenComparingInt(IndexedRule::declarationOrder);

    private final List<IndexedRule> indexedRules = new ArrayList<>();

    public TemplateDispatcher(Stylesheet stylesheet) {
        Objects.requireNonNull(stylesheet, "stylesheet must not be null");
        int order = 0;
        for (TemplateRule rule : stylesheet.templates()) {
            indexedRules.add(new IndexedRule(rule, order++));
        }
    }

    public DispatchResult dispatch(NodeStore store, int nodeId, String mode) {
        String effectiveMode = (mode == null || mode.isEmpty()) ? "#default" : mode;

        List<IndexedRule> candidates = new ArrayList<>();
        for (IndexedRule indexed : indexedRules) {
            TemplateRule rule = indexed.rule();
            if (!modeMatches(rule.mode(), effectiveMode)) {
                continue;
            }
            if (rule.patternAst() != null && PatternMatcher.matches(rule.patternAst(), store, nodeId)) {
                candidates.add(indexed);
            }
        }

        if (!candidates.isEmpty()) {
            candidates.sort(Comparator
                    .<IndexedRule>comparingInt(ir -> ir.rule().importPrecedence())
                    .thenComparingDouble(ir -> ir.rule().priority())
                    .thenComparingInt(IndexedRule::declarationOrder)
                    .reversed());

            return DispatchResult.userRule(candidates.get(0).rule());
        }

        return fallbackBuiltIn(store, nodeId);
    }

    public DispatchResult dispatchImports(NodeStore store, int nodeId, String mode, int currentImportPrecedence) {
        String effectiveMode = (mode == null || mode.isEmpty()) ? "#default" : mode;

        List<IndexedRule> candidates = new ArrayList<>();
        for (IndexedRule indexed : indexedRules) {
            TemplateRule rule = indexed.rule();
            if (rule.importPrecedence() >= currentImportPrecedence) {
                continue;
            }
            if (!modeMatches(rule.mode(), effectiveMode)) {
                continue;
            }
            if (rule.patternAst() != null && PatternMatcher.matches(rule.patternAst(), store, nodeId)) {
                candidates.add(indexed);
            }
        }

        if (!candidates.isEmpty()) {
            candidates.sort(Comparator
                    .<IndexedRule>comparingInt(ir -> ir.rule().importPrecedence())
                    .thenComparingDouble(ir -> ir.rule().priority())
                    .thenComparingInt(IndexedRule::declarationOrder)
                    .reversed());

            return DispatchResult.userRule(candidates.get(0).rule());
        }

        return fallbackBuiltIn(store, nodeId);
    }

    public DispatchResult dispatchNextMatch(NodeStore store, int nodeId, String mode, TemplateRule currentRule) {
        String effectiveMode = (mode == null || mode.isEmpty()) ? "#default" : mode;

        IndexedRule currentIndexed = null;
        if (currentRule != null) {
            for (IndexedRule ir : indexedRules) {
                if (ir.rule() == currentRule) {
                    currentIndexed = ir;
                    break;
                }
            }
        }

        List<IndexedRule> candidates = new ArrayList<>();
        for (IndexedRule indexed : indexedRules) {
            TemplateRule rule = indexed.rule();
            if (currentIndexed != null && RULE_ORDER.compare(indexed, currentIndexed) >= 0) {
                continue;
            }
            if (!modeMatches(rule.mode(), effectiveMode)) {
                continue;
            }
            if (rule.patternAst() != null && PatternMatcher.matches(rule.patternAst(), store, nodeId)) {
                candidates.add(indexed);
            }
        }

        if (!candidates.isEmpty()) {
            candidates.sort(RULE_ORDER.reversed());
            return DispatchResult.userRule(candidates.get(0).rule());
        }

        return fallbackBuiltIn(store, nodeId);
    }

    private DispatchResult fallbackBuiltIn(NodeStore store, int nodeId) {
        // Built-in rule fallback according to W3C XSLT 3.0 § 6.7
        byte kind = store.getNodeKind(nodeId);
        return switch (kind) {
            case NodeKind.DOCUMENT, NodeKind.ELEMENT ->
                    DispatchResult.builtIn(DispatchResult.BuiltInAction.APPLY_TEMPLATES_CHILDREN);
            case NodeKind.TEXT, NodeKind.ATTRIBUTE ->
                    DispatchResult.builtIn(DispatchResult.BuiltInAction.VALUE_OF_STRING);
            case NodeKind.COMMENT, NodeKind.PROCESSING_INSTRUCTION, NodeKind.NAMESPACE ->
                    DispatchResult.builtIn(DispatchResult.BuiltInAction.NO_OP);
            default -> DispatchResult.builtIn(DispatchResult.BuiltInAction.NO_OP);
        };
    }

    private boolean modeMatches(String ruleMode, String targetMode) {
        if ("#all".equals(ruleMode)) {
            return true;
        }
        String effectiveRuleMode = (ruleMode == null || ruleMode.isEmpty()) ? "#default" : ruleMode;
        return effectiveRuleMode.equals(targetMode);
    }

    private record IndexedRule(TemplateRule rule, int declarationOrder) {}
}
