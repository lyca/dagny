package de.lyca.dagny.compiler.streaming;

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

    private static final Set<Axis> MULTI_PASS_AXES = Set.of(
            Axis.PRECEDING_SIBLING,
            Axis.FOLLOWING_SIBLING,
            Axis.PRECEDING,
            Axis.FOLLOWING
    );

    private static final ThreadLocal<Boolean> IN_ELEMENT = ThreadLocal.withInitial(() -> false);

    private static boolean isDownwardAxis(Axis axis) {
        return axis == Axis.CHILD || axis == Axis.DESCENDANT || axis == Axis.DESCENDANT_OR_SELF;
    }

    public static void checkStylesheet(Stylesheet stylesheet) {
        if (stylesheet == null) return;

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

        // Check template rules belonging to streamable modes
        for (TemplateRule template : stylesheet.templates()) {
            String tm = template.mode();
            if (tm == null || tm.isEmpty() || "#unnamed".equals(tm)) {
                tm = "#default";
            }
            if (streamableModes.contains(tm) || "#all".equals(tm) && !streamableModes.isEmpty()) {
                checkTemplateRule(template, true);
            } else if (template.body() != null) {
                scanForStreamableConstructs(template.body());
            }
        }

        // Check global variables for streamable constructs
        for (VariableInstruction var : stylesheet.globalVariables()) {
            if (var.body() != null) {
                scanForStreamableConstructs(var.body());
            }
        }

        // Check streamable accumulators
        for (AccumulatorDefinition acc : stylesheet.accumulators()) {
            if (acc.streamable()) {
                checkAccumulator(acc);
            }
        }
    }

    public static void checkAccumulator(AccumulatorDefinition acc) {
        if (acc.initialValueAst() != null) {
            StreamabilityType initType = analyze(acc.initialValueAst(), StreamabilityType.GROUNDED_MOTIONLESS, true, true);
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
            if (rule.selectAst() != null) {
                StreamabilityType sType = analyze(rule.selectAst(), ruleCtx, true, true);
                if (sType.isConsuming() || !sType.isGrounded()) {
                    throw new XsltStaticError("XTSE3430", "Select expression in streamable accumulator-rule must be motionless and grounded: " + rule.select());
                }
            }
            if (rule.body() != null && !rule.body().isEmpty()) {
                checkInstructionList(rule.body(), ruleCtx, true, true);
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
        // 1. Check match pattern for non-motionless predicates
        if (rule.patternAst() != null) {
            checkPatternStreamability(rule.patternAst());
        }

        // 2. Check template body instructions under Striding context
        if (rule.body() != null && !rule.body().isEmpty()) {
            checkInstructionList(rule.body(), StreamabilityType.STRIDING_MOTIONLESS, true, inStreamableMode);
        }
    }

    public static void checkForEach(ForEachInstruction forEach, StreamabilityType contextType, boolean inStreamableContext) {
        checkForEach(forEach, contextType, inStreamableContext, false);
    }

    public static void checkForEach(ForEachInstruction forEach, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode) {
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
            int bodyConsuming = checkInstructionList(forEach.body(), itemType, true, inStreamableMode);
            if (selectType.isCrawling() && bodyConsuming > 0) {
                throw new XsltStaticError("XTSE3430", "Crawling for-each cannot have consuming body on streamed input");
            }
        }
    }

    public static void checkIterate(IterateInstruction iterate, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode) {
        XPathNode selectAst = iterate.select() != null ? de.lyca.dagny.compiler.xpath.XPathParser.parse(iterate.select()) : null;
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
            int bodyConsuming = checkInstructionList(iterate.body(), itemType, true, inStreamableMode);
            if (selectType.isCrawling() && bodyConsuming > 0) {
                throw new XsltStaticError("XTSE3430", "Crawling iterate cannot have consuming body on streamed input");
            }
            if (iterate.onCompletion() != null && iterate.onCompletion().body() != null) {
                checkInstructionList(iterate.onCompletion().body(), StreamabilityType.GROUNDED_MOTIONLESS, true, inStreamableMode);
            }
        }
    }

    public static void checkSourceDocument(SourceDocumentInstruction sdi) {
        boolean streamable = "yes".equalsIgnoreCase(sdi.streamable()) || "true".equalsIgnoreCase(sdi.streamable()) || "1".equals(sdi.streamable());
        if (streamable && sdi.children() != null) {
            checkInstructionList(sdi.children(), StreamabilityType.STRIDING_MOTIONLESS, true, true);
        }
    }

    private static void checkPatternStreamability(XPathNode pattern) {
        if (pattern == null) return;
        if (pattern instanceof BinaryExpr bin) {
            checkPatternStreamability(bin.left());
            checkPatternStreamability(bin.right());
            return;
        }
        if (pattern instanceof PathExpr path) {
            for (StepExpr step : path.steps()) {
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
        } else if (pattern instanceof FilterExpr filter) {
            for (XPathNode pred : filter.predicates()) {
                checkMotionlessPredicateOnStreamedNode(pred);
            }
            checkPatternStreamability(filter.expr());
        }
    }

    private static void checkMotionlessPredicateOnStreamedNode(XPathNode node) {
        if (node == null) return;
        if (node instanceof ContextItemExpr) {
            throw new XsltStaticError("XTSE3430", "Cannot reference context element in streamed pattern predicate: " + node);
        }
        if (node instanceof StepExpr step) {
            if (step.axis() == Axis.CHILD || step.axis() == Axis.DESCENDANT || step.axis() == Axis.DESCENDANT_OR_SELF) {
                throw new XsltStaticError("XTSE3430", "Cannot access child/descendant axis in streamed pattern predicate: " + step);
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
        if (node instanceof FunctionCallExpr fn) {
            for (XPathNode arg : fn.arguments()) {
                checkMotionlessPredicateOnStreamedNode(arg);
            }
        }
        if (node instanceof BinaryExpr bin) {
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
                for (var cc : tc.catchClauses()) scanForStreamableConstructs(cc.body());
            }
            case VariableInstruction var -> scanForStreamableConstructs(var.body());
            case ParamInstruction param -> scanForStreamableConstructs(param.body());
            case WithParamInstruction wp -> scanForStreamableConstructs(wp.body());
            case SequenceInstruction seq -> scanForStreamableConstructs(seq.children());
            case DocumentInstruction doc -> scanForStreamableConstructs(doc.children());
            case CopyInstruction copy -> scanForStreamableConstructs(copy.children());
            case ElementInstruction elem -> scanForStreamableConstructs(elem.children());
            case LiteralResultElement lre -> scanForStreamableConstructs(lre.children());
            case ValueOfInstruction val -> scanForStreamableConstructs(val.body());
            case SourceDocumentInstruction sdi -> checkSourceDocument(sdi);
            default -> {}
        }
    }

    private static int checkInstructionList(List<XsltInstruction> instructions, StreamabilityType contextType, boolean inStreamableContext) {
        return checkInstructionList(instructions, contextType, inStreamableContext, false);
    }

    private static int checkInstructionList(List<XsltInstruction> instructions, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode) {
        return checkInstructionList(instructions, contextType, inStreamableContext, inStreamableMode, false);
    }

    private static int checkInstructionList(List<XsltInstruction> instructions, StreamabilityType contextType, boolean inStreamableContext, boolean inStreamableMode, boolean initialPostDescent) {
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
                    checkForEach(fe, contextType, inStreamableContext, inStreamableMode);
                }
                case ValueOfInstruction val -> {
                    if (val.selectAst() != null) {
                        StreamabilityType valType = analyze(val.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (valType.isConsuming() || (contextType.isCrawling() && val.selectAst() instanceof ContextItemExpr)) {
                            consumingCount++;
                            postDescent = true;
                        }
                    } else if (val.body() != null && !val.body().isEmpty()) {
                        int c = checkInstructionList(val.body(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        consumingCount += c;
                        if (c > 0) postDescent = true;
                    }
                }
                case CopyOfInstruction copyOf -> {
                    if (copyOf.selectAst() != null) {
                        StreamabilityType copyType = analyze(copyOf.selectAst(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        if (copyType.isConsuming()) {
                            consumingCount++;
                            postDescent = true;
                        }
                    }
                }
                case ApplyTemplatesInstruction at -> {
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
                        if (inStreamableContext && !seqType.isGrounded()) {
                            throw new XsltStaticError("XTSE3430", "xsl:sequence in streamable context cannot return streamed node with posture " + seqType.posture());
                        }
                        if (seqType.isConsuming()) {
                            consumingCount++;
                            postDescent = true;
                        }
                    } else if (seq.children() != null) {
                        int c = checkInstructionList(seq.children(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        consumingCount += c;
                        if (c > 0) postDescent = true;
                    }
                }
                case VariableInstruction var -> {
                    if (var.selectAst() != null) {
                        StreamabilityType varType = analyze(var.selectAst(), contextType, inStreamableContext, inStreamableMode);
                        if (inStreamableContext && !varType.isGrounded()) {
                            throw new XsltStaticError("XTSE3430", "Cannot bind streamed node to variable with posture " + varType.posture());
                        }
                        if (varType.isConsuming()) {
                            consumingCount++;
                        }
                    } else if (var.body() != null) {
                        consumingCount += checkInstructionList(var.body(), contextType, inStreamableContext, inStreamableMode);
                    }
                }
                case CopyInstruction copy -> {
                    if (copy.children() != null) {
                        int c = checkInstructionList(copy.children(), contextType, inStreamableContext, inStreamableMode, postDescent);
                        consumingCount += c;
                        if (c > 0) postDescent = true;
                    }
                }
                case ElementInstruction elem -> {
                    if (elem.children() != null) {
                        boolean prev = IN_ELEMENT.get();
                        try {
                            IN_ELEMENT.set(true);
                            int c = checkInstructionList(elem.children(), contextType, inStreamableContext, inStreamableMode, postDescent);
                            consumingCount += c;
                            if (c > 0) postDescent = true;
                        } finally {
                            IN_ELEMENT.set(prev);
                        }
                    }
                }
                case LiteralResultElement lre -> {
                    boolean prev = IN_ELEMENT.get();
                    try {
                        IN_ELEMENT.set(true);
                        if (lre.attributes() != null) {
                            for (var avt : lre.attributes().values()) {
                                if (avt.parts() != null) {
                                    for (var part : avt.parts()) {
                                        if (part instanceof AttributeValueTemplate.ExpressionPart exp && exp.ast() != null) {
                                            StreamabilityType aType = analyze(exp.ast(), contextType, inStreamableContext, inStreamableMode, postDescent);
                                            if (aType.isConsuming()) {
                                                consumingCount++;
                                                postDescent = true;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (lre.children() != null) {
                            int c = checkInstructionList(lre.children(), contextType, inStreamableContext, inStreamableMode, postDescent);
                            consumingCount += c;
                            if (c > 0) postDescent = true;
                        }
                    } finally {
                        IN_ELEMENT.set(prev);
                    }
                }
                case AttributeInstruction attr -> {
                    if (attr.select() != null && !attr.select().isBlank()) {
                        XPathNode ast = de.lyca.dagny.compiler.xpath.XPathParser.parse(attr.select());
                        StreamabilityType aType = analyze(ast, contextType, inStreamableContext, inStreamableMode);
                        if (aType.isConsuming()) {
                            consumingCount++;
                        }
                    }
                    if (attr.children() != null) {
                        consumingCount += checkInstructionList(attr.children(), contextType, inStreamableContext, inStreamableMode);
                    }
                }
                case IfInstruction ifInst -> {
                    if (ifInst.body() != null) {
                        consumingCount += checkInstructionList(ifInst.body(), contextType, inStreamableContext, inStreamableMode);
                    }
                }
                case ChooseInstruction choose -> {
                    int maxBranchConsuming = 0;
                    for (var w : choose.whenClauses()) {
                        int c = checkInstructionList(w.body(), contextType, inStreamableContext, inStreamableMode);
                        if (c > maxBranchConsuming) maxBranchConsuming = c;
                    }
                    if (choose.otherwise() != null) {
                        int c = checkInstructionList(choose.otherwise(), contextType, inStreamableContext, inStreamableMode);
                        if (c > maxBranchConsuming) maxBranchConsuming = c;
                    }
                    consumingCount += maxBranchConsuming;
                }
                case IterateInstruction iter -> {
                    XPathNode iterSelectAst = iter.select() != null ? de.lyca.dagny.compiler.xpath.XPathParser.parse(iter.select()) : null;
                    StreamabilityType iterSelect = analyze(iterSelectAst, contextType, inStreamableContext, inStreamableMode);
                    if (iterSelect.isConsuming()) {
                        consumingCount++;
                    }
                    checkIterate(iter, contextType, inStreamableContext, inStreamableMode);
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

        if (node instanceof VariableRefExpr) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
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
                    ? StreamabilityType.STRIDING_MOTIONLESS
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
                if (inStreamableMode && contextType.isRoaming()) {
                    throw new XsltStaticError("XTSE3430", "accumulator-after cannot be used on roaming/climbing node in streamed mode");
                }
                if (inStreamableMode && (contextType.isStriding() || contextType.isCrawling())) {
                    return postDescent ? StreamabilityType.GROUNDED_MOTIONLESS : StreamabilityType.GROUNDED_CONSUMING;
                }
                return StreamabilityType.GROUNDED_MOTIONLESS;
            }
            if ("outermost".equals(name) && fn.arguments().size() == 1) {
                StreamabilityType arg = analyze(fn.arguments().get(0), contextType, false, inStreamableMode);
                return StreamabilityType.STRIDING_CONSUMING;
            }
            if (("data".equals(name) || "string".equals(name) || "number".equals(name) || "boolean".equals(name)) && fn.arguments().isEmpty()) {
                return contextType.isStriding() ? StreamabilityType.GROUNDED_CONSUMING : StreamabilityType.GROUNDED_MOTIONLESS;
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
            if (inStreamableContext && left.isConsuming() && right.isConsuming()) {
                throw new XsltStaticError("XTSE3430", "Binary expression has multiple consuming operands on streamed input");
            }
            StreamingSweep sweep = (left.isConsuming() || right.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
            StreamingPosture posture = (left.isStriding() || right.isStriding()) ? StreamingPosture.STRIDING
                    : (left.isGrounded() && right.isGrounded() ? StreamingPosture.GROUNDED : StreamingPosture.STRIDING);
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
        boolean inElement = IN_ELEMENT.get();

        if ((inStreamableContext || inStreamableMode) && (current.isStriding() || current.isCrawling())) {
            if (MULTI_PASS_AXES.contains(axis)) {
                throw new XsltStaticError("XTSE3430", "Multi-pass axis " + axis + " is not allowed on streamed input");
            }
            boolean isChildText = step.axis() == Axis.CHILD && step.nodeTest() instanceof KindTest kt && kt.kind() == NodeKind.TEXT;
            if (current.isStriding() && current.isConsuming() && (isChildText || (inElement && isDownwardAxis(axis)))) {
                throw new XsltStaticError("XTSE3430", "Downward multi-stage filtering not allowed on streamed input: " + step);
            }
            if (axis == Axis.DESCENDANT || axis == Axis.DESCENDANT_OR_SELF) {
                if ((current.isConsuming() || current.isCrawling()) && inElement) {
                    throw new XsltStaticError("XTSE3430", "Downward multi-stage filtering with descendant axis not allowed on streamed input: " + step);
                }
                return StreamabilityType.CRAWLING;
            }
        }

        if (current.isGrounded()) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }

        if (axis == Axis.ATTRIBUTE) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }

        if (axis == Axis.SELF) {
            return current;
        }

        if (axis == Axis.PARENT || axis == Axis.ANCESTOR || axis == Axis.ANCESTOR_OR_SELF) {
            if (inStreamableMode && (current.isStriding() || current.isCrawling())) {
                return StreamabilityType.ROAMING;
            }
            return StreamabilityType.GROUNDED_MOTIONLESS;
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
