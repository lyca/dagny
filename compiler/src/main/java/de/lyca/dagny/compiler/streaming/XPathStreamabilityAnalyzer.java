package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.NumericOperations;

import java.util.Set;

/**
 * Analyzes XPath AST expressions and match patterns for XSLT 3.0 streamability
 * (posture and sweep rules per W3C XSLT 3.0 §19.8.8).
 */
final class XPathStreamabilityAnalyzer {

    private static final Set<Axis> MULTI_PASS_AXES = Set.of(
            Axis.PRECEDING_SIBLING,
            Axis.FOLLOWING_SIBLING,
            Axis.PRECEDING,
            Axis.FOLLOWING
    );

    private static final Set<String> ATOMIZING_FUNCTIONS = Set.of(
            "data", "string", "number", "boolean", "contains", "starts-with", "ends-with",
            "matches", "replace", "tokenize", "normalize-space", "string-length", "substring",
            "substring-before", "substring-after", "translate", "lower-case", "upper-case"
    );

    private static final Set<String> MOTIONLESS_INSPECTION_FUNCTIONS = Set.of(
            "node-name", "local-name", "name", "namespace-uri", "nilled", "generate-id", "base-uri"
    );

    Stylesheet currentStylesheet;
    String streamedVarName;
    boolean insideForEachGroup;
    StreamabilityType forEachGroupPopulation;

    StreamabilityType analyzeExpr(XPathNode node, StreamabilityType contextType, boolean inStreamableContext,
                                  boolean inStreamableMode, boolean postDescent) {
        if (node == null || node instanceof LiteralExpr || node instanceof EmptySequenceExpr) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }
        return switch (node) {
            case VariableRefExpr varRef -> analyzeVariableRef(varRef);
            case UnaryExpr un -> new StreamabilityType(StreamingPosture.GROUNDED,
                    analyzeExpr(un.operand(), contextType, inStreamableContext, inStreamableMode, postDescent).sweep());
            case CastExpr cast -> new StreamabilityType(StreamingPosture.GROUNDED,
                    analyzeExpr(cast.expr(), contextType, inStreamableContext, inStreamableMode, postDescent).sweep());
            case CastableExpr castable -> new StreamabilityType(StreamingPosture.GROUNDED,
                    analyzeExpr(castable.expr(), contextType, inStreamableContext, inStreamableMode, postDescent).sweep());
            case InstanceOfExpr instOf -> new StreamabilityType(StreamingPosture.GROUNDED,
                    analyzeExpr(instOf.expr(), contextType, inStreamableContext, inStreamableMode, postDescent).sweep());
            case TreatExpr treat -> analyzeExpr(treat.expr(), contextType, inStreamableContext, inStreamableMode, postDescent);
            case ForExpr forExpr -> analyzeForExpr(forExpr, contextType, inStreamableContext, inStreamableMode, postDescent);
            case QuantifiedExpr quant -> analyzeQuantifiedExpr(quant, contextType, inStreamableContext, inStreamableMode, postDescent);
            case IfExpr ifExpr -> analyzeIfExpr(ifExpr, contextType, inStreamableContext, inStreamableMode, postDescent);
            case ContextItemExpr ignored -> new StreamabilityType(contextType.posture(),
                    contextType.isCrawling() ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
            case StepExpr step -> transitionStep(contextType, step, inStreamableContext, inStreamableMode);
            case PathExpr path -> analyzePathExpr(path, contextType, inStreamableContext, inStreamableMode, postDescent);
            case SimpleMapExpr mapExpr -> {
                StreamabilityType left = analyzeExpr(mapExpr.left(), contextType, inStreamableContext, inStreamableMode, postDescent);
                yield analyzeExpr(mapExpr.right(), left, inStreamableContext, inStreamableMode, postDescent);
            }
            case FilterExpr filter -> analyzeFilterExpr(filter, contextType, inStreamableContext, inStreamableMode, postDescent);
            case FunctionCallExpr fn -> analyzeFunctionCall(fn, contextType, inStreamableContext, inStreamableMode, postDescent);
            case BinaryExpr bin -> analyzeBinaryExpr(bin, contextType, inStreamableContext, inStreamableMode, postDescent);
            case SequenceConstructorExpr seq -> analyzeSequenceConstructor(seq, contextType, inStreamableContext, inStreamableMode, postDescent);
            default -> StreamabilityType.GROUNDED_MOTIONLESS;
        };
    }

    private StreamabilityType analyzeVariableRef(VariableRefExpr varRef) {
        String streamedVar = this.streamedVarName;
        if (streamedVar != null) {
            String streamedLocal = streamedVar.contains("}") ? streamedVar.substring(streamedVar.lastIndexOf('}') + 1)
                    : (streamedVar.contains(":") ? streamedVar.substring(streamedVar.indexOf(':') + 1) : streamedVar);
            if (streamedVar.equals(varRef.name()) || streamedVar.equals(varRef.localName()) || streamedLocal.equals(varRef.localName())) {
                return StreamabilityType.STRIDING_MOTIONLESS;
            }
        }
        return StreamabilityType.GROUNDED_MOTIONLESS;
    }

    private StreamabilityType analyzeForExpr(ForExpr forExpr, StreamabilityType contextType, boolean inStreamableContext,
                                             boolean inStreamableMode, boolean postDescent) {
        String prevVar = this.streamedVarName;
        try {
            StreamabilityType currentCtx = contextType;
            boolean anyConsuming = false;
            for (var binding : forExpr.bindings()) {
                StreamabilityType inType = analyzeExpr(binding.inExpr(), currentCtx, inStreamableContext, inStreamableMode, postDescent);
                if ((inStreamableContext || inStreamableMode) && (inType.isCrawling() || inType.isRoaming())) {
                    throw new XsltStaticError("XTSE3430", "for-expression cannot iterate over crawling or roaming sequence on streamed input");
                }
                if (inType.isConsuming()) {
                    anyConsuming = true;
                }
                if (!inType.isGrounded()) {
                    this.streamedVarName = binding.varName();
                    currentCtx = inType;
                }
            }
            StreamabilityType retType = analyzeExpr(forExpr.returnExpr(), currentCtx, inStreamableContext, inStreamableMode, postDescent);
            if (anyConsuming && retType.isConsuming()) {
                throw new XsltStaticError("XTSE3430", "for-expression has multiple consuming operands on streamed input");
            }
            StreamingSweep sw = (anyConsuming || retType.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
            return new StreamabilityType(retType.posture(), sw);
        } finally {
            this.streamedVarName = prevVar;
        }
    }

    private StreamabilityType analyzeQuantifiedExpr(QuantifiedExpr quant, StreamabilityType contextType, boolean inStreamableContext,
                                                    boolean inStreamableMode, boolean postDescent) {
        boolean anyConsuming = false;
        if (quant.bindings() != null) {
            for (var b : quant.bindings()) {
                if (b.inExpr() != null && analyzeExpr(b.inExpr(), contextType, inStreamableContext, inStreamableMode, postDescent).isConsuming()) {
                    anyConsuming = true;
                }
            }
        }
        if (quant.satisfiesExpr() != null && analyzeExpr(quant.satisfiesExpr(), contextType, inStreamableContext, inStreamableMode, postDescent).isConsuming()) {
            anyConsuming = true;
        }
        return new StreamabilityType(StreamingPosture.GROUNDED, anyConsuming ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
    }

    private StreamabilityType analyzeIfExpr(IfExpr ifExpr, StreamabilityType contextType, boolean inStreamableContext,
                                            boolean inStreamableMode, boolean postDescent) {
        StreamabilityType cond = analyzeExpr(ifExpr.condition(), contextType, inStreamableContext, inStreamableMode, postDescent);
        StreamabilityType thenBranch = analyzeExpr(ifExpr.thenExpr(), contextType, inStreamableContext, inStreamableMode, postDescent);
        StreamabilityType elseBranch = analyzeExpr(ifExpr.elseExpr(), contextType, inStreamableContext, inStreamableMode, postDescent);
        StreamingPosture posture = (!thenBranch.isGrounded()) ? thenBranch.posture()
                : (!elseBranch.isGrounded() ? elseBranch.posture() : StreamingPosture.GROUNDED);
        StreamingSweep sweep = (cond.isConsuming() || thenBranch.isConsuming() || elseBranch.isConsuming())
                ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
        return new StreamabilityType(posture, sweep);
    }

    private StreamabilityType analyzePathExpr(PathExpr path, StreamabilityType contextType, boolean inStreamableContext,
                                              boolean inStreamableMode, boolean postDescent) {
        StreamabilityType curr = path.isAbsolute()
                ? (contextType.isGrounded() ? StreamabilityType.GROUNDED_MOTIONLESS : StreamabilityType.STRIDING_MOTIONLESS)
                : (path.initialExpr() != null ? analyzeExpr(path.initialExpr(), contextType, inStreamableContext, inStreamableMode, postDescent) : contextType);
        for (StepExpr step : path.steps()) {
            curr = transitionStep(curr, step, inStreamableContext, inStreamableMode);
        }
        return curr;
    }

    private StreamabilityType analyzeFilterExpr(FilterExpr filter, StreamabilityType contextType, boolean inStreamableContext,
                                                boolean inStreamableMode, boolean postDescent) {
        StreamabilityType primary = analyzeExpr(filter.expr(), contextType, inStreamableContext, inStreamableMode, postDescent);
        for (XPathNode pred : filter.predicates()) {
            StreamabilityType pType = analyzeExpr(pred, primary, inStreamableContext, inStreamableMode, postDescent);
            if (inStreamableContext && primary.isStriding() && !pType.isMotionless()) {
                throw new XsltStaticError("XTSE3430", "Predicate on streamed node must be motionless: " + pred);
            }
        }
        return primary;
    }

    private StreamabilityType analyzeFunctionCall(FunctionCallExpr fn, StreamabilityType contextType, boolean inStreamableContext,
                                                  boolean inStreamableMode, boolean postDescent) {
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
        Stylesheet sheet = this.currentStylesheet;
        if (sheet != null) {
            FunctionDefinition ufn = findFunction(sheet, name, fn.arguments().size());
            if (ufn != null && ufn.streamability() != null && !"unclassified".equals(ufn.streamability())) {
                return analyzeStreamableUserFunction(fn, ufn, contextType, inStreamableContext, inStreamableMode, postDescent);
            }
        }
        if ("outermost".equals(name) && fn.arguments().size() == 1) {
            analyzeExpr(fn.arguments().get(0), contextType, false, inStreamableMode, false);
            return StreamabilityType.STRIDING_CONSUMING;
        }
        if (("one-or-more".equals(name) || "exactly-one".equals(name) || "zero-or-one".equals(name) || "unordered".equals(name)) && fn.arguments().size() == 1) {
            return analyzeExpr(fn.arguments().get(0), contextType, inStreamableContext, inStreamableMode, postDescent);
        }
        if ("last".equals(name) && fn.arguments().isEmpty()) {
            return (contextType.isGrounded() || contextType.isClimbing())
                    ? StreamabilityType.GROUNDED_MOTIONLESS
                    : new StreamabilityType(StreamingPosture.GROUNDED, StreamingSweep.FREE_RANGING);
        }
        if ("current-group".equals(name) && fn.arguments().isEmpty()) {
            if (!this.insideForEachGroup) {
                if (inStreamableMode || inStreamableContext) {
                    throw new XsltStaticError("XTSE3430", "fn:current-group() used outside xsl:for-each-group in streamable mode has free-ranging sweep");
                }
                return StreamabilityType.ROAMING;
            }
            StreamabilityType popType = this.forEachGroupPopulation;
            return (popType != null && popType.isGrounded()) ? StreamabilityType.GROUNDED_MOTIONLESS : StreamabilityType.STRIDING_CONSUMING;
        }
        if ("available-system-properties".equals(name) && fn.arguments().isEmpty()) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }
        if ("data".equals(name) || "string".equals(name) || "number".equals(name) || "boolean".equals(name)) {
            if (fn.arguments().isEmpty()) {
                return (contextType.isStriding() || contextType.isCrawling()) ? StreamabilityType.GROUNDED_CONSUMING : StreamabilityType.GROUNDED_MOTIONLESS;
            } else if (fn.arguments().size() == 1) {
                StreamabilityType aType = analyzeExpr(fn.arguments().get(0), contextType, inStreamableContext, inStreamableMode, postDescent);
                return (aType.isStriding() || aType.isCrawling()) ? StreamabilityType.GROUNDED_CONSUMING : StreamabilityType.GROUNDED_MOTIONLESS;
            }
        }
        int consumingArgs = 0;
        for (XPathNode arg : fn.arguments()) {
            if (analyzeExpr(arg, contextType, inStreamableContext, inStreamableMode, postDescent).isConsuming()) {
                consumingArgs++;
            }
        }
        if (inStreamableContext && consumingArgs > 1) {
            throw new XsltStaticError("XTSE3430", "Function " + name + " cannot have multiple consuming arguments on streamed input");
        }
        return consumingArgs > 0 ? StreamabilityType.GROUNDED_CONSUMING : StreamabilityType.GROUNDED_MOTIONLESS;
    }

    private StreamabilityType analyzeStreamableUserFunction(FunctionCallExpr fn, FunctionDefinition ufn, StreamabilityType contextType,
                                                            boolean inStreamableContext, boolean inStreamableMode, boolean postDescent) {
        String name = fn.localName();
        String sKind = ufn.streamability();
        if (fn.arguments().isEmpty()) {
            throw new XsltStaticError("XTSE3430", "Function with declared streamability cannot have arity 0: " + name);
        }
        StreamabilityType arg0 = analyzeExpr(fn.arguments().get(0), contextType, inStreamableContext, inStreamableMode, postDescent);
        if (("absorbing".equals(sKind) || "filter".equals(sKind) || "shallow-descent".equals(sKind))
                && (arg0.isCrawling() || arg0.isRoaming())) {
            throw new XsltStaticError("XTSE3430", "First argument to " + sKind + " function cannot be crawling or roaming: " + name);
        }
        if (("inspection".equals(sKind) || "ascent".equals(sKind)) && arg0.isRoaming()) {
            throw new XsltStaticError("XTSE3430", "First argument to " + sKind + " function cannot be roaming: " + name);
        }
        int consumingCount = (arg0.isConsuming() || ("absorbing".equals(sKind) && arg0.isStriding())) ? 1 : 0;
        for (int i = 1; i < fn.arguments().size(); i++) {
            StreamabilityType other = analyzeExpr(fn.arguments().get(i), contextType, inStreamableContext, inStreamableMode, postDescent);
            boolean isAtomicParam = false;
            if (ufn.params() != null && ufn.params().size() > i) {
                SequenceType pt = ufn.params().get(i).asType();
                if (pt != null && (pt.itemType() instanceof AtomicItemType
                        || (pt.itemType() != null && pt.itemType().getClass().getSimpleName().startsWith("Atomic")))) {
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
            case "shallow-descent" -> new StreamabilityType(
                    arg0.isGrounded() ? StreamingPosture.GROUNDED : StreamingPosture.STRIDING,
                    (anyConsuming || !arg0.isGrounded()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
            case "ascent" -> new StreamabilityType(
                    arg0.isGrounded() ? StreamingPosture.GROUNDED : StreamingPosture.CLIMBING, StreamingSweep.MOTIONLESS);
            default -> StreamabilityType.GROUNDED_MOTIONLESS;
        };
    }

    private StreamabilityType analyzeBinaryExpr(BinaryExpr bin, StreamabilityType contextType, boolean inStreamableContext,
                                                boolean inStreamableMode, boolean postDescent) {
        StreamabilityType left = analyzeExpr(bin.left(), contextType, inStreamableContext, inStreamableMode, postDescent);
        StreamabilityType right = analyzeExpr(bin.right(), contextType, inStreamableContext, inStreamableMode, postDescent);
        boolean isSetOp = bin.op() == BinaryOp.UNION || bin.op() == BinaryOp.INTERSECT || bin.op() == BinaryOp.EXCEPT;
        if (inStreamableContext && !isSetOp && left.isConsuming() && right.isConsuming()) {
            throw new XsltStaticError("XTSE3430", "Binary expression has multiple consuming operands on streamed input");
        }
        StreamingSweep sweep = (left.isConsuming() || right.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
        StreamingPosture posture = StreamingPosture.GROUNDED;
        if (isSetOp) {
            if (left.isRoaming() || right.isRoaming()) posture = StreamingPosture.ROAMING;
            else if (left.isCrawling() || right.isCrawling()) posture = StreamingPosture.CRAWLING;
            else if (left.isStriding() || right.isStriding()) posture = StreamingPosture.STRIDING;
            else if (!left.isGrounded() || !right.isGrounded()) posture = StreamingPosture.STRIDING;
        }
        return new StreamabilityType(posture, sweep);
    }

    private StreamabilityType analyzeSequenceConstructor(SequenceConstructorExpr seq, StreamabilityType contextType,
                                                         boolean inStreamableContext, boolean inStreamableMode, boolean postDescent) {
        int consuming = 0;
        boolean anyStriding = false;
        for (XPathNode item : seq.items()) {
            StreamabilityType itemType = analyzeExpr(item, contextType, inStreamableContext, inStreamableMode, postDescent);
            if (itemType.isConsuming()) consuming++;
            if (itemType.isStriding()) anyStriding = true;
        }
        if (inStreamableContext && consuming > 1) {
            throw new XsltStaticError("XTSE3430", "Sequence constructor contains multiple consuming operands on streamed input");
        }
        return new StreamabilityType(
                anyStriding ? StreamingPosture.STRIDING : StreamingPosture.GROUNDED,
                consuming > 0 ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
    }

    private StreamabilityType transitionStep(StreamabilityType current, StepExpr step, boolean inStreamableContext, boolean inStreamableMode) {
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
            return checkStepPredicates(step, StreamabilityType.GROUNDED_MOTIONLESS, inStreamableContext, inStreamableMode, "attribute");
        }
        if (axis == Axis.SELF) {
            return checkStepPredicates(step, new StreamabilityType(current.posture(), StreamingSweep.MOTIONLESS), inStreamableContext, inStreamableMode, "self");
        }
        if (axis == Axis.PARENT || axis == Axis.ANCESTOR || axis == Axis.ANCESTOR_OR_SELF) {
            StreamingPosture pos = (current.isStriding() || current.isCrawling() || current.isClimbing()) ? StreamingPosture.CLIMBING : StreamingPosture.GROUNDED;
            return checkStepPredicates(step, new StreamabilityType(pos, StreamingSweep.MOTIONLESS), inStreamableContext, inStreamableMode, "parent/ancestor");
        }
        if (axis == Axis.CHILD) {
            if (current.isCrawling()) return StreamabilityType.CRAWLING;
            return checkStepPredicates(step, StreamabilityType.STRIDING_CONSUMING, inStreamableContext, inStreamableMode, "child");
        }
        if (axis == Axis.DESCENDANT || axis == Axis.DESCENDANT_OR_SELF) {
            return StreamabilityType.CRAWLING;
        }
        return StreamabilityType.ROAMING;
    }

    private StreamabilityType checkStepPredicates(StepExpr step, StreamabilityType type, boolean inStreamableContext,
                                                  boolean inStreamableMode, String axisLabel) {
        for (XPathNode pred : step.predicates()) {
            StreamabilityType pType = analyzeExpr(pred, type, inStreamableContext, inStreamableMode, false);
            if (inStreamableContext && !pType.isMotionless()) {
                throw new XsltStaticError("XTSE3430", "Predicate on streamed " + axisLabel + " node must be motionless: " + pred);
            }
        }
        return type;
    }

    static boolean isLeafMatch(XPathNode pattern) {
        if (pattern == null) return false;
        if (pattern instanceof PathExpr path && !path.steps().isEmpty()) {
            return isLeafStep(path.steps().get(path.steps().size() - 1));
        }
        if (pattern instanceof StepExpr step) {
            return isLeafStep(step);
        }
        if (pattern instanceof BinaryExpr bin && bin.op() == BinaryOp.UNION) {
            return isLeafMatch(bin.left()) && isLeafMatch(bin.right());
        }
        return false;
    }

    private static boolean isLeafStep(StepExpr step) {
        if (step.axis() == Axis.ATTRIBUTE) return true;
        if (step.nodeTest() instanceof KindTest kt) {
            return kt.kind() == NodeKind.TEXT || kt.kind() == NodeKind.COMMENT || kt.kind() == NodeKind.PROCESSING_INSTRUCTION;
        }
        return false;
    }

    static void checkPatternStreamability(XPathNode pattern) {
        if (pattern == null || pattern instanceof ContextItemExpr) return;
        if (pattern instanceof FilterExpr filter) {
            for (XPathNode pred : filter.predicates()) {
                checkMotionlessPredicateOnStreamedNode(pred);
            }
            if (!(filter.expr() instanceof ContextItemExpr)) {
                checkPatternStreamability(filter.expr());
            }
        } else if (pattern instanceof BinaryExpr bin && bin.op() == BinaryOp.UNION) {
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

    private static void checkStepStreamability(StepExpr step) {
        if (MULTI_PASS_AXES.contains(step.axis())) {
            throw new XsltStaticError("XTSE3430", "Multi-pass axis " + step.axis() + " not allowed in streamed template match pattern");
        }
        boolean isLeaf = isLeafStep(step);
        for (XPathNode pred : step.predicates()) {
            if (!isLeaf) checkMotionlessPredicateOnStreamedNode(pred);
        }
    }

    private static void checkMotionlessPredicateOnStreamedNode(XPathNode node) {
        if (node == null) return;
        if (node instanceof LiteralExpr lit && NumericOperations.isNumeric(lit.value())) {
            throw new XsltStaticError("XTSE3430", "Positional predicate [" + node + "] is not motionless in streamed template match pattern");
        }
        if (node instanceof StepExpr step) {
            if (step.axis() == Axis.CHILD || step.axis() == Axis.DESCENDANT || step.axis() == Axis.DESCENDANT_OR_SELF
                    || MULTI_PASS_AXES.contains(step.axis())) {
                throw new XsltStaticError("XTSE3430", "Cannot access non-motionless axis " + step.axis() + " in streamed pattern predicate: " + step);
            }
            for (XPathNode p : step.predicates()) checkMotionlessPredicateOnStreamedNode(p);
        } else if (node instanceof PathExpr path) {
            for (StepExpr s : path.steps()) checkMotionlessPredicateOnStreamedNode(s);
        } else if (node instanceof SimpleMapExpr sme) {
            if (sme.right() instanceof FunctionCallExpr fn && Set.of("data", "string", "number", "boolean").contains(fn.localName())) {
                throw new XsltStaticError("XTSE3430", "Cannot atomize streamed node in pattern predicate: " + sme);
            }
            checkMotionlessPredicateOnStreamedNode(sme.left());
            checkMotionlessPredicateOnStreamedNode(sme.right());
        } else if (node instanceof FunctionCallExpr fn) {
            if ("last".equals(fn.localName()) || "position".equals(fn.localName())) {
                throw new XsltStaticError("XTSE3430", "Positional function " + fn.localName() + "() is not motionless in streamed template match pattern");
            }
            if (ATOMIZING_FUNCTIONS.contains(fn.localName())) {
                for (XPathNode arg : fn.arguments()) {
                    if (isStreamedElementRef(arg)) {
                        throw new XsltStaticError("XTSE3430", "Cannot atomize streamed node in pattern predicate: " + fn);
                    }
                }
            }
            if (!MOTIONLESS_INSPECTION_FUNCTIONS.contains(fn.localName())) {
                for (XPathNode arg : fn.arguments()) checkMotionlessPredicateOnStreamedNode(arg);
            }
        } else if (node instanceof BinaryExpr bin) {
            if (bin.op() == BinaryOp.EQ || bin.op() == BinaryOp.NE || bin.op() == BinaryOp.LT
                    || bin.op() == BinaryOp.LE || bin.op() == BinaryOp.GT || bin.op() == BinaryOp.GE) {
                if (isStreamedElementRef(bin.left()) || isStreamedElementRef(bin.right())) {
                    throw new XsltStaticError("XTSE3430", "Cannot atomize streamed node in pattern predicate: " + bin);
                }
            }
            checkMotionlessPredicateOnStreamedNode(bin.left());
            checkMotionlessPredicateOnStreamedNode(bin.right());
        } else if (node instanceof UnaryExpr un) {
            checkMotionlessPredicateOnStreamedNode(un.operand());
        }
    }

    private static boolean isStreamedElementRef(XPathNode node) {
        return node instanceof ContextItemExpr || (node instanceof FunctionCallExpr fn && "current".equals(fn.localName()));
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
}
