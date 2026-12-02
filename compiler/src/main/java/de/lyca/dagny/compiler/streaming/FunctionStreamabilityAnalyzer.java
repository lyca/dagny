// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyOfInstruction;
import de.lyca.dagny.compiler.xslt.model.DocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.ElementInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Set;

/**
 * Analyzes streamability of {@code xsl:function} declarations and their first streamed parameter usage.
 */
final class FunctionStreamabilityAnalyzer {

    private FunctionStreamabilityAnalyzer() {}

    private record ParamUsage(int consumingRefs, int bareSeqProbeRefs) {
        static final ParamUsage NONE = new ParamUsage(0, 0);

        ParamUsage plus(ParamUsage other) {
            return new ParamUsage(this.consumingRefs + other.consumingRefs, this.bareSeqProbeRefs + other.bareSeqProbeRefs);
        }

        ParamUsage max(ParamUsage other) {
            return new ParamUsage(Math.max(this.consumingRefs, other.consumingRefs), Math.max(this.bareSeqProbeRefs, other.bareSeqProbeRefs));
        }
    }

    static void verifyFunction(FunctionDefinition func, XPathStreamabilityAnalyzer xpathAnalyzer, boolean streamingFallback) {
        if (streamingFallback) return;
        String streamability = func.streamability();
        if (streamability == null || "unclassified".equals(streamability)) return;
        if (func.params().isEmpty()) {
            throw new XsltStaticError("XTSE3155", "Function with declared streamability cannot have arity zero: " + func.name());
        }
        ParamInstruction firstParam = func.params().get(0);
        SequenceType firstType = firstParam.asType();
        if (!"absorbing".equals(streamability) && (firstType == null || firstType.occurrence().allows(2))) {
            throw new XsltStaticError("XTSE3430", "First parameter of streamable function must not allow more than one item: " + func.name());
        }
        String streamedParamName = firstParam.name();
        if (!"ascent".equals(streamability) && !"inspection".equals(streamability) && !"filter".equals(streamability)) {
            checkStreamedParamReferences(func.body(), streamedParamName);
        }
        StreamabilityType paramType = "ascent".equals(streamability)
                ? StreamabilityType.CLIMBING_MOTIONLESS
                : StreamabilityType.STRIDING_MOTIONLESS;
        StreamabilityType bodyType = analyzeFunctionBody(func.body(), streamedParamName, paramType, xpathAnalyzer);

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
                if (!bodyType.isGrounded() && !bodyType.isClimbing()) {
                    throw new XsltStaticError("XTSE3430", "Ascent function must have grounded or climbing result posture: " + func.name());
                }
                if (bodyType.isConsuming()) {
                    throw new XsltStaticError("XTSE3430", "Ascent function must have motionless sweep: " + func.name());
                }
            }
            default -> throw new XsltStaticError("XTSE0020", "Unknown streamability: " + streamability);
        }
    }

    private static void checkStreamedParamReferences(List<XsltInstruction> body, String streamedParamName) {
        if (body == null || body.isEmpty() || streamedParamName == null) return;
        ParamUsage usage = countParamUsageInList(body, streamedParamName);
        if (usage.consumingRefs() > 1 || (usage.consumingRefs() >= 1 && usage.bareSeqProbeRefs() >= 1)) {
            throw new XsltStaticError("XTSE3430", "Streamed function parameter $" + streamedParamName + " cannot have multiple consuming references");
        }
    }

    private static ParamUsage countParamUsageInList(List<XsltInstruction> list, String pName) {
        if (list == null || list.isEmpty()) return ParamUsage.NONE;
        ParamUsage total = ParamUsage.NONE;
        for (XsltInstruction inst : list) {
            total = total.plus(countParamUsageInInst(inst, pName));
        }
        return total;
    }

    private static ParamUsage countParamUsageInInst(XsltInstruction inst, String pName) {
        if (inst == null) return ParamUsage.NONE;
        return switch (inst) {
            case SequenceInstruction seq -> countParamUsageInExpr(seq.selectAst(), pName).plus(countParamUsageInList(seq.children(), pName));
            case ValueOfInstruction val -> countParamUsageInExpr(val.selectAst(), pName).plus(countParamUsageInList(val.body(), pName));
            case CopyOfInstruction co -> countParamUsageInExpr(co.selectAst(), pName);
            case CopyInstruction cp -> countParamUsageInExpr(cp.selectAst(), pName).plus(countParamUsageInList(cp.children(), pName));
            case ElementInstruction el -> countParamUsageInList(el.children(), pName);
            case AttributeInstruction at -> countParamUsageInExpr(at.selectAst(), pName).plus(countParamUsageInList(at.children(), pName));
            case DocumentInstruction doc -> countParamUsageInList(doc.children(), pName);
            case LiteralResultElement lre -> {
                ParamUsage u = ParamUsage.NONE;
                if (lre.attributes() != null) {
                    for (var avt : lre.attributes().values()) {
                        if (avt.parts() != null) {
                            for (var part : avt.parts()) {
                                if (part instanceof AttributeValueTemplate.ExpressionPart exp) {
                                    u = u.plus(countParamUsageInExpr(exp.ast(), pName));
                                }
                            }
                        }
                    }
                }
                yield u.plus(countParamUsageInList(lre.children(), pName));
            }
            case IfInstruction ifInst -> countParamUsageInExpr(ifInst.testAst(), pName).plus(countParamUsageInList(ifInst.body(), pName));
            case ChooseInstruction choose -> {
                ParamUsage tests = ParamUsage.NONE;
                ParamUsage maxBranch = ParamUsage.NONE;
                for (var w : choose.whenClauses()) {
                    tests = tests.plus(countParamUsageInExpr(w.testAst(), pName));
                    maxBranch = maxBranch.max(countParamUsageInList(w.body(), pName));
                }
                if (choose.otherwise() != null) {
                    maxBranch = maxBranch.max(countParamUsageInList(choose.otherwise(), pName));
                }
                yield tests.plus(maxBranch);
            }
            case ForEachInstruction fe -> countParamUsageInExpr(fe.selectAst(), pName).plus(countParamUsageInList(fe.body(), pName));
            case VariableInstruction var -> countParamUsageInExpr(var.selectAst(), pName).plus(countParamUsageInList(var.body(), pName));
            default -> ParamUsage.NONE;
        };
    }

    private static ParamUsage countParamUsageInExpr(XPathNode expr, String pName) {
        if (expr == null) return ParamUsage.NONE;
        if (isParamRef(expr, pName)) {
            return new ParamUsage(1, 0);
        }
        return switch (expr) {
            case PathExpr path -> {
                if (isParamRef(path.initialExpr(), pName)) {
                    yield isMotionlessSteps(path.steps()) ? ParamUsage.NONE : new ParamUsage(1, 0);
                }
                ParamUsage u = countParamUsageInExpr(path.initialExpr(), pName);
                for (StepExpr s : path.steps()) {
                    for (XPathNode p : s.predicates()) u = u.plus(countParamUsageInExpr(p, pName));
                }
                yield u;
            }
            case SimpleMapExpr sme -> {
                if (isParamRef(sme.left(), pName)) {
                    yield isMotionlessRhs(sme.right()) ? ParamUsage.NONE : new ParamUsage(1, 0);
                }
                yield countParamUsageInExpr(sme.left(), pName).plus(countParamUsageInExpr(sme.right(), pName));
            }
            case FilterExpr filter -> {
                if (isParamRef(filter.expr(), pName)) {
                    ParamUsage predU = ParamUsage.NONE;
                    for (XPathNode p : filter.predicates()) predU = predU.plus(countParamUsageInExpr(p, pName));
                    yield new ParamUsage(1, 0).plus(predU);
                }
                ParamUsage u = countParamUsageInExpr(filter.expr(), pName);
                for (XPathNode p : filter.predicates()) u = u.plus(countParamUsageInExpr(p, pName));
                yield u;
            }
            case FunctionCallExpr fn -> {
                String fnName = fn.localName();
                if (fn.arguments().size() == 1 && isParamRef(fn.arguments().get(0), pName)) {
                    if (Set.of("node-name", "local-name", "name", "namespace-uri", "nilled", "generate-id", "base-uri", "document-uri", "has-children").contains(fnName)) {
                        yield ParamUsage.NONE;
                    }
                    if ("empty".equals(fnName) || "exists".equals(fnName)) {
                        yield new ParamUsage(0, 1);
                    }
                }
                ParamUsage u = ParamUsage.NONE;
                for (XPathNode arg : fn.arguments()) {
                    u = u.plus(countParamUsageInExpr(arg, pName));
                }
                yield u;
            }
            case BinaryExpr bin -> countParamUsageInExpr(bin.left(), pName).plus(countParamUsageInExpr(bin.right(), pName));
            case UnaryExpr un -> countParamUsageInExpr(un.operand(), pName);
            case CastExpr cast -> countParamUsageInExpr(cast.expr(), pName);
            case CastableExpr castable -> countParamUsageInExpr(castable.expr(), pName);
            case InstanceOfExpr instOf -> countParamUsageInExpr(instOf.expr(), pName);
            case TreatExpr treat -> countParamUsageInExpr(treat.expr(), pName);
            case IfExpr ifExpr -> countParamUsageInExpr(ifExpr.condition(), pName)
                    .plus(countParamUsageInExpr(ifExpr.thenExpr(), pName).max(countParamUsageInExpr(ifExpr.elseExpr(), pName)));
            case ForExpr forExpr -> {
                ParamUsage u = ParamUsage.NONE;
                for (var b : forExpr.bindings()) {
                    u = u.plus(countParamUsageInExpr(b.inExpr(), pName));
                }
                ParamUsage retU = countParamUsageInExpr(forExpr.returnExpr(), pName);
                if (retU.consumingRefs() > 0 || retU.bareSeqProbeRefs() > 0 || containsAnyParamRef(forExpr.returnExpr(), pName)) {
                    throw new XsltStaticError("XTSE3430", "Streamed function parameter $" + pName + " cannot be evaluated inside for-expression return clause");
                }
                yield u;
            }
            case QuantifiedExpr quant -> {
                ParamUsage u = ParamUsage.NONE;
                for (var b : quant.bindings()) {
                    u = u.plus(countParamUsageInExpr(b.inExpr(), pName));
                }
                yield u.plus(countParamUsageInExpr(quant.satisfiesExpr(), pName));
            }
            case SequenceConstructorExpr seq -> {
                ParamUsage u = ParamUsage.NONE;
                for (XPathNode item : seq.items()) {
                    u = u.plus(countParamUsageInExpr(item, pName));
                }
                yield u;
            }
            default -> ParamUsage.NONE;
        };
    }

    private static boolean isParamRef(XPathNode node, String pName) {
        if (!(node instanceof VariableRefExpr vr)) return false;
        String pLocal = StreamabilityAstWalkers.extractLocal(pName);
        return pName.equals(vr.name()) || pName.equals(vr.localName()) || pLocal.equals(vr.localName());
    }

    private static boolean containsAnyParamRef(XPathNode node, String pName) {
        if (node == null) return false;
        if (isParamRef(node, pName)) return true;
        return switch (node) {
            case PathExpr p -> containsAnyParamRef(p.initialExpr(), pName)
                    || p.steps().stream().anyMatch(s -> s.predicates().stream().anyMatch(pr -> containsAnyParamRef(pr, pName)));
            case SimpleMapExpr s -> containsAnyParamRef(s.left(), pName) || containsAnyParamRef(s.right(), pName);
            case FilterExpr f -> containsAnyParamRef(f.expr(), pName) || f.predicates().stream().anyMatch(pr -> containsAnyParamRef(pr, pName));
            case FunctionCallExpr fn -> fn.arguments().stream().anyMatch(a -> containsAnyParamRef(a, pName));
            case BinaryExpr b -> containsAnyParamRef(b.left(), pName) || containsAnyParamRef(b.right(), pName);
            case UnaryExpr u -> containsAnyParamRef(u.operand(), pName);
            case IfExpr i -> containsAnyParamRef(i.condition(), pName) || containsAnyParamRef(i.thenExpr(), pName) || containsAnyParamRef(i.elseExpr(), pName);
            case SequenceConstructorExpr sc -> sc.items().stream().anyMatch(it -> containsAnyParamRef(it, pName));
            default -> false;
        };
    }

    private static boolean isMotionlessSteps(List<StepExpr> steps) {
        if (steps == null || steps.isEmpty()) return true;
        for (StepExpr s : steps) {
            Axis ax = s.axis();
            if (ax != Axis.ATTRIBUTE && ax != Axis.NAMESPACE && ax != Axis.SELF && ax != Axis.PARENT && ax != Axis.ANCESTOR && ax != Axis.ANCESTOR_OR_SELF) {
                return false;
            }
        }
        return true;
    }

    private static boolean isMotionlessRhs(XPathNode rhs) {
        if (rhs instanceof StepExpr s) {
            return isMotionlessSteps(List.of(s));
        }
        if (rhs instanceof PathExpr p && p.initialExpr() == null) {
            return isMotionlessSteps(p.steps());
        }
        if (rhs instanceof FunctionCallExpr fn) {
            return Set.of("node-name", "local-name", "name", "namespace-uri", "nilled", "generate-id", "base-uri", "document-uri", "has-children").contains(fn.localName());
        }
        return false;
    }

    private static StreamabilityType analyzeFunctionBody(List<XsltInstruction> body, String streamedParamName, XPathStreamabilityAnalyzer xpathAnalyzer) {
        return analyzeFunctionBody(body, streamedParamName, xpathAnalyzer.streamedVarType, xpathAnalyzer);
    }

    private static StreamabilityType analyzeFunctionBody(List<XsltInstruction> body, String streamedParamName,
                                                         StreamabilityType streamedParamType, XPathStreamabilityAnalyzer xpathAnalyzer) {
        if (body == null || body.isEmpty()) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }
        String prevVar = xpathAnalyzer.streamedVarName;
        StreamabilityType prevType = xpathAnalyzer.streamedVarType;
        xpathAnalyzer.streamedVarName = streamedParamName;
        xpathAnalyzer.streamedVarType = streamedParamType;
        try {
            StreamingPosture finalPosture = StreamingPosture.GROUNDED;
            StreamingSweep finalSweep = StreamingSweep.MOTIONLESS;
            for (XsltInstruction inst : body) {
                StreamabilityType t = analyzeFunctionInstruction(inst, xpathAnalyzer);
                if (!t.isGrounded()) finalPosture = t.posture();
                if (t.isConsuming()) finalSweep = StreamingSweep.CONSUMING;
            }
            return new StreamabilityType(finalPosture, finalSweep);
        } finally {
            xpathAnalyzer.streamedVarName = prevVar;
            xpathAnalyzer.streamedVarType = prevType;
        }
    }

    private static StreamabilityType analyzeFunctionInstruction(XsltInstruction inst, XPathStreamabilityAnalyzer xpathAnalyzer) {
        if (inst == null) return StreamabilityType.GROUNDED_MOTIONLESS;
        return switch (inst) {
            case SequenceInstruction seq -> {
                if (seq.selectAst() != null) {
                    yield xpathAnalyzer.analyzeExpr(seq.selectAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false);
                } else if (seq.children() != null) {
                    StreamingPosture p = StreamingPosture.GROUNDED;
                    StreamingSweep s = StreamingSweep.MOTIONLESS;
                    for (XsltInstruction child : seq.children()) {
                        StreamabilityType ct = analyzeFunctionInstruction(child, xpathAnalyzer);
                        if (!ct.isGrounded()) p = ct.posture();
                        if (ct.isConsuming()) s = StreamingSweep.CONSUMING;
                    }
                    yield new StreamabilityType(p, s);
                }
                yield StreamabilityType.GROUNDED_MOTIONLESS;
            }
            case ValueOfInstruction val -> {
                if (val.selectAst() != null) {
                    StreamabilityType st = xpathAnalyzer.analyzeExpr(val.selectAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false);
                    yield new StreamabilityType(StreamingPosture.GROUNDED, st.sweep());
                }
                yield StreamabilityType.GROUNDED_MOTIONLESS;
            }
            case IfInstruction ifInst -> {
                StreamabilityType cond = xpathAnalyzer.analyzeExpr(ifInst.testAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false);
                StreamabilityType body = analyzeFunctionBody(ifInst.body(), xpathAnalyzer.streamedVarName, xpathAnalyzer);
                yield new StreamabilityType(body.posture(), (cond.isConsuming() || body.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS);
            }
            case ChooseInstruction choose -> {
                StreamingPosture p = StreamingPosture.GROUNDED;
                StreamingSweep s = StreamingSweep.MOTIONLESS;
                for (var w : choose.whenClauses()) {
                    StreamabilityType testT = xpathAnalyzer.analyzeExpr(w.testAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false);
                    StreamabilityType bodyT = analyzeFunctionBody(w.body(), xpathAnalyzer.streamedVarName, xpathAnalyzer);
                    if (!bodyT.isGrounded()) p = bodyT.posture();
                    if (testT.isConsuming() || bodyT.isConsuming()) s = StreamingSweep.CONSUMING;
                }
                if (choose.otherwise() != null) {
                    StreamabilityType othT = analyzeFunctionBody(choose.otherwise(), xpathAnalyzer.streamedVarName, xpathAnalyzer);
                    if (!othT.isGrounded()) p = othT.posture();
                    if (othT.isConsuming()) s = StreamingSweep.CONSUMING;
                }
                yield new StreamabilityType(p, s);
            }
            case ForEachInstruction forEach -> {
                StreamabilityType selT = forEach.selectAst() != null
                        ? xpathAnalyzer.analyzeExpr(forEach.selectAst(), StreamabilityType.STRIDING_MOTIONLESS, true, true, false)
                        : StreamabilityType.GROUNDED_MOTIONLESS;
                StreamabilityType bodyT = analyzeFunctionBody(forEach.body(), xpathAnalyzer.streamedVarName, xpathAnalyzer);
                StreamingPosture p = !bodyT.isGrounded() ? bodyT.posture() : selT.posture();
                StreamingSweep s = (selT.isConsuming() || bodyT.isConsuming()) ? StreamingSweep.CONSUMING : StreamingSweep.MOTIONLESS;
                yield new StreamabilityType(p, s);
            }
            default -> StreamabilityType.GROUNDED_MOTIONLESS;
        };
    }
}
