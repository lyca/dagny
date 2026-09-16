package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.runtime.error.XsltDynamicError;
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

    private final Stylesheet stylesheet;
    private final List<IndexedRule> indexedRules = new ArrayList<>();

    public TemplateDispatcher(Stylesheet stylesheet) {
        this.stylesheet = Objects.requireNonNull(stylesheet, "stylesheet must not be null");
        int order = 0;
        for (TemplateRule rule : stylesheet.templates()) {
            indexedRules.add(new IndexedRule(rule, order++));
        }
    }

    private String getOnMultipleMatch(String mode) {
        boolean isBc = false;
        if (stylesheet != null && stylesheet.version() != null) {
            try {
                isBc = Double.parseDouble(stylesheet.version()) < 3.0;
            } catch (Exception ignored) {}
        }
        if (isBc) {
            return "use-last";
        }
        String effMode = (mode == null || mode.isEmpty() || "#unnamed".equals(mode)) ? "#default" : mode;
        if (stylesheet != null && stylesheet.modes() != null) {
            for (ModeDeclaration md : stylesheet.modes()) {
                if (md.name().equals(effMode) || ("#default".equals(effMode) && "#unnamed".equals(md.name()))) {
                    return md.onMultipleMatch() != null ? md.onMultipleMatch() : "use-last";
                }
            }
        }
        return "use-last";
    }

    private String getOnNoMatch(String mode) {
        String effMode = (mode == null || mode.isEmpty() || "#unnamed".equals(mode)) ? "#default" : mode;
        if (stylesheet != null && stylesheet.modes() != null) {
            for (ModeDeclaration md : stylesheet.modes()) {
                if (md.name().equals(effMode) || ("#default".equals(effMode) && "#unnamed".equals(md.name()))) {
                    return md.onNoMatch() != null ? md.onNoMatch() : "text-only-copy";
                }
            }
        }
        return "text-only-copy";
    }

    private DispatchResult resolveCandidate(List<IndexedRule> candidates, String effectiveMode, int nodeId) {
        if (!candidates.isEmpty()) {
            candidates.sort(RULE_ORDER.reversed());
            IndexedRule top = candidates.get(0);
            String policy = getOnMultipleMatch(effectiveMode);
            if (!"use-last".equals(policy)) {
                for (int i = 1; i < candidates.size(); i++) {
                    IndexedRule other = candidates.get(i);
                    if (other.rule().importPrecedence() == top.rule().importPrecedence()
                            && Double.compare(other.rule().priority(), top.rule().priority()) == 0) {
                        if (other.rule().body() == top.rule().body()) {
                            continue;
                        }
                        throw new XsltDynamicError("XTDE0540",
                                "More than one template rule matches node " + nodeId + " in mode " + effectiveMode + " with the same highest priority");
                    }
                }
            }
            return DispatchResult.userRule(top.rule());
        }
        return null;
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

        DispatchResult result = resolveCandidate(candidates, effectiveMode, nodeId);
        if (result != null) {
            return result;
        }

        return fallbackBuiltIn(store, nodeId, effectiveMode);
    }

    public DispatchResult dispatchImports(NodeStore store, int nodeId, String mode, int currentImportPrecedence, int currentMinImportPrecedence) {
        String effectiveMode = (mode == null || mode.isEmpty()) ? "#default" : mode;

        List<IndexedRule> candidates = new ArrayList<>();
        for (IndexedRule indexed : indexedRules) {
            TemplateRule rule = indexed.rule();
            if (rule.importPrecedence() >= currentImportPrecedence || rule.importPrecedence() < currentMinImportPrecedence) {
                continue;
            }
            if (!modeMatches(rule.mode(), effectiveMode)) {
                continue;
            }
            if (rule.patternAst() != null && PatternMatcher.matches(rule.patternAst(), store, nodeId)) {
                candidates.add(indexed);
            }
        }

        DispatchResult result = resolveCandidate(candidates, effectiveMode, nodeId);
        if (result != null) {
            return result;
        }

        return fallbackBuiltIn(store, nodeId, effectiveMode);
    }

    public DispatchResult dispatchImports(NodeStore store, int nodeId, String mode, int currentImportPrecedence) {
        return dispatchImports(store, nodeId, mode, currentImportPrecedence, 0);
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
            if (currentIndexed != null) {
                if (RULE_ORDER.compare(indexed, currentIndexed) >= 0) {
                    continue;
                }
                if (rule.declarationId() >= 0 && rule.declarationId() == currentRule.declarationId()
                        && Double.compare(rule.priority(), currentRule.priority()) == 0) {
                    continue;
                }
            }
            if (!modeMatches(rule.mode(), effectiveMode)) {
                continue;
            }
            if (rule.patternAst() != null && PatternMatcher.matches(rule.patternAst(), store, nodeId)) {
                candidates.add(indexed);
            }
        }

        DispatchResult result = resolveCandidate(candidates, effectiveMode, nodeId);
        if (result != null) {
            return result;
        }

        return fallbackBuiltIn(store, nodeId, effectiveMode);
    }

    private DispatchResult fallbackBuiltIn(NodeStore store, int nodeId, String mode) {
        String strategy = getOnNoMatch(mode);
        byte kind = store.getNodeKind(nodeId);
        return switch (strategy) {
            case "deep-skip" -> {
                if (kind == NodeKind.DOCUMENT) {
                    yield DispatchResult.builtIn(DispatchResult.BuiltInAction.APPLY_TEMPLATES_CHILDREN);
                } else {
                    yield DispatchResult.builtIn(DispatchResult.BuiltInAction.NO_OP);
                }
            }
            case "shallow-skip" -> {
                if (kind == NodeKind.DOCUMENT || kind == NodeKind.ELEMENT) {
                    yield DispatchResult.builtIn(DispatchResult.BuiltInAction.APPLY_TEMPLATES_CHILDREN);
                } else {
                    yield DispatchResult.builtIn(DispatchResult.BuiltInAction.NO_OP);
                }
            }
            case "fail" -> {
                if (kind == NodeKind.DOCUMENT) {
                    yield DispatchResult.builtIn(DispatchResult.BuiltInAction.APPLY_TEMPLATES_CHILDREN);
                } else {
                    throw new XsltDynamicError("XTDE0555", "No template rule matches node " + nodeId + " in mode " + mode + " with on-no-match=fail");
                }
            }
            default -> {
                yield switch (kind) {
                    case NodeKind.DOCUMENT, NodeKind.ELEMENT ->
                            DispatchResult.builtIn(DispatchResult.BuiltInAction.APPLY_TEMPLATES_CHILDREN);
                    case NodeKind.TEXT, NodeKind.ATTRIBUTE ->
                            DispatchResult.builtIn(DispatchResult.BuiltInAction.VALUE_OF_STRING);
                    case NodeKind.COMMENT, NodeKind.PROCESSING_INSTRUCTION, NodeKind.NAMESPACE ->
                            DispatchResult.builtIn(DispatchResult.BuiltInAction.NO_OP);
                    default -> DispatchResult.builtIn(DispatchResult.BuiltInAction.NO_OP);
                };
            }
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
