// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.InlineFunctionExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.MapEntry;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;

import java.util.ArrayDeque;
import java.util.List;

/**
 * Static AST analysis utilities used by {@link XPathBytecodeCompiler} and its helpers
 * to determine direct compilability, predicate iteration requirements, {@code current()}
 * scoping, streaming focus sensitivity, and iterative AST size/depth estimation.
 */
final class XPathAstAnalysis {

    record AstStats(int nodeCount, int maxDepth, int estimatedBytes) {}

    private record DepthFrame(XPathNode node, int depth) {}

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

    static AstStats analyzeStats(XPathNode root) {
        if (root == null) {
            return new AstStats(0, 0, 0);
        }
        ArrayDeque<DepthFrame> stack = new ArrayDeque<>();
        stack.push(new DepthFrame(root, 1));
        int count = 0;
        int maxDepth = 0;
        long bytes = 0;
        while (!stack.isEmpty()) {
            DepthFrame frame = stack.pop();
            XPathNode n = frame.node();
            int d = frame.depth();
            count++;
            if (d > maxDepth) {
                maxDepth = d;
            }
            bytes += estimateOwnCost(n);
            pushChildrenWithDepth(n, d + 1, stack);
        }
        return new AstStats(count, maxDepth, (int) Math.min(Integer.MAX_VALUE, bytes));
    }

    static int estimateBytecodeSize(XPathNode root) {
        return analyzeStats(root).estimatedBytes();
    }

    static boolean exceedsLimit(XPathNode root, int maxBytes, int maxDepth) {
        if (root == null) {
            return false;
        }
        ArrayDeque<DepthFrame> stack = new ArrayDeque<>();
        stack.push(new DepthFrame(root, 1));
        long bytes = 0;
        while (!stack.isEmpty()) {
            DepthFrame frame = stack.pop();
            int d = frame.depth();
            if (d > maxDepth) {
                return true;
            }
            XPathNode n = frame.node();
            bytes += estimateOwnCost(n);
            if (bytes > maxBytes) {
                return true;
            }
            pushChildrenWithDepth(n, d + 1, stack);
        }
        return false;
    }

    private static int estimateOwnCost(XPathNode node) {
        return switch (node) {
            case LiteralExpr _ -> 15;
            case VariableRefExpr vr -> vr.slotIndex() >= 0 ? 12 : 45;
            case ContextItemExpr _, EmptySequenceExpr _, ArgumentPlaceholder _, WildcardExpr _ -> 12;
            case NamedFunctionRefExpr _ -> 35;
            case InlineFunctionExpr _ -> 40; // body compiled into separate inlineFn_N method
            case BinaryExpr _ -> 35;
            case UnaryExpr _ -> 20;
            case IfExpr _ -> 30;
            case SequenceConstructorExpr seq -> 20 + seq.items().size() * 10;
            case ArrayConstructorExpr arr -> 25 + arr.items().size() * 15;
            case MapConstructorExpr map -> 30 + map.entries().size() * 20;
            case FunctionCallExpr fn -> 35 + fn.arguments().size() * 12;
            case ArrowExpr a -> 35 + a.functionCall().arguments().size() * 12;
            case DynamicFunctionCallExpr dfc -> 45 + dfc.arguments().size() * 12;
            case StepExpr s -> 80 + s.predicates().size() * 180;
            case PathExpr _ -> 40;
            case FilterExpr f -> 40 + f.predicates().size() * 180;
            case LetExpr l -> 10 + l.bindings().size() * 100;
            case ForExpr f -> 20 + f.bindings().size() * 160;
            case QuantifiedExpr q -> 20 + q.bindings().size() * 160;
            case SimpleMapExpr _ -> 150;
            case LookupExpr _ -> 40;
            case CastExpr _, CastableExpr _, TreatExpr _, InstanceOfExpr _ -> 45;
        };
    }

    private static void pushChildrenWithDepth(XPathNode node, int childDepth, ArrayDeque<DepthFrame> stack) {
        switch (node) {
            case BinaryExpr b -> {
                if (b.right() != null) stack.push(new DepthFrame(b.right(), childDepth));
                if (b.left() != null) stack.push(new DepthFrame(b.left(), childDepth));
            }
            case UnaryExpr u -> {
                if (u.operand() != null) stack.push(new DepthFrame(u.operand(), childDepth));
            }
            case IfExpr i -> {
                if (i.elseExpr() != null) stack.push(new DepthFrame(i.elseExpr(), childDepth));
                if (i.thenExpr() != null) stack.push(new DepthFrame(i.thenExpr(), childDepth));
                if (i.condition() != null) stack.push(new DepthFrame(i.condition(), childDepth));
            }
            case PathExpr p -> {
                List<StepExpr> steps = p.steps();
                for (int i = steps.size() - 1; i >= 0; i--) {
                    stack.push(new DepthFrame(steps.get(i), childDepth));
                }
                if (p.initialExpr() != null) stack.push(new DepthFrame(p.initialExpr(), childDepth));
            }
            case StepExpr s -> pushListWithDepth(s.predicates(), childDepth, stack);
            case FilterExpr f -> {
                pushListWithDepth(f.predicates(), childDepth, stack);
                if (f.expr() != null) stack.push(new DepthFrame(f.expr(), childDepth));
            }
            case LetExpr l -> {
                if (l.returnExpr() != null) stack.push(new DepthFrame(l.returnExpr(), childDepth));
                for (int i = l.bindings().size() - 1; i >= 0; i--) {
                    XPathNode a = l.bindings().get(i).assignExpr();
                    if (a != null) stack.push(new DepthFrame(a, childDepth));
                }
            }
            case ForExpr f -> {
                if (f.returnExpr() != null) stack.push(new DepthFrame(f.returnExpr(), childDepth));
                for (int i = f.bindings().size() - 1; i >= 0; i--) {
                    XPathNode in = f.bindings().get(i).inExpr();
                    if (in != null) stack.push(new DepthFrame(in, childDepth));
                }
            }
            case QuantifiedExpr q -> {
                if (q.satisfiesExpr() != null) stack.push(new DepthFrame(q.satisfiesExpr(), childDepth));
                for (int i = q.bindings().size() - 1; i >= 0; i--) {
                    XPathNode in = q.bindings().get(i).inExpr();
                    if (in != null) stack.push(new DepthFrame(in, childDepth));
                }
            }
            case SequenceConstructorExpr s -> pushListWithDepth(s.items(), childDepth, stack);
            case SimpleMapExpr m -> {
                if (m.right() != null) stack.push(new DepthFrame(m.right(), childDepth));
                if (m.left() != null) stack.push(new DepthFrame(m.left(), childDepth));
            }
            case CastExpr c -> {
                if (c.expr() != null) stack.push(new DepthFrame(c.expr(), childDepth));
            }
            case CastableExpr c -> {
                if (c.expr() != null) stack.push(new DepthFrame(c.expr(), childDepth));
            }
            case TreatExpr t -> {
                if (t.expr() != null) stack.push(new DepthFrame(t.expr(), childDepth));
            }
            case InstanceOfExpr i -> {
                if (i.expr() != null) stack.push(new DepthFrame(i.expr(), childDepth));
            }
            case FunctionCallExpr fn -> pushListWithDepth(fn.arguments(), childDepth, stack);
            case ArrowExpr a -> {
                if (a.functionCall() != null) stack.push(new DepthFrame(a.functionCall(), childDepth));
                if (a.target() != null) stack.push(new DepthFrame(a.target(), childDepth));
            }
            case DynamicFunctionCallExpr dfc -> {
                pushListWithDepth(dfc.arguments(), childDepth, stack);
                if (dfc.functionExpr() != null) stack.push(new DepthFrame(dfc.functionExpr(), childDepth));
            }
            case LookupExpr l -> {
                if (l.keySpecifier() != null) stack.push(new DepthFrame(l.keySpecifier(), childDepth));
                if (l.target() != null) stack.push(new DepthFrame(l.target(), childDepth));
            }
            case ArrayConstructorExpr a -> pushListWithDepth(a.items(), childDepth, stack);
            case MapConstructorExpr m -> {
                for (int i = m.entries().size() - 1; i >= 0; i--) {
                    MapEntry e = m.entries().get(i);
                    if (e.value() != null) stack.push(new DepthFrame(e.value(), childDepth));
                    if (e.key() != null) stack.push(new DepthFrame(e.key(), childDepth));
                }
            }
            case InlineFunctionExpr _, LiteralExpr _, VariableRefExpr _, ContextItemExpr _,
                 EmptySequenceExpr _, NamedFunctionRefExpr _, ArgumentPlaceholder _, WildcardExpr _ -> {}
        }
    }

    private static void pushListWithDepth(List<? extends XPathNode> nodes, int depth, ArrayDeque<DepthFrame> stack) {
        if (nodes == null) return;
        for (int i = nodes.size() - 1; i >= 0; i--) {
            XPathNode n = nodes.get(i);
            if (n != null) stack.push(new DepthFrame(n, depth));
        }
    }

    private static void pushChildren(XPathNode node, ArrayDeque<XPathNode> stack, boolean intoInlineBody) {
        switch (node) {
            case BinaryExpr b -> {
                if (b.right() != null) stack.push(b.right());
                if (b.left() != null) stack.push(b.left());
            }
            case UnaryExpr u -> {
                if (u.operand() != null) stack.push(u.operand());
            }
            case IfExpr i -> {
                if (i.elseExpr() != null) stack.push(i.elseExpr());
                if (i.thenExpr() != null) stack.push(i.thenExpr());
                if (i.condition() != null) stack.push(i.condition());
            }
            case PathExpr p -> {
                for (StepExpr s : p.steps()) stack.push(s);
                if (p.initialExpr() != null) stack.push(p.initialExpr());
            }
            case StepExpr s -> pushList(s.predicates(), stack);
            case FilterExpr f -> {
                pushList(f.predicates(), stack);
                if (f.expr() != null) stack.push(f.expr());
            }
            case LetExpr l -> {
                if (l.returnExpr() != null) stack.push(l.returnExpr());
                for (var b : l.bindings()) if (b.assignExpr() != null) stack.push(b.assignExpr());
            }
            case ForExpr f -> {
                if (f.returnExpr() != null) stack.push(f.returnExpr());
                for (var b : f.bindings()) if (b.inExpr() != null) stack.push(b.inExpr());
            }
            case QuantifiedExpr q -> {
                if (q.satisfiesExpr() != null) stack.push(q.satisfiesExpr());
                for (var b : q.bindings()) if (b.inExpr() != null) stack.push(b.inExpr());
            }
            case SequenceConstructorExpr s -> pushList(s.items(), stack);
            case SimpleMapExpr m -> {
                if (m.right() != null) stack.push(m.right());
                if (m.left() != null) stack.push(m.left());
            }
            case CastExpr c -> {
                if (c.expr() != null) stack.push(c.expr());
            }
            case CastableExpr c -> {
                if (c.expr() != null) stack.push(c.expr());
            }
            case TreatExpr t -> {
                if (t.expr() != null) stack.push(t.expr());
            }
            case InstanceOfExpr i -> {
                if (i.expr() != null) stack.push(i.expr());
            }
            case FunctionCallExpr fn -> pushList(fn.arguments(), stack);
            case ArrowExpr a -> {
                if (a.functionCall() != null) stack.push(a.functionCall());
                if (a.target() != null) stack.push(a.target());
            }
            case DynamicFunctionCallExpr dfc -> {
                pushList(dfc.arguments(), stack);
                if (dfc.functionExpr() != null) stack.push(dfc.functionExpr());
            }
            case LookupExpr l -> {
                if (l.keySpecifier() != null) stack.push(l.keySpecifier());
                if (l.target() != null) stack.push(l.target());
            }
            case ArrayConstructorExpr a -> pushList(a.items(), stack);
            case MapConstructorExpr m -> {
                for (var e : m.entries()) {
                    if (e.value() != null) stack.push(e.value());
                    if (e.key() != null) stack.push(e.key());
                }
            }
            case InlineFunctionExpr fn -> {
                if (intoInlineBody && fn.body() != null) stack.push(fn.body());
            }
            default -> {}
        }
    }

    private static void pushList(List<? extends XPathNode> nodes, ArrayDeque<XPathNode> stack) {
        if (nodes == null) return;
        for (XPathNode n : nodes) {
            if (n != null) stack.push(n);
        }
    }

    static boolean needsIterationPush(XPathNode node, boolean hasPool) {
        if (node == null) return false;
        ArrayDeque<XPathNode> stack = new ArrayDeque<>();
        stack.push(node);
        while (!stack.isEmpty()) {
            XPathNode n = stack.pop();
            switch (n) {
                case FunctionCallExpr fn -> {
                    if ("position".equals(fn.localName()) || "last".equals(fn.localName())) {
                        return true;
                    }
                    if (hasPool && !XPathBytecodeCompiler.canEmitDirect(fn)) {
                        return true;
                    }
                    pushList(fn.arguments(), stack);
                }
                case ArrowExpr a -> {
                    if (hasPool && !XPathBytecodeCompiler.canEmitDirect(a)) {
                        return true;
                    }
                    if (a.target() != null) stack.push(a.target());
                    pushList(a.functionCall().arguments(), stack);
                }
                case SimpleMapExpr s -> {
                    if (s.left() != null) stack.push(s.left());
                }
                case PathExpr p -> {
                    if (p.initialExpr() != null) stack.push(p.initialExpr());
                }
                case FilterExpr f -> {
                    if (f.expr() != null) stack.push(f.expr());
                }
                case StepExpr _, NamedFunctionRefExpr _, InlineFunctionExpr _, ArgumentPlaceholder _,
                     LiteralExpr _, VariableRefExpr _, ContextItemExpr _, EmptySequenceExpr _ -> {}
                case BinaryExpr _, UnaryExpr _, IfExpr _, LetExpr _, ForExpr _, QuantifiedExpr _,
                     InstanceOfExpr _, TreatExpr _, CastExpr _, CastableExpr _, SequenceConstructorExpr _,
                     DynamicFunctionCallExpr _, MapConstructorExpr _, ArrayConstructorExpr _, LookupExpr _ ->
                        pushChildren(n, stack, false);
                default -> {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean containsCurrentCall(XPathNode node) {
        if (node == null) return false;
        ArrayDeque<XPathNode> stack = new ArrayDeque<>();
        stack.push(node);
        while (!stack.isEmpty()) {
            XPathNode n = stack.pop();
            if (n instanceof FunctionCallExpr fn && "current".equals(fn.localName())) {
                return true;
            }
            if (n instanceof DynamicFunctionCallExpr) {
                return true;
            }
            pushChildren(n, stack, true);
        }
        return false;
    }

    static boolean containsPatternCurrentCall(XPathNode node) {
        if (node == null) return false;
        ArrayDeque<XPathNode> stack = new ArrayDeque<>();
        stack.push(node);
        while (!stack.isEmpty()) {
            XPathNode n = stack.pop();
            if (n instanceof FunctionCallExpr fn && "current".equals(fn.localName())) {
                return true;
            }
            if (n instanceof NamedFunctionRefExpr nfr && nfr.qname() != null && "current".equals(nfr.qname().localName())) {
                return true;
            }
            if (n instanceof DynamicFunctionCallExpr dfc && dfc.arguments().isEmpty()) {
                return true;
            }
            pushChildren(n, stack, true);
        }
        return false;
    }

    static boolean containsInlineFunction(XPathNode node) {
        if (node == null) return false;
        ArrayDeque<XPathNode> stack = new ArrayDeque<>();
        stack.push(node);
        while (!stack.isEmpty()) {
            XPathNode n = stack.pop();
            if (n instanceof InlineFunctionExpr) {
                return true;
            }
            pushChildren(n, stack, false);
        }
        return false;
    }

    static boolean hasStreamingSensitiveAxis(XPathNode node) {
        if (node == null) return false;
        ArrayDeque<XPathNode> stack = new ArrayDeque<>();
        stack.push(node);
        while (!stack.isEmpty()) {
            XPathNode n = stack.pop();
            if (n instanceof StepExpr || n instanceof PathExpr || n instanceof SimpleMapExpr) {
                return true;
            }
            pushChildren(n, stack, false);
        }
        return false;
    }

    static boolean needsStreamingGuard(XPathNode node) {
        return switch (node) {
            case PathExpr _ -> true;
            case StepExpr s -> !s.predicates().isEmpty() || (s.axis() != Axis.CHILD && s.axis() != Axis.ATTRIBUTE);
            case FilterExpr _, IfExpr _, FunctionCallExpr _, LetExpr _, ForExpr _, QuantifiedExpr _,
                 SequenceConstructorExpr _, InstanceOfExpr _, TreatExpr _, CastExpr _, CastableExpr _,
                 SimpleMapExpr _, ArrowExpr _, DynamicFunctionCallExpr _,
                 MapConstructorExpr _, ArrayConstructorExpr _, LookupExpr _ -> hasStreamingSensitiveAxis(node);
            case BinaryExpr b -> hasStreamingSensitiveAxis(b.left()) || hasStreamingSensitiveAxis(b.right());
            case UnaryExpr u -> hasStreamingSensitiveAxis(u.operand());
            default -> false;
        };
    }
}
