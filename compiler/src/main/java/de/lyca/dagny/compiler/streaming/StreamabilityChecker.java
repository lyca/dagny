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
            Axis.PARENT,
            Axis.ANCESTOR,
            Axis.ANCESTOR_OR_SELF,
            Axis.PRECEDING_SIBLING,
            Axis.FOLLOWING_SIBLING,
            Axis.PRECEDING,
            Axis.FOLLOWING
    );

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
                checkTemplateRule(template);
            }
        }
    }

    public static void checkTemplateRule(TemplateRule rule) {
        // 1. Check match pattern for non-motionless predicates
        if (rule.patternAst() != null) {
            checkPatternStreamability(rule.patternAst());
        }

        // 2. Check template body instructions under Striding context
        if (rule.body() != null && !rule.body().isEmpty()) {
            checkInstructionList(rule.body(), StreamabilityType.STRIDING_MOTIONLESS, true);
        }
    }

    public static void checkForEach(ForEachInstruction forEach, StreamabilityType contextType, boolean inStreamableContext) {
        StreamabilityType selectType = analyze(forEach.selectAst(), contextType, inStreamableContext);
        boolean streamableIteration = inStreamableContext || selectType.isStriding();

        if (streamableIteration) {
            // Context item inside for-each body is Striding
            StreamabilityType itemType = selectType.isGrounded()
                    ? StreamabilityType.GROUNDED_MOTIONLESS
                    : StreamabilityType.STRIDING_MOTIONLESS;
            checkInstructionList(forEach.body(), itemType, true);
        }
    }

    public static void checkSourceDocument(SourceDocumentInstruction sdi) {
        boolean streamable = "yes".equalsIgnoreCase(sdi.streamable()) || "true".equalsIgnoreCase(sdi.streamable()) || "1".equals(sdi.streamable());
        if (streamable && sdi.children() != null) {
            checkInstructionList(sdi.children(), StreamabilityType.STRIDING_MOTIONLESS, true);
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

    private static void checkInstructionList(List<XsltInstruction> instructions, StreamabilityType contextType, boolean inStreamableContext) {
        int consumingCount = 0;

        for (XsltInstruction inst : instructions) {
            if (inst instanceof ForEachInstruction fe) {
                checkForEach(fe, contextType, inStreamableContext);
                StreamabilityType feSelect = analyze(fe.selectAst(), contextType, inStreamableContext);
                if (feSelect.isConsuming()) {
                    consumingCount++;
                }
            } else if (inst instanceof ValueOfInstruction val) {
                if (val.selectAst() != null) {
                    StreamabilityType valType = analyze(val.selectAst(), contextType, inStreamableContext);
                    if (valType.isConsuming()) {
                        consumingCount++;
                    }
                } else if (val.body() != null && !val.body().isEmpty()) {
                    checkInstructionList(val.body(), contextType, inStreamableContext);
                }
            } else if (inst instanceof CopyOfInstruction copyOf) {
                if (copyOf.selectAst() != null) {
                    StreamabilityType copyType = analyze(copyOf.selectAst(), contextType, inStreamableContext);
                    if (copyType.isConsuming()) {
                        consumingCount++;
                    }
                }
            } else if (inst instanceof ApplyTemplatesInstruction at) {
                if (at.selectAst() != null) {
                    StreamabilityType atType = analyze(at.selectAst(), contextType, inStreamableContext);
                    if (atType.isConsuming()) {
                        consumingCount++;
                    }
                }
            } else if (inst instanceof SequenceInstruction seq) {
                if (seq.selectAst() != null) {
                    StreamabilityType seqType = analyze(seq.selectAst(), contextType, inStreamableContext);
                    if (seqType.isConsuming()) {
                        consumingCount++;
                    }
                }
            } else if (inst instanceof ElementInstruction elem) {
                if (elem.children() != null) {
                    checkInstructionList(elem.children(), contextType, inStreamableContext);
                }
            } else if (inst instanceof SourceDocumentInstruction sdi) {
                checkSourceDocument(sdi);
            }
        }

        if (inStreamableContext && contextType.isStriding() && consumingCount > 1) {
            throw new XsltStaticError("XTSE3430", "Streamable template/for-each contains " + consumingCount + " consuming operations on streamed input");
        }
    }

    /**
     * Analyzes an XPath AST expression and determines its streamability type.
     */
    public static StreamabilityType analyze(XPathNode node, StreamabilityType contextType, boolean inStreamableContext) {
        if (node == null) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }

        if (node instanceof LiteralExpr || node instanceof EmptySequenceExpr) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }

        if (node instanceof VariableRefExpr) {
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }

        if (node instanceof ContextItemExpr) {
            return new StreamabilityType(contextType.posture(), StreamingSweep.MOTIONLESS);
        }

        if (node instanceof StepExpr step) {
            return transitionStep(contextType, step, inStreamableContext);
        }

        if (node instanceof PathExpr path) {
            StreamabilityType curr = path.isAbsolute()
                    ? StreamabilityType.STRIDING_MOTIONLESS
                    : (path.initialExpr() != null ? analyze(path.initialExpr(), contextType, inStreamableContext) : contextType);

            for (StepExpr step : path.steps()) {
                curr = transitionStep(curr, step, inStreamableContext);
            }
            return curr;
        }

        if (node instanceof SimpleMapExpr mapExpr) {
            StreamabilityType left = analyze(mapExpr.left(), contextType, inStreamableContext);
            return analyze(mapExpr.right(), left, inStreamableContext);
        }

        if (node instanceof FilterExpr filter) {
            StreamabilityType primary = analyze(filter.expr(), contextType, inStreamableContext);
            for (XPathNode pred : filter.predicates()) {
                StreamabilityType pType = analyze(pred, primary, inStreamableContext);
                if (inStreamableContext && primary.isStriding() && !pType.isMotionless()) {
                    throw new XsltStaticError("XTSE3430", "Predicate on streamed node must be motionless: " + pred);
                }
            }
            return primary;
        }

        if (node instanceof FunctionCallExpr fn) {
            String name = fn.localName();
            if ("outermost".equals(name) && fn.arguments().size() == 1) {
                StreamabilityType arg = analyze(fn.arguments().get(0), contextType, false);
                return StreamabilityType.STRIDING_CONSUMING;
            }
            if (("data".equals(name) || "string".equals(name) || "number".equals(name) || "boolean".equals(name)) && fn.arguments().isEmpty()) {
                return contextType.isStriding() ? StreamabilityType.GROUNDED_CONSUMING : StreamabilityType.GROUNDED_MOTIONLESS;
            }
            int consumingArgs = 0;
            for (XPathNode arg : fn.arguments()) {
                StreamabilityType aType = analyze(arg, contextType, inStreamableContext);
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
            StreamabilityType left = analyze(bin.left(), contextType, inStreamableContext);
            StreamabilityType right = analyze(bin.right(), contextType, inStreamableContext);
            if (inStreamableContext && left.isConsuming() && right.isConsuming()) {
                throw new XsltStaticError("XTSE3430", "Binary expression has multiple consuming operands on streamed input");
            }
            if (left.isConsuming() || right.isConsuming()) {
                return StreamabilityType.GROUNDED_CONSUMING;
            }
            return StreamabilityType.GROUNDED_MOTIONLESS;
        }

        if (node instanceof SequenceConstructorExpr seq) {
            int consuming = 0;
            for (XPathNode item : seq.items()) {
                StreamabilityType itemType = analyze(item, contextType, inStreamableContext);
                if (itemType.isConsuming()) {
                    consuming++;
                }
            }
            if (inStreamableContext && consuming > 1) {
                throw new XsltStaticError("XTSE3430", "Sequence constructor contains multiple consuming operands on streamed input");
            }
            return consuming > 0 ? StreamabilityType.GROUNDED_CONSUMING : StreamabilityType.GROUNDED_MOTIONLESS;
        }

        return StreamabilityType.GROUNDED_MOTIONLESS;
    }

    private static StreamabilityType transitionStep(StreamabilityType current, StepExpr step, boolean inStreamableContext) {
        Axis axis = step.axis();

        if (inStreamableContext && current.isStriding()) {
            if (MULTI_PASS_AXES.contains(axis)) {
                throw new XsltStaticError("XTSE3430", "Multi-pass axis " + axis + " is not allowed on streamed input");
            }
            if (axis == Axis.DESCENDANT || axis == Axis.DESCENDANT_OR_SELF) {
                throw new XsltStaticError("XTSE3430", "Descendant axis produces non-streamable crawling posture: " + axis);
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

        if (axis == Axis.CHILD) {
            StreamabilityType childType = StreamabilityType.STRIDING_CONSUMING;
            for (XPathNode pred : step.predicates()) {
                StreamabilityType pType = analyze(pred, childType, inStreamableContext);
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
