// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

final class XPathFlworEvaluator {
    private XPathFlworEvaluator() {}

    static Sequence evalForExpr(ForExpr forExpr, int bindingIndex, DynamicContext ctx) {
        if (bindingIndex >= forExpr.bindings().size()) {
            return XPathEvaluator.eval(forExpr.returnExpr(), ctx);
        }
        ForExpr.ForBinding binding = forExpr.bindings().get(bindingIndex);
        Sequence inSeq = XPathEvaluator.eval(binding.inExpr(), ctx);
        if (inSeq == null || inSeq.isEmpty()) {
            return Sequence.empty();
        }
        Sequence.Builder builder = Sequence.builder();
        SequenceIterator it = inSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Sequence singleSeq = Sequence.of(item);
            DynamicContext innerCtx = ctx.withVariable(binding.slotIndex(), binding.varName(), binding.varQName(), singleSeq);
            Sequence subResult = evalForExpr(forExpr, bindingIndex + 1, innerCtx);
            if (subResult != null && !subResult.isEmpty()) {
                SequenceIterator subIt = subResult.iterate();
                while (subIt.hasNext()) {
                    builder.add(subIt.next());
                }
            }
        }
        return builder.build();
    }

    static Sequence evalLetExpr(LetExpr letExpr, int bindingIndex, DynamicContext ctx) {
        if (bindingIndex >= letExpr.bindings().size()) {
            return XPathEvaluator.eval(letExpr.returnExpr(), ctx);
        }
        LetExpr.LetBinding binding = letExpr.bindings().get(bindingIndex);
        Sequence valSeq = XPathEvaluator.eval(binding.assignExpr(), ctx);
        Sequence bound = valSeq != null ? valSeq : Sequence.empty();
        DynamicContext innerCtx = ctx.withVariable(binding.slotIndex(), binding.varName(), binding.varQName(), bound);
        return evalLetExpr(letExpr, bindingIndex + 1, innerCtx);
    }

    static Sequence evalQuantifiedExpr(QuantifiedExpr quantExpr, int bindingIndex, DynamicContext ctx) {
        if (bindingIndex >= quantExpr.bindings().size()) {
            Sequence res = XPathEvaluator.eval(quantExpr.satisfiesExpr(), ctx);
            boolean ebv = XdmCoercion.effectiveBooleanValue(res);
            return BooleanValue.of(ebv);
        }
        QuantifiedExpr.QuantBinding binding = quantExpr.bindings().get(bindingIndex);
        Sequence inSeq = XPathEvaluator.eval(binding.inExpr(), ctx);
        if (inSeq == null || inSeq.isEmpty()) {
            return BooleanValue.of(quantExpr.isEvery());
        }
        SequenceIterator it = inSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Sequence singleSeq = Sequence.of(item);
            DynamicContext innerCtx = ctx.withVariable(binding.slotIndex(), binding.varName(), binding.varQName(), singleSeq);
            Sequence subResult = evalQuantifiedExpr(quantExpr, bindingIndex + 1, innerCtx);
            boolean ebv = XdmCoercion.effectiveBooleanValue(subResult);
            if (!quantExpr.isEvery() && ebv) {
                return BooleanValue.of(true);
            }
            if (quantExpr.isEvery() && !ebv) {
                return BooleanValue.of(false);
            }
        }
        return BooleanValue.of(quantExpr.isEvery());
    }
}
