package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.AtomicItemType;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.compiler.xslt.model.*;

import java.util.List;
import java.util.Set;

/**
 * Core Streamability Checker for XSLT 3.0 streaming analysis.
 * Analyzes postures (Striding, Grounded, Crawling, Roaming) and sweeps (Motionless, Consuming, FreeRanging),
 * enforcing single-pass restrictions and rejecting multi-pass or unstreamable constructs with XTSE3430.
 */
public final class StreamabilityChecker {

    public static final ThreadLocal<Boolean> STREAMING_FALLBACK = ThreadLocal.withInitial(() -> false);
    public static final ThreadLocal<Boolean> HAS_SOURCE_DOCUMENT = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<Stylesheet> CURRENT_STYLESHEET = new ThreadLocal<>();
    private static final ThreadLocal<String> STREAMED_VAR_NAME = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> INSIDE_FOR_EACH_GROUP = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final ThreadLocal<StreamabilityType> FOR_EACH_GROUP_POPULATION = new ThreadLocal<>();

    private static final Set<Axis> MULTI_PASS_AXES = Set.of(
            Axis.PRECEDING_SIBLING,
            Axis.FOLLOWING_SIBLING,
            Axis.PRECEDING,
            Axis.FOLLOWING
    );

    public static void checkStylesheet(Stylesheet stylesheet) {
        if (stylesheet == null || Boolean.TRUE.equals(STREAMING_FALLBACK.get())) return;
        boolean hasSourceDoc = Boolean.TRUE.equals(HAS_SOURCE_DOCUMENT.get());
        HAS_SOURCE_DOCUMENT.remove();

        Set<String> streamableModes = new java.util.HashSet<>();
        for (ModeDeclaration mode : stylesheet.modes()) {
            if (mode.streamable()) {
                String mName = mode.name();
                if (mName == null || mName.isEmpty() || "#unnamed".equals(mName)) {
                    mName = "#default";
                }
                streamableModes.add(mName);
            }
        }

        boolean hasStreamableAcc = false;
        for (AccumulatorDefinition acc : stylesheet.accumulators()) {
            if (acc.streamable()) {
                hasStreamableAcc = true;
                break;
            }
        }

        boolean hasStreamableFunc = false;
        for (FunctionDefinition func : stylesheet.functions()) {
            if (func.streamability() != null && !"unclassified".equals(func.streamability())) {
                hasStreamableFunc = true;
                break;
            }
        }

        boolean hasStreamableAttrSet = false;
        for (AttributeSetDefinition asd : stylesheet.attributeSets()) {
            if (asd.streamable()) {
                hasStreamableAttrSet = true;
                break;
            }
        }

        if (streamableModes.isEmpty() && !hasStreamableAcc && !hasStreamableFunc && !hasStreamableAttrSet && !hasSourceDoc) {
            return;
        }

        CURRENT_STYLESHEET.set(stylesheet);
        try {
            // Check template rules belonging to streamable modes
            String defMode = stylesheet.defaultMode();
            if (defMode == null || defMode.isEmpty() || "#unnamed".equals(defMode)) {
                defMode = "#default";
            }
            for (TemplateRule template : stylesheet.templates()) {
                String tm = template.mode();
                if (tm == null || tm.isEmpty() || "#unnamed".equals(tm)) {
                    tm = defMode;
                }
                if (streamableModes.contains(tm) || "#all".equals(tm) && !streamableModes.isEmpty()) {
                    checkTemplateRule(template, true);
                } else if (hasSourceDoc && template.body() != null) {
                    scanForStreamableConstructs(template.body());
                }
            }

            // Check global variables for streamable constructs
            if (hasSourceDoc) {
                for (VariableInstruction var : stylesheet.globalVariables()) {
                    if (var.body() != null) {
                        scanForStreamableConstructs(var.body());
                    }
                }
            }

            // Check streamable accumulators
            if (hasStreamableAcc) {
                for (AccumulatorDefinition acc : stylesheet.accumulators()) {
                    if (acc.streamable()) {
                        checkAccumulator(acc);
                    }
                }
            }

            // Check functions with declared streamability
            if (hasStreamableFunc) {
                for (FunctionDefinition func : stylesheet.functions()) {
                    if (func.streamability() != null && !"unclassified".equals(func.streamability())) {
                        checkFunction(func);
                    }
                }
            }

            // Check streamable attribute sets
            if (hasStreamableAttrSet) {
                for (AttributeSetDefinition asd : stylesheet.attributeSets()) {
                    if (asd.streamable()) {
                        checkAttributeSet(asd);
                    }
                }
            }
        } finally {
            CURRENT_STYLESHEET.remove();
        }
    }

    public static void checkAccumulator(AccumulatorDefinition acc) {
        if (acc.initialValueAst() != null) {
            StreamabilityType initType = analyze(acc.initialValueAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true);
            if (initType.isConsuming() || !initType.isGrounded()) {
                throw new XsltStaticError("XTSE3430", "Initial-value expression of streamable accumulator must be motionless: " + acc.initialValue());
            }
        }
        for (AccumulatorRule rule : acc.rules()) {
            if (rule.matchAst() != null) {
                checkPatternStreamability(rule.matchAst());
            }
            StreamabilityType ruleCtx = isLeafMatch(rule.matchAst())
                    ? StreamabilityType.GROUNDED_MOTIONLESS
                    : StreamabilityType.STRIDING_MOTIONLESS;
            boolean isEnd = "end".equalsIgnoreCase(rule.phase());
            if (rule.selectAst() != null) {
                StreamabilityType sType = analyze(rule.selectAst(), ruleCtx, true, true, isEnd);
                if (sType.isConsuming() || !sType.isGrounded()) {
                    throw new XsltStaticError("XTSE3430", "Select expression in streamable accumulator-rule must be motionless and grounded: " + rule.select());
                }
            }
            if (rule.body() != null && !rule.body().isEmpty()) {
                checkInstructionList(rule.body(), ruleCtx, true, true, isEnd);
            }
        }
    }

    private static boolean isLeafMatch(XPathNode pattern) {
        if (pattern == null) return false;
        if (pattern instanceof PathExpr path && !path.steps().isEmpty()) {
            StepExpr last = path.steps().get(path.steps().size() - 1);
            if (last.axis() == Axis.ATTRIBUTE) return true;
            if (last.nodeTest() instanceof KindTest kt) {
                return kt.kind() == NodeKind.TEXT || kt.kind() == NodeKind.COMMENT || kt.kind() == NodeKind.PROCESSING_INSTRUCTION;
            }
        }
        if (pattern instanceof StepExpr step) {
            if (step.axis() == Axis.ATTRIBUTE) return true;
            if (step.nodeTest() instanceof KindTest kt) {
                return kt.kind() == NodeKind.TEXT || kt.kind() == NodeKind.COMMENT || kt.kind() == NodeKind.PROCESSING_INSTRUCTION;
            }
        }
        if (pattern instanceof BinaryExpr bin && bin.op() == BinaryOp.UNION) {
            return isLeafMatch(bin.left()) && isLeafMatch(bin.right());
        }
        return false;
    }

    public static void checkTemplateRule(TemplateRule rule) {
        checkTemplateRule(rule, false);
    }

    public static void checkTemplateRule(TemplateRule rule, boolean inStreamableMode) {
        if (inStreamableMode && rule.backwardsCompatible()) {
            throw new XsltStaticError("XTSE3430", "A template rule in 1.0 compatibility mode is roaming and free-ranging in a streamable mode");
        }
        // 1. Check match pattern for non-motionless predicates
        if (rule.patternAst() != null) {
            checkPatternStreamability(rule.patternAst());
        }

        // 2. Check template body instructions under Striding context
        StreamabilityType ctx = StreamabilityType.STRIDING_MOTIONLESS;
        if (rule.body() != null && !rule.body().isEmpty()) {
            checkInstructionList(rule.body(), ctx, true, inStreamableMode, false);
        }
    }

    private static boolean isDocumentMatch(XPathNode patternAst, String pattern) {
        if ("/".equals(pattern)) return true;
        if (patternAst instanceof PathExpr path && path.isAbsolute() && path.steps().isEmpty()) return true;
        if (patternAst instanceof StepExpr step && step.axis() == Axis.SELF && step.nodeTest() instanceof KindTest kt && kt.kind() == NodeKind.DOCUMENT) {
            return true;
        }
        return false;
    }

    public static void checkAttributeSet(AttributeSetDefinition asd) {
        if (asd.attributes() != null) {
            for (AttributeInstruction attr : asd.attributes()) {
                XPathNode ast = attr.selectAst() != null ? attr.selectAst()
                        : (attr.select() != null ? de.lyca.dagny.compiler.xpath.XPathParser.parse(attr.select()) : null);
                if (ast != null) {
                    StreamabilityType type = analyze(ast, StreamabilityType.STRIDING_MOTIONLESS, true, true);
                    if (!type.isMotionless() || !type.isGrounded()) {
                        throw new XsltStaticError("XTSE3430", "Attribute in streamable attribute-set must be motionless and grounded: " + attr.nameAvt());
                    }
                }
            }
        }
    }

    private static void checkAttributeSetsUsed(List<String> useAttributeSets) {
        if (useAttributeSets == null || useAttributeSets.isEmpty()) return;
        Stylesheet sheet = CURRENT_STYLESHEET.get();
        if (sheet == null) return;
        for (String asName : useAttributeSets) {
            AttributeSetDefinition asd = findAttributeSet(sheet, asName);
            if (asd != null && !asd.streamable()) {
                throw new XsltStaticError("XTSE3430", "Attribute set used in streaming context must be declared streamable: " + asName);
            }
        }
    }

    private static AttributeSetDefinition findAttributeSet(Stylesheet sheet, String name) {
        if (sheet == null || sheet.attributeSets() == null) return null;
        String local = name.contains("}") ? name.substring(name.lastIndexOf('}') + 1)
                : (name.contains(":") ? name.substring(name.indexOf(':') + 1) : name);
        for (AttributeSetDefinition asd : sheet.attributeSets()) {
            String asdName = asd.name();
            String asdLocal = asdName.contains("}") ? asdName.substring(asdName.lastIndexOf('}') + 1)
                    : (asdName.contains(":") ? asdName.substring(asdName.indexOf(':') + 1) : asdName);
            if (asdName.equals(name) || asdLocal.equals(local)) {
                return asd;
            }
        }
        return null;
    }

    public static void checkFunction(FunctionDefinition func) {
        if (Boolean.TRUE.equals(STREAMING_FALLBACK.get())) {
            return;
        }
        String streamability = func.streamability();
        if (streamability == null || "unclassified".equals(streamability)) {
            return;
        }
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

    private static StreamabilityType analyzeFunctionBody(List<XsltInstruction> body, String streamedParamName) {
        if (body == null || body.isEmpty()) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }
        STREAMED_VAR_NAME.set(streamedParamName);
        try {
            StreamingPosture finalPosture = StreamingPosture.GROUNDED;
            StreamingSweep finalSweep = StreamingSweep.MOTIONLESS;
            for (XsltInstruction inst : body) {
                StreamabilityType t = analyzeFunctionInstruction(inst);
                if (!t.isGrounded()) {
                    finalPosture = t.posture();
                }
                if (t.isConsuming()) {
                    finalSweep = StreamingSweep.CONSUMING;
                }
            }
            return new StreamabilityType(finalPosture, finalSweep);
        } finally {
            STREAMED_VAR_NAME.remove();
        }
    }

    private static StreamabilityType analyzeFunctionInstruction(XsltInstruction inst) {
        if (inst == null) return StreamabilityType.GROUNDED_MOTIONLESS;
        return switch (inst) {
            case SequenceInstruction seq -> {
                if (seq.selectAst() != null) {
                    yield analyze(seq.selectAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true);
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
                    StreamabilityType st = analyze(val.selectAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true);
                    yield new StreamabilityType(StreamingPosture.GROUNDED, st.sweep());
                }
                yield StreamabilityType.GROUNDED_MOTIONLESS;
            }
            case IfInstruction ifInst -> {
                StreamabilityType cond = analyze(ifInst.testAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true);
                StreamabilityType body = analyzeFunctionBody(ifInst.body(), STREAMED_VAR_NAME.get());
                yield new StreamabilityType(body.posture(), (cond.isConsuming() || body.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
            }
            case ChooseInstruction choose -> {
                StreamingPosture p = StreamingPosture.GROUNDED;
                StreamingSweep s = StreamingSweep.MOTIONLESS;
                for (var w : choose.whenClauses()) {
                    StreamabilityType testT = analyze(w.testAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true);
                    StreamabilityType bodyT = analyzeFunctionBody(w.body(), STREAMED_VAR_NAME.get());
                    if (!bodyT.isGrounded()) p = bodyT.posture();
                    if (testT.isConsuming() || bodyT.isConsuming()) s = StreamingSweep.CONSUMING;
                }
                if (choose.otherwise() != null) {
                    StreamabilityType othT = analyzeFunctionBody(choose.otherwise(), STREAMED_VAR_NAME.get());
                    if (!othT.isGrounded()) p = othT.posture();
                    if (othT.isConsuming()) s = StreamingSweep.CONSUMING;
                }
                yield new StreamabilityType(p, s);
            }
            case ForEachInstruction forEach -> {
                StreamabilityType selT = forEach.selectAst() != null
                        ? analyze(forEach.selectAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true)
                        : StreamabilityType.GROUNDED_MOTIONLESS;
                StreamabilityType bodyT = analyzeFunctionBody(forEach.body(), STREAMED_VAR_NAME.get());
                StreamingPosture p = !bodyT.isGrounded() ? bodyT.posture() : selT.posture();
                StreamingSweep s = (selT.isConsuming() || bodyT.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
                yield new StreamabilityType(p, s);
            }
            default -> StreamabilityType.GROUNDED_MOTIONLESS;
        };
    }

    private static FunctionDefinition findFunction(Stylesheet sheet, String name, int arity) {
        if (sheet == null || sheet.functions() == null) return null;
        String local = name.contains("}") ? name.substring(name.lastIndexOf('}') + 1)
                : (name.contains(":") ? name.substring(name.indexOf(':') + 1) : name);
        for (FunctionDefinition fd : sheet.functions()) {
            String fdName = fd.name();
            String fdLocal = fdName.contains("}") ? fdName.substring(fdName.lastIndexOf('}') + 1)
                    : (fdName.contains(":") ? fdName.substring(fdName.indexOf(':') + 1) : fdName);
            if (fdLocal.equals(local) && (fd.arity() == arity || fd.arity() == -1)) {
                return fd;
            }
        }
        return null;
    }

    public static void checkForEach(ForEachInstruction forEach, StreamabilityType contextType, boolean inStreamableContext) {
        checkForEach(forEach, contextType, inStreamableContext, false, false);
    }

    public static void checkForEach(ForEachInstruction forEach, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode) {
        checkForEach(forEach, contextType, inStreamableContext, inStreamableMode, false);
    }

    public static void checkForEach(ForEachInstruction forEach, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean insideNodeConstructor) {
        StreamabilityType selectType = analyze(forEach.selectAst(), contextType, inStreamableContext, inStreamableMode);
        boolean streamableIteration = inStreamableContext || selectType.isStriding() || selectType.isCrawling();

        if (streamableIteration) {
            StreamabilityType itemType;
            if (selectType.isGrounded()) {
                itemType = StreamabilityType.GROUNDED_MOTIONLESS;
            } else if (selectType.isCrawling()) {
                itemType = StreamabilityType.CRAWLING;
            } else {
                itemType = StreamabilityType.STRIDING_MOTIONLESS;
            }
            int bodyConsuming = checkInstructionList(forEach.body(), itemType, true, inStreamableMode, false, insideNodeConstructor);
            if (selectType.isCrawling() && bodyConsuming > 0) {
                throw new XsltStaticError("XTSE3430", "Crawling for-each cannot have consuming body on streamed input");
            }
            if ((inStreamableContext || inStreamableMode) && bodyConsuming > 0 && selectType.isGrounded()) {
                throw new XsltStaticError("XTSE3430", "for-each with grounded select cannot have consuming body on streamed input");
            }
        }
    }

    private static boolean isUngroundedProng(XsltInstruction prong, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode) {
        if (prong instanceof SequenceInstruction seq && seq.selectAst() != null) {
            StreamabilityType st = analyze(seq.selectAst(), contextType, inStreamableContext, inStreamableMode);
            return !st.isGrounded();
        }
        return false;
    }

    public static void checkForEachGroup(ForEachGroupInstruction feg, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean insideNodeConstructor) {
        XPathNode selectAst = feg.selectAst() != null ? feg.selectAst() : (feg.select() != null ? de.lyca.dagny.compiler.xpath.XPathParser.parse(feg.select()) : null);
        StreamabilityType selectType = analyze(selectAst, contextType, inStreamableContext, inStreamableMode);
        boolean streamableIteration = (inStreamableContext || selectType.isStriding() || selectType.isCrawling()) && !selectType.isGrounded();

        boolean prevFeg = INSIDE_FOR_EACH_GROUP.get();
        StreamabilityType prevPop = FOR_EACH_GROUP_POPULATION.get();
        try {
            INSIDE_FOR_EACH_GROUP.set(true);
            FOR_EACH_GROUP_POPULATION.set(selectType);
            if (streamableIteration) {
                if (selectType.isRoaming()) {
                    throw new XsltStaticError("XTSE3430", "Streamed xsl:for-each-group cannot have roaming population");
                }
                if (feg.sorts() != null && !feg.sorts().isEmpty()) {
                    throw new XsltStaticError("XTSE3430", "Sorting is not allowed on streamed xsl:for-each-group");
                }
                if (feg.groupByAst() != null) {
                    StreamabilityType gbType = analyze(feg.groupByAst(), StreamabilityType.STRIDING_MOTIONLESS, true, inStreamableMode);
                    if (!gbType.isMotionless()) {
                        throw new XsltStaticError("XTSE3430", "xsl:for-each-group group-by expression must be motionless on streamed input");
                    }
                }
                if (feg.groupAdjacentAst() != null) {
                    StreamabilityType gaType = analyze(feg.groupAdjacentAst(), StreamabilityType.STRIDING_MOTIONLESS, true, inStreamableMode);
                    if (!gaType.isMotionless()) {
                        throw new XsltStaticError("XTSE3430", "xsl:for-each-group group-adjacent expression must be motionless on streamed input");
                    }
                }
                StreamabilityType itemType = StreamabilityType.STRIDING_MOTIONLESS;
                int bodyConsuming = checkInstructionList(feg.body(), itemType, true, inStreamableMode, false, insideNodeConstructor);
                if (selectType.isCrawling() && bodyConsuming > 0) {
                    throw new XsltStaticError("XTSE3430", "Crawling for-each-group cannot have consuming body on streamed input");
                }
            } else if (feg.body() != null) {
                checkInstructionList(feg.body(), StreamabilityType.GROUNDED_MOTIONLESS, false, inStreamableMode, false, insideNodeConstructor);
            }
        } finally {
            INSIDE_FOR_EACH_GROUP.set(prevFeg);
            FOR_EACH_GROUP_POPULATION.set(prevPop);
        }
    }

    public static void checkIterate(IterateInstruction iterate, StreamabilityType contextType, boolean inStreamableContext) {
        checkIterate(iterate, contextType, inStreamableContext, false, false);
    }

    public static void checkIterate(IterateInstruction iterate, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode) {
        checkIterate(iterate, contextType, inStreamableContext, inStreamableMode, false);
    }

    public static void checkIterate(IterateInstruction iterate, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean insideNodeConstructor) {
        XPathNode selectAst = iterate.selectAst() != null ? iterate.selectAst() : (iterate.select() != null ? de.lyca.dagny.compiler.xpath.XPathParser.parse(iterate.select()) : null);
        StreamabilityType selectType = analyze(selectAst, contextType, inStreamableContext, inStreamableMode);
        boolean streamableIteration = inStreamableContext || selectType.isStriding() || selectType.isCrawling();

        if (streamableIteration) {
            StreamabilityType itemType;
            if (selectType.isGrounded()) {
                itemType = StreamabilityType.GROUNDED_MOTIONLESS;
            } else if (selectType.isCrawling()) {
                itemType = StreamabilityType.CRAWLING;
            } else {
                itemType = StreamabilityType.STRIDING_MOTIONLESS;
            }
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
        boolean streamable = "yes".equalsIgnoreCase(sdi.streamable()) || "true".equalsIgnoreCase(sdi.streamable()) || "1".equals(sdi.streamable());
        if (streamable && sdi.children() != null) {
            checkInstructionList(sdi.children(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false, false);
        }
    }

    private static void checkStepStreamability(StepExpr step) {
        if (MULTI_PASS_AXES.contains(step.axis())) {
            throw new XsltStaticError("XTSE3430", "Multi-pass axis " + step.axis() + " not allowed in streamed template match pattern");
        }
        boolean isLeaf = step.axis() == Axis.ATTRIBUTE
                || (step.nodeTest() instanceof KindTest kt && (kt.kind() == NodeKind.TEXT || kt.kind() == NodeKind.COMMENT || kt.kind() == NodeKind.PROCESSING_INSTRUCTION));
        for (XPathNode pred : step.predicates()) {
            if (!isLeaf) {
                checkMotionlessPredicateOnStreamedNode(pred);
            }
        }
    }

    private static void checkPatternStreamability(XPathNode pattern) {
        if (pattern == null) return;
        if (pattern instanceof ContextItemExpr) {
            return;
        }
        if (pattern instanceof FilterExpr filter) {
            for (XPathNode pred : filter.predicates()) {
                checkMotionlessPredicateOnStreamedNode(pred);
            }
            if (!(filter.expr() instanceof ContextItemExpr)) {
                checkPatternStreamability(filter.expr());
            }
            return;
        }
        if (pattern instanceof BinaryExpr bin && bin.op() == BinaryOp.UNION) {
            checkPatternStreamability(bin.left());
            checkPatternStreamability(bin.right());
        } else if (pattern instanceof PathExpr path) {
            for (StepExpr step : path.steps()) {
                checkStepStreamability(step);
            }
        } else if (pattern instanceof StepExpr step) {
            checkStepStreamability(step);
        }
    }

    private static boolean isStreamedElementRef(XPathNode node) {
        if (node instanceof ContextItemExpr) return true;
        if (node instanceof FunctionCallExpr fn && "current".equals(fn.localName())) return true;
        return false;
    }

    private static void checkMotionlessPredicateOnStreamedNode(XPathNode node) {
        if (node == null) return;
        if (node instanceof LiteralExpr lit && de.lyca.dagny.runtime.xdm.NumericOperations.isNumeric(lit.value())) {
            throw new XsltStaticError("XTSE3430", "Positional predicate [" + node + "] is not motionless in streamed template match pattern");
        }
        if (node instanceof StepExpr step) {
            if (step.axis() == Axis.CHILD || step.axis() == Axis.DESCENDANT || step.axis() == Axis.DESCENDANT_OR_SELF
                    || MULTI_PASS_AXES.contains(step.axis())) {
                throw new XsltStaticError("XTSE3430", "Cannot access non-motionless axis " + step.axis() + " in streamed pattern predicate: " + step);
            }
            for (XPathNode p : step.predicates()) {
                checkMotionlessPredicateOnStreamedNode(p);
            }
        }
        if (node instanceof PathExpr path) {
            for (StepExpr s : path.steps()) {
                checkMotionlessPredicateOnStreamedNode(s);
            }
        }
        if (node instanceof SimpleMapExpr sme) {
            if (sme.right() instanceof FunctionCallExpr fn && Set.of("data", "string", "number", "boolean").contains(fn.localName())) {
                throw new XsltStaticError("XTSE3430", "Cannot atomize streamed node in pattern predicate: " + sme);
            }
            checkMotionlessPredicateOnStreamedNode(sme.left());
            checkMotionlessPredicateOnStreamedNode(sme.right());
        }
        if (node instanceof FunctionCallExpr fn) {
            if ("last".equals(fn.localName()) || "position".equals(fn.localName())) {
                throw new XsltStaticError("XTSE3430", "Positional function " + fn.localName() + "() is not motionless in streamed template match pattern");
            }
            if (Set.of("data", "string", "number", "boolean", "contains", "starts-with", "ends-with", "matches", "replace", "tokenize", "normalize-space", "string-length", "substring", "substring-before", "substring-after", "translate", "lower-case", "upper-case").contains(fn.localName())) {
                for (XPathNode arg : fn.arguments()) {
                    if (arg instanceof ContextItemExpr || (arg instanceof FunctionCallExpr cfn && "current".equals(cfn.localName()))) {
                        throw new XsltStaticError("XTSE3430", "Cannot atomize streamed node in pattern predicate: " + fn);
                    }
                }
            }
            if (!Set.of("node-name", "local-name", "name", "namespace-uri", "nilled", "generate-id", "base-uri").contains(fn.localName())) {
                for (XPathNode arg : fn.arguments()) {
                    checkMotionlessPredicateOnStreamedNode(arg);
                }
            }
        }
        if (node instanceof BinaryExpr bin) {
            if (bin.op() == BinaryOp.EQ || bin.op() == BinaryOp.NE || bin.op() == BinaryOp.LT || bin.op() == BinaryOp.LE || bin.op() == BinaryOp.GT || bin.op() == BinaryOp.GE) {
                if (isStreamedElementRef(bin.left()) || isStreamedElementRef(bin.right())) {
                    throw new XsltStaticError("XTSE3430", "Cannot atomize streamed node in pattern predicate: " + bin);
                }
            }
            checkMotionlessPredicateOnStreamedNode(bin.left());
            checkMotionlessPredicateOnStreamedNode(bin.right());
        }
        if (node instanceof UnaryExpr un) {
            checkMotionlessPredicateOnStreamedNode(un.operand());
        }
    }

    private static void scanForStreamableConstructs(List<XsltInstruction> instructions) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof SourceDocumentInstruction sdi) {
                checkSourceDocument(sdi);
            } else {
                scanChildInstructions(inst);
            }
        }
    }

    private static void scanChildInstructions(XsltInstruction inst) {
        if (inst == null) return;
        switch (inst) {
            case ChooseInstruction choose -> {
                for (var w : choose.whenClauses()) scanForStreamableConstructs(w.body());
                if (choose.otherwise() != null) scanForStreamableConstructs(choose.otherwise());
            }
            case IfInstruction ifInst -> scanForStreamableConstructs(ifInst.body());
            case ForEachInstruction fe -> scanForStreamableConstructs(fe.body());
            case ForEachGroupInstruction feg -> scanForStreamableConstructs(feg.body());
            case IterateInstruction iter -> scanForStreamableConstructs(iter.body());
            case TryCatchInstruction tc -> {
                scanForStreamableConstructs(tc.tryBody());
                if (tc.catchClauses() != null) {
                    for (var cc : tc.catchClauses()) scanForStreamableConstructs(cc.body());
                }
            }
            case VariableInstruction var -> scanForStreamableConstructs(var.body());
            case ParamInstruction param -> scanForStreamableConstructs(param.body());
            case WithParamInstruction wp -> scanForStreamableConstructs(wp.body());
            case SequenceInstruction seq -> scanForStreamableConstructs(seq.children());
            case DocumentInstruction doc -> scanForStreamableConstructs(doc.children());
            case ResultDocumentInstruction rd -> scanForStreamableConstructs(rd.children());
            case CopyInstruction copy -> scanForStreamableConstructs(copy.children());
            case ElementInstruction elem -> scanForStreamableConstructs(elem.children());
            case LiteralResultElement lre -> scanForStreamableConstructs(lre.children());
            case ValueOfInstruction val -> scanForStreamableConstructs(val.body());
            case WherePopulatedInstruction wp -> scanForStreamableConstructs(wp.children());
            case OnEmptyInstruction oe -> scanForStreamableConstructs(oe.children());
            case OnNonEmptyInstruction one -> scanForStreamableConstructs(one.children());
            case ForkInstruction fork -> scanForStreamableConstructs(fork.children());
            case MapInstruction map -> scanForStreamableConstructs(map.children());
            case MapEntryInstruction me -> {
                if (me.children() != null) scanForStreamableConstructs(me.children());
            }
            case SourceDocumentInstruction sdi -> checkSourceDocument(sdi);
            default -> {}
        }
    }

    private static int checkInstructionList(List<XsltInstruction> instructions, StreamabilityType contextType, boolean inStreamableContext) {
        return checkInstructionList(instructions, contextType, inStreamableContext, false, false, false);
    }

    private static int checkInstructionList(List<XsltInstruction> instructions, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode) {
        return checkInstructionList(instructions, contextType, inStreamableContext, inStreamableMode, false, false);
    }

    private static int checkInstructionList(List<XsltInstruction> instructions, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean initialPostDescent) {
        return checkInstructionList(instructions, contextType, inStreamableContext, inStreamableMode, initialPostDescent, false);
    }

    private static int checkInstructionList(List<XsltInstruction> instructions, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean initialPostDescent, boolean insideNodeConstructor) {
        if (instructions == null || instructions.isEmpty()) return 0;
        int consumingCount = 0;
        boolean postDescent = initialPostDescent;

        for (XsltInstruction inst : instructions) {
            switch (inst) {
                case ForEachInstruction fe -> {
                    StreamabilityType feSelect = analyze(fe.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                    if (feSelect.isConsuming()) {
                        consumingCount++;
                        postDescent = true;
                    }
                    checkForEach(fe, contextType, inStreamableContext, inStreamableMode, insideNodeConstructor);
                }
                case ForEachGroupInstruction feg -> {
                    StreamabilityType fegSelect = analyze(feg.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                    if (fegSelect.isConsuming()) {
                        consumingCount++;
                        postDescent = true;
                    }
                    checkForEachGroup(feg, contextType, inStreamableContext, inStreamableMode, insideNodeConstructor);
                }
                case ValueOfInstruction val -> {
                    if (val.selectAst() != null) {
                        StreamabilityType valType = analyze(val.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if ((inStreamableMode || inStreamableContext) && valType.isRoaming()) {
                            throw new XsltStaticError("XTSE3430", "xsl:value-of cannot select roaming nodes on streamed input: " + val.select());
                        }
                        if (valType.isConsuming() || !valType.isMotionless() || (contextType.isCrawling() && val.selectAst() instanceof ContextItemExpr)) {
                            consumingCount++;
                            postDescent = true;
                        }
                    } else if (val.body() != null && !val.body().isEmpty()) {
                        int c = checkInstructionList(val.body(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                        consumingCount += c;
                        if (c > 0) postDescent = true;
                    }
                }
                case CopyOfInstruction copyOf -> {
                    if (copyOf.selectAst() != null) {
                        StreamabilityType copyType = analyze(copyOf.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (copyType.isConsuming() || (inStreamableContext && !copyType.isGrounded())) {
                            consumingCount++;
                            postDescent = true;
                        }
                    }
                }
                case NumberInstruction num -> {
                    if (inStreamableMode || inStreamableContext) {
                        if (num.valueAst() == null) {
                            throw new XsltStaticError("XTSE3430", "xsl:number without a motionless grounded value expression is not streamable");
                        }
                        StreamabilityType valType = analyze(num.valueAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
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
                        StreamabilityType atType = analyze(at.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if ((inStreamableMode || inStreamableContext) && (atType.isCrawling() || atType.isRoaming())) {
                            throw new XsltStaticError("XTSE3430", "xsl:apply-templates cannot select crawling or roaming nodes on streamed input: " + at.select());
                        }
                        if (atType.isConsuming()) {
                            consumingCount++;
                            postDescent = true;
                        }
                    } else {
                        if (inStreamableContext && (contextType.isStriding() || contextType.isCrawling())) {
                            consumingCount++;
                            postDescent = true;
                        }
                    }
                }
                case SequenceInstruction seq -> {
                    if (seq.selectAst() != null) {
                        StreamabilityType seqType = analyze(seq.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (inStreamableContext && !insideNodeConstructor && !seqType.isGrounded()) {
                            throw new XsltStaticError("XTSE3430", "xsl:sequence in streamable context cannot return streamed node with posture " + seqType.posture());
                        }
                        if (seqType.isConsuming()) {
                            consumingCount++;
                            postDescent = true;
                        }
                    } else if (seq.children() != null) {
                        int c = checkInstructionList(seq.children(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                        consumingCount += c;
                        if (c > 0) postDescent = true;
                    }
                }
                case VariableInstruction var -> {
                    if (var.selectAst() != null) {
                        StreamabilityType varType = analyze(var.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (inStreamableContext && !varType.isGrounded()) {
                            throw new XsltStaticError("XTSE3430", "Cannot bind streamed node to variable with posture " + varType.posture());
                        }
                        if (varType.isConsuming()) {
                            consumingCount++;
                            postDescent = true;
                        }
                    } else if (var.body() != null) {
                        int c = checkInstructionList(var.body(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                        consumingCount += c;
                        if (c > 0) postDescent = true;
                    }
                }
                case CopyInstruction copy -> {
                    if (inStreamableContext || inStreamableMode) {
                        checkAttributeSetsUsed(copy.useAttributeSets());
                    }
                    if (copy.children() != null) {
                        int c = checkInstructionList(copy.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                        consumingCount += c;
                        if (c > 0) postDescent = true;
                    }
                }
                case ElementInstruction elem -> {
                    if (inStreamableContext || inStreamableMode) {
                        checkAttributeSetsUsed(elem.useAttributeSets());
                    }
                    if (elem.children() != null) {
                        int c = checkInstructionList(elem.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                        consumingCount += c;
                        if (c > 0) postDescent = true;
                    }
                }
                case LiteralResultElement lre -> {
                    if (inStreamableContext || inStreamableMode) {
                        checkAttributeSetsUsed(lre.useAttributeSets());
                    }
                    int lreConsuming = 0;
                    if (lre.attributes() != null) {
                        for (var avt : lre.attributes().values()) {
                            if (avt.parts() != null) {
                                for (var part : avt.parts()) {
                                    if (part instanceof AttributeValueTemplate.ExpressionPart exp && exp.ast() != null) {
                                        StreamabilityType aType = analyze(exp.ast(), contextType, inStreamableContext, inStreamableMode, postDescent);
                                        if (aType.isConsuming()) {
                                            lreConsuming++;
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if ((inStreamableMode || inStreamableContext) && lreConsuming > 1) {
                        throw new XsltStaticError("XTSE3430", "Literal result element has multiple consuming attribute expressions on streamed input: <" + lre.localName() + ">");
                    }
                    if (lreConsuming > 0) {
                        consumingCount += lreConsuming;
                        postDescent = true;
                    }
                    if (lre.children() != null) {
                        int c = checkInstructionList(lre.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                        consumingCount += c;
                        if (c > 0) postDescent = true;
                    }
                }
                case DocumentInstruction doc -> {
                    if (doc.children() != null) {
                        int c = checkInstructionList(doc.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                        consumingCount += c;
                        if (c > 0) postDescent = true;
                    }
                }
                case ResultDocumentInstruction rd -> {
                    if (rd.children() != null) {
                        int c = checkInstructionList(rd.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                        consumingCount += c;
                        if (c > 0) postDescent = true;
                    }
                }
                case AttributeInstruction attr -> {
                    if (attr.select() != null && !attr.select().isBlank()) {
                        XPathNode ast = attr.selectAst() != null ? attr.selectAst() : de.lyca.dagny.compiler.xpath.XPathParser.parse(attr.select());
                        StreamabilityType aType = analyze(ast, contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (aType.isConsuming()) {
                            consumingCount++;
                            postDescent = true;
                        }
                    }
                    if (attr.children() != null) {
                        int c = checkInstructionList(attr.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                        consumingCount += c;
                        if (c > 0) postDescent = true;
                    }
                }
                case CommentInstruction comment -> {
                    if (comment.children() != null) {
                        consumingCount += checkInstructionList(comment.children(), contextType, inStreamableContext, inStreamableMode, false, true);
                    }
                }
                case ProcessingInstructionInstruction pi -> {
                    if (pi.children() != null) {
                        consumingCount += checkInstructionList(pi.children(), contextType, inStreamableContext, inStreamableMode, false, true);
                    }
                }
                case OnEmptyInstruction oe -> {
                    if (oe.children() != null) {
                        consumingCount += checkInstructionList(oe.children(), contextType, inStreamableContext, inStreamableMode, false, true);
                    }
                }
                case OnNonEmptyInstruction one -> {
                    if (one.children() != null) {
                        consumingCount += checkInstructionList(one.children(), contextType, inStreamableContext, inStreamableMode, false, true);
                    }
                }
                case WherePopulatedInstruction wp -> {
                    if (wp.children() != null) {
                        consumingCount += checkInstructionList(wp.children(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                    }
                }
                case TryCatchInstruction tc -> {
                    if (tc.tryBody() != null) {
                        consumingCount += checkInstructionList(tc.tryBody(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                    }
                    if (tc.catchClauses() != null) {
                        for (var cc : tc.catchClauses()) {
                            if (cc.body() != null) {
                                checkInstructionList(cc.body(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                            }
                        }
                    }
                }
                case IfInstruction ifInst -> {
                    if (ifInst.body() != null) {
                        consumingCount += checkInstructionList(ifInst.body(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                    }
                }
                case ChooseInstruction choose -> {
                    int maxBranchConsuming = 0;
                    for (var w : choose.whenClauses()) {
                        int c = checkInstructionList(w.body(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                        if (c > maxBranchConsuming) maxBranchConsuming = c;
                    }
                    if (choose.otherwise() != null) {
                        int c = checkInstructionList(choose.otherwise(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                        if (c > maxBranchConsuming) maxBranchConsuming = c;
                    }
                    consumingCount += maxBranchConsuming;
                }
                case IterateInstruction iter -> {
                    XPathNode iterSelectAst = iter.selectAst() != null ? iter.selectAst() : (iter.select() != null ? de.lyca.dagny.compiler.xpath.XPathParser.parse(iter.select()) : null);
                    StreamabilityType iterSelect = analyze(iterSelectAst, contextType, inStreamableContext, inStreamableMode);
                    if (iterSelect.isConsuming()) {
                        consumingCount++;
                    }
                    checkIterate(iter, contextType, inStreamableContext, inStreamableMode, insideNodeConstructor);
                }
                case NextIterationInstruction nextIter -> {
                    if (nextIter.withParams() != null) {
                        for (WithParamInstruction wp : nextIter.withParams()) {
                            if (wp.selectAst() != null) {
                                StreamabilityType wpType = analyze(wp.selectAst(), contextType, inStreamableContext, inStreamableMode);
                                if (inStreamableContext && !wpType.isGrounded()) {
                                    throw new XsltStaticError("XTSE3430", "Cannot pass streamed node to parameter with posture " + wpType.posture());
                                }
                                if (wpType.isConsuming()) {
                                    consumingCount++;
                                }
                            }
                        }
                    }
                }
                case ForkInstruction fork -> {
                    if (fork.children() != null) {
                        int consumingProngs = 0;
                        boolean anyUngroundedConsumingProng = false;
                        for (XsltInstruction prong : fork.children()) {
                            int c = checkInstructionList(java.util.List.of(prong), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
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
                        if (consumingProngs > 0) {
                            consumingCount++;
                            postDescent = true;
                        }
                    }
                }
                case MapInstruction map -> {
                    if (map.children() != null) {
                        int c = checkInstructionList(map.children(), contextType, inStreamableContext, inStreamableMode, postDescent, insideNodeConstructor);
                        consumingCount += c;
                        if (c > 0) postDescent = true;
                    }
                }
                case MapEntryInstruction me -> {
                    boolean keyConsuming = false;
                    if (me.keyAst() != null) {
                        StreamabilityType kType = analyze(me.keyAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (!kType.isGrounded()) {
                            throw new XsltStaticError("XTSE3430", "Map entry key cannot return streamed node with posture " + kType.posture());
                        }
                        if (kType.isConsuming()) keyConsuming = true;
                    }
                    boolean valConsuming = false;
                    if (me.selectAst() != null) {
                        StreamabilityType vType = analyze(me.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (!vType.isGrounded()) {
                            throw new XsltStaticError("XTSE3430", "Map entry value cannot return streamed node with posture " + vType.posture());
                        }
                        if (vType.isConsuming()) valConsuming = true;
                    } else if (me.children() != null && !me.children().isEmpty()) {
                        int c = checkInstructionList(me.children(), contextType, inStreamableContext, inStreamableMode, postDescent, true);
                        if (c > 0) valConsuming = true;
                    }
                    if (keyConsuming && valConsuming) {
                        throw new XsltStaticError("XTSE3430", "Map entry key and value cannot both be consuming on streamed input");
                    }
                    if (keyConsuming || valConsuming) {
                        consumingCount++;
                        postDescent = true;
                    }
                }
                case SourceDocumentInstruction sdi -> {
                    checkSourceDocument(sdi);
                }
                default -> {}
            }
        }

        if (inStreamableContext && contextType.isStriding() && consumingCount > 1) {
            throw new XsltStaticError("XTSE3430", "Streamable template/for-each contains " + consumingCount + " consuming operations on streamed input");
        }
        return consumingCount;
    }

    /**
     * Analyzes an XPath AST expression and determines its streamability type.
     */
    public static StreamabilityType analyze(XPathNode node, StreamabilityType contextType, boolean inStreamableContext) {
        return analyze(node, contextType, inStreamableContext, false);
    }

    public static StreamabilityType analyze(XPathNode node, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode) {
        return analyze(node, contextType, inStreamableContext, inStreamableMode, false);
    }

    public static StreamabilityType analyze(XPathNode node, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean postDescent) {
        if (node == null) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }

        if (node instanceof LiteralExpr || node instanceof EmptySequenceExpr) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }

        if (node instanceof VariableRefExpr varRef) {
            String streamedVar = STREAMED_VAR_NAME.get();
            if (streamedVar != null) {
                String streamedLocal = streamedVar.contains("}") ? streamedVar.substring(streamedVar.lastIndexOf('}') + 1)
                        : (streamedVar.contains(":") ? streamedVar.substring(streamedVar.indexOf(':') + 1) : streamedVar);
                if (streamedVar.equals(varRef.name()) || streamedVar.equals(varRef.localName()) || streamedLocal.equals(varRef.localName())) {
                    return StreamabilityType.STRIDING_MOTIONLESS;
                }
            }
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }

        if (node instanceof UnaryExpr un) {
            StreamabilityType opType = analyze(un.operand(), contextType, inStreamableContext, inStreamableMode, postDescent);
            return new StreamabilityType(StreamingPosture.GROUNDED, opType.sweep());
        }

        if (node instanceof CastExpr cast) {
            StreamabilityType exprType = analyze(cast.expr(), contextType, inStreamableContext, inStreamableMode, postDescent);
            return new StreamabilityType(StreamingPosture.GROUNDED, exprType.sweep());
        }

        if (node instanceof CastableExpr castable) {
            StreamabilityType exprType = analyze(castable.expr(), contextType, inStreamableContext, inStreamableMode, postDescent);
            return new StreamabilityType(StreamingPosture.GROUNDED, exprType.sweep());
        }

        if (node instanceof InstanceOfExpr instOf) {
            StreamabilityType exprType = analyze(instOf.expr(), contextType, inStreamableContext, inStreamableMode, postDescent);
            return new StreamabilityType(StreamingPosture.GROUNDED, exprType.sweep());
        }

        if (node instanceof TreatExpr treat) {
            return analyze(treat.expr(), contextType, inStreamableContext, inStreamableMode, postDescent);
        }

        if (node instanceof ForExpr forExpr) {
            String prevVar = STREAMED_VAR_NAME.get();
            try {
                StreamabilityType currentCtx = contextType;
                boolean anyConsuming = false;
                for (var binding : forExpr.bindings()) {
                    StreamabilityType inType = analyze(binding.inExpr(), currentCtx, inStreamableContext, inStreamableMode, postDescent);
                    if ((inStreamableContext || inStreamableMode) && (inType.isCrawling() || inType.isRoaming())) {
                        throw new XsltStaticError("XTSE3430", "for-expression cannot iterate over crawling or roaming sequence on streamed input");
                    }
                    if (inType.isConsuming()) {
                        anyConsuming = true;
                    }
                    if (!inType.isGrounded()) {
                        STREAMED_VAR_NAME.set(binding.varName());
                        currentCtx = inType;
                    }
                }
                StreamabilityType retType = analyze(forExpr.returnExpr(), currentCtx, inStreamableContext, inStreamableMode, postDescent);
                if (anyConsuming && retType.isConsuming()) {
                    throw new XsltStaticError("XTSE3430", "for-expression has multiple consuming operands on streamed input");
                }
                StreamingSweep sw = (anyConsuming || retType.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
                return new StreamabilityType(retType.posture(), sw);
            } finally {
                STREAMED_VAR_NAME.set(prevVar);
            }
        }

        if (node instanceof QuantifiedExpr quant) {
            boolean anyConsuming = false;
            if (quant.bindings() != null) {
                for (var b : quant.bindings()) {
                    if (b.inExpr() != null && analyze(b.inExpr(), contextType, inStreamableContext, inStreamableMode, postDescent).isConsuming()) {
                        anyConsuming = true;
                    }
                }
            }
            if (quant.satisfiesExpr() != null && analyze(quant.satisfiesExpr(), contextType, inStreamableContext, inStreamableMode, postDescent).isConsuming()) {
                anyConsuming = true;
            }
            return new StreamabilityType(StreamingPosture.GROUNDED, anyConsuming ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
        }

        if (node instanceof IfExpr ifExpr) {
            StreamabilityType cond = analyze(ifExpr.condition(), contextType, inStreamableContext, inStreamableMode, postDescent);
            StreamabilityType thenBranch = analyze(ifExpr.thenExpr(), contextType, inStreamableContext, inStreamableMode, postDescent);
            StreamabilityType elseBranch = analyze(ifExpr.elseExpr(), contextType, inStreamableContext, inStreamableMode, postDescent);
            StreamingPosture posture = (!thenBranch.isGrounded()) ? thenBranch.posture()
                    : (!elseBranch.isGrounded() ? elseBranch.posture() : StreamingPosture.GROUNDED);
            StreamingSweep sweep = (cond.isConsuming() || thenBranch.isConsuming() || elseBranch.isConsuming())
                    ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
            return new StreamabilityType(posture, sweep);
        }

        if (node instanceof ContextItemExpr) {
            return new StreamabilityType(contextType.posture(), contextType.isCrawling() ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
        }

        if (node instanceof StepExpr step) {
            return transitionStep(contextType, step, inStreamableContext, inStreamableMode);
        }

        if (node instanceof PathExpr path) {
            StreamabilityType curr = path.isAbsolute()
                    ? (contextType.isGrounded() ? StreamabilityType.GROUNDED_MOTIONLESS : StreamabilityType.STRIDING_MOTIONLESS)
                    : (path.initialExpr() != null ? analyze(path.initialExpr(), contextType, inStreamableContext, inStreamableMode, postDescent) : contextType);

            for (StepExpr step : path.steps()) {
                curr = transitionStep(curr, step, inStreamableContext, inStreamableMode);
            }
            return curr;
        }

        if (node instanceof SimpleMapExpr mapExpr) {
            StreamabilityType left = analyze(mapExpr.left(), contextType, inStreamableContext, inStreamableMode, postDescent);
            return analyze(mapExpr.right(), left, inStreamableContext, inStreamableMode, postDescent);
        }

        if (node instanceof FilterExpr filter) {
            StreamabilityType primary = analyze(filter.expr(), contextType, inStreamableContext, inStreamableMode, postDescent);
            for (XPathNode pred : filter.predicates()) {
                StreamabilityType pType = analyze(pred, primary, inStreamableContext, inStreamableMode, postDescent);
                if (inStreamableContext && primary.isStriding() && !pType.isMotionless()) {
                    throw new XsltStaticError("XTSE3430", "Predicate on streamed node must be motionless: " + pred);
                }
            }
            return primary;
        }

        if (node instanceof FunctionCallExpr fn) {
            String name = fn.localName();
            if ("accumulator-before".equals(name)) {
                return StreamabilityType.GROUNDED_MOTIONLESS;
            }
            if ("accumulator-after".equals(name)) {
                if ((inStreamableMode || inStreamableContext) && (contextType.isRoaming() || contextType.isClimbing())) {
                    throw new XsltStaticError("XTSE3430", "accumulator-after cannot be used on roaming/climbing node in streamed mode");
                }
                if ((inStreamableMode || inStreamableContext) && (contextType.isStriding() || contextType.isCrawling())) {
                    return postDescent ? StreamabilityType.GROUNDED_MOTIONLESS : StreamabilityType.GROUNDED_CONSUMING;
                }
                return StreamabilityType.GROUNDED_MOTIONLESS;
            }
            Stylesheet sheet = CURRENT_STYLESHEET.get();
            if (sheet != null) {
                FunctionDefinition ufn = findFunction(sheet, name, fn.arguments().size());
                if (ufn != null && ufn.streamability() != null && !"unclassified".equals(ufn.streamability())) {
                    String sKind = ufn.streamability();
                    if (fn.arguments().isEmpty()) {
                        throw new XsltStaticError("XTSE3430", "Function with declared streamability cannot have arity 0: " + name);
                    }
                    StreamabilityType arg0 = analyze(fn.arguments().get(0), contextType, inStreamableContext, inStreamableMode, postDescent);
                    if ("absorbing".equals(sKind) || "filter".equals(sKind) || "shallow-descent".equals(sKind)) {
                        if (arg0.isCrawling() || arg0.isRoaming()) {
                            throw new XsltStaticError("XTSE3430", "First argument to " + sKind + " function cannot be crawling or roaming: " + name);
                        }
                    } else if ("inspection".equals(sKind) || "ascent".equals(sKind)) {
                        if (arg0.isRoaming()) {
                            throw new XsltStaticError("XTSE3430", "First argument to " + sKind + " function cannot be roaming: " + name);
                        }
                    }
                    int consumingCount = (arg0.isConsuming() || ("absorbing".equals(sKind) && arg0.isStriding())) ? 1 : 0;
                    for (int i = 1; i < fn.arguments().size(); i++) {
                        StreamabilityType other = analyze(fn.arguments().get(i), contextType, inStreamableContext, inStreamableMode, postDescent);
                        boolean isAtomicParam = false;
                        if (ufn.params() != null && ufn.params().size() > i) {
                            SequenceType pt = ufn.params().get(i).asType();
                            if (pt != null && (pt.itemType() instanceof AtomicItemType || (pt.itemType() != null && pt.itemType().getClass().getSimpleName().startsWith("Atomic")))) {
                                isAtomicParam = true;
                            }
                        }
                        if (isAtomicParam) {
                            other = new StreamabilityType(StreamingPosture.GROUNDED, other.sweep());
                        }
                        if (!other.isGrounded()) {
                            throw new XsltStaticError("XTSE3430", "Subsequent argument to " + sKind + " function must be grounded: " + name);
                        }
                        if (other.isConsuming()) {
                            consumingCount++;
                        }
                    }
                    if (inStreamableContext && consumingCount > 1) {
                        throw new XsltStaticError("XTSE3430", "Function " + name + " cannot have multiple consuming arguments on streamed input");
                    }
                    boolean anyConsuming = consumingCount > 0;
                    return switch (sKind) {
                        case "absorbing" -> new StreamabilityType(StreamingPosture.GROUNDED, anyConsuming ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
                        case "inspection" -> new StreamabilityType(StreamingPosture.GROUNDED, arg0.sweep());
                        case "filter" -> new StreamabilityType(arg0.posture(), anyConsuming ? StreamingSweep.CONSUMING : arg0.sweep());
                        case "shallow-descent" -> new StreamabilityType(arg0.isGrounded() ? StreamingPosture.GROUNDED : StreamingPosture.STRIDING, (anyConsuming || !arg0.isGrounded()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
                        case "ascent" -> new StreamabilityType(arg0.isGrounded() ? StreamingPosture.GROUNDED : StreamingPosture.CLIMBING, StreamingSweep.MOTIONLESS);
                        default -> StreamabilityType.GROUNDED_MOTIONLESS;
                    };
                }
            }

            if ("outermost".equals(name) && fn.arguments().size() == 1) {
                StreamabilityType arg = analyze(fn.arguments().get(0), contextType, false, inStreamableMode);
                return StreamabilityType.STRIDING_CONSUMING;
            }
            if (("one-or-more".equals(name) || "exactly-one".equals(name) || "zero-or-one".equals(name) || "unordered".equals(name)) && fn.arguments().size() == 1) {
                return analyze(fn.arguments().get(0), contextType, inStreamableContext, inStreamableMode, postDescent);
            }
            if ("last".equals(name) && fn.arguments().isEmpty()) {
                if (contextType.isGrounded() || contextType.isClimbing()) {
                    return StreamabilityType.GROUNDED_MOTIONLESS;
                }
                return new StreamabilityType(StreamingPosture.GROUNDED, StreamingSweep.FREE_RANGING);
            }
            if ("current-group".equals(name) && fn.arguments().isEmpty()) {
                if (!INSIDE_FOR_EACH_GROUP.get()) {
                    if (inStreamableMode || inStreamableContext) {
                        throw new XsltStaticError("XTSE3430", "fn:current-group() used outside xsl:for-each-group in streamable mode has free-ranging sweep");
                    }
                    return StreamabilityType.ROAMING;
                }
                StreamabilityType popType = FOR_EACH_GROUP_POPULATION.get();
                if (popType != null && popType.isGrounded()) {
                    return StreamabilityType.GROUNDED_MOTIONLESS;
                }
                return StreamabilityType.STRIDING_CONSUMING;
            }
            if ("available-system-properties".equals(name) && fn.arguments().isEmpty()) {
                return StreamabilityType.GROUNDED_MOTIONLESS;
            }
            if ("data".equals(name) || "string".equals(name) || "number".equals(name) || "boolean".equals(name)) {
                if (fn.arguments().isEmpty()) {
                    return (contextType.isStriding() || contextType.isCrawling()) ? StreamabilityType.GROUNDED_CONSUMING : StreamabilityType.GROUNDED_MOTIONLESS;
                } else if (fn.arguments().size() == 1) {
                    StreamabilityType aType = analyze(fn.arguments().get(0), contextType, inStreamableContext, inStreamableMode, postDescent);
                    return (aType.isStriding() || aType.isCrawling()) ? StreamabilityType.GROUNDED_CONSUMING : StreamabilityType.GROUNDED_MOTIONLESS;
                }
            }
            int consumingArgs = 0;
            for (XPathNode arg : fn.arguments()) {
                StreamabilityType aType = analyze(arg, contextType, inStreamableContext, inStreamableMode, postDescent);
                if (aType.isConsuming()) {
                    consumingArgs++;
                }
            }
            if (inStreamableContext && consumingArgs > 1) {
                throw new XsltStaticError("XTSE3430", "Function " + name + " cannot have multiple consuming arguments on streamed input");
            }
            return consumingArgs > 0 ? StreamabilityType.GROUNDED_CONSUMING : StreamabilityType.GROUNDED_MOTIONLESS;
        }

        if (node instanceof BinaryExpr bin) {
            StreamabilityType left = analyze(bin.left(), contextType, inStreamableContext, inStreamableMode, postDescent);
            StreamabilityType right = analyze(bin.right(), contextType, inStreamableContext, inStreamableMode, postDescent);
            boolean isSetOp = bin.op() == BinaryOp.UNION || bin.op() == BinaryOp.INTERSECT || bin.op() == BinaryOp.EXCEPT;
            if (inStreamableContext && !isSetOp && left.isConsuming() && right.isConsuming()) {
                throw new XsltStaticError("XTSE3430", "Binary expression has multiple consuming operands on streamed input");
            }
            StreamingSweep sweep = (left.isConsuming() || right.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
            StreamingPosture posture;
            if (isSetOp) {
                if (left.isRoaming() || right.isRoaming()) {
                    posture = StreamingPosture.ROAMING;
                } else if (left.isCrawling() || right.isCrawling()) {
                    posture = StreamingPosture.CRAWLING;
                } else if (left.isStriding() || right.isStriding()) {
                    posture = StreamingPosture.STRIDING;
                } else if (left.isGrounded() && right.isGrounded()) {
                    posture = StreamingPosture.GROUNDED;
                } else {
                    posture = StreamingPosture.STRIDING;
                }
            } else {
                posture = StreamingPosture.GROUNDED;
            }
            return new StreamabilityType(posture, sweep);
        }

        if (node instanceof SequenceConstructorExpr seq) {
            int consuming = 0;
            boolean anyStriding = false;
            for (XPathNode item : seq.items()) {
                StreamabilityType itemType = analyze(item, contextType, inStreamableContext, inStreamableMode, postDescent);
                if (itemType.isConsuming()) {
                    consuming++;
                }
                if (itemType.isStriding()) {
                    anyStriding = true;
                }
            }
            if (inStreamableContext && consuming > 1) {
                throw new XsltStaticError("XTSE3430", "Sequence constructor contains multiple consuming operands on streamed input");
            }
            StreamingSweep sweep = consuming > 0 ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
            StreamingPosture posture = anyStriding ? StreamingPosture.STRIDING : StreamingPosture.GROUNDED;
            return new StreamabilityType(posture, sweep);
        }

        return StreamabilityType.GROUNDED_MOTIONLESS;
    }

    private static StreamabilityType transitionStep(StreamabilityType current, StepExpr step, boolean inStreamableContext, boolean inStreamableMode) {
        Axis axis = step.axis();

        if ((inStreamableContext || inStreamableMode) && (current.isStriding() || current.isCrawling())) {
            if (MULTI_PASS_AXES.contains(axis)) {
                throw new XsltStaticError("XTSE3430", "Multi-pass axis " + axis + " is not allowed on streamed input");
            }
            if (axis == Axis.DESCENDANT || axis == Axis.DESCENDANT_OR_SELF) {
                return StreamabilityType.CRAWLING;
            }
        }

        if (current.isGrounded()) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }

        if (axis == Axis.ATTRIBUTE || axis == Axis.NAMESPACE) {
            StreamabilityType attrType = StreamabilityType.GROUNDED_MOTIONLESS;
            for (XPathNode pred : step.predicates()) {
                StreamabilityType pType = analyze(pred, attrType, inStreamableContext, inStreamableMode);
                if (inStreamableContext && !pType.isMotionless()) {
                    throw new XsltStaticError("XTSE3430", "Predicate on streamed attribute node must be motionless: " + pred);
                }
            }
            return attrType;
        }

        if (axis == Axis.SELF) {
            StreamabilityType selfType = new StreamabilityType(current.posture(), StreamingSweep.MOTIONLESS);
            for (XPathNode pred : step.predicates()) {
                StreamabilityType pType = analyze(pred, selfType, inStreamableContext, inStreamableMode);
                if (inStreamableContext && !pType.isMotionless()) {
                    throw new XsltStaticError("XTSE3430", "Predicate on streamed self node must be motionless: " + pred);
                }
            }
            return selfType;
        }

        if (axis == Axis.PARENT || axis == Axis.ANCESTOR || axis == Axis.ANCESTOR_OR_SELF) {
            StreamingPosture pos = (current.isStriding() || current.isCrawling() || current.isClimbing()) ? StreamingPosture.CLIMBING : StreamingPosture.GROUNDED;
            StreamabilityType parentType = new StreamabilityType(pos, StreamingSweep.MOTIONLESS);
            for (XPathNode pred : step.predicates()) {
                StreamabilityType pType = analyze(pred, parentType, inStreamableContext, inStreamableMode);
                if (inStreamableContext && !pType.isMotionless()) {
                    throw new XsltStaticError("XTSE3430", "Predicate on streamed parent/ancestor node must be motionless: " + pred);
                }
            }
            return parentType;
        }

        if (axis == Axis.CHILD) {
            if (current.isCrawling()) {
                return StreamabilityType.CRAWLING;
            }
            StreamabilityType childType = StreamabilityType.STRIDING_CONSUMING;
            for (XPathNode pred : step.predicates()) {
                StreamabilityType pType = analyze(pred, childType, inStreamableContext, inStreamableMode);
                if (inStreamableContext && !pType.isMotionless()) {
                    throw new XsltStaticError("XTSE3430", "Predicate on streamed child node must be motionless: " + pred);
                }
            }
            return childType;
        }

        if (axis == Axis.DESCENDANT || axis == Axis.DESCENDANT_OR_SELF) {
            return StreamabilityType.CRAWLING;
        }

        return StreamabilityType.ROAMING;
    }
}
