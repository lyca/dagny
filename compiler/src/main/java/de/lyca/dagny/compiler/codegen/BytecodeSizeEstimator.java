package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.*;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

final class BytecodeSizeEstimator {
    static final int MAX_METHOD_BYTE_ESTIMATE = 8_000;

    private final Map<XsltInstruction, Integer> cache;

    BytecodeSizeEstimator() {
        this(new IdentityHashMap<>());
    }

    BytecodeSizeEstimator(Map<XsltInstruction, Integer> cache) {
        this.cache = cache != null ? cache : new IdentityHashMap<>();
    }

    int estimate(List<XsltInstruction> instructions) {
        return estimate(instructions, this.cache);
    }

    int estimate(XsltInstruction inst) {
        return estimate(inst, this.cache);
    }

    boolean isCached(XsltInstruction inst) {
        return inst != null && cache.containsKey(inst);
    }

    void clearCache() {
        cache.clear();
    }

    Map<XsltInstruction, Integer> cache() {
        return cache;
    }

    static int estimateXPath(XPathNode ast) {
        return ast != null ? XPathAstAnalysis.estimateBytecodeSize(ast) : 0;
    }

    static int estimate(List<XsltInstruction> instructions, Map<XsltInstruction, Integer> cache) {
        if (instructions == null || instructions.isEmpty()) return 0;
        int sum = 0;
        for (XsltInstruction inst : instructions) {
            sum += estimate(inst, cache);
        }
        return sum;
    }

    static int estimate(XsltInstruction inst, Map<XsltInstruction, Integer> cache) {
        if (inst == null) return 0;
        if (cache != null) {
            Integer cached = cache.get(inst);
            if (cached != null) {
                return cached;
            }
        }
        int cost = compute(inst, cache);
        if (cache != null) {
            cache.put(inst, cost);
        }
        return cost;
    }

    private static int compute(XsltInstruction inst, Map<XsltInstruction, Integer> cache) {
        if (inst instanceof LiteralText || inst instanceof TextInstruction) {
            return 25;
        } else if (inst instanceof ValueOfInstruction val) {
            return 45 + estimateXPath(val.selectAst()) + estimate(val.body(), cache);
        } else if (inst instanceof SequenceInstruction seq) {
            return 45 + estimateXPath(seq.selectAst()) + estimate(seq.children(), cache);
        } else if (inst instanceof CopyOfInstruction cp) {
            return 45 + estimateXPath(cp.selectAst());
        } else if (inst instanceof VariableInstruction var) {
            return 80 + estimateXPath(var.selectAst()) + estimate(var.body(), cache);
        } else if (inst instanceof ParamInstruction param) {
            return 80 + estimateXPath(param.selectAst()) + estimate(param.body(), cache);
        } else if (inst instanceof WithParamInstruction wp) {
            return 40 + estimateXPath(wp.selectAst()) + estimate(wp.body(), cache);
        } else if (inst instanceof CallTemplateInstruction call) {
            return 60 + (call.withParams() != null ? call.withParams().size() * 40 : 0);
        } else if (inst instanceof ApplyTemplatesInstruction at) {
            return 60 + (at.withParams() != null ? at.withParams().size() * 40 : 0);
        } else if (inst instanceof ApplyImportsInstruction ai) {
            return 60 + (ai.withParams() != null ? ai.withParams().size() * 40 : 0);
        } else if (inst instanceof NextMatchInstruction nm) {
            int cost = 60 + (nm.withParams() != null ? nm.withParams().size() * 40 : 0);
            if (nm.fallbacks() != null) {
                cost += estimate(nm.fallbacks(), cache);
            }
            return cost;
        } else if (inst instanceof LiteralResultElement lre) {
            int cost = 65;
            if (lre.attributes() != null) cost += lre.attributes().size() * 45;
            if (lre.inScopeNamespaces() != null) cost += lre.inScopeNamespaces().size() * 30;
            if (lre.useAttributeSets() != null) cost += lre.useAttributeSets().size() * 20;
            cost += estimate(lre.children(), cache);
            return cost;
        } else if (inst instanceof ChooseInstruction choose) {
            int cost = 0;
            if (choose.whenClauses() != null) {
                for (var w : choose.whenClauses()) {
                    cost += 30 + estimateXPath(w.testAst()) + estimate(w.body(), cache);
                }
            }
            if (choose.otherwise() != null) {
                cost += 30 + estimate(choose.otherwise(), cache);
            }
            return cost;
        } else if (inst instanceof IfInstruction ifInst) {
            return 30 + estimateXPath(ifInst.testAst()) + estimate(ifInst.body(), cache);
        } else if (inst instanceof TryCatchInstruction tc) {
            int cost = 120 + estimate(tc.tryBody(), cache);
            if (tc.catchClauses() != null) {
                for (var cc : tc.catchClauses()) {
                    cost += 40 + estimate(cc.body(), cache);
                }
            }
            return cost;
        } else if (inst instanceof ResultDocumentInstruction rd) {
            return 120 + estimate(rd.children(), cache);
        } else if (inst instanceof ElementInstruction elem) {
            return 80 + estimate(elem.children(), cache);
        } else if (inst instanceof AttributeInstruction attr) {
            return 60 + estimate(attr.children(), cache);
        } else if (inst instanceof NamespaceInstruction ns) {
            return 60 + estimate(ns.children(), cache);
        } else if (inst instanceof CopyInstruction cp) {
            return 50 + estimate(cp.children(), cache);
        } else if (inst instanceof CommentInstruction comm) {
            return 40 + estimate(comm.children(), cache);
        } else if (inst instanceof ProcessingInstructionInstruction pi) {
            return 40 + estimate(pi.children(), cache);
        } else if (inst instanceof ForEachInstruction) {
            return 80;
        } else if (inst instanceof ForEachGroupInstruction) {
            return 80;
        } else if (inst instanceof IterateInstruction) {
            return 80;
        } else if (inst instanceof BreakInstruction brk) {
            return 40 + estimate(brk.body(), cache);
        } else if (inst instanceof NextIterationInstruction ni) {
            return 40 + (ni.withParams() != null ? ni.withParams().size() * 40 : 0);
        } else if (inst instanceof OnCompletionInstruction oc) {
            return 40 + estimate(oc.body(), cache);
        } else if (inst instanceof AnalyzeStringInstruction) {
            return 80;
        } else if (inst instanceof SourceDocumentInstruction sdi) {
            return 80 + estimate(sdi.children(), cache) + estimate(sdi.fallbacks(), cache);
        } else if (inst instanceof MergeInstruction mi) {
            return 80 + estimate(mi.actionChildren(), cache) + estimate(mi.fallbacks(), cache);
        } else if (inst instanceof ForkInstruction fork) {
            return 40 + estimate(fork.children(), cache) + estimate(fork.fallbacks(), cache);
        } else if (inst instanceof FallbackInstruction fb) {
            return 20 + estimate(fb.instructions(), cache);
        } else if (inst instanceof ConditionalSequenceInstruction csi) {
            return 40 + estimate(csi.instructions(), cache);
        } else if (inst instanceof WherePopulatedInstruction wp) {
            return 40 + estimate(wp.children(), cache);
        } else if (inst instanceof OnEmptyInstruction oe) {
            return 40 + estimate(oe.children(), cache);
        } else if (inst instanceof OnNonEmptyInstruction one) {
            return 40 + estimate(one.children(), cache);
        } else if (inst instanceof AssertInstruction ai) {
            return 40 + estimateXPath(ai.testAst()) + estimateXPath(ai.selectAst()) + estimate(ai.children(), cache);
        } else if (inst instanceof DocumentInstruction doc) {
            return 40 + estimate(doc.children(), cache);
        } else if (inst instanceof MapInstruction map) {
            return 40 + estimate(map.children(), cache);
        } else if (inst instanceof MapEntryInstruction me) {
            return 40 + estimateXPath(me.keyAst()) + estimateXPath(me.selectAst()) + estimate(me.children(), cache);
        } else if (inst instanceof MessageInstruction msg) {
            return 60 + estimate(msg.body(), cache);
        } else if (inst instanceof NumberInstruction num) {
            return 60 + estimateXPath(num.valueAst()) + estimateXPath(num.selectAst());
        } else if (inst instanceof EvaluateInstruction) {
            return 60;
        } else if (inst instanceof UnsupportedInstruction) {
            return 20;
        }
        return 50;
    }
}
