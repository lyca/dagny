// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.LoaderUtils;
import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.compiler.xslt.model.PriorityCalculator;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.runtime.nodestore.NamePool;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages indexed rule sets per mode and provides compile-time '#all' rule merging.
 */
public final class RuleBook {

    private final Map<String, ModeRuleSet> modeRuleSets;
    private final ModeRuleSet defaultModeRuleSet;
    private final RuleChain allModeRules;
    private final List<ClassifiedRule> allModeClassifiedRules;
    private final Map<TemplateRule, Integer> ruleDeclarationOrders;

    public RuleBook(Map<String, ModeRuleSet> modeRuleSets, RuleChain allModeRules, List<ClassifiedRule> allModeClassifiedRules) {
        this(modeRuleSets, allModeRules, allModeClassifiedRules, Collections.emptyMap());
    }

    public RuleBook(Map<String, ModeRuleSet> modeRuleSets, RuleChain allModeRules, List<ClassifiedRule> allModeClassifiedRules, Map<TemplateRule, Integer> ruleDeclarationOrders) {
        this.modeRuleSets = new ConcurrentHashMap<>(modeRuleSets != null ? modeRuleSets : Map.of());
        this.defaultModeRuleSet = this.modeRuleSets.get("#default");
        this.allModeRules = allModeRules != null ? allModeRules : RuleChain.EMPTY;
        this.allModeClassifiedRules = allModeClassifiedRules != null ? List.copyOf(allModeClassifiedRules) : List.of();
        this.ruleDeclarationOrders = ruleDeclarationOrders != null ? ruleDeclarationOrders : Collections.emptyMap();
    }

    public static RuleBook fromStylesheet(Stylesheet stylesheet) {
        return fromStylesheet(stylesheet, NamePool.getDefault());
    }

    public static RuleBook fromStylesheet(Stylesheet stylesheet, NamePool namePool) {
        Objects.requireNonNull(stylesheet, "stylesheet must not be null");
        if (namePool == null) {
            namePool = NamePool.getDefault();
        }

        List<ClassifiedRule> allModeRules = new ArrayList<>();
        Map<String, List<ClassifiedRule>> modeRules = new LinkedHashMap<>();
        Map<TemplateRule, Integer> ruleDeclarationOrders = new IdentityHashMap<>();
        int declOrder = 0;

        for (int i = 0; i < stylesheet.templates().size(); i++) {
            TemplateRule rule = stylesheet.templates().get(i);
            int currentOrder = declOrder++;
            ruleDeclarationOrders.put(rule, currentOrder);

            if (rule.matchPattern() == null && rule.patternAst() == null) {
                continue;
            }

            XPathNode ast = rule.patternAst();
            if (ast == null && rule.matchPattern() != null) {
                Map<String, String> ns = new HashMap<>();
                if (stylesheet.namespaces() != null) {
                    ns.putAll(stylesheet.namespaces());
                }
                if (rule.inScopeNamespaces() != null) {
                    ns.putAll(rule.inScopeNamespaces());
                }
                ast = (ns != null && !ns.isEmpty())
                        ? XPathParser.parse(rule.matchPattern(), rule.xpathDefaultNamespace(), ns)
                        : XPathParser.parse(rule.matchPattern(), rule.xpathDefaultNamespace());
            }

            List<XPathNode> branches = ast != null ? LoaderUtils.unwrapTopLevelUnion(ast) : List.of();
            if (branches.isEmpty()) {
                branches = Collections.singletonList(ast);
            }
            boolean computeDefault = Double.isNaN(rule.priority()) || !rule.explicitPriority();

            for (XPathNode branchAst : branches) {
                double priority = computeDefault
                        ? PriorityCalculator.calculateDefaultPriority(branchAst)
                        : rule.priority();
                PatternClassification classification = PatternClassifier.classify(branchAst, namePool);
                RuleEntry entry = new RuleEntry(
                        i,
                        rule,
                        branchAst,
                        rule.importPrecedence(),
                        priority,
                        currentOrder
                );

                ClassifiedRule cr = new ClassifiedRule(entry, classification);

                if ("#all".equals(rule.mode())) {
                    allModeRules.add(cr);
                } else {
                    String effMode = (rule.mode() == null || rule.mode().isEmpty()) ? "#default" : rule.mode();
                    modeRules.computeIfAbsent(effMode, k -> new ArrayList<>()).add(cr);
                }
            }
        }

        Set<String> allModes = new LinkedHashSet<>();
        allModes.add("#default");
        if (stylesheet.modes() != null) {
            for (ModeDeclaration md : stylesheet.modes()) {
                String m = md.name();
                if ("#unnamed".equals(m) || m == null || m.isEmpty()) {
                    allModes.add("#default");
                } else {
                    allModes.add(m);
                }
            }
        }
        allModes.addAll(modeRules.keySet());

        Map<String, ModeRuleSet> builtModes = new LinkedHashMap<>();
        for (String modeName : allModes) {
            ModeRuleSet.Builder builder = ModeRuleSet.builder(modeName);
            for (ClassifiedRule cr : allModeRules) {
                builder.addRule(cr.entry(), cr.classification());
            }
            List<ClassifiedRule> specific = modeRules.get(modeName);
            if (specific != null) {
                for (ClassifiedRule cr : specific) {
                    builder.addRule(cr.entry(), cr.classification());
                }
            }
            builtModes.put(modeName, builder.build());
        }

        List<RuleEntry> allModeEntries = new ArrayList<>();
        for (ClassifiedRule cr : allModeRules) {
            allModeEntries.add(cr.entry());
        }
        RuleChain allModeChain = RuleChain.sortAndMarkConflicts(allModeEntries);

        return new RuleBook(builtModes, allModeChain, allModeRules, ruleDeclarationOrders);
    }

    public ModeRuleSet getModeRuleSet(String mode) {
        if (mode == null || mode.isEmpty() || "#unnamed".equals(mode)) {
            return defaultModeRuleSet != null ? defaultModeRuleSet : ModeRuleSet.empty("#default");
        }
        return modeRuleSets.computeIfAbsent(mode, this::buildFallbackModeRuleSet);
    }

    private ModeRuleSet buildFallbackModeRuleSet(String mode) {
        if (allModeClassifiedRules.isEmpty()) {
            return ModeRuleSet.empty(mode);
        }
        ModeRuleSet.Builder builder = ModeRuleSet.builder(mode);
        for (ClassifiedRule cr : allModeClassifiedRules) {
            builder.addRule(cr.entry(), cr.classification());
        }
        return builder.build();
    }

    public ModeRuleSet defaultModeRuleSet() {
        return defaultModeRuleSet != null ? defaultModeRuleSet : ModeRuleSet.empty("#default");
    }

    public Map<String, ModeRuleSet> modeRuleSets() {
        return Collections.unmodifiableMap(modeRuleSets);
    }

    public RuleChain allModeRules() {
        return allModeRules;
    }

    public boolean hasAllModeRules() {
        return !allModeRules.isEmpty();
    }

    public int getDeclarationOrder(TemplateRule rule) {
        if (rule == null) {
            return -1;
        }
        Integer order = ruleDeclarationOrders.get(rule);
        return order != null ? order : -1;
    }

    public record ClassifiedRule(RuleEntry entry, PatternClassification classification) {}
}
