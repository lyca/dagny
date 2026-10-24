package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.*;
import java.util.List;

final class BytecodeSizeEstimator {
    static final int MAX_METHOD_BYTE_ESTIMATE = 8_000;

    private BytecodeSizeEstimator() {}

    static int estimate(List<XsltInstruction> instructions) {
        if (instructions == null || instructions.isEmpty()) return 0;
        int sum = 0;
        for (XsltInstruction inst : instructions) {
            sum += estimate(inst);
        }
        return sum;
    }

    static int estimate(XsltInstruction inst) {
        if (inst == null) return 0;
        if (inst instanceof LiteralText || inst instanceof TextInstruction) {
            return 25;
        } else if (inst instanceof ValueOfInstruction val) {
            return 45 + estimate(val.body());
        } else if (inst instanceof SequenceInstruction seq) {
            return 45 + estimate(seq.children());
        } else if (inst instanceof CopyOfInstruction) {
            return 45;
        } else if (inst instanceof VariableInstruction var) {
            return 80 + estimate(var.body());
        } else if (inst instanceof ParamInstruction param) {
            return 80 + estimate(param.body());
        } else if (inst instanceof WithParamInstruction wp) {
            return 40 + estimate(wp.body());
        } else if (inst instanceof CallTemplateInstruction call) {
            return 60 + (call.withParams() != null ? call.withParams().size() * 40 : 0);
        } else if (inst instanceof ApplyTemplatesInstruction at) {
            return 60 + (at.withParams() != null ? at.withParams().size() * 40 : 0);
        } else if (inst instanceof LiteralResultElement lre) {
            int cost = 65;
            if (lre.attributes() != null) cost += lre.attributes().size() * 45;
            if (lre.inScopeNamespaces() != null) cost += lre.inScopeNamespaces().size() * 30;
            if (lre.useAttributeSets() != null) cost += lre.useAttributeSets().size() * 20;
            cost += estimate(lre.children());
            return cost;
        } else if (inst instanceof ChooseInstruction choose) {
            int cost = 0;
            if (choose.whenClauses() != null) {
                for (var w : choose.whenClauses()) {
                    cost += 30 + estimate(w.body());
                }
            }
            if (choose.otherwise() != null) {
                cost += 30 + estimate(choose.otherwise());
            }
            return cost;
        } else if (inst instanceof IfInstruction ifInst) {
            return 30 + estimate(ifInst.body());
        } else if (inst instanceof TryCatchInstruction tc) {
            int cost = 120 + estimate(tc.tryBody());
            if (tc.catchClauses() != null) {
                for (var cc : tc.catchClauses()) {
                    cost += 40 + estimate(cc.body());
                }
            }
            return cost;
        } else if (inst instanceof ResultDocumentInstruction rd) {
            return 120 + estimate(rd.children());
        } else if (inst instanceof ElementInstruction elem) {
            return 80 + estimate(elem.children());
        } else if (inst instanceof AttributeInstruction attr) {
            return 60 + estimate(attr.children());
        } else if (inst instanceof NamespaceInstruction ns) {
            return 60 + estimate(ns.children());
        } else if (inst instanceof CopyInstruction cp) {
            return 50 + estimate(cp.children());
        } else if (inst instanceof CommentInstruction comm) {
            return 40 + estimate(comm.children());
        } else if (inst instanceof ProcessingInstructionInstruction pi) {
            return 40 + estimate(pi.children());
        } else if (inst instanceof ForEachInstruction) {
            return 80;
        } else if (inst instanceof ForEachGroupInstruction) {
            return 80;
        } else if (inst instanceof IterateInstruction) {
            return 80;
        } else if (inst instanceof BreakInstruction brk) {
            return 40 + estimate(brk.body());
        } else if (inst instanceof NextIterationInstruction ni) {
            return 40 + (ni.withParams() != null ? ni.withParams().size() * 40 : 0);
        } else if (inst instanceof AnalyzeStringInstruction) {
            return 80;
        } else if (inst instanceof SourceDocumentInstruction sdi) {
            return 80 + estimate(sdi.children()) + estimate(sdi.fallbacks());
        } else if (inst instanceof MergeInstruction mi) {
            return 80 + estimate(mi.actionChildren()) + estimate(mi.fallbacks());
        } else if (inst instanceof WherePopulatedInstruction wp) {
            return 40 + estimate(wp.children());
        } else if (inst instanceof OnEmptyInstruction oe) {
            return 40 + estimate(oe.children());
        } else if (inst instanceof OnNonEmptyInstruction one) {
            return 40 + estimate(one.children());
        } else if (inst instanceof AssertInstruction ai) {
            return 40 + estimate(ai.children());
        } else if (inst instanceof DocumentInstruction doc) {
            return 40 + estimate(doc.children());
        } else if (inst instanceof MapInstruction map) {
            return 40 + estimate(map.children());
        } else if (inst instanceof MapEntryInstruction me) {
            return 40 + estimate(me.children());
        } else if (inst instanceof MessageInstruction msg) {
            return 60 + estimate(msg.body());
        } else if (inst instanceof NumberInstruction) {
            return 60;
        } else if (inst instanceof EvaluateInstruction) {
            return 60;
        }
        return 50;
    }
}
