package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.error.XsltStaticError;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Core Streamability Checker for XSLT 3.0 streaming analysis.
 * Analyzes modes, accumulators, templates, functions, attribute sets, and XSLT instructions,
 * delegating XPath posture/sweep and pattern analysis to {@link XPathStreamabilityAnalyzer}.
 */
public final class StreamabilityChecker {

    private final boolean streamingFallback;
    private final XPathStreamabilityAnalyzer xpathAnalyzer = new XPathStreamabilityAnalyzer();
    private Stylesheet currentStylesheet;

    public StreamabilityChecker() {
        this(false);
    }

    public StreamabilityChecker(boolean streamingFallback) {
        this.streamingFallback = streamingFallback;
    }

    public static void checkStylesheet(Stylesheet stylesheet) {
        checkStylesheet(stylesheet, false);
    }

    public static void checkStylesheet(Stylesheet stylesheet, boolean streamingFallback) {
        if (stylesheet == null || streamingFallback) return;
        new StreamabilityChecker(false).verifyStylesheet(stylesheet);
    }

    public void verifyStylesheet(Stylesheet stylesheet) {
        if (stylesheet == null || streamingFallback) return;
        boolean hasSourceDoc = containsSourceDocument(stylesheet);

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
            return;
        }

        this.currentStylesheet = stylesheet;
        this.xpathAnalyzer.currentStylesheet = stylesheet;
        try {
            String defMode = normalizeModeName(stylesheet.defaultMode(), "#default");
            for (TemplateRule template : stylesheet.templates()) {
                String tm = normalizeModeName(template.mode(), defMode);
                if (streamableModes.contains(tm) || ("#all".equals(tm) && !streamableModes.isEmpty())) {
                    verifyTemplateRule(template, true);
                } else if (hasSourceDoc && template.body() != null) {
                    scanForStreamableConstructs(template.body());
                }
            }

            if (hasSourceDoc) {
                for (VariableInstruction var : stylesheet.globalVariables()) {
                    if (var.body() != null) {
                        scanForStreamableConstructs(var.body());
                    }
                }
            }
            if (hasStreamableAcc) {
                for (AccumulatorDefinition acc : stylesheet.accumulators()) {
                    if (acc.streamable()) verifyAccumulator(acc);
                }
            }
            if (hasStreamableFunc) {
                for (FunctionDefinition func : stylesheet.functions()) {
                    if (func.streamability() != null && !"unclassified".equals(func.streamability())) {
                        verifyFunction(func);
                    }
                }
            }
            if (hasStreamableAttrSet) {
                for (AttributeSetDefinition asd : stylesheet.attributeSets()) {
                    if (asd.streamable()) verifyAttributeSet(asd);
                }
            }
        } finally {
            this.currentStylesheet = null;
            this.xpathAnalyzer.currentStylesheet = null;
        }
    }

    private static String normalizeModeName(String mode, String fallback) {
        return (mode == null || mode.isEmpty() || "#unnamed".equals(mode)) ? fallback : mode;
    }

    public static void checkAccumulator(AccumulatorDefinition acc) {
        new StreamabilityChecker().verifyAccumulator(acc);
    }

    private void verifyAccumulator(AccumulatorDefinition acc) {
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
            boolean isEnd = "end".equalsIgnoreCase(rule.phase());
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

    private void verifyAttributeSet(AttributeSetDefinition asd) {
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
        String local = extractLocal(name);
        for (AttributeSetDefinition asd : sheet.attributeSets()) {
            if (asd.name().equals(name) || extractLocal(asd.name()).equals(local)) {
                return asd;
            }
        }
        return null;
    }

    private static String extractLocal(String name) {
        return name.contains("}") ? name.substring(name.lastIndexOf('}') + 1)
                : (name.contains(":") ? name.substring(name.indexOf(':') + 1) : name);
    }

    public static void checkFunction(FunctionDefinition func) {
        new StreamabilityChecker().verifyFunction(func);
    }

    private void verifyFunction(FunctionDefinition func) {
        if (this.streamingFallback) return;
        String streamability = func.streamability();
        if (streamability == null || "unclassified".equals(streamability)) return;
        if (func.params().isEmpty()) {
            throw new XsltStaticError("XTSE3155", "Function with declared streamability cannot have arity zero: " + func.name());
        }
        String streamedParamName = func.params().get(0).name();
        StreamabilityType bodyType = analyzeFunctionBody(func.body(), streamedParamName);

        switch (streamability) {
            case "absorbing" -> {
                if (!bodyType.isGrounded()) {
                    throw new XsltStaticError("XTSE3430", "Absorbing function must have grounded result posture: " + func.name());
                }
            }
            case "inspection" -> {
                if (!bodyType.isGrounded()) {
                    throw new XsltStaticError("XTSE3430", "Inspection function must have grounded result posture: " + func.name());
                }
                if (bodyType.isConsuming()) {
                    throw new XsltStaticError("XTSE3430", "Inspection function must have motionless sweep: " + func.name());
                }
            }
            case "filter" -> {
                if (!bodyType.isStriding()) {
                    throw new XsltStaticError("XTSE3430", "Filter function must have striding result posture: " + func.name());
                }
                if (bodyType.isConsuming()) {
                    throw new XsltStaticError("XTSE3430", "Filter function must have motionless sweep: " + func.name());
                }
            }
            case "shallow-descent" -> {
                if (!bodyType.isStriding()) {
                    throw new XsltStaticError("XTSE3430", "Shallow-descent function must have striding result posture: " + func.name());
                }
            }
            case "deep-descent" -> {
                if (!bodyType.isStriding() && !bodyType.isCrawling()) {
                    throw new XsltStaticError("XTSE3430", "Deep-descent function must have striding or crawling result posture: " + func.name());
                }
            }
            case "ascent" -> {
                if (!bodyType.isGrounded() && !bodyType.isClimbing() && !bodyType.isStriding()) {
                    throw new XsltStaticError("XTSE3430", "Ascent function must have grounded, climbing, or striding result posture: " + func.name());
                }
                if (bodyType.isConsuming()) {
                    throw new XsltStaticError("XTSE3430", "Ascent function must have motionless sweep: " + func.name());
                }
            }
            default -> throw new XsltStaticError("XTSE0020", "Unknown streamability: " + streamability);
        }
    }

    private StreamabilityType analyzeFunctionBody(List<XsltInstruction> body, String streamedParamName) {
        if (body == null || body.isEmpty()) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }
        String prevVar = xpathAnalyzer.streamedVarName;
        xpathAnalyzer.streamedVarName = (streamedParamName);
        try {
            StreamingPosture finalPosture = StreamingPosture.GROUNDED;
            StreamingSweep finalSweep = StreamingSweep.MOTIONLESS;
            for (XsltInstruction inst : body) {
                StreamabilityType t = analyzeFunctionInstruction(inst);
                if (!t.isGrounded()) finalPosture = t.posture();
                if (t.isConsuming()) finalSweep = StreamingSweep.CONSUMING;
            }
            return new StreamabilityType(finalPosture, finalSweep);
        } finally {
            xpathAnalyzer.streamedVarName = (prevVar);
        }
    }

    private StreamabilityType analyzeFunctionInstruction(XsltInstruction inst) {
        if (inst == null) return StreamabilityType.GROUNDED_MOTIONLESS;
        return switch (inst) {
            case SequenceInstruction seq -> {
                if (seq.selectAst() != null) {
                    yield analyzeExpr(seq.selectAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false);
                } else if (seq.children() != null) {
                    StreamingPosture p = StreamingPosture.GROUNDED;
                    StreamingSweep s = StreamingSweep.MOTIONLESS;
                    for (XsltInstruction child : seq.children()) {
                        StreamabilityType ct = analyzeFunctionInstruction(child);
                        if (!ct.isGrounded()) p = ct.posture();
                        if (ct.isConsuming()) s = StreamingSweep.CONSUMING;
                    }
                    yield new StreamabilityType(p, s);
                }
                yield StreamabilityType.GROUNDED_MOTIONLESS;
            }
            case ValueOfInstruction val -> {
                if (val.selectAst() != null) {
                    StreamabilityType st = analyzeExpr(val.selectAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false);
                    yield new StreamabilityType(StreamingPosture.GROUNDED, st.sweep());
                }
                yield StreamabilityType.GROUNDED_MOTIONLESS;
            }
            case IfInstruction ifInst -> {
                StreamabilityType cond = analyzeExpr(ifInst.testAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false);
                StreamabilityType body = analyzeFunctionBody(ifInst.body(), xpathAnalyzer.streamedVarName);
                yield new StreamabilityType(body.posture(), (cond.isConsuming() || body.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
            }
            case ChooseInstruction choose -> {
                StreamingPosture p = StreamingPosture.GROUNDED;
                StreamingSweep s = StreamingSweep.MOTIONLESS;
                for (var w : choose.whenClauses()) {
                    StreamabilityType testT = analyzeExpr(w.testAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false);
                    StreamabilityType bodyT = analyzeFunctionBody(w.body(), xpathAnalyzer.streamedVarName);
                    if (!bodyT.isGrounded()) p = bodyT.posture();
                    if (testT.isConsuming() || bodyT.isConsuming()) s = StreamingSweep.CONSUMING;
                }
                if (choose.otherwise() != null) {
                    StreamabilityType othT = analyzeFunctionBody(choose.otherwise(), xpathAnalyzer.streamedVarName);
                    if (!othT.isGrounded()) p = othT.posture();
                    if (othT.isConsuming()) s = StreamingSweep.CONSUMING;
                }
                yield new StreamabilityType(p, s);
            }
            case ForEachInstruction forEach -> {
                StreamabilityType selT = forEach.selectAst() != null
                        ? analyzeExpr(forEach.selectAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false)
                        : StreamabilityType.GROUNDED_MOTIONLESS;
                StreamabilityType bodyT = analyzeFunctionBody(forEach.body(), xpathAnalyzer.streamedVarName);
                StreamingPosture p = !bodyT.isGrounded() ? bodyT.posture() : selT.posture();
                StreamingSweep s = (selT.isConsuming() || bodyT.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
                yield new StreamabilityType(p, s);
            }
            default -> StreamabilityType.GROUNDED_MOTIONLESS;
        };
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
                    : (selectType.isCrawling() ? StreamabilityType.CRAWLING : StreamabilityType.STRIDING_MOTIONLESS);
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
                    : (selectType.isCrawling() ? StreamabilityType.CRAWLING : StreamabilityType.STRIDING_MOTIONLESS);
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

    private void verifySourceDocument(SourceDocumentInstruction sdi) {
        boolean streamable = "yes".equalsIgnoreCase(sdi.streamable()) || "true".equalsIgnoreCase(sdi.streamable()) || "1".equals(sdi.streamable());
        if (streamable && sdi.children() != null) {
            checkInstructionList(sdi.children(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false, false);
        }
    }

    private static boolean containsSourceDocument(Stylesheet stylesheet) {
        if (stylesheet.templates() != null) {
            for (TemplateRule rule : stylesheet.templates()) {
                if (containsSourceDocumentInList(rule.body())) return true;
            }
        }
        if (stylesheet.globalVariables() != null) {
            for (VariableInstruction var : stylesheet.globalVariables()) {
                if (containsSourceDocumentInList(var.body())) return true;
            }
        }
        if (stylesheet.functions() != null) {
            for (FunctionDefinition func : stylesheet.functions()) {
                if (containsSourceDocumentInList(func.body())) return true;
            }
        }
        if (stylesheet.attributeSets() != null) {
            for (AttributeSetDefinition asd : stylesheet.attributeSets()) {
                if (asd.attributes() != null) {
                    for (AttributeInstruction attr : asd.attributes()) {
                        if (containsSourceDocumentInList(attr.children())) return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean containsSourceDocumentInList(List<XsltInstruction> instructions) {
        if (instructions == null) return false;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof SourceDocumentInstruction) return true;
            boolean[] found = {false};
            forEachChildList(inst, list -> {
                if (!found[0] && containsSourceDocumentInList(list)) found[0] = true;
            });
            if (found[0]) return true;
        }
        return false;
    }

    private void scanForStreamableConstructs(List<XsltInstruction> instructions) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof SourceDocumentInstruction sdi) {
                verifySourceDocument(sdi);
            } else {
                forEachChildList(inst, this::scanForStreamableConstructs);
            }
        }
    }

    private static void forEachChildList(XsltInstruction inst, Consumer<List<XsltInstruction>> visitor) {
        if (inst == null) return;
        switch (inst) {
            case ChooseInstruction choose -> {
                for (var w : choose.whenClauses()) visitor.accept(w.body());
                if (choose.otherwise() != null) visitor.accept(choose.otherwise());
            }
            case IfInstruction ifInst -> visitor.accept(ifInst.body());
            case ForEachInstruction fe -> visitor.accept(fe.body());
            case ForEachGroupInstruction feg -> visitor.accept(feg.body());
            case IterateInstruction iter -> {
                visitor.accept(iter.body());
                if (iter.onCompletion() != null) visitor.accept(iter.onCompletion().body());
            }
            case TryCatchInstruction tc -> {
                visitor.accept(tc.tryBody());
                if (tc.catchClauses() != null) {
                    for (var cc : tc.catchClauses()) visitor.accept(cc.body());
                }
            }
            case VariableInstruction var -> visitor.accept(var.body());
            case ParamInstruction param -> visitor.accept(param.body());
            case WithParamInstruction wp -> visitor.accept(wp.body());
            case CallTemplateInstruction call -> {
                for (var wp : call.withParams()) visitor.accept(wp.body());
            }
            case SequenceInstruction seq -> visitor.accept(seq.children());
            case DocumentInstruction doc -> visitor.accept(doc.children());
            case ResultDocumentInstruction rd -> visitor.accept(rd.children());
            case CopyInstruction copy -> visitor.accept(copy.children());
            case ElementInstruction elem -> visitor.accept(elem.children());
            case NamespaceInstruction ns -> visitor.accept(ns.children());
            case AttributeInstruction attr -> visitor.accept(attr.children());
            case CommentInstruction c -> visitor.accept(c.children());
            case ProcessingInstructionInstruction pi -> visitor.accept(pi.children());
            case LiteralResultElement lre -> visitor.accept(lre.children());
            case ValueOfInstruction val -> visitor.accept(val.body());
            case MessageInstruction msg -> visitor.accept(msg.body());
            case WherePopulatedInstruction wp -> visitor.accept(wp.children());
            case OnEmptyInstruction oe -> visitor.accept(oe.children());
            case OnNonEmptyInstruction one -> visitor.accept(one.children());
            case ForkInstruction fork -> {
                visitor.accept(fork.children());
                visitor.accept(fork.fallbacks());
            }
            case MapInstruction map -> visitor.accept(map.children());
            case MapEntryInstruction me -> visitor.accept(me.children());
            case FallbackInstruction fb -> visitor.accept(fb.instructions());
            case ConditionalSequenceInstruction cs -> visitor.accept(cs.instructions());
            case AssertInstruction ai -> visitor.accept(ai.children());
            case BreakInstruction brk -> visitor.accept(brk.body());
            case AnalyzeStringInstruction asi -> {
                visitor.accept(asi.matchingSubstring());
                visitor.accept(asi.nonMatchingSubstring());
                visitor.accept(asi.fallbacks());
            }
            case MergeInstruction mi -> {
                visitor.accept(mi.actionChildren());
                visitor.accept(mi.fallbacks());
            }
            default -> {}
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
                        if (valType.isConsuming() || !valType.isMotionless() || (contextType.isCrawling() && val.selectAst() instanceof ContextItemExpr)) {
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
                        if (inStreamableContext && !insideNodeConstructor && !seqType.isGrounded()) {
                            throw new XsltStaticError("XTSE3430", "xsl:sequence in streamable context cannot return streamed node with posture " + seqType.posture());
                        }
                        if (seqType.isConsuming()) { consumingCount++; postDescent = true; }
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
                    int c = checkInstructionList(copy.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                    if (c > 0) { consumingCount += c; postDescent = true; }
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
                    int c = checkInstructionList(map.children(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                    if (c > 0) { consumingCount += c; postDescent = true; }
                }
                case MapEntryInstruction me -> {
                    boolean keyConsuming = false;
                    if (me.keyAst() != null) {
                        StreamabilityType kType = analyzeExpr(me.keyAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (!kType.isGrounded()) throw new XsltStaticError("XTSE3430", "Map entry key cannot return streamed node with posture " + kType.posture());
                        keyConsuming = kType.isConsuming();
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
                case SourceDocumentInstruction sdi -> verifySourceDocument(sdi);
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
