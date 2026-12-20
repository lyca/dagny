// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.KindTest;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.MapEntry;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.DocumentTest;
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
    StreamabilityType streamedVarType = StreamabilityType.STRIDING_MOTIONLESS;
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
            case InstanceOfExpr instOf -> {
                StreamabilityType opType = analyzeExpr(instOf.expr(), contextType, inStreamableContext, inStreamableMode, postDescent);
                if (!opType.isGrounded() && instOf.sequenceType() != null
                        && instOf.sequenceType().itemType() instanceof DocumentTest dt && dt.elementTest() != null) {
                    if (inStreamableContext || inStreamableMode) {
                        throw new StaticError("XTSE3430", "instance of document-node(element(...)) is not motionless on streamed document node");
                    }
                    yield StreamabilityType.ROAMING;
                }
                yield new StreamabilityType(StreamingPosture.GROUNDED, opType.sweep());
            }
            case TreatExpr treat -> {
                StreamabilityType opType = analyzeExpr(treat.expr(), contextType, inStreamableContext, inStreamableMode, postDescent);
                if (!opType.isGrounded() && treat.sequenceType() != null
                        && treat.sequenceType().itemType() instanceof DocumentTest dt && dt.elementTest() != null) {
                    if (inStreamableContext || inStreamableMode) {
                        throw new StaticError("XTSE3430", "treat as document-node(element(...)) is not motionless on streamed document node");
                    }
                    yield StreamabilityType.ROAMING;
                }
                yield opType;
            }
            case MapConstructorExpr mapExpr -> analyzeMapConstructor(mapExpr, contextType, inStreamableContext, inStreamableMode, postDescent);
            case ArrayConstructorExpr arrExpr -> analyzeArrayConstructor(arrExpr, contextType, inStreamableContext, inStreamableMode, postDescent);
            case LookupExpr lookup -> analyzeLookupExpr(lookup, contextType, inStreamableContext, inStreamableMode, postDescent);
            case ForExpr forExpr -> analyzeForExpr(forExpr, contextType, inStreamableContext, inStreamableMode, postDescent);
            case LetExpr letExpr -> analyzeLetExpr(letExpr, contextType, inStreamableContext, inStreamableMode, postDescent);
            case QuantifiedExpr quant -> analyzeQuantifiedExpr(quant, contextType, inStreamableContext, inStreamableMode, postDescent);
            case IfExpr ifExpr -> analyzeIfExpr(ifExpr, contextType, inStreamableContext, inStreamableMode, postDescent);
            case ContextItemExpr ignored -> new StreamabilityType(contextType.posture(), StreamingSweep.MOTIONLESS);
            case StepExpr step -> transitionStep(contextType, step, inStreamableContext, inStreamableMode);
            case PathExpr path -> analyzePathExpr(path, contextType, inStreamableContext, inStreamableMode, postDescent);
            case SimpleMapExpr mapExpr -> {
                StreamabilityType left = analyzeExpr(mapExpr.left(), contextType, inStreamableContext, inStreamableMode, postDescent);
                StreamabilityType right = analyzeExpr(mapExpr.right(), left, inStreamableContext, inStreamableMode, postDescent);
                if (this.streamedVarName != null && (!right.isGrounded() || right.isConsuming())
                        && containsVarRef(mapExpr.right(), this.streamedVarName)) {
                    yield StreamabilityType.ROAMING;
                }
                StreamingSweep sw = (left.isConsuming() || right.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
                yield new StreamabilityType(right.posture(), sw);
            }
            case FilterExpr filter -> analyzeFilterExpr(filter, contextType, inStreamableContext, inStreamableMode, postDescent);
            case FunctionCallExpr fn -> analyzeFunctionCall(fn, contextType, inStreamableContext, inStreamableMode, postDescent);
            case BinaryExpr bin -> analyzeBinaryExpr(bin, contextType, inStreamableContext, inStreamableMode, postDescent);
            case SequenceConstructorExpr seq -> analyzeSequenceConstructor(seq, contextType, inStreamableContext, inStreamableMode, postDescent);
            default -> StreamabilityType.GROUNDED_MOTIONLESS;
        };
    }

    private StreamabilityType analyzeMapConstructor(MapConstructorExpr mapExpr, StreamabilityType contextType,
                                                    boolean inStreamableContext, boolean inStreamableMode, boolean postDescent) {
        boolean anyConsuming = false;
        for (MapEntry entry : mapExpr.entries()) {
            StreamabilityType kType = analyzeExpr(entry.key(), contextType, inStreamableContext, inStreamableMode, postDescent);
            if ((inStreamableContext || inStreamableMode) && (kType.isCrawling() || kType.isRoaming())) {
                throw new StaticError("XTSE3430", "Map constructor key cannot have crawling or roaming posture on streamed input");
            }
            boolean kConsuming = kType.isConsuming() || kType.isStriding() || kType.isCrawling();

            StreamabilityType vType = analyzeExpr(entry.value(), contextType, inStreamableContext, inStreamableMode, postDescent);
            if ((inStreamableContext || inStreamableMode) && !vType.isGrounded()) {
                throw new StaticError("XTSE3430", "Map constructor value cannot return streamed node with posture " + vType.posture());
            }
            boolean vConsuming = vType.isConsuming();
            if ((inStreamableContext || inStreamableMode) && kConsuming && vConsuming) {
                throw new StaticError("XTSE3430", "Map constructor entry cannot have both consuming key and consuming value on streamed input");
            }
            if (kConsuming || vConsuming) anyConsuming = true;
        }
        return new StreamabilityType(StreamingPosture.GROUNDED,
                anyConsuming ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
    }

    private StreamabilityType analyzeArrayConstructor(ArrayConstructorExpr arrExpr, StreamabilityType contextType,
                                                      boolean inStreamableContext, boolean inStreamableMode, boolean postDescent) {
        int consumingCount = 0;
        for (XPathNode item : arrExpr.items()) {
            StreamabilityType iType = analyzeExpr(item, contextType, inStreamableContext, inStreamableMode, postDescent);
            if ((inStreamableContext || inStreamableMode) && !iType.isGrounded()) {
                throw new StaticError("XTSE3430", "Array constructor member cannot have ungrounded posture " + iType.posture());
            }
            if (iType.isConsuming()) consumingCount++;
        }
        if ((inStreamableContext || inStreamableMode) && consumingCount > 1) {
            throw new StaticError("XTSE3430", "Array constructor cannot have multiple consuming operands on streamed input");
        }
        return new StreamabilityType(StreamingPosture.GROUNDED,
                consumingCount > 0 ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
    }

    private StreamabilityType analyzeLookupExpr(LookupExpr lookup, StreamabilityType contextType,
                                                boolean inStreamableContext, boolean inStreamableMode, boolean postDescent) {
        StreamabilityType tType = lookup.target() != null
                ? analyzeExpr(lookup.target(), contextType, inStreamableContext, inStreamableMode, postDescent)
                : contextType;
        StreamabilityType kType = lookup.keySpecifier() != null
                ? analyzeExpr(lookup.keySpecifier(), contextType, inStreamableContext, inStreamableMode, postDescent)
                : StreamabilityType.GROUNDED_MOTIONLESS;
        if ((inStreamableContext || inStreamableMode) && tType.isConsuming() && kType.isConsuming()) {
            throw new StaticError("XTSE3430", "Lookup expression cannot have multiple consuming operands on streamed input");
        }
        StreamingSweep sw = (tType.isConsuming() || kType.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
        return new StreamabilityType(tType.posture(), sw);
    }

    private StreamabilityType analyzeVariableRef(VariableRefExpr varRef) {
        String streamedVar = this.streamedVarName;
        if (streamedVar != null) {
            String streamedLocal = streamedVar.contains("}") ? streamedVar.substring(streamedVar.lastIndexOf('}') + 1)
                    : (streamedVar.contains(":") ? streamedVar.substring(streamedVar.indexOf(':') + 1) : streamedVar);
            if (streamedVar.equals(varRef.name()) || streamedVar.equals(varRef.localName()) || streamedLocal.equals(varRef.localName())) {
                return this.streamedVarType != null ? this.streamedVarType : StreamabilityType.STRIDING_MOTIONLESS;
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
                    throw new StaticError("XTSE3430", "for-expression cannot iterate over crawling or roaming sequence on streamed input");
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
                throw new StaticError("XTSE3430", "for-expression has multiple consuming operands on streamed input");
            }
            StreamingSweep sw = (anyConsuming || retType.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
            return new StreamabilityType(retType.posture(), sw);
        } finally {
            this.streamedVarName = prevVar;
        }
    }

    private StreamabilityType analyzeLetExpr(LetExpr letExpr, StreamabilityType contextType, boolean inStreamableContext,
                                             boolean inStreamableMode, boolean postDescent) {
        int consumingCount = 0;
        boolean freeRanging = false;
        for (LetExpr.LetBinding binding : letExpr.bindings()) {
            StreamabilityType assignType = analyzeExpr(binding.assignExpr(), contextType, inStreamableContext, inStreamableMode, postDescent);
            if (!assignType.isGrounded()) {
                return StreamabilityType.ROAMING;
            }
            if (isNonCrawlingFreeRanging(assignType)) {
                freeRanging = true;
            } else if (assignType.isConsuming()) {
                consumingCount++;
            }
        }
        StreamabilityType retType = analyzeExpr(letExpr.returnExpr(), contextType, inStreamableContext, inStreamableMode, postDescent);
        if (isNonCrawlingFreeRanging(retType)) {
            freeRanging = true;
        } else if (retType.isConsuming()) {
            consumingCount++;
        }
        if (inStreamableContext && consumingCount > 1) {
            throw new StaticError("XTSE3430", "let-expression has multiple consuming operands on streamed input");
        }
        StreamingSweep sweep = freeRanging ? StreamingSweep.FREE_RANGING
                : (consumingCount > 0 ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
        return new StreamabilityType(retType.posture(), sweep);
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
        StreamingSweep sweep;
        if (isNonCrawlingFreeRanging(cond) || isNonCrawlingFreeRanging(thenBranch) || isNonCrawlingFreeRanging(elseBranch)) {
            sweep = StreamingSweep.FREE_RANGING;
        } else {
            sweep = (cond.isConsuming() || thenBranch.isConsuming() || elseBranch.isConsuming())
                    ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
        }
        return new StreamabilityType(posture, sweep);
    }

    private StreamabilityType analyzePathExpr(PathExpr path, StreamabilityType contextType, boolean inStreamableContext,
                                              boolean inStreamableMode, boolean postDescent) {
        StreamabilityType curr = path.isAbsolute()
                ? (contextType.isGrounded() ? StreamabilityType.GROUNDED_MOTIONLESS : StreamabilityType.STRIDING_MOTIONLESS)
                : (path.initialExpr() != null ? analyzeExpr(path.initialExpr(), contextType, inStreamableContext, inStreamableMode, postDescent) : contextType);
        boolean mixedOrDoubleUngroundedUnion = false;
        if (!path.isAbsolute() && !path.steps().isEmpty() && path.initialExpr() instanceof BinaryExpr bin && isSetOp(bin.op())) {
            StreamabilityType lt = analyzeExpr(bin.left(), contextType, inStreamableContext, inStreamableMode, postDescent);
            StreamabilityType rt = analyzeExpr(bin.right(), contextType, inStreamableContext, inStreamableMode, postDescent);
            mixedOrDoubleUngroundedUnion = curr.isCrawling() || (!lt.isGrounded() && !rt.isGrounded());
        } else if (!path.isAbsolute() && !path.steps().isEmpty() && path.initialExpr() instanceof SequenceConstructorExpr seq) {
            int ungrounded = 0;
            for (XPathNode item : seq.items()) {
                if (!analyzeExpr(item, contextType, inStreamableContext, inStreamableMode, postDescent).isGrounded()) {
                    ungrounded++;
                }
            }
            mixedOrDoubleUngroundedUnion = curr.isCrawling() || ungrounded > 1;
        }
        for (StepExpr step : path.steps()) {
            if (mixedOrDoubleUngroundedUnion && (step.axis() == Axis.CHILD || step.axis() == Axis.DESCENDANT || step.axis() == Axis.DESCENDANT_OR_SELF)) {
                curr = StreamabilityType.ROAMING;
                continue;
            }
            curr = transitionStep(curr, step, inStreamableContext, inStreamableMode);
        }
        return curr;
    }

    private static boolean isSetOp(BinaryOp op) {
        return op == BinaryOp.UNION || op == BinaryOp.INTERSECT || op == BinaryOp.EXCEPT;
    }

    private StreamabilityType analyzeFilterExpr(FilterExpr filter, StreamabilityType contextType, boolean inStreamableContext,
                                                boolean inStreamableMode, boolean postDescent) {
        StreamabilityType primary = analyzeExpr(filter.expr(), contextType, inStreamableContext, inStreamableMode, postDescent);
        StreamabilityType predCtx = new StreamabilityType(primary.posture(), StreamingSweep.MOTIONLESS);
        for (XPathNode pred : filter.predicates()) {
            StreamabilityType pType = analyzeExpr(pred, predCtx, inStreamableContext, inStreamableMode, postDescent);
            if (inStreamableContext && primary.isStriding() && !pType.isMotionless()) {
                throw new StaticError("XTSE3430", "Predicate on streamed node must be motionless: " + pred);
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
                throw new StaticError("XTSE3430", "accumulator-after cannot be used on roaming/climbing node in streamed mode");
            }
            if ((inStreamableMode || inStreamableContext) && (contextType.isStriding() || contextType.isCrawling())) {
                return postDescent ? StreamabilityType.GROUNDED_MOTIONLESS : StreamabilityType.GROUNDED_CONSUMING;
            }
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }
        Stylesheet sheet = this.currentStylesheet;
        if (sheet != null) {
            FunctionDefinition ufn = findFunction(sheet, fn);
            if (ufn != null) {
                if (ufn.streamability() != null && !"unclassified".equals(ufn.streamability())) {
                    return analyzeStreamableUserFunction(fn, ufn, contextType, inStreamableContext, inStreamableMode, postDescent);
                } else {
                    int cArgs = 0;
                    for (int i = 0; i < fn.arguments().size(); i++) {
                        StreamabilityType argT = analyzeExpr(fn.arguments().get(i), contextType, inStreamableContext, inStreamableMode, postDescent);
                        boolean isAtomicParam = false;
                        if (ufn.params() != null && ufn.params().size() > i) {
                            SequenceType pt = ufn.params().get(i).asType();
                            if (pt != null && (pt.itemType() instanceof AtomicItemType
                                    || (pt.itemType() != null && pt.itemType().getClass().getSimpleName().startsWith("Atomic")))) {
                                isAtomicParam = true;
                            }
                        }
                        if (isAtomicParam) {
                            boolean wasUngrounded = argT.isStriding() || argT.isCrawling();
                            argT = new StreamabilityType(StreamingPosture.GROUNDED,
                                    (argT.isConsuming() || wasUngrounded) ? StreamingSweep.CONSUMING : argT.sweep());
                        }
                        if ((inStreamableContext || inStreamableMode) && !argT.isGrounded()) {
                            throw new StaticError("XTSE3430", "Cannot pass streamed node to non-streamable function " + name);
                        }
                        if (argT.isConsuming()) cArgs++;
                    }
                    if (inStreamableContext && cArgs > 1) {
                        throw new StaticError("XTSE3430", "Function " + name + " cannot have multiple consuming arguments on streamed input");
                    }
                    return cArgs > 0 ? StreamabilityType.GROUNDED_CONSUMING : StreamabilityType.GROUNDED_MOTIONLESS;
                }
            }
        }
        if ("copy-of".equals(name) || "snapshot".equals(name)) {
            if (fn.arguments().isEmpty()) {
                return (contextType.isGrounded() && contextType.isMotionless())
                        ? StreamabilityType.GROUNDED_MOTIONLESS
                        : StreamabilityType.GROUNDED_CONSUMING;
            } else if (fn.arguments().size() == 1) {
                StreamabilityType aType = analyzeExpr(fn.arguments().get(0), contextType, inStreamableContext, inStreamableMode, postDescent);
                return (aType.isConsuming() || !aType.isGrounded()) ? StreamabilityType.GROUNDED_CONSUMING : StreamabilityType.GROUNDED_MOTIONLESS;
            }
        }
        if ("outermost".equals(name) && fn.arguments().size() == 1) {
            analyzeExpr(fn.arguments().get(0), contextType, false, inStreamableMode, false);
            return StreamabilityType.STRIDING_CONSUMING;
        }
        if (("innermost".equals(name) || "reverse".equals(name)) && fn.arguments().size() == 1) {
            StreamabilityType aType = analyzeExpr(fn.arguments().get(0), contextType, inStreamableContext, inStreamableMode, postDescent);
            if (!aType.isGrounded()) {
                if (inStreamableContext || inStreamableMode) {
                    throw new StaticError("XTSE3430", "fn:" + name + "() requires grounded operand in streaming context");
                }
                return StreamabilityType.ROAMING;
            }
            return aType;
        }
        if ("filter".equals(name) && fn.arguments().size() == 2) {
            StreamabilityType aType = analyzeExpr(fn.arguments().get(0), contextType, inStreamableContext, inStreamableMode, postDescent);
            StreamabilityType fType = analyzeExpr(fn.arguments().get(1), contextType, inStreamableContext, inStreamableMode, postDescent);
            if (!aType.isGrounded()) {
                if (inStreamableContext || inStreamableMode) {
                    throw new StaticError("XTSE3430", "fn:filter() requires grounded sequence in streaming context");
                }
                return StreamabilityType.ROAMING;
            }
            return new StreamabilityType(aType.posture(),
                    (aType.isConsuming() || fType.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
        }
        if ("head".equals(name) && fn.arguments().size() == 1) {
            StreamabilityType aType = analyzeExpr(fn.arguments().get(0), contextType, inStreamableContext, inStreamableMode, postDescent);
            if (aType.isCrawling() || aType.isStriding()) {
                return StreamabilityType.STRIDING_CONSUMING;
            }
            return aType;
        }
        if ("tail".equals(name) && fn.arguments().size() == 1) {
            StreamabilityType aType = analyzeExpr(fn.arguments().get(0), contextType, inStreamableContext, inStreamableMode, postDescent);
            if (aType.isCrawling()) {
                return new StreamabilityType(StreamingPosture.CRAWLING, StreamingSweep.CONSUMING);
            }
            return aType;
        }
        if ("path".equals(name)) {
            StreamabilityType target = fn.arguments().isEmpty() ? contextType
                    : analyzeExpr(fn.arguments().get(0), contextType, inStreamableContext, inStreamableMode, postDescent);
            if (!target.isGrounded()) {
                if (inStreamableContext || inStreamableMode) {
                    throw new StaticError("XTSE3430", "fn:path() is not streamable on non-grounded node");
                }
                return StreamabilityType.ROAMING;
            }
            return StreamabilityType.GROUNDED_MOTIONLESS;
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
                    throw new StaticError("XTSE3430", "fn:current-group() used outside xsl:for-each-group in streamable mode has free-ranging sweep");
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
                if (isNonCrawlingFreeRanging(aType)) {
                    return new StreamabilityType(StreamingPosture.GROUNDED, StreamingSweep.FREE_RANGING);
                }
                return (aType.isStriding() || aType.isCrawling() || aType.isConsuming()) ? StreamabilityType.GROUNDED_CONSUMING : StreamabilityType.GROUNDED_MOTIONLESS;
            }
        }
        int consumingArgs = 0;
        boolean freeRangingArg = false;
        for (XPathNode arg : fn.arguments()) {
            StreamabilityType argType = analyzeExpr(arg, contextType, inStreamableContext, inStreamableMode, postDescent);
            if (argType.isConsuming()) {
                consumingArgs++;
            }
            if (isNonCrawlingFreeRanging(argType)) {
                freeRangingArg = true;
            }
        }
        if (inStreamableContext && consumingArgs > 1) {
            throw new StaticError("XTSE3430", "Function " + name + " cannot have multiple consuming arguments on streamed input");
        }
        if (freeRangingArg) {
            return new StreamabilityType(StreamingPosture.GROUNDED, StreamingSweep.FREE_RANGING);
        }
        return consumingArgs > 0 ? StreamabilityType.GROUNDED_CONSUMING : StreamabilityType.GROUNDED_MOTIONLESS;
    }

    private StreamabilityType analyzeStreamableUserFunction(FunctionCallExpr fn, FunctionDefinition ufn, StreamabilityType contextType,
                                                            boolean inStreamableContext, boolean inStreamableMode, boolean postDescent) {
        String name = fn.localName();
        String sKind = ufn.streamability();
        if (fn.arguments().isEmpty()) {
            throw new StaticError("XTSE3430", "Function with declared streamability cannot have arity 0: " + name);
        }
        StreamabilityType arg0 = analyzeExpr(fn.arguments().get(0), contextType, inStreamableContext, inStreamableMode, postDescent);
        if (("absorbing".equals(sKind) || "filter".equals(sKind) || "shallow-descent".equals(sKind))
                && (arg0.isCrawling() || arg0.isRoaming() || arg0.isClimbing())) {
            throw new StaticError("XTSE3430", "First argument to " + sKind + " function cannot be climbing, crawling, or roaming: " + name);
        }
        if ("deep-descent".equals(sKind) && (arg0.isRoaming() || arg0.isClimbing())) {
            throw new StaticError("XTSE3430", "First argument to deep-descent function cannot be climbing or roaming: " + name);
        }
        if (("inspection".equals(sKind) || "ascent".equals(sKind)) && arg0.isRoaming()) {
            throw new StaticError("XTSE3430", "First argument to " + sKind + " function cannot be roaming: " + name);
        }
        int consumingCount = (arg0.isConsuming()
                || (("absorbing".equals(sKind) || "shallow-descent".equals(sKind) || "deep-descent".equals(sKind)) && !arg0.isGrounded())) ? 1 : 0;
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
                throw new StaticError("XTSE3430", "Subsequent argument to " + sKind + " function must be grounded: " + name);
            }
            if (other.isConsuming()) {
                consumingCount++;
            }
        }
        if (inStreamableContext && consumingCount > 1) {
            throw new StaticError("XTSE3430", "Function " + name + " cannot have multiple consuming arguments on streamed input");
        }
        boolean anyConsuming = consumingCount > 0;
        return switch (sKind) {
            case "absorbing" -> new StreamabilityType(StreamingPosture.GROUNDED, anyConsuming ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
            case "inspection" -> new StreamabilityType(StreamingPosture.GROUNDED, arg0.sweep());
            case "filter" -> new StreamabilityType(arg0.posture(), anyConsuming ? StreamingSweep.CONSUMING : arg0.sweep());
            case "shallow-descent" -> new StreamabilityType(
                    arg0.isGrounded() ? StreamingPosture.GROUNDED : StreamingPosture.STRIDING,
                    (anyConsuming || !arg0.isGrounded()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
            case "deep-descent" -> new StreamabilityType(
                    arg0.isGrounded() ? StreamingPosture.GROUNDED : StreamingPosture.CRAWLING,
                    (anyConsuming || !arg0.isGrounded()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
            case "ascent" -> new StreamabilityType(
                    arg0.isGrounded() ? StreamingPosture.GROUNDED : StreamingPosture.CLIMBING,
                    (anyConsuming || arg0.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
            default -> StreamabilityType.GROUNDED_MOTIONLESS;
        };
    }

    private StreamabilityType analyzeBinaryExpr(BinaryExpr bin, StreamabilityType contextType, boolean inStreamableContext,
                                                boolean inStreamableMode, boolean postDescent) {
        StreamabilityType left = analyzeExpr(bin.left(), contextType, inStreamableContext, inStreamableMode, postDescent);
        StreamabilityType right = analyzeExpr(bin.right(), contextType, inStreamableContext, inStreamableMode, postDescent);
        boolean isSetOp = bin.op() == BinaryOp.UNION || bin.op() == BinaryOp.INTERSECT || bin.op() == BinaryOp.EXCEPT;
        boolean atomizingOp = !isSetOp && bin.op() != BinaryOp.AND && bin.op() != BinaryOp.OR
                && bin.op() != BinaryOp.IS && bin.op() != BinaryOp.NODE_BEFORE && bin.op() != BinaryOp.NODE_AFTER;
        if (atomizingOp) {
            if (left.isStriding() || left.isCrawling()) {
                left = StreamabilityType.GROUNDED_CONSUMING;
            }
            if (right.isStriding() || right.isCrawling()) {
                right = StreamabilityType.GROUNDED_CONSUMING;
            }
        }
        if (inStreamableContext && !isSetOp && left.isConsuming() && right.isConsuming()) {
            throw new StaticError("XTSE3430", "Binary expression has multiple consuming operands on streamed input");
        }
        StreamingSweep sweep;
        if (!isSetOp && (isNonCrawlingFreeRanging(left) || isNonCrawlingFreeRanging(right))) {
            sweep = StreamingSweep.FREE_RANGING;
        } else {
            sweep = (left.isConsuming() || right.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
        }
        StreamingPosture posture = StreamingPosture.GROUNDED;
        if (isSetOp) {
            if (left.isRoaming() || right.isRoaming()) posture = StreamingPosture.ROAMING;
            else if (left.isCrawling() || right.isCrawling()) posture = StreamingPosture.CRAWLING;
            else if (left.isStriding() || right.isStriding()) posture = StreamingPosture.STRIDING;
            else if (!left.isGrounded() || !right.isGrounded()) posture = StreamingPosture.CLIMBING;
        }
        return new StreamabilityType(posture, sweep);
    }

    private static boolean isNonCrawlingFreeRanging(StreamabilityType t) {
        return !t.isCrawling() && t.sweep() instanceof StreamingSweep.FreeRanging;
    }

    private StreamabilityType analyzeSequenceConstructor(SequenceConstructorExpr seq, StreamabilityType contextType,
                                                         boolean inStreamableContext, boolean inStreamableMode, boolean postDescent) {
        int consuming = 0;
        boolean anyStriding = false;
        boolean anyCrawling = false;
        boolean anyGrounded = false;
        boolean anyRoaming = false;
        for (XPathNode item : seq.items()) {
            StreamabilityType itemType = analyzeExpr(item, contextType, inStreamableContext, inStreamableMode, postDescent);
            if (itemType.isConsuming()) consuming++;
            if (itemType.isStriding()) anyStriding = true;
            else if (itemType.isCrawling()) anyCrawling = true;
            else if (itemType.isGrounded()) anyGrounded = true;
            else if (itemType.isRoaming()) anyRoaming = true;
        }
        if (inStreamableContext && consuming > 1) {
            throw new StaticError("XTSE3430", "Sequence constructor contains multiple consuming operands on streamed input");
        }
        StreamingPosture posture;
        if (anyRoaming) {
            posture = StreamingPosture.ROAMING;
        } else if (anyCrawling) {
            posture = StreamingPosture.CRAWLING;
        } else if (anyStriding) {
            posture = StreamingPosture.STRIDING;
        } else {
            posture = StreamingPosture.GROUNDED;
        }
        return new StreamabilityType(posture, consuming > 0 ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
    }

    private StreamabilityType transitionStep(StreamabilityType current, StepExpr step, boolean inStreamableContext, boolean inStreamableMode) {
        Axis axis = step.axis();
        if ((inStreamableContext || inStreamableMode) && (current.isStriding() || current.isCrawling())) {
            if (MULTI_PASS_AXES.contains(axis)) {
                throw new StaticError("XTSE3430", "Multi-pass axis " + axis + " is not allowed on streamed input");
            }
            if (axis == Axis.DESCENDANT || axis == Axis.DESCENDANT_OR_SELF) {
                return checkStepPredicates(step, StreamabilityType.CRAWLING, inStreamableContext, inStreamableMode, "descendant");
            }
        }
        if (current.isGrounded()) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }
        if (current.isRoaming()) {
            return StreamabilityType.ROAMING;
        }
        if (axis == Axis.ATTRIBUTE || axis == Axis.NAMESPACE) {
            return checkStepPredicates(step, new StreamabilityType(StreamingPosture.GROUNDED, current.sweep()), inStreamableContext, inStreamableMode, "attribute");
        }
        if (axis == Axis.SELF) {
            return checkStepPredicates(step, current, inStreamableContext, inStreamableMode, "self");
        }
        if (axis == Axis.PARENT || axis == Axis.ANCESTOR || axis == Axis.ANCESTOR_OR_SELF) {
            StreamingPosture pos = (current.isStriding() || current.isCrawling() || current.isClimbing()) ? StreamingPosture.CLIMBING : StreamingPosture.GROUNDED;
            return checkStepPredicates(step, new StreamabilityType(pos, current.sweep()), inStreamableContext, inStreamableMode, "parent/ancestor");
        }
        if (current.isClimbing() && (axis == Axis.CHILD || axis == Axis.DESCENDANT || axis == Axis.DESCENDANT_OR_SELF)) {
            return StreamabilityType.ROAMING;
        }
        if (axis == Axis.CHILD) {
            if (current.isCrawling()) return checkStepPredicates(step, StreamabilityType.CRAWLING, inStreamableContext, inStreamableMode, "child");
            return checkStepPredicates(step, StreamabilityType.STRIDING_CONSUMING, inStreamableContext, inStreamableMode, "child");
        }
        if (axis == Axis.DESCENDANT || axis == Axis.DESCENDANT_OR_SELF) {
            return checkStepPredicates(step, StreamabilityType.CRAWLING, inStreamableContext, inStreamableMode, "descendant");
        }
        return StreamabilityType.ROAMING;
    }

    private StreamabilityType checkStepPredicates(StepExpr step, StreamabilityType type, boolean inStreamableContext,
                                                  boolean inStreamableMode, String axisLabel) {
        StreamabilityType predCtx = isLeafStep(step)
                ? StreamabilityType.GROUNDED_MOTIONLESS
                : new StreamabilityType(type.posture(), StreamingSweep.MOTIONLESS);
        for (XPathNode pred : step.predicates()) {
            StreamabilityType pType = analyzeExpr(pred, predCtx, inStreamableContext, inStreamableMode, false);
            if (inStreamableContext && !pType.isMotionless()) {
                throw new StaticError("XTSE3430", "Predicate on streamed " + axisLabel + " node must be motionless: " + pred);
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
            throw new StaticError("XTSE3430", "Multi-pass axis " + step.axis() + " not allowed in streamed template match pattern");
        }
        boolean isLeaf = isLeafStep(step);
        for (XPathNode pred : step.predicates()) {
            if (!isLeaf) checkMotionlessPredicateOnStreamedNode(pred);
        }
    }

    private static void checkMotionlessPredicateOnStreamedNode(XPathNode pred) {
        if (pred == null) return;
        if (pred instanceof LiteralExpr lit && NumericOperations.isNumeric(lit.value())) {
            throw new StaticError("XTSE3430", "Positional predicate [" + pred + "] is not motionless in streamed template match pattern");
        }
        checkMotionlessPredicateSubExpr(pred);
    }

    private static void checkMotionlessPredicateSubExpr(XPathNode node) {
        if (node == null) return;
        if (node instanceof StepExpr step) {
            if (step.axis() == Axis.CHILD || step.axis() == Axis.DESCENDANT || step.axis() == Axis.DESCENDANT_OR_SELF
                    || MULTI_PASS_AXES.contains(step.axis())) {
                throw new StaticError("XTSE3430", "Cannot access non-motionless axis " + step.axis() + " in streamed pattern predicate: " + step);
            }
            for (XPathNode p : step.predicates()) checkMotionlessPredicateOnStreamedNode(p);
        } else if (node instanceof PathExpr path) {
            for (StepExpr s : path.steps()) checkMotionlessPredicateSubExpr(s);
        } else if (node instanceof SimpleMapExpr sme) {
            if (sme.right() instanceof FunctionCallExpr fn && Set.of("data", "string", "number", "boolean").contains(fn.localName())) {
                throw new StaticError("XTSE3430", "Cannot atomize streamed node in pattern predicate: " + sme);
            }
            checkMotionlessPredicateSubExpr(sme.left());
            checkMotionlessPredicateSubExpr(sme.right());
        } else if (node instanceof FunctionCallExpr fn) {
            if ("last".equals(fn.localName()) || "position".equals(fn.localName())) {
                throw new StaticError("XTSE3430", "Positional function " + fn.localName() + "() is not motionless in streamed template match pattern");
            }
            if (ATOMIZING_FUNCTIONS.contains(fn.localName())) {
                for (XPathNode arg : fn.arguments()) {
                    if (isStreamedElementRef(arg)) {
                        throw new StaticError("XTSE3430", "Cannot atomize streamed node in pattern predicate: " + fn);
                    }
                }
            }
            if (!MOTIONLESS_INSPECTION_FUNCTIONS.contains(fn.localName())) {
                for (XPathNode arg : fn.arguments()) checkMotionlessPredicateSubExpr(arg);
            }
        } else if (node instanceof BinaryExpr bin) {
            if (bin.op() == BinaryOp.EQ || bin.op() == BinaryOp.NE || bin.op() == BinaryOp.LT
                    || bin.op() == BinaryOp.LE || bin.op() == BinaryOp.GT || bin.op() == BinaryOp.GE) {
                if (isStreamedElementRef(bin.left()) || isStreamedElementRef(bin.right())) {
                    throw new StaticError("XTSE3430", "Cannot atomize streamed node in pattern predicate: " + bin);
                }
            }
            checkMotionlessPredicateSubExpr(bin.left());
            checkMotionlessPredicateSubExpr(bin.right());
        } else if (node instanceof UnaryExpr un) {
            checkMotionlessPredicateSubExpr(un.operand());
        }
    }

    private static boolean isStreamedElementRef(XPathNode node) {
        return node instanceof ContextItemExpr || (node instanceof FunctionCallExpr fn && "current".equals(fn.localName()));
    }

    private static boolean containsVarRef(XPathNode node, String varName) {
        if (node == null || varName == null) return false;
        if (node instanceof VariableRefExpr vr) {
            String vLocal = varName.contains("}") ? varName.substring(varName.lastIndexOf('}') + 1)
                    : (varName.contains(":") ? varName.substring(varName.indexOf(':') + 1) : varName);
            return varName.equals(vr.name()) || varName.equals(vr.localName()) || vLocal.equals(vr.localName());
        }
        return switch (node) {
            case PathExpr p -> containsVarRef(p.initialExpr(), varName)
                    || p.steps().stream().anyMatch(s -> s.predicates().stream().anyMatch(pr -> containsVarRef(pr, varName)));
            case SimpleMapExpr s -> containsVarRef(s.left(), varName) || containsVarRef(s.right(), varName);
            case FilterExpr f -> containsVarRef(f.expr(), varName) || f.predicates().stream().anyMatch(pr -> containsVarRef(pr, varName));
            case FunctionCallExpr fn -> fn.arguments().stream().anyMatch(a -> containsVarRef(a, varName));
            case BinaryExpr b -> containsVarRef(b.left(), varName) || containsVarRef(b.right(), varName);
            case UnaryExpr u -> containsVarRef(u.operand(), varName);
            case IfExpr i -> containsVarRef(i.condition(), varName) || containsVarRef(i.thenExpr(), varName) || containsVarRef(i.elseExpr(), varName);
            case SequenceConstructorExpr sc -> sc.items().stream().anyMatch(it -> containsVarRef(it, varName));
            default -> false;
        };
    }

    private static FunctionDefinition findFunction(Stylesheet sheet, FunctionCallExpr fn) {
        if (sheet == null || sheet.functions() == null) return null;
        String fnNs = fn.namespaceUri();
        if ((fnNs == null || fnNs.isEmpty()) && fn.prefix() != null && !fn.prefix().isEmpty() && fn.inScopeNamespaces() != null) {
            fnNs = fn.inScopeNamespaces().get(fn.prefix());
        }
        if ((fn.prefix() == null || fn.prefix().isEmpty() || "fn".equals(fn.prefix()))
                && (fnNs == null || fnNs.isEmpty() || "http://www.w3.org/2005/xpath-functions".equals(fnNs))) {
            return null;
        }
        String local = fn.localName();
        int arity = fn.arguments().size();
        for (FunctionDefinition fd : sheet.functions()) {
            String fdName = fd.name();
            String fdLocal = fdName.contains("}") ? fdName.substring(fdName.lastIndexOf('}') + 1)
                    : (fdName.contains(":") ? fdName.substring(fdName.indexOf(':') + 1) : fdName);
            if (fdLocal.equals(local) && (fd.arity() == arity || fd.arity() == -1)) {
                if (fnNs != null && !fnNs.isEmpty() && fd.namespaceUri() != null && !fd.namespaceUri().isEmpty()) {
                    if (fnNs.equals(fd.namespaceUri())) return fd;
                } else {
                    return fd;
                }
            }
        }
        return null;
    }
}
