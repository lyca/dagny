package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves template rules for XDM nodes using pre-indexed and pre-sorted {@link RuleBook} buckets.
 * Operates without runtime allocations in steady-state dispatch.
 */
public final class TemplateDispatcher {

    private static final DispatchResult BUILTIN_APPLY_TEMPLATES_CHILDREN =
            DispatchResult.builtIn(DispatchResult.BuiltInAction.APPLY_TEMPLATES_CHILDREN);
    private static final DispatchResult BUILTIN_VALUE_OF_STRING =
            DispatchResult.builtIn(DispatchResult.BuiltInAction.VALUE_OF_STRING);
    private static final DispatchResult BUILTIN_NO_OP =
            DispatchResult.builtIn(DispatchResult.BuiltInAction.NO_OP);

    private final Stylesheet stylesheet;
    private final RuleBook ruleBook;
    private final Map<String, ModeConfig> modeConfigs = new ConcurrentHashMap<>();
    private final ModeConfig defaultModeConfig;

    public TemplateDispatcher(Stylesheet stylesheet) {
        this(stylesheet, RuleBook.fromStylesheet(Objects.requireNonNull(stylesheet, "stylesheet must not be null")));
    }

    public TemplateDispatcher(Stylesheet stylesheet, NamePool namePool) {
        this(stylesheet, RuleBook.fromStylesheet(Objects.requireNonNull(stylesheet, "stylesheet must not be null"), namePool));
    }

    public TemplateDispatcher(Stylesheet stylesheet, RuleBook ruleBook) {
        this.stylesheet = Objects.requireNonNull(stylesheet, "stylesheet must not be null");
        this.ruleBook = Objects.requireNonNull(ruleBook, "ruleBook must not be null");

        this.defaultModeConfig = computeModeConfig("#default");
        this.modeConfigs.put("#default", this.defaultModeConfig);
        if (stylesheet.modes() != null) {
            for (ModeDeclaration md : stylesheet.modes()) {
                String m = md.name();
                if (m != null && !m.isEmpty() && !"#unnamed".equals(m) && !"#default".equals(m)) {
                    this.modeConfigs.put(m, computeModeConfig(m));
                }
            }
        }
    }

    public Stylesheet stylesheet() {
        return stylesheet;
    }

    public RuleBook ruleBook() {
        return ruleBook;
    }

    public DispatchResult dispatch(NodeStore store, int nodeId, String mode) {
        ModeConfig modeConfig;
        ModeRuleSet modeRuleSet;
        if (mode == null || mode.isEmpty() || "#default".equals(mode) || "#unnamed".equals(mode)) {
            modeConfig = defaultModeConfig;
            modeRuleSet = ruleBook.defaultModeRuleSet();
        } else {
            modeConfig = getModeConfig(mode);
            modeRuleSet = ruleBook.getModeRuleSet(mode);
        }

        if (nodeId >= 1_000_000_000) {
            Controller controller = Controller.current();
            Item synth = controller != null ? controller.getSyntheticItem(nodeId) : TransformRuntime.getSyntheticItem(nodeId);
            if (synth instanceof NodeItem ni) {
                store = ni.nodeStore();
                nodeId = ni.nodeId();
            } else {
                return resolveSingle(store, nodeId, modeConfig, modeRuleSet.allRules());
            }
        }

        byte kind = store.getNodeKind(nodeId);
        return switch (kind) {
            case NodeKind.ELEMENT -> {
                int fp = store.getFingerprint(nodeId);
                RuleChain specific = fp != -1 ? modeRuleSet.getElementRules(fp) : RuleChain.EMPTY;
                RuleChain wild = modeRuleSet.effectiveElementWildcards();
                yield resolveChains(store, nodeId, modeConfig, specific, wild);
            }
            case NodeKind.ATTRIBUTE -> {
                int fp = store.getFingerprint(nodeId);
                RuleChain specific = fp != -1 ? modeRuleSet.getAttributeRules(fp) : RuleChain.EMPTY;
                RuleChain wild = modeRuleSet.effectiveAttributeWildcards();
                yield resolveChains(store, nodeId, modeConfig, specific, wild);
            }
            default -> {
                RuleChain chain = modeRuleSet.getEffectiveRulesForKind(kind);
                yield resolveSingle(store, nodeId, modeConfig, chain);
            }
        };
    }

    public DispatchResult dispatchImports(NodeStore store, int nodeId, String mode, int currentImportPrecedence) {
        return dispatchImports(store, nodeId, mode, currentImportPrecedence, 0);
    }

    public DispatchResult dispatchImports(NodeStore store, int nodeId, String mode, int currentImportPrecedence, int currentMinImportPrecedence) {
        ModeConfig modeConfig;
        ModeRuleSet modeRuleSet;
        if (mode == null || mode.isEmpty() || "#default".equals(mode) || "#unnamed".equals(mode)) {
            modeConfig = defaultModeConfig;
            modeRuleSet = ruleBook.defaultModeRuleSet();
        } else {
            modeConfig = getModeConfig(mode);
            modeRuleSet = ruleBook.getModeRuleSet(mode);
        }

        if (nodeId >= 1_000_000_000) {
            Controller controller = Controller.current();
            Item synth = controller != null ? controller.getSyntheticItem(nodeId) : TransformRuntime.getSyntheticItem(nodeId);
            if (synth instanceof NodeItem ni) {
                store = ni.nodeStore();
                nodeId = ni.nodeId();
            } else {
                return resolveImportsSingle(store, nodeId, modeConfig, modeRuleSet.allRules(), currentImportPrecedence, currentMinImportPrecedence);
            }
        }

        byte kind = store.getNodeKind(nodeId);
        return switch (kind) {
            case NodeKind.ELEMENT -> {
                int fp = store.getFingerprint(nodeId);
                RuleChain specific = fp != -1 ? modeRuleSet.getElementRules(fp) : RuleChain.EMPTY;
                RuleChain wild = modeRuleSet.effectiveElementWildcards();
                yield resolveImportsChains(store, nodeId, modeConfig, specific, wild, currentImportPrecedence, currentMinImportPrecedence);
            }
            case NodeKind.ATTRIBUTE -> {
                int fp = store.getFingerprint(nodeId);
                RuleChain specific = fp != -1 ? modeRuleSet.getAttributeRules(fp) : RuleChain.EMPTY;
                RuleChain wild = modeRuleSet.effectiveAttributeWildcards();
                yield resolveImportsChains(store, nodeId, modeConfig, specific, wild, currentImportPrecedence, currentMinImportPrecedence);
            }
            default -> {
                RuleChain chain = modeRuleSet.getEffectiveRulesForKind(kind);
                yield resolveImportsSingle(store, nodeId, modeConfig, chain, currentImportPrecedence, currentMinImportPrecedence);
            }
        };
    }

    public DispatchResult dispatchNextMatch(NodeStore store, int nodeId, String mode, TemplateRule currentRule) {
        if (currentRule == null) {
            return dispatch(store, nodeId, mode);
        }

        ModeConfig modeConfig;
        ModeRuleSet modeRuleSet;
        if (mode == null || mode.isEmpty() || "#default".equals(mode) || "#unnamed".equals(mode)) {
            modeConfig = defaultModeConfig;
            modeRuleSet = ruleBook.defaultModeRuleSet();
        } else {
            modeConfig = getModeConfig(mode);
            modeRuleSet = ruleBook.getModeRuleSet(mode);
        }

        if (nodeId >= 1_000_000_000) {
            Controller controller = Controller.current();
            Item synth = controller != null ? controller.getSyntheticItem(nodeId) : TransformRuntime.getSyntheticItem(nodeId);
            if (synth instanceof NodeItem ni) {
                store = ni.nodeStore();
                nodeId = ni.nodeId();
            } else {
                int currentDeclOrder = ruleBook.getDeclarationOrder(currentRule);
                return resolveNextMatchSingle(store, nodeId, modeConfig, modeRuleSet.allRules(), currentRule, currentDeclOrder);
            }
        }

        int currentDeclOrder = ruleBook.getDeclarationOrder(currentRule);
        byte kind = store.getNodeKind(nodeId);
        return switch (kind) {
            case NodeKind.ELEMENT -> {
                int fp = store.getFingerprint(nodeId);
                RuleChain specific = fp != -1 ? modeRuleSet.getElementRules(fp) : RuleChain.EMPTY;
                RuleChain wild = modeRuleSet.effectiveElementWildcards();
                yield resolveNextMatchChains(store, nodeId, modeConfig, specific, wild, currentRule, currentDeclOrder);
            }
            case NodeKind.ATTRIBUTE -> {
                int fp = store.getFingerprint(nodeId);
                RuleChain specific = fp != -1 ? modeRuleSet.getAttributeRules(fp) : RuleChain.EMPTY;
                RuleChain wild = modeRuleSet.effectiveAttributeWildcards();
                yield resolveNextMatchChains(store, nodeId, modeConfig, specific, wild, currentRule, currentDeclOrder);
            }
            default -> {
                RuleChain chain = modeRuleSet.getEffectiveRulesForKind(kind);
                yield resolveNextMatchSingle(store, nodeId, modeConfig, chain, currentRule, currentDeclOrder);
            }
        };
    }

    private DispatchResult resolveChains(NodeStore store, int nodeId, ModeConfig modeConfig, RuleChain specific, RuleChain wild) {
        if (specific.isEmpty()) {
            return resolveSingle(store, nodeId, modeConfig, wild);
        }
        if (wild.isEmpty()) {
            return resolveSingle(store, nodeId, modeConfig, specific);
        }
        return resolveTwoChains(store, nodeId, modeConfig, specific, wild);
    }

    private DispatchResult resolveImportsChains(NodeStore store, int nodeId, ModeConfig modeConfig, RuleChain specific, RuleChain wild, int maxPrec, int minPrec) {
        if (specific.isEmpty()) {
            return resolveImportsSingle(store, nodeId, modeConfig, wild, maxPrec, minPrec);
        }
        if (wild.isEmpty()) {
            return resolveImportsSingle(store, nodeId, modeConfig, specific, maxPrec, minPrec);
        }
        return resolveImportsTwoChains(store, nodeId, modeConfig, specific, wild, maxPrec, minPrec);
    }

    private DispatchResult resolveNextMatchChains(NodeStore store, int nodeId, ModeConfig modeConfig, RuleChain specific, RuleChain wild, TemplateRule currentRule, int currentDeclOrder) {
        if (specific.isEmpty()) {
            return resolveNextMatchSingle(store, nodeId, modeConfig, wild, currentRule, currentDeclOrder);
        }
        if (wild.isEmpty()) {
            return resolveNextMatchSingle(store, nodeId, modeConfig, specific, currentRule, currentDeclOrder);
        }
        return resolveNextMatchTwoChains(store, nodeId, modeConfig, specific, wild, currentRule, currentDeclOrder);
    }

    private DispatchResult resolveSingle(NodeStore store, int nodeId, ModeConfig modeConfig, RuleChain chain) {
        if (chain.isEmpty()) {
            return fallbackBuiltIn(store, nodeId, modeConfig);
        }
        RuleEntry[] entries = chain.rawEntries();
        int len = entries.length;
        RuleEntry winningEntry = null;

        for (int i = 0; i < len; i++) {
            RuleEntry cand = entries[i];
            if (winningEntry == null) {
                if (matches(cand, store, nodeId)) {
                    if (modeConfig.isUseLast() || !cand.hasConflict()) {
                        return cand.dispatchResult();
                    }
                    winningEntry = cand;
                }
            } else {
                if (cand.importPrecedence() != winningEntry.importPrecedence()
                        || Double.compare(cand.priority(), winningEntry.priority()) != 0) {
                    break;
                }
                if (matches(cand, store, nodeId) && !winningEntry.isSameDeclaration(cand)) {
                    throw new XsltDynamicError("XTDE0540",
                            "More than one template rule matches node " + nodeId + " in mode " + modeConfig.mode() + " with the same highest priority");
                }
            }
        }

        if (winningEntry != null) {
            return winningEntry.dispatchResult();
        }

        return fallbackBuiltIn(store, nodeId, modeConfig);
    }

    private DispatchResult resolveTwoChains(NodeStore store, int nodeId, ModeConfig modeConfig, RuleChain specific, RuleChain wild) {
        RuleEntry[] spec = specific.rawEntries();
        RuleEntry[] wld = wild.rawEntries();
        int specLen = spec.length;
        int wildLen = wld.length;
        int i = 0;
        int j = 0;

        RuleEntry winningEntry = null;

        while (i < specLen || j < wildLen) {
            RuleEntry cand;
            if (j >= wildLen || (i < specLen && RuleEntry.COMPARATOR.compare(spec[i], wld[j]) <= 0)) {
                cand = spec[i++];
            } else {
                cand = wld[j++];
            }

            if (winningEntry == null) {
                if (matches(cand, store, nodeId)) {
                    if (modeConfig.isUseLast()) {
                        return cand.dispatchResult();
                    }
                    winningEntry = cand;
                }
            } else {
                if (cand.importPrecedence() != winningEntry.importPrecedence()
                        || Double.compare(cand.priority(), winningEntry.priority()) != 0) {
                    break;
                }
                if (matches(cand, store, nodeId) && !winningEntry.isSameDeclaration(cand)) {
                    throw new XsltDynamicError("XTDE0540",
                            "More than one template rule matches node " + nodeId + " in mode " + modeConfig.mode() + " with the same highest priority");
                }
            }
        }

        if (winningEntry != null) {
            return winningEntry.dispatchResult();
        }

        return fallbackBuiltIn(store, nodeId, modeConfig);
    }

    private DispatchResult resolveImportsSingle(NodeStore store, int nodeId, ModeConfig modeConfig, RuleChain chain, int maxPrec, int minPrec) {
        if (chain.isEmpty()) {
            return fallbackBuiltIn(store, nodeId, modeConfig);
        }
        RuleEntry[] entries = chain.rawEntries();
        int len = entries.length;
        RuleEntry winningEntry = null;

        for (int i = 0; i < len; i++) {
            RuleEntry cand = entries[i];
            int prec = cand.importPrecedence();
            if (prec >= maxPrec) {
                continue;
            }
            if (prec < minPrec) {
                break;
            }

            if (winningEntry == null) {
                if (matches(cand, store, nodeId)) {
                    if (modeConfig.isUseLast() || !cand.hasConflict()) {
                        return cand.dispatchResult();
                    }
                    winningEntry = cand;
                }
            } else {
                if (cand.importPrecedence() != winningEntry.importPrecedence()
                        || Double.compare(cand.priority(), winningEntry.priority()) != 0) {
                    break;
                }
                if (matches(cand, store, nodeId) && !winningEntry.isSameDeclaration(cand)) {
                    throw new XsltDynamicError("XTDE0540",
                            "More than one template rule matches node " + nodeId + " in mode " + modeConfig.mode() + " with the same highest priority");
                }
            }
        }

        if (winningEntry != null) {
            return winningEntry.dispatchResult();
        }

        return fallbackBuiltIn(store, nodeId, modeConfig);
    }

    private DispatchResult resolveImportsTwoChains(NodeStore store, int nodeId, ModeConfig modeConfig, RuleChain specific, RuleChain wild, int maxPrec, int minPrec) {
        RuleEntry[] spec = specific.rawEntries();
        RuleEntry[] wld = wild.rawEntries();
        int specLen = spec.length;
        int wildLen = wld.length;
        int i = 0;
        int j = 0;

        RuleEntry winningEntry = null;

        while (i < specLen || j < wildLen) {
            RuleEntry cand;
            if (j >= wildLen || (i < specLen && RuleEntry.COMPARATOR.compare(spec[i], wld[j]) <= 0)) {
                cand = spec[i++];
            } else {
                cand = wld[j++];
            }

            int prec = cand.importPrecedence();
            if (prec >= maxPrec) {
                continue;
            }
            if (prec < minPrec) {
                break;
            }

            if (winningEntry == null) {
                if (matches(cand, store, nodeId)) {
                    if (modeConfig.isUseLast()) {
                        return cand.dispatchResult();
                    }
                    winningEntry = cand;
                }
            } else {
                if (cand.importPrecedence() != winningEntry.importPrecedence()
                        || Double.compare(cand.priority(), winningEntry.priority()) != 0) {
                    break;
                }
                if (matches(cand, store, nodeId) && !winningEntry.isSameDeclaration(cand)) {
                    throw new XsltDynamicError("XTDE0540",
                            "More than one template rule matches node " + nodeId + " in mode " + modeConfig.mode() + " with the same highest priority");
                }
            }
        }

        if (winningEntry != null) {
            return winningEntry.dispatchResult();
        }

        return fallbackBuiltIn(store, nodeId, modeConfig);
    }

    private DispatchResult resolveNextMatchSingle(NodeStore store, int nodeId, ModeConfig modeConfig, RuleChain chain, TemplateRule currentRule, int currentDeclOrder) {
        if (chain.isEmpty()) {
            return fallbackBuiltIn(store, nodeId, modeConfig);
        }
        RuleEntry[] entries = chain.rawEntries();
        int len = entries.length;
        int ruleIdx = chain.indexOf(currentRule);
        int start = ruleIdx >= 0 ? ruleIdx + 1 : 0;

        RuleEntry winningEntry = null;

        for (int i = start; i < len; i++) {
            RuleEntry cand = entries[i];
            if (ruleIdx < 0 && !isAfter(cand, currentRule, currentDeclOrder)) {
                continue;
            }
            if (isSameDeclarationAndPriority(cand, currentRule)) {
                continue;
            }

            if (winningEntry == null) {
                if (matches(cand, store, nodeId)) {
                    if (modeConfig.isUseLast() || !cand.hasConflict()) {
                        return cand.dispatchResult();
                    }
                    winningEntry = cand;
                }
            } else {
                if (cand.importPrecedence() != winningEntry.importPrecedence()
                        || Double.compare(cand.priority(), winningEntry.priority()) != 0) {
                    break;
                }
                if (matches(cand, store, nodeId) && !winningEntry.isSameDeclaration(cand)) {
                    throw new XsltDynamicError("XTDE0540",
                            "More than one template rule matches node " + nodeId + " in mode " + modeConfig.mode() + " with the same highest priority");
                }
            }
        }

        if (winningEntry != null) {
            return winningEntry.dispatchResult();
        }

        return fallbackBuiltIn(store, nodeId, modeConfig);
    }

    private DispatchResult resolveNextMatchTwoChains(NodeStore store, int nodeId, ModeConfig modeConfig, RuleChain specific, RuleChain wild, TemplateRule currentRule, int currentDeclOrder) {
        RuleEntry[] spec = specific.rawEntries();
        RuleEntry[] wld = wild.rawEntries();
        int specLen = spec.length;
        int wildLen = wld.length;
        int i = 0;
        int j = 0;

        int specIdx = specific.indexOf(currentRule);
        if (specIdx >= 0) {
            i = specIdx + 1;
        }
        int wildIdx = wild.indexOf(currentRule);
        if (wildIdx >= 0) {
            j = wildIdx + 1;
        }

        RuleEntry winningEntry = null;

        while (i < specLen || j < wildLen) {
            RuleEntry cand;
            if (j >= wildLen || (i < specLen && RuleEntry.COMPARATOR.compare(spec[i], wld[j]) <= 0)) {
                cand = spec[i++];
            } else {
                cand = wld[j++];
            }

            if (!isAfter(cand, currentRule, currentDeclOrder)) {
                continue;
            }
            if (isSameDeclarationAndPriority(cand, currentRule)) {
                continue;
            }

            if (winningEntry == null) {
                if (matches(cand, store, nodeId)) {
                    if (modeConfig.isUseLast()) {
                        return cand.dispatchResult();
                    }
                    winningEntry = cand;
                }
            } else {
                if (cand.importPrecedence() != winningEntry.importPrecedence()
                        || Double.compare(cand.priority(), winningEntry.priority()) != 0) {
                    break;
                }
                if (matches(cand, store, nodeId) && !winningEntry.isSameDeclaration(cand)) {
                    throw new XsltDynamicError("XTDE0540",
                            "More than one template rule matches node " + nodeId + " in mode " + modeConfig.mode() + " with the same highest priority");
                }
            }
        }

        if (winningEntry != null) {
            return winningEntry.dispatchResult();
        }

        return fallbackBuiltIn(store, nodeId, modeConfig);
    }

    private static boolean isAfter(RuleEntry cand, TemplateRule currentRule, int currentDeclOrder) {
        if (cand.rule() == currentRule) {
            return false;
        }
        int precCmp = Integer.compare(cand.importPrecedence(), currentRule.importPrecedence());
        if (precCmp != 0) {
            return precCmp < 0;
        }
        int prioCmp = Double.compare(cand.priority(), currentRule.priority());
        if (prioCmp != 0) {
            return prioCmp < 0;
        }
        if (currentDeclOrder >= 0 && cand.declarationOrder() >= 0) {
            return cand.declarationOrder() < currentDeclOrder;
        }
        return false;
    }

    private static boolean isSameDeclarationAndPriority(RuleEntry cand, TemplateRule currentRule) {
        if (currentRule.declarationId() >= 0 && cand.rule().declarationId() == currentRule.declarationId()
                && Double.compare(cand.priority(), currentRule.priority()) == 0) {
            return true;
        }
        return cand.rule().body() != null && cand.rule().body() == currentRule.body()
                && Double.compare(cand.priority(), currentRule.priority()) == 0;
    }

    private static boolean matches(RuleEntry cand, NodeStore store, int nodeId) {
        return cand.patternAst() != null && PatternMatcher.matches(cand.patternAst(), store, nodeId);
    }

    private DispatchResult fallbackBuiltIn(NodeStore store, int nodeId, ModeConfig modeConfig) {
        String strategy = modeConfig.onNoMatch();
        byte kind = store.getNodeKind(nodeId);
        return switch (strategy) {
            case "deep-skip" -> {
                if (kind == NodeKind.DOCUMENT) {
                    yield BUILTIN_APPLY_TEMPLATES_CHILDREN;
                } else {
                    yield BUILTIN_NO_OP;
                }
            }
            case "shallow-skip" -> {
                if (kind == NodeKind.DOCUMENT || kind == NodeKind.ELEMENT) {
                    yield BUILTIN_APPLY_TEMPLATES_CHILDREN;
                } else {
                    yield BUILTIN_NO_OP;
                }
            }
            case "fail" -> {
                if (kind == NodeKind.DOCUMENT) {
                    yield BUILTIN_APPLY_TEMPLATES_CHILDREN;
                } else {
                    throw new XsltDynamicError("XTDE0555",
                            "No template rule matches node " + nodeId + " in mode " + modeConfig.mode() + " with on-no-match=fail");
                }
            }
            default -> {
                yield switch (kind) {
                    case NodeKind.DOCUMENT, NodeKind.ELEMENT -> BUILTIN_APPLY_TEMPLATES_CHILDREN;
                    case NodeKind.TEXT, NodeKind.ATTRIBUTE -> BUILTIN_VALUE_OF_STRING;
                    case NodeKind.COMMENT, NodeKind.PROCESSING_INSTRUCTION, NodeKind.NAMESPACE -> BUILTIN_NO_OP;
                    default -> BUILTIN_NO_OP;
                };
            }
        };
    }

    private ModeConfig computeModeConfig(String mode) {
        String effMode = (mode == null || mode.isEmpty() || "#unnamed".equals(mode)) ? "#default" : mode;
        boolean isBc = false;
        if (stylesheet.version() != null) {
            try {
                isBc = Double.parseDouble(stylesheet.version()) < 3.0;
            } catch (Exception ignored) {}
        }
        String onMultipleMatch = "use-last";
        String onNoMatch = "text-only-copy";
        if (stylesheet.modes() != null) {
            for (ModeDeclaration md : stylesheet.modes()) {
                if (md.name().equals(effMode) || ("#default".equals(effMode) && "#unnamed".equals(md.name()))) {
                    if (md.onMultipleMatch() != null) {
                        onMultipleMatch = md.onMultipleMatch();
                    }
                    if (md.onNoMatch() != null) {
                        onNoMatch = md.onNoMatch();
                    }
                    break;
                }
            }
        }
        boolean isUseLast = isBc || "use-last".equals(onMultipleMatch);
        return new ModeConfig(effMode, onMultipleMatch, onNoMatch, isUseLast);
    }

    private ModeConfig getModeConfig(String mode) {
        if (mode == null || mode.isEmpty() || "#unnamed".equals(mode) || "#default".equals(mode)) {
            return defaultModeConfig;
        }
        return modeConfigs.computeIfAbsent(mode, this::computeModeConfig);
    }

    public record ModeConfig(String mode, String onMultipleMatch, String onNoMatch, boolean isUseLast) {}
}
