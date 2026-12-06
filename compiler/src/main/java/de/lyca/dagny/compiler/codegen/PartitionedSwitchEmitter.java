// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.ObjIntConsumer;

/**
 * Emits indexed {@code tableswitch} dispatchers that automatically partition into two-level
 * {@code <methodName>_part_N} private sub-dispatchers whenever the case count exceeds
 * {@link #MAX_CASES_PER_PARTITION}, avoiding the JVM 64 KB method bytecode limit.
 */
final class PartitionedSwitchEmitter {

    static final int MAX_CASES_PER_PARTITION = 250;

    private PartitionedSwitchEmitter() {}

    static void emit(
            ClassBuilder clb,
            ClassDesc thisClass,
            String methodName,
            MethodTypeDesc methodType,
            int count,
            ObjIntConsumer<CodeBuilder> caseEmitter,
            Consumer<CodeBuilder> defaultEmitter
    ) {
        if (count <= MAX_CASES_PER_PARTITION) {
            clb.withMethodBody(methodName, methodType, ClassFile.ACC_PUBLIC, cob ->
                    emitRangeSwitch(cob, 0, count, caseEmitter, defaultEmitter));
            return;
        }

        int numParts = (count + MAX_CASES_PER_PARTITION - 1) / MAX_CASES_PER_PARTITION;
        for (int p = 0; p < numParts; p++) {
            int start = p * MAX_CASES_PER_PARTITION;
            int end = Math.min(start + MAX_CASES_PER_PARTITION, count);
            clb.withMethodBody(methodName + "_part_" + p, methodType, ClassFile.ACC_PRIVATE, cob ->
                    emitRangeSwitch(cob, start, end, caseEmitter, defaultEmitter));
        }

        clb.withMethodBody(methodName, methodType, ClassFile.ACC_PUBLIC, cob -> {
            Label defLabel = cob.newLabel();
            cob.iload(1);
            cob.iflt(defLabel);

            List<SwitchCase> partCases = new ArrayList<>(numParts);
            Label[] partLabels = new Label[numParts];
            for (int p = 0; p < numParts; p++) {
                Label l = cob.newLabel();
                partLabels[p] = l;
                partCases.add(SwitchCase.of(p, l));
            }

            cob.iload(1);
            cob.loadConstant(MAX_CASES_PER_PARTITION);
            cob.idiv();
            cob.tableswitch(0, numParts - 1, defLabel, partCases);

            TypeKind returnKind = TypeKind.from(methodType.returnType());
            for (int p = 0; p < numParts; p++) {
                cob.labelBinding(partLabels[p]);
                cob.aload(0);
                for (int paramIdx = 0; paramIdx < methodType.parameterCount(); paramIdx++) {
                    cob.loadLocal(TypeKind.from(methodType.parameterType(paramIdx)), cob.parameterSlot(paramIdx));
                }
                cob.invokevirtual(thisClass, methodName + "_part_" + p, methodType);
                cob.return_(returnKind);
            }

            cob.labelBinding(defLabel);
            defaultEmitter.accept(cob);
        });
    }

    private static void emitRangeSwitch(
            CodeBuilder cob,
            int start,
            int end,
            ObjIntConsumer<CodeBuilder> caseEmitter,
            Consumer<CodeBuilder> defaultEmitter
    ) {
        int rangeCount = end - start;
        if (rangeCount <= 0) {
            defaultEmitter.accept(cob);
            return;
        }
        Label defLabel = cob.newLabel();
        List<SwitchCase> cases = new ArrayList<>(rangeCount);
        Label[] caseLabels = new Label[rangeCount];
        for (int i = 0; i < rangeCount; i++) {
            Label l = cob.newLabel();
            caseLabels[i] = l;
            cases.add(SwitchCase.of(start + i, l));
        }
        cob.iload(1);
        cob.tableswitch(start, end - 1, defLabel, cases);
        for (int i = 0; i < rangeCount; i++) {
            cob.labelBinding(caseLabels[i]);
            caseEmitter.accept(cob, start + i);
        }
        cob.labelBinding(defLabel);
        defaultEmitter.accept(cob);
    }
}
