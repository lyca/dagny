package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.*;
import java.util.ArrayList;
import java.util.List;

final class InstructionChunker {
    private InstructionChunker() {}

    static List<List<XsltInstruction>> partition(List<XsltInstruction> instructions, int maxBytes) {
        if (instructions == null || instructions.isEmpty()) {
            return List.of();
        }
        List<List<XsltInstruction>> partitions = new ArrayList<>();
        List<XsltInstruction> current = new ArrayList<>();
        int currentBytes = 0;

        for (XsltInstruction inst : instructions) {
            int instBytes = BytecodeSizeEstimator.estimate(inst);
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
        return false;
    }
}
