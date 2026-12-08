// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AccumulatorRule;
import de.lyca.dagny.compiler.xslt.model.ApplyTemplatesInstruction;
import de.lyca.dagny.compiler.xslt.model.AssertInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.CommentInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyOfInstruction;
import de.lyca.dagny.compiler.xslt.model.DocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.ElementInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.MapEntryInstruction;
import de.lyca.dagny.compiler.xslt.model.MapInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeSourceDefinition;
import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.compiler.xslt.model.NextIterationInstruction;
import de.lyca.dagny.compiler.xslt.model.NumberInstruction;
import de.lyca.dagny.compiler.xslt.model.OnEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.OnNonEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.ProcessingInstructionInstruction;
import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WherePopulatedInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.XsltStaticError;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Core Streamability Checker for XSLT 3.0 streaming analysis.
 * Analyzes modes, accumulators, templates, functions, attribute sets, and XSLT instructions,
 * delegating XPath posture/sweep and pattern analysis to {@link XPathStreamabilityAnalyzer}.
 */
public final class StreamabilityChecker {

    private final XPathStreamabilityAnalyzer xpathAnalyzer = new XPathStreamabilityAnalyzer();
    private Stylesheet currentStylesheet;
    private boolean deferNestedStreamConstructs;

    public StreamabilityChecker() {}

    public static Stylesheet checkStylesheet(Stylesheet stylesheet) {
        return checkStylesheet(stylesheet, StreamingFallbackPolicy.STRICT);
    }

    public static Stylesheet checkStylesheet(Stylesheet stylesheet, StreamingFallbackPolicy policy) {
        if (stylesheet == null) return null;
        return new StreamabilityChecker().verifyStylesheet(stylesheet, policy);
    }

    public void verifyStylesheet(Stylesheet stylesheet) {
        verifyStylesheet(stylesheet, StreamingFallbackPolicy.STRICT);
    }

    public Stylesheet verifyStylesheet(Stylesheet stylesheet, StreamingFallbackPolicy policy) {
        if (stylesheet == null) return null;
        StreamingFallbackPolicy effPolicy = policy != null ? policy : StreamingFallbackPolicy.STRICT;
        boolean fallback = effPolicy == StreamingFallbackPolicy.FALLBACK_TO_NON_STREAMING;
        boolean hasSourceDoc = StreamabilityAstWalkers.containsSourceDocument(stylesheet);

        Set<String> streamableModes = new HashSet<>();
        for (ModeDeclaration mode : stylesheet.modes()) {
            if (mode.streamable()) {
                streamableModes.add(normalizeModeName(mode.name(), "#default"));
            }
        }

        boolean hasStreamableAcc = stylesheet.accumulators().stream().anyMatch(AccumulatorDefinition::streamable);
        boolean hasStreamableFunc = stylesheet.functions().stream()
                .anyMatch(func -> func.streamability() != null && !"unclassified".equals(func.streamability()));
        boolean hasStreamableAttrSet = stylesheet.attributeSets().stream().anyMatch(AttributeSetDefinition::streamable);

        if (streamableModes.isEmpty() && !hasStreamableAcc && !hasStreamableFunc && !hasStreamableAttrSet && !hasSourceDoc) {
            return stylesheet;
        }

        Stylesheet working = stylesheet;
        this.currentStylesheet = working;
        this.xpathAnalyzer.currentStylesheet = working;
        try {
            Set<String> downgradedAccumulators = new HashSet<>();
            if (hasStreamableAcc) {
                working = StreamabilityFallbackRewriter.checkAccumulatorsWithFallback(this, working, fallback, downgradedAccumulators);
            }
            if (hasStreamableFunc) {
                working = StreamabilityFallbackRewriter.checkFunctionsWithFallback(this, working, fallback);
            }
            if (hasStreamableAttrSet) {
                working = checkAttributeSetsWithFallback(working, fallback);
            }
            this.currentStylesheet = working;
            this.xpathAnalyzer.currentStylesheet = working;

            Set<String> downgradedModes = new HashSet<>();
            if (fallback && !downgradedAccumulators.isEmpty()) {
                for (ModeDeclaration md : working.modes()) {
                    if (md.streamable() && modeUsesDowngradedAccumulator(md, downgradedAccumulators)) {
                        downgradedModes.add(normalizeModeName(md.name(), "#default"));
                    }
                }
            }

            String defMode = normalizeModeName(working.defaultMode(), "#default");
            this.deferNestedStreamConstructs = fallback;
            try {
                for (TemplateRule template : working.templates()) {
                    String tm = normalizeModeName(template.mode(), defMode);
                    boolean applies = streamableModes.contains(tm) || ("#all".equals(tm) && !streamableModes.isEmpty());
                    if (!applies) {
                        if (!fallback && hasSourceDoc && template.body() != null) {
                            scanForStreamableConstructs(template.body());
                        }
                        continue;
                    }
                    if (fallback && !"#all".equals(tm) && downgradedModes.contains(tm)) continue;
                    try {
                        verifyTemplateRule(template, true);
                    } catch (XsltStaticError e) {
                        if (fallback && "XTSE3430".equals(e.getErrorCode())) {
                            if ("#all".equals(tm)) {
                                downgradedModes.addAll(streamableModes);
                            } else {
                                downgradedModes.add(tm);
                            }
                        } else {
                            throw e;
                        }
                    }
                }
            } finally {
                this.deferNestedStreamConstructs = false;
            }

            if (!fallback) {
                if (hasSourceDoc) {
                    for (VariableInstruction var : working.globalVariables()) {
                        if (var.body() != null) scanForStreamableConstructs(var.body());
                    }
                }
                return working;
            }

            if (!downgradedModes.isEmpty()) {
                working = downgradeModes(working, downgradedModes);
                this.currentStylesheet = working;
                this.xpathAnalyzer.currentStylesheet = working;
            }

            return StreamabilityFallbackRewriter.processNestedStreams(
                    working, this, downgradedAccumulators, downgradedModes, defMode, fallback);
        } finally {
            this.currentStylesheet = null;
            this.xpathAnalyzer.currentStylesheet = null;
        }
    }

    private Stylesheet checkAttributeSetsWithFallback(Stylesheet sheet, boolean fallback) {
        List<AttributeSetDefinition> next = null;
        for (int i = 0; i < sheet.attributeSets().size(); i++) {
            AttributeSetDefinition asd = sheet.attributeSets().get(i);
            if (!asd.streamable()) continue;
            try { verifyAttributeSet(asd); }
            catch (XsltStaticError e) {
                if (fallback && "XTSE3430".equals(e.getErrorCode())) {
                    if (next == null) next = new java.util.ArrayList<>(sheet.attributeSets());
                    next.set(i, asd.withStreamable(false));
                } else { throw e; }
            }
        }
        return next != null ? sheet.withAttributeSets(next) : sheet;
    }

    private static Stylesheet downgradeModes(Stylesheet sheet, Set<String> downgradedModes) {
        List<ModeDeclaration> next = new java.util.ArrayList<>(sheet.modes());
        boolean changed = false;
        for (int i = 0; i < next.size(); i++) {
            ModeDeclaration md = next.get(i);
            if (md.streamable() && downgradedModes.contains(normalizeModeName(md.name(), "#default"))) {
                next.set(i, md.withStreamable(false));
                changed = true;
            }
        }
        return changed ? sheet.withModes(next) : sheet;
    }

    private static boolean modeUsesDowngradedAccumulator(ModeDeclaration md, Set<String> downgraded) {
        if (md.useAccumulators() == null || md.useAccumulators().isEmpty()) return false;
        if (md.useAccumulators().contains("#all")) return true;
        for (String acc : md.useAccumulators()) {
            if (downgraded.contains(acc)) return true;
            String local = StreamabilityAstWalkers.extractLocal(acc);
            for (String d : downgraded) {
                if (d.equals(local) || StreamabilityAstWalkers.extractLocal(d).equals(local)) return true;
            }
        }
        return false;
    }

    static String normalizeModeName(String mode, String fallback) {
        return (mode == null || mode.isEmpty() || "#unnamed".equals(mode)) ? fallback : mode;
    }

    public static void checkAccumulator(AccumulatorDefinition acc) {
        new StreamabilityChecker().verifyAccumulator(acc);
    }

    void verifyAccumulator(AccumulatorDefinition acc) {
        if (acc.initialValueAst() != null) {
            StreamabilityType initType = analyzeExpr(acc.initialValueAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false);
            if (initType.isConsuming() || !initType.isGrounded()) {
                throw new XsltStaticError("XTSE3430", "Initial-value expression of streamable accumulator must be motionless: " + acc.initialValue());
            }
        }
        for (AccumulatorRule rule : acc.rules()) {
            if (rule.matchAst() != null) {
                XPathStreamabilityAnalyzer.checkPatternStreamability(rule.matchAst());
            }
            StreamabilityType ruleCtx = XPathStreamabilityAnalyzer.isLeafMatch(rule.matchAst())
                    ? StreamabilityType.GROUNDED_MOTIONLESS
                    : StreamabilityType.STRIDING_MOTIONLESS;
            boolean isEnd = "end".equalsIgnoreCase(rule.phase()) || "end-tag".equalsIgnoreCase(rule.phase());
            if (rule.selectAst() != null) {
                StreamabilityType sType = analyzeExpr(rule.selectAst(), ruleCtx, true, true, isEnd);
                if (sType.isConsuming() || !sType.isGrounded()) {
                    throw new XsltStaticError("XTSE3430", "Select expression in streamable accumulator-rule must be motionless and grounded: " + rule.select());
                }
            }
            if (rule.body() != null && !rule.body().isEmpty()) {
                checkInstructionList(rule.body(), ruleCtx, true, true, isEnd, false);
            }
        }
    }

    public static void checkTemplateRule(TemplateRule rule) {
        checkTemplateRule(rule, false);
    }

    public static void checkTemplateRule(TemplateRule rule, boolean inStreamableMode) {
        new StreamabilityChecker().verifyTemplateRule(rule, inStreamableMode);
    }

    private void verifyTemplateRule(TemplateRule rule, boolean inStreamableMode) {
        if (inStreamableMode && rule.backwardsCompatible()) {
            throw new XsltStaticError("XTSE3430", "A template rule in 1.0 compatibility mode is roaming and free-ranging in a streamable mode");
        }
        if (rule.patternAst() != null) {
            XPathStreamabilityAnalyzer.checkPatternStreamability(rule.patternAst());
        }
        if (rule.body() != null && !rule.body().isEmpty()) {
            checkInstructionList(rule.body(), StreamabilityType.STRIDING_MOTIONLESS, true, inStreamableMode, false, false);
        }
    }

    public static void checkAttributeSet(AttributeSetDefinition asd) {
        new StreamabilityChecker().verifyAttributeSet(asd);
    }

    void verifyAttributeSet(AttributeSetDefinition asd) {
        if (asd.attributes() != null) {
            for (AttributeInstruction attr : asd.attributes()) {
                XPathNode ast = attr.selectAst() != null ? attr.selectAst()
                        : (attr.select() != null ? XPathParser.parse(attr.select()) : null);
                if (ast != null) {
                    StreamabilityType type = analyzeExpr(ast, StreamabilityType.STRIDING_MOTIONLESS, true, true, false);
                    if (!type.isMotionless() || !type.isGrounded()) {
                        throw new XsltStaticError("XTSE3430", "Attribute in streamable attribute-set must be motionless and grounded: " + attr.nameAvt());
                    }
                }
            }
        }
    }

    private void checkAttributeSetsUsed(List<String> useAttributeSets) {
        if (useAttributeSets == null || useAttributeSets.isEmpty() || currentStylesheet == null) return;
        for (String asName : useAttributeSets) {
            AttributeSetDefinition asd = findAttributeSet(currentStylesheet, asName);
            if (asd != null && !asd.streamable()) {
                throw new XsltStaticError("XTSE3430", "Attribute set used in streaming context must be declared streamable: " + asName);
            }
        }
    }

    private static AttributeSetDefinition findAttributeSet(Stylesheet sheet, String name) {
        if (sheet == null || sheet.attributeSets() == null) return null;
        String local = StreamabilityAstWalkers.extractLocal(name);
        for (AttributeSetDefinition asd : sheet.attributeSets()) {
            if (asd.name().equals(name) || StreamabilityAstWalkers.extractLocal(asd.name()).equals(local)) {
                return asd;
            }
        }
        return null;
    }

    public static void checkFunction(FunctionDefinition func) {
        new StreamabilityChecker().verifyFunction(func);
    }

    void verifyFunction(FunctionDefinition func) {
        FunctionStreamabilityAnalyzer.verifyFunction(func, xpathAnalyzer);
    }

    public static void checkForEach(ForEachInstruction forEach, StreamabilityType contextType, boolean inStreamableContext) {
        checkForEach(forEach, contextType, inStreamableContext, false, false);
    }

    public static void checkForEach(ForEachInstruction forEach, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode) {
        checkForEach(forEach, contextType, inStreamableContext, inStreamableMode, false);
    }

    public static void checkForEach(ForEachInstruction forEach, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean insideNodeConstructor) {
        new StreamabilityChecker().verifyForEach(forEach, contextType, inStreamableContext, inStreamableMode, insideNodeConstructor);
    }

    private void verifyForEach(ForEachInstruction forEach, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean insideNodeConstructor) {
        StreamabilityType selectType = analyzeExpr(forEach.selectAst(), contextType, inStreamableContext, inStreamableMode, false);
        if (inStreamableContext || selectType.isStriding() || selectType.isCrawling()) {
            StreamabilityType itemType = selectType.isGrounded() ? StreamabilityType.GROUNDED_MOTIONLESS
                    : (selectType.isCrawling() ? StreamabilityType.CRAWLING_MOTIONLESS : StreamabilityType.STRIDING_MOTIONLESS);
            int bodyConsuming = checkInstructionList(forEach.body(), itemType, true, inStreamableMode, false, insideNodeConstructor);
            if (selectType.isCrawling() && bodyConsuming > 0) {
                throw new XsltStaticError("XTSE3430", "Crawling for-each cannot have consuming body on streamed input");
            }
            if ((inStreamableContext || inStreamableMode) && bodyConsuming > 0 && selectType.isGrounded()) {
                throw new XsltStaticError("XTSE3430", "for-each with grounded select cannot have consuming body on streamed input");
            }
        }
    }

    private boolean isUngroundedProng(XsltInstruction prong, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode) {
        if (prong instanceof SequenceInstruction seq && seq.selectAst() != null) {
            return !analyzeExpr(seq.selectAst(), contextType, inStreamableContext, inStreamableMode, false).isGrounded();
        }
        return false;
    }

    public static void checkForEachGroup(ForEachGroupInstruction feg, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean insideNodeConstructor) {
        new StreamabilityChecker().verifyForEachGroup(feg, contextType, inStreamableContext, inStreamableMode, insideNodeConstructor);
    }

    private void verifyForEachGroup(ForEachGroupInstruction feg, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean insideNodeConstructor) {
        XPathNode selectAst = feg.selectAst() != null ? feg.selectAst() : (feg.select() != null ? XPathParser.parse(feg.select()) : null);
        StreamabilityType selectType = analyzeExpr(selectAst, contextType, inStreamableContext, inStreamableMode, false);
        boolean streamableIteration = (inStreamableContext || selectType.isStriding() || selectType.isCrawling()) && !selectType.isGrounded();

        boolean prevFeg = xpathAnalyzer.insideForEachGroup;
        StreamabilityType prevPop = xpathAnalyzer.forEachGroupPopulation;
        try {
            xpathAnalyzer.insideForEachGroup = (true);
            xpathAnalyzer.forEachGroupPopulation = (selectType);
            if (streamableIteration) {
                if (selectType.isRoaming()) {
                    throw new XsltStaticError("XTSE3430", "Streamed xsl:for-each-group cannot have roaming population");
                }
                if (feg.sorts() != null && !feg.sorts().isEmpty()) {
                    throw new XsltStaticError("XTSE3430", "Sorting is not allowed on streamed xsl:for-each-group");
                }
                if (feg.groupByAst() != null && !analyzeExpr(feg.groupByAst(), StreamabilityType.STRIDING_MOTIONLESS, true, inStreamableMode, false).isMotionless()) {
                    throw new XsltStaticError("XTSE3430", "xsl:for-each-group group-by expression must be motionless on streamed input");
                }
                if (feg.groupAdjacentAst() != null && !analyzeExpr(feg.groupAdjacentAst(), StreamabilityType.STRIDING_MOTIONLESS, true, inStreamableMode, false).isMotionless()) {
                    throw new XsltStaticError("XTSE3430", "xsl:for-each-group group-adjacent expression must be motionless on streamed input");
                }
                if (feg.groupStartingWithAst() != null) {
                    XPathStreamabilityAnalyzer.checkPatternStreamability(feg.groupStartingWithAst());
                }
                if (feg.groupEndingWithAst() != null) {
                    XPathStreamabilityAnalyzer.checkPatternStreamability(feg.groupEndingWithAst());
                }
                int bodyConsuming = checkInstructionList(feg.body(), StreamabilityType.STRIDING_MOTIONLESS, true, inStreamableMode, false, insideNodeConstructor);
                if (selectType.isCrawling() && bodyConsuming > 0) {
                    throw new XsltStaticError("XTSE3430", "Crawling for-each-group cannot have consuming body on streamed input");
                }
            } else if (feg.body() != null) {
                checkInstructionList(feg.body(), StreamabilityType.GROUNDED_MOTIONLESS, false, inStreamableMode, false, insideNodeConstructor);
            }
        } finally {
            xpathAnalyzer.insideForEachGroup = (prevFeg);
            xpathAnalyzer.forEachGroupPopulation = (prevPop);
        }
    }

    public static void checkIterate(IterateInstruction iterate, StreamabilityType contextType, boolean inStreamableContext) {
        checkIterate(iterate, contextType, inStreamableContext, false, false);
    }

    public static void checkIterate(IterateInstruction iterate, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode) {
        checkIterate(iterate, contextType, inStreamableContext, inStreamableMode, false);
    }

    public static void checkIterate(IterateInstruction iterate, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean insideNodeConstructor) {
        new StreamabilityChecker().verifyIterate(iterate, contextType, inStreamableContext, inStreamableMode, insideNodeConstructor);
    }

    private void verifyIterate(IterateInstruction iterate, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean insideNodeConstructor) {
        XPathNode selectAst = iterate.selectAst() != null ? iterate.selectAst() : (iterate.select() != null ? XPathParser.parse(iterate.select()) : null);
        StreamabilityType selectType = analyzeExpr(selectAst, contextType, inStreamableContext, inStreamableMode, false);
        if (inStreamableContext || selectType.isStriding() || selectType.isCrawling()) {
            StreamabilityType itemType = selectType.isGrounded() ? StreamabilityType.GROUNDED_MOTIONLESS
                    : (selectType.isCrawling() ? StreamabilityType.CRAWLING_MOTIONLESS : StreamabilityType.STRIDING_MOTIONLESS);
            int bodyConsuming = checkInstructionList(iterate.body(), itemType, true, inStreamableMode, false, insideNodeConstructor);
            if (selectType.isCrawling() && bodyConsuming > 0) {
                throw new XsltStaticError("XTSE3430", "Crawling iterate cannot have consuming body on streamed input");
            }
            if (iterate.onCompletion() != null && iterate.onCompletion().body() != null) {
                checkInstructionList(iterate.onCompletion().body(), StreamabilityType.GROUNDED_MOTIONLESS, true, inStreamableMode, false, insideNodeConstructor);
            }
        }
    }

    public static void checkSourceDocument(SourceDocumentInstruction sdi) {
        new StreamabilityChecker().verifySourceDocument(sdi);
    }

    void verifySourceDocument(SourceDocumentInstruction sdi) {
        boolean streamable = "yes".equalsIgnoreCase(sdi.streamable()) || "true".equalsIgnoreCase(sdi.streamable()) || "1".equals(sdi.streamable());
        if (streamable && sdi.children() != null) {
            boolean prevFeg = xpathAnalyzer.insideForEachGroup;
            StreamabilityType prevPop = xpathAnalyzer.forEachGroupPopulation;
            try {
                if (prevPop == null || !prevPop.isGrounded()) {
                    xpathAnalyzer.insideForEachGroup = false;
                    xpathAnalyzer.forEachGroupPopulation = null;
                }
                checkInstructionList(sdi.children(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false, false);
            } finally {
                xpathAnalyzer.insideForEachGroup = prevFeg;
                xpathAnalyzer.forEachGroupPopulation = prevPop;
            }
        }
    }

    void verifyMergeSource(MergeSourceDefinition src) {
        if (StreamabilityFallbackRewriter.isStreamableAttr(src.streamable()) && src.selectAst() != null) {
            StreamabilityType selType = analyzeExpr(src.selectAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false);
            if (selType.isCrawling() || selType.isRoaming()) {
                throw new XsltStaticError("XTSE3430", "Streamable xsl:merge-source select expression cannot be crawling or roaming: " + src.select());
            }
            if (StreamabilityFallbackRewriter.isStreamableAttr(src.sortBeforeMerge()) && !selType.isGrounded()) {
                throw new XsltStaticError("XTSE3430", "Streamable xsl:merge-source with sort-before-merge='yes' requires grounded select expression");
            }
        }
    }

    private void verifyMerge(MergeInstruction mi) {
        if (mi.sources() != null) {
            for (MergeSourceDefinition src : mi.sources()) {
                verifyMergeSource(src);
            }
        }
        if (mi.actionChildren() != null) {
            scanForStreamableConstructs(mi.actionChildren());
        }
        if (mi.fallbacks() != null) {
            scanForStreamableConstructs(mi.fallbacks());
        }
    }

    private void scanForStreamableConstructs(List<XsltInstruction> instructions) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof SourceDocumentInstruction sdi) {
                verifySourceDocument(sdi);
            } else if (inst instanceof MergeInstruction mi) {
                verifyMerge(mi);
            } else {
                StreamabilityAstWalkers.forEachChildList(inst, this::scanForStreamableConstructs);
            }
        }
    }

    private int checkInstructionList(List<XsltInstruction> instructions, StreamabilityType contextType,
                                     boolean inStreamableContext, boolean inStreamableMode,
                                     boolean initialPostDescent, boolean insideNodeConstructor) {
        if (instructions == null || instructions.isEmpty()) return 0;
        int consumingCount = 0;
        boolean postDescent = initialPostDescent;

        for (XsltInstruction inst : instructions) {
            switch (inst) {
                case ForEachInstruction fe -> {
                    StreamabilityType feSelect = analyzeExpr(fe.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                    if (feSelect.isConsuming()) { consumingCount++; postDescent = true; }
                    verifyForEach(fe, contextType, inStreamableContext, inStreamableMode, insideNodeConstructor);
                }
                case ForEachGroupInstruction feg -> {
                    StreamabilityType fegSelect = analyzeExpr(feg.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                    if (fegSelect.isConsuming()) { consumingCount++; postDescent = true; }
                    verifyForEachGroup(feg, contextType, inStreamableContext, inStreamableMode, insideNodeConstructor);
                }
                case ValueOfInstruction val -> {
                    if (val.selectAst() != null) {
                        StreamabilityType valType = analyzeExpr(val.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if ((inStreamableMode || inStreamableContext) && valType.isRoaming()) {
                            throw new XsltStaticError("XTSE3430", "xsl:value-of cannot select roaming nodes on streamed input: " + val.select());
                        }
                        if (valType.isConsuming() || !valType.isMotionless() || ((contextType.isStriding() || contextType.isCrawling()) && val.selectAst() instanceof ContextItemExpr)) {
                            consumingCount++; postDescent = true;
                        }
                    } else if (val.body() != null && !val.body().isEmpty()) {
                        int c = checkInstructionList(val.body(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                        if (c > 0) { consumingCount += c; postDescent = true; }
                    }
                }
                case CopyOfInstruction copyOf -> {
                    if (copyOf.selectAst() != null) {
                        StreamabilityType copyType = analyzeExpr(copyOf.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if ((inStreamableMode || inStreamableContext) && copyType.isRoaming()) {
                            throw new XsltStaticError("XTSE3430", "xsl:copy-of cannot select roaming nodes on streamed input: " + copyOf.select());
                        }
                        if (copyType.isConsuming() || (inStreamableContext && !copyType.isGrounded())) {
                            consumingCount++; postDescent = true;
                        }
                    }
                }
                case NumberInstruction num -> {
                    if (inStreamableMode || inStreamableContext) {
                        if (num.valueAst() == null) {
                            throw new XsltStaticError("XTSE3430", "xsl:number without a motionless grounded value expression is not streamable");
                        }
                        StreamabilityType valType = analyzeExpr(num.valueAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (!valType.isGrounded() || !valType.isMotionless()) {
                            throw new XsltStaticError("XTSE3430", "xsl:number value expression must be grounded and motionless in streamable context: " + num.value());
                        }
                    }
                }
                case ApplyTemplatesInstruction at -> {
                    if (at.backwardsCompatible() && (inStreamableMode || inStreamableContext)) {
                        throw new XsltStaticError("XTSE3430", "An instruction processed in 1.0 compatibility mode is roaming and free-ranging in a streamable context");
                    }
                    if (at.selectAst() != null) {
                        StreamabilityType atType = analyzeExpr(at.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if ((inStreamableMode || inStreamableContext) && (atType.isCrawling() || atType.isRoaming())) {
                            throw new XsltStaticError("XTSE3430", "xsl:apply-templates cannot select crawling or roaming nodes on streamed input: " + at.select());
                        }
                        if (atType.isConsuming()) { consumingCount++; postDescent = true; }
                    } else if (inStreamableContext && (contextType.isStriding() || contextType.isCrawling())) {
                        consumingCount++; postDescent = true;
                    }
                }
                case SequenceInstruction seq -> {
                    if (seq.selectAst() != null) {
                        StreamabilityType seqType = analyzeExpr(seq.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if ((inStreamableMode || inStreamableContext) && seqType.isRoaming()) {
                            throw new XsltStaticError("XTSE3430", "xsl:sequence cannot select roaming nodes on streamed input: " + seq.select());
                        }
                        if (inStreamableContext && !insideNodeConstructor && !seqType.isGrounded()) {
                            throw new XsltStaticError("XTSE3430", "xsl:sequence in streamable context cannot return streamed node with posture " + seqType.posture());
                        }
                        if ((inStreamableContext || inStreamableMode) && insideNodeConstructor && seqType.isClimbing()) {
                            throw new XsltStaticError("XTSE3430", "xsl:sequence inside node constructor cannot absorb climbing node");
                        }
                        if (seqType.isConsuming() || (insideNodeConstructor && (seqType.isStriding() || seqType.isCrawling()))) {
                            consumingCount++; postDescent = true;
                        }
                    } else if (seq.children() != null) {
                        int c = checkInstructionList(seq.children(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                        if (c > 0) { consumingCount += c; postDescent = true; }
                    }
                }
                case VariableInstruction var -> {
                    if (var.selectAst() != null) {
                        StreamabilityType varType = analyzeExpr(var.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (inStreamableContext && !varType.isGrounded()) {
                            throw new XsltStaticError("XTSE3430", "Cannot bind streamed node to variable with posture " + varType.posture());
                        }
                        if (varType.isConsuming()) { consumingCount++; postDescent = true; }
                    } else if (var.body() != null) {
                        int c = checkInstructionList(var.body(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                        if (c > 0) { consumingCount += c; postDescent = true; }
                    }
                }
                case CopyInstruction copy -> {
                    if (inStreamableContext || inStreamableMode) checkAttributeSetsUsed(copy.useAttributeSets());
                    StreamabilityType copyContext = contextType;
                    boolean selConsuming = false;
                    if (copy.selectAst() != null) {
                        StreamabilityType selType = analyzeExpr(copy.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        selConsuming = selType.isConsuming();
                        copyContext = selType;
                    }
                    if (copyContext.isGrounded() && xpathAnalyzer.insideForEachGroup
                            && xpathAnalyzer.forEachGroupPopulation != null && !xpathAnalyzer.forEachGroupPopulation.isGrounded()
                            && StreamabilityAstWalkers.containsCurrentGroupCall(copy.children())) {
                        throw new XsltStaticError("XTSE3430", "Cannot reference streamed current-group() inside xsl:copy with grounded select");
                    }
                    int c = checkInstructionList(copy.children(), copyContext, inStreamableContext, inStreamableMode, postDescent, true);
                    if (copy.selectAst() != null) {
                        if (selConsuming || (!copyContext.isGrounded() && c > 0)) {
                            consumingCount++; postDescent = true;
                        }
                    } else if (c > 0) {
                        consumingCount += c; postDescent = true;
                    }
                }
                case ElementInstruction elem -> {
                    if (inStreamableContext || inStreamableMode) checkAttributeSetsUsed(elem.useAttributeSets());
                    int c = checkInstructionList(elem.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                    if (c > 0) { consumingCount += c; postDescent = true; }
                }
                case LiteralResultElement lre -> {
                    if (inStreamableContext || inStreamableMode) checkAttributeSetsUsed(lre.useAttributeSets());
                    int lreConsuming = countConsumingAvtAttrs(lre, contextType, inStreamableContext, inStreamableMode, postDescent);
                    if ((inStreamableMode || inStreamableContext) && lreConsuming > 1) {
                        throw new XsltStaticError("XTSE3430", "Literal result element has multiple consuming attribute expressions on streamed input: <" + lre.localName() + ">");
                    }
                    if (lreConsuming > 0) { consumingCount += lreConsuming; postDescent = true; }
                    int c = checkInstructionList(lre.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                    if (c > 0) { consumingCount += c; postDescent = true; }
                }
                case DocumentInstruction doc -> {
                    int c = checkInstructionList(doc.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                    if (c > 0) { consumingCount += c; postDescent = true; }
                }
                case ResultDocumentInstruction rd -> {
                    int c = checkInstructionList(rd.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                    if (c > 0) { consumingCount += c; postDescent = true; }
                }
                case AttributeInstruction attr -> {
                    if (attr.select() != null && !attr.select().isBlank()) {
                        XPathNode ast = attr.selectAst() != null ? attr.selectAst() : XPathParser.parse(attr.select());
                        if (analyzeExpr(ast, contextType, inStreamableContext, inStreamableMode, postDescent).isConsuming()) {
                            consumingCount++; postDescent = true;
                        }
                    }
                    int c = checkInstructionList(attr.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                    if (c > 0) { consumingCount += c; postDescent = true; }
                }
                case CommentInstruction comment -> consumingCount += checkInstructionList(comment.children(), contextType, inStreamableContext, inStreamableMode, false, true);
                case ProcessingInstructionInstruction pi -> consumingCount += checkInstructionList(pi.children(), contextType, inStreamableContext, inStreamableMode, false, true);
                case OnEmptyInstruction oe -> consumingCount += checkInstructionList(oe.children(), contextType, inStreamableContext, inStreamableMode, false, true);
                case OnNonEmptyInstruction one -> consumingCount += checkInstructionList(one.children(), contextType, inStreamableContext, inStreamableMode, false, true);
                case WherePopulatedInstruction wp -> consumingCount += checkInstructionList(wp.children(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                case AssertInstruction ai -> {
                    int assertConsuming = 0;
                    if (ai.testAst() != null) {
                        StreamabilityType tType = analyzeExpr(ai.testAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (tType.isConsuming()) assertConsuming++;
                    }
                    if (ai.selectAst() != null) {
                        StreamabilityType sType = analyzeExpr(ai.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (sType.isConsuming()) assertConsuming++;
                    }
                    if (ai.children() != null && !ai.children().isEmpty()) {
                        assertConsuming += checkInstructionList(ai.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                    }
                    if (inStreamableContext && assertConsuming > 1) {
                        throw new XsltStaticError("XTSE3430", "xsl:assert has multiple consuming operands on streamed input");
                    }
                    if (assertConsuming > 0) { consumingCount += assertConsuming; postDescent = true; }
                }
                case TryCatchInstruction tc -> {
                    consumingCount += checkInstructionList(tc.tryBody(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                    if (tc.catchClauses() != null) {
                        for (var cc : tc.catchClauses()) {
                            checkInstructionList(cc.body(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                        }
                    }
                }
                case IfInstruction ifInst -> consumingCount += checkInstructionList(ifInst.body(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                case ChooseInstruction choose -> {
                    int maxBranchConsuming = 0;
                    for (var w : choose.whenClauses()) {
                        maxBranchConsuming = Math.max(maxBranchConsuming, checkInstructionList(w.body(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor));
                    }
                    if (choose.otherwise() != null) {
                        maxBranchConsuming = Math.max(maxBranchConsuming, checkInstructionList(choose.otherwise(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor));
                    }
                    consumingCount += maxBranchConsuming;
                }
                case IterateInstruction iter -> {
                    XPathNode iterSelectAst = iter.selectAst() != null ? iter.selectAst() : (iter.select() != null ? XPathParser.parse(iter.select()) : null);
                    if (analyzeExpr(iterSelectAst, contextType, inStreamableContext, inStreamableMode, false).isConsuming()) {
                        consumingCount++;
                    }
                    verifyIterate(iter, contextType, inStreamableContext, inStreamableMode, insideNodeConstructor);
                }
                case NextIterationInstruction nextIter -> {
                    if (nextIter.withParams() != null) {
                        for (WithParamInstruction wp : nextIter.withParams()) {
                            if (wp.selectAst() != null) {
                                StreamabilityType wpType = analyzeExpr(wp.selectAst(), contextType, inStreamableContext, inStreamableMode, false);
                                if (inStreamableContext && !wpType.isGrounded()) {
                                    throw new XsltStaticError("XTSE3430", "Cannot pass streamed node to parameter with posture " + wpType.posture());
                                }
                                if (wpType.isConsuming()) consumingCount++;
                            }
                        }
                    }
                }
                case ForkInstruction fork -> {
                    if (fork.children() != null) {
                        int consumingProngs = 0;
                        boolean anyUngroundedConsumingProng = false;
                        for (XsltInstruction prong : fork.children()) {
                            int c = checkInstructionList(List.of(prong), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                            if (c > 0) {
                                consumingProngs++;
                                if (isUngroundedProng(prong, contextType, inStreamableContext, inStreamableMode)) {
                                    anyUngroundedConsumingProng = true;
                                }
                            }
                        }
                        if (inStreamableContext && consumingProngs > 1 && anyUngroundedConsumingProng) {
                            throw new XsltStaticError("XTSE3430", "xsl:fork cannot have multiple consuming prongs when returning ungrounded streamed nodes");
                        }
                        if (consumingProngs > 0) { consumingCount++; postDescent = true; }
                    }
                }
                case MapInstruction map -> {
                    boolean allMapEntries = map.children() != null && map.children().stream()
                            .allMatch(ch -> ch instanceof MapEntryInstruction || (ch instanceof LiteralText lt && lt.text().isBlank()));
                    if (allMapEntries && map.children() != null) {
                        boolean anyConsuming = false;
                        for (XsltInstruction ch : map.children()) {
                            int c = checkInstructionList(List.of(ch), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                            if (c > 0) anyConsuming = true;
                        }
                        if (anyConsuming) {
                            consumingCount++;
                            postDescent = true;
                        }
                    } else {
                        int c = checkInstructionList(map.children(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                        if (c > 0) { consumingCount += c; postDescent = true; }
                    }
                }
                case MapEntryInstruction me -> {
                    boolean keyConsuming = false;
                    if (me.keyAst() != null) {
                        StreamabilityType kType = analyzeExpr(me.keyAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (kType.isRoaming() || kType.isCrawling()) {
                            throw new XsltStaticError("XTSE3430", "Map entry key cannot return streamed node with posture " + kType.posture());
                        }
                        keyConsuming = kType.isConsuming() || kType.isStriding();
                    }
                    boolean valConsuming = false;
                    if (me.selectAst() != null) {
                        StreamabilityType vType = analyzeExpr(me.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (!vType.isGrounded()) throw new XsltStaticError("XTSE3430", "Map entry value cannot return streamed node with posture " + vType.posture());
                        valConsuming = vType.isConsuming();
                    } else if (me.children() != null && !me.children().isEmpty()) {
                        valConsuming = checkInstructionList(me.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true) > 0;
                    }
                    if (keyConsuming && valConsuming) {
                        throw new XsltStaticError("XTSE3430", "Map entry key and value cannot both be consuming on streamed input");
                    }
                    if (keyConsuming || valConsuming) { consumingCount++; postDescent = true; }
                }
                case SourceDocumentInstruction sdi -> { if (!deferNestedStreamConstructs) verifySourceDocument(sdi); }
                case MergeInstruction mi -> { if (!deferNestedStreamConstructs) verifyMerge(mi); }
                default -> {}
            }
        }

        if (inStreamableContext && contextType.isStriding() && consumingCount > 1) {
            throw new XsltStaticError("XTSE3430", "Streamable template/for-each contains " + consumingCount + " consuming operations on streamed input");
        }
        return consumingCount;
    }

    private int countConsumingAvtAttrs(LiteralResultElement lre, StreamabilityType contextType,
                                       boolean inStreamableContext, boolean inStreamableMode, boolean postDescent) {
        int lreConsuming = 0;
        if (lre.attributes() != null) {
            for (var avt : lre.attributes().values()) {
                if (avt.parts() != null) {
                    for (var part : avt.parts()) {
                        if (part instanceof AttributeValueTemplate.ExpressionPart exp && exp.ast() != null) {
                            if (analyzeExpr(exp.ast(), contextType, inStreamableContext, inStreamableMode, postDescent).isConsuming()) {
                                lreConsuming++;
                            }
                        }
                    }
                }
            }
        }
        return lreConsuming;
    }

    public static StreamabilityType analyze(XPathNode node, StreamabilityType contextType, boolean inStreamableContext) {
        return analyze(node, contextType, inStreamableContext, false);
    }

    public static StreamabilityType analyze(XPathNode node, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode) {
        return analyze(node, contextType, inStreamableContext, inStreamableMode, false);
    }

    public static StreamabilityType analyze(XPathNode node, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean postDescent) {
        return new StreamabilityChecker().analyzeExpr(node, contextType, inStreamableContext, inStreamableMode, postDescent);
    }

    private StreamabilityType analyzeExpr(XPathNode node, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean postDescent) {
        return xpathAnalyzer.analyzeExpr(node, contextType, inStreamableContext, inStreamableMode, postDescent);
    }
}
