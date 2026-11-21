package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.runtime.xdm.*;

/**
 * Static AST analysis utilities used by {@link XPathBytecodeCompiler} and its helpers
 * to determine direct compilability, predicate iteration requirements, {@code current()}
 * scoping, and streaming focus sensitivity.
 */
final class XPathAstAnalysis {

    private XPathAstAnalysis() {}

    static boolean isLastCall(XPathNode pred) {
        return pred instanceof FunctionCallExpr fn
                && fn.arguments().isEmpty()
                && isFnNamespace(fn)
                && "last".equals(fn.localName());
    }

    static Long extractConstantPosition(XPathNode pred) {
        if (!(pred instanceof LiteralExpr lit)) {
            return null;
        }
        AtomicItem ai = lit.value();
        if (ai instanceof IntegerValue iv) {
            long v = iv.asLong();
            return v >= 1 && v <= Integer.MAX_VALUE ? v : 0L;
        }
        if (ai instanceof DoubleValue || ai instanceof FloatValue || ai instanceof DecimalValue) {
            double d = ai.asDouble();
            if (Double.isNaN(d) || d < 1.0 || d > Integer.MAX_VALUE || d != Math.rint(d)) {
                return 0L;
            }
            return (long) d;
        }
        return null;
    }

    private static boolean isFnNamespace(FunctionCallExpr fn) {
        String ns = fn.namespaceUri();
        return ns == null || ns.isEmpty() || "http://www.w3.org/2005/xpath-functions".equals(ns);
    }

    static boolean needsIterationPush(XPathNode node, boolean hasPool) {
        if (node == null) return false;
        return switch (node) {
            case FunctionCallExpr fn -> {
                if ("position".equals(fn.localName()) || "last".equals(fn.localName())) {
                    yield true;
                }
                if (hasPool && !XPathBytecodeCompiler.canEmitDirect(fn)) {
                    yield true;
                }
                for (XPathNode arg : fn.arguments()) {
                    if (needsIterationPush(arg, hasPool)) yield true;
                }
                yield false;
            }
            case BinaryExpr b -> needsIterationPush(b.left(), hasPool) || needsIterationPush(b.right(), hasPool);
            case UnaryExpr u -> needsIterationPush(u.operand(), hasPool);
            case IfExpr i -> needsIterationPush(i.condition(), hasPool)
                    || needsIterationPush(i.thenExpr(), hasPool)
                    || needsIterationPush(i.elseExpr(), hasPool);
            case LetExpr l -> {
                for (var b : l.bindings()) if (needsIterationPush(b.assignExpr(), hasPool)) yield true;
                yield needsIterationPush(l.returnExpr(), hasPool);
            }
            case ForExpr f -> {
                for (var b : f.bindings()) if (needsIterationPush(b.inExpr(), hasPool)) yield true;
                yield needsIterationPush(f.returnExpr(), hasPool);
            }
            case QuantifiedExpr q -> {
                for (var b : q.bindings()) if (needsIterationPush(b.inExpr(), hasPool)) yield true;
                yield needsIterationPush(q.satisfiesExpr(), hasPool);
            }
            case InstanceOfExpr i -> needsIterationPush(i.expr(), hasPool);
            case TreatExpr t -> needsIterationPush(t.expr(), hasPool);
            case CastExpr c -> needsIterationPush(c.expr(), hasPool);
            case CastableExpr c -> needsIterationPush(c.expr(), hasPool);
            case SequenceConstructorExpr s -> {
                for (XPathNode it : s.items()) if (needsIterationPush(it, hasPool)) yield true;
                yield false;
            }
            case ArrowExpr a -> {
                if (hasPool && !XPathBytecodeCompiler.canEmitDirect(a)) yield true;
                if (needsIterationPush(a.target(), hasPool)) yield true;
                for (XPathNode arg : a.functionCall().arguments()) if (needsIterationPush(arg, hasPool)) yield true;
                yield false;
            }
            case DynamicFunctionCallExpr dfc -> {
                if (needsIterationPush(dfc.functionExpr(), hasPool)) yield true;
                for (XPathNode arg : dfc.arguments()) if (needsIterationPush(arg, hasPool)) yield true;
                yield false;
            }
            case NamedFunctionRefExpr _, InlineFunctionExpr _, ArgumentPlaceholder _ -> false;
            case MapConstructorExpr m -> {
                for (var e : m.entries()) if (needsIterationPush(e.key(), hasPool) || needsIterationPush(e.value(), hasPool)) yield true;
                yield false;
            }
            case ArrayConstructorExpr a -> {
                for (XPathNode it : a.items()) if (needsIterationPush(it, hasPool)) yield true;
                yield false;
            }
            case LookupExpr l -> needsIterationPush(l.target(), hasPool) || needsIterationPush(l.keySpecifier(), hasPool);
            case SimpleMapExpr s -> needsIterationPush(s.left(), hasPool);
            case PathExpr p -> needsIterationPush(p.initialExpr(), hasPool);
            case FilterExpr f -> needsIterationPush(f.expr(), hasPool);
            case StepExpr _ -> false;
            case LiteralExpr _, VariableRefExpr _, ContextItemExpr _, EmptySequenceExpr _ -> false;
            default -> true;
        };
    }

    static boolean containsCurrentCall(XPathNode node) {
        if (node == null) return false;
        return switch (node) {
            case FunctionCallExpr fn -> {
                if ("current".equals(fn.localName())) yield true;
                for (XPathNode a : fn.arguments()) if (containsCurrentCall(a)) yield true;
                yield false;
            }
            case BinaryExpr b -> containsCurrentCall(b.left()) || containsCurrentCall(b.right());
            case UnaryExpr u -> containsCurrentCall(u.operand());
            case IfExpr i -> containsCurrentCall(i.condition()) || containsCurrentCall(i.thenExpr()) || containsCurrentCall(i.elseExpr());
            case PathExpr p -> {
                if (containsCurrentCall(p.initialExpr())) yield true;
                for (StepExpr s : p.steps()) if (containsCurrentCall(s)) yield true;
                yield false;
            }
            case StepExpr s -> {
                for (XPathNode p : s.predicates()) if (containsCurrentCall(p)) yield true;
                yield false;
            }
            case FilterExpr f -> {
                if (containsCurrentCall(f.expr())) yield true;
                for (XPathNode p : f.predicates()) if (containsCurrentCall(p)) yield true;
                yield false;
            }
            case LetExpr l -> {
                for (var b : l.bindings()) if (containsCurrentCall(b.assignExpr())) yield true;
                yield containsCurrentCall(l.returnExpr());
            }
            case ForExpr f -> {
                for (var b : f.bindings()) if (containsCurrentCall(b.inExpr())) yield true;
                yield containsCurrentCall(f.returnExpr());
            }
            case QuantifiedExpr q -> {
                for (var b : q.bindings()) if (containsCurrentCall(b.inExpr())) yield true;
                yield containsCurrentCall(q.satisfiesExpr());
            }
            case SequenceConstructorExpr s -> {
                for (XPathNode it : s.items()) if (containsCurrentCall(it)) yield true;
                yield false;
            }
            case SimpleMapExpr m -> containsCurrentCall(m.left()) || containsCurrentCall(m.right());
            case CastExpr c -> containsCurrentCall(c.expr());
            case CastableExpr c -> containsCurrentCall(c.expr());
            case TreatExpr t -> containsCurrentCall(t.expr());
            case InstanceOfExpr i -> containsCurrentCall(i.expr());
            case ArrowExpr a -> containsCurrentCall(a.target()) || containsCurrentCall(a.functionCall());
            case LookupExpr l -> containsCurrentCall(l.target()) || containsCurrentCall(l.keySpecifier());
            case ArrayConstructorExpr a -> {
                for (XPathNode it : a.items()) if (containsCurrentCall(it)) yield true;
                yield false;
            }
            case MapConstructorExpr m -> {
                for (var e : m.entries()) if (containsCurrentCall(e.key()) || containsCurrentCall(e.value())) yield true;
                yield false;
            }
            case DynamicFunctionCallExpr _ -> true;
            case InlineFunctionExpr fn -> containsCurrentCall(fn.body());
            default -> false;
        };
    }

    static boolean hasStreamingSensitiveAxis(XPathNode node) {
        if (node == null) return false;
        return switch (node) {
            case StepExpr _ -> true;
            case PathExpr _ -> true;
            case BinaryExpr bin -> hasStreamingSensitiveAxis(bin.left()) || hasStreamingSensitiveAxis(bin.right());
            case UnaryExpr u -> hasStreamingSensitiveAxis(u.operand());
            case IfExpr i -> hasStreamingSensitiveAxis(i.condition())
                    || hasStreamingSensitiveAxis(i.thenExpr())
                    || hasStreamingSensitiveAxis(i.elseExpr());
            case FilterExpr f -> {
                if (hasStreamingSensitiveAxis(f.expr())) yield true;
                for (XPathNode p : f.predicates()) if (hasStreamingSensitiveAxis(p)) yield true;
                yield false;
            }
            case FunctionCallExpr fn -> {
                for (XPathNode a : fn.arguments()) if (hasStreamingSensitiveAxis(a)) yield true;
                yield false;
            }
            case LetExpr l -> {
                for (var b : l.bindings()) if (hasStreamingSensitiveAxis(b.assignExpr())) yield true;
                yield hasStreamingSensitiveAxis(l.returnExpr());
            }
            case ForExpr f -> {
                for (var b : f.bindings()) if (hasStreamingSensitiveAxis(b.inExpr())) yield true;
                yield hasStreamingSensitiveAxis(f.returnExpr());
            }
            case QuantifiedExpr q -> {
                for (var b : q.bindings()) if (hasStreamingSensitiveAxis(b.inExpr())) yield true;
                yield hasStreamingSensitiveAxis(q.satisfiesExpr());
            }
            case CastExpr c -> hasStreamingSensitiveAxis(c.expr());
            case CastableExpr c -> hasStreamingSensitiveAxis(c.expr());
            case TreatExpr t -> hasStreamingSensitiveAxis(t.expr());
            case InstanceOfExpr i -> hasStreamingSensitiveAxis(i.expr());
            case SequenceConstructorExpr s -> {
                for (XPathNode it : s.items()) if (hasStreamingSensitiveAxis(it)) yield true;
                yield false;
            }
            case SimpleMapExpr _ -> true;
            case ArrowExpr a -> hasStreamingSensitiveAxis(a.target()) || hasStreamingSensitiveAxis(a.functionCall());
            case DynamicFunctionCallExpr dfc -> {
                if (hasStreamingSensitiveAxis(dfc.functionExpr())) yield true;
                for (XPathNode arg : dfc.arguments()) if (hasStreamingSensitiveAxis(arg)) yield true;
                yield false;
            }
            case MapConstructorExpr m -> {
                for (var e : m.entries()) if (hasStreamingSensitiveAxis(e.key()) || hasStreamingSensitiveAxis(e.value())) yield true;
                yield false;
            }
            case ArrayConstructorExpr a -> {
                for (XPathNode it : a.items()) if (hasStreamingSensitiveAxis(it)) yield true;
                yield false;
            }
            case LookupExpr l -> hasStreamingSensitiveAxis(l.target()) || hasStreamingSensitiveAxis(l.keySpecifier());
            default -> false;
        };
    }

    static boolean needsStreamingGuard(XPathNode node) {
        return switch (node) {
            case PathExpr _ -> true;
            case StepExpr s -> !s.predicates().isEmpty() || (s.axis() != Axis.CHILD && s.axis() != Axis.ATTRIBUTE);
            case FilterExpr _ -> hasStreamingSensitiveAxis(node);
            case IfExpr _, FunctionCallExpr _, LetExpr _, ForExpr _, QuantifiedExpr _, SequenceConstructorExpr _,
                 InstanceOfExpr _, TreatExpr _, CastExpr _, CastableExpr _,
                 SimpleMapExpr _, ArrowExpr _, DynamicFunctionCallExpr _,
                 MapConstructorExpr _, ArrayConstructorExpr _, LookupExpr _ -> hasStreamingSensitiveAxis(node);
            case BinaryExpr b -> hasStreamingSensitiveAxis(b.left()) || hasStreamingSensitiveAxis(b.right());
            case UnaryExpr u -> hasStreamingSensitiveAxis(u.operand());
            default -> false;
        };
    }
}
