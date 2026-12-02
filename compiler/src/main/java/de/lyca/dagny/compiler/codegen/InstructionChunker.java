// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.BreakInstruction;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.ConditionalSequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyInstruction;
import de.lyca.dagny.compiler.xslt.model.DocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.ElementInstruction;
import de.lyca.dagny.compiler.xslt.model.FallbackInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.OnEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.OnNonEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.WherePopulatedInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import java.util.ArrayList;
import java.util.List;

final class InstructionChunker {
    private InstructionChunker() {}

    static List<List<XsltInstruction>> partition(List<XsltInstruction> instructions, int maxBytes) {
        return partition(instructions, maxBytes, new BytecodeSizeEstimator());
    }

    static List<List<XsltInstruction>> partition(List<XsltInstruction> instructions, int maxBytes, BytecodeSizeEstimator estimator) {
        if (instructions == null || instructions.isEmpty()) {
            return List.of();
        }
        if (estimator == null) {
            estimator = new BytecodeSizeEstimator();
        }
        List<List<XsltInstruction>> partitions = new ArrayList<>();
        List<XsltInstruction> current = new ArrayList<>();
        int currentBytes = 0;

        for (XsltInstruction inst : instructions) {
            int instBytes = estimator.estimate(inst);
            if (!current.isEmpty() && currentBytes + instBytes > maxBytes) {
                partitions.add(current);
                current = new ArrayList<>();
                currentBytes = 0;
            }
            current.add(inst);
            currentBytes += instBytes;
        }
        if (!current.isEmpty()) {
            partitions.add(current);
        }
        return partitions;
    }

    static boolean hasBreak(List<XsltInstruction> instructions) {
        if (instructions == null || instructions.isEmpty()) return false;
        for (XsltInstruction inst : instructions) {
            if (hasBreak(inst)) return true;
        }
        return false;
    }

    static boolean hasBreak(XsltInstruction inst) {
        if (inst == null) return false;
        if (inst instanceof BreakInstruction) return true;
        if (inst instanceof IfInstruction ifInst) {
            return hasBreak(ifInst.body());
        }
        if (inst instanceof ChooseInstruction choose) {
            if (choose.whenClauses() != null) {
                for (var w : choose.whenClauses()) {
                    if (hasBreak(w.body())) return true;
                }
            }
            if (choose.otherwise() != null && hasBreak(choose.otherwise())) return true;
        }
        if (inst instanceof TryCatchInstruction tc) {
            if (hasBreak(tc.tryBody())) return true;
            if (tc.catchClauses() != null) {
                for (var cc : tc.catchClauses()) {
                    if (hasBreak(cc.body())) return true;
                }
            }
        }
        if (inst instanceof LiteralResultElement lre) {
            return hasBreak(lre.children());
        }
        if (inst instanceof ElementInstruction elem) {
            return hasBreak(elem.children());
        }
        if (inst instanceof SequenceInstruction seq) {
            return hasBreak(seq.children());
        }
        if (inst instanceof ConditionalSequenceInstruction csi) {
            return hasBreak(csi.instructions());
        }
        if (inst instanceof ForkInstruction fork) {
            return hasBreak(fork.children()) || hasBreak(fork.fallbacks());
        }
        if (inst instanceof WherePopulatedInstruction wp) {
            return hasBreak(wp.children());
        }
        if (inst instanceof OnEmptyInstruction oe) {
            return hasBreak(oe.children());
        }
        if (inst instanceof OnNonEmptyInstruction one) {
            return hasBreak(one.children());
        }
        if (inst instanceof CopyInstruction cp) {
            return hasBreak(cp.children());
        }
        if (inst instanceof ResultDocumentInstruction rd) {
            return hasBreak(rd.children());
        }
        if (inst instanceof DocumentInstruction doc) {
            return hasBreak(doc.children());
        }
        if (inst instanceof FallbackInstruction fb) {
            return hasBreak(fb.instructions());
        }
        return false;
    }
}
