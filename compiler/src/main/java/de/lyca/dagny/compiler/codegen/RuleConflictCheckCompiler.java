// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.RuleChain;
import de.lyca.dagny.compiler.xslt.dispatch.RuleEntry;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.resolvePatternAst;

final class RuleConflictCheckCompiler {

    private static final int CONFLICT_BATCH_SIZE = 15;

    private RuleConflictCheckCompiler() {}

    static void emitConflictChecking(
            ClassBuilder clb,
            CodeBuilder cob,
            String prefix,
            byte dispatchKind,
            boolean inFingerprintBucket,
            boolean streamableMode,
            RuleChain fullChain,
            int entryGlobalIdx,
            RuleEntry entry,
            String className,
            ClassDesc thisClass,
            ClassDesc cdController,
            ClassDesc cdHelper,
            ClassDesc cdNodeStore,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            ClassDesc cdXPathNode,
            AtomicInteger chainCounter
    ) {
        List<RuleEntry> subsequentConflicting = new ArrayList<>();
        for (int k = entryGlobalIdx + 1; k < fullChain.size(); k++) {
            RuleEntry other = fullChain.get(k);
            if (entry.conflictsWith(other)) {
                subsequentConflicting.add(other);
            }
        }
        if (subsequentConflicting.isEmpty()) {
            return;
        }

        String conflictMethod = prefix + "_conflict_" + chainCounter.getAndIncrement();
        MethodTypeDesc conflictType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String);

        clb.withMethodBody(conflictMethod, conflictType, ClassFile.ACC_PRIVATE, cobConf -> {
            Label doCheck = cobConf.newLabel();
            cobConf.loadConstant(className);
            cobConf.aload(4); // mode
            cobConf.invokestatic(cdHelper, "getModeOnMultipleMatch",
                    MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
            cobConf.loadConstant("use-last");
            cobConf.invokevirtual(ConstantDescs.CD_String, "equals",
                    MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
            cobConf.ifeq(doCheck);
            cobConf.return_();
            cobConf.labelBinding(doCheck);

            if (subsequentConflicting.size() <= CONFLICT_BATCH_SIZE) {
                emitConflictChecks(cobConf, dispatchKind, inFingerprintBucket, streamableMode,
                        subsequentConflicting, cdHelper, cdNodeStore, constantPool, stylesheet, cdXPathNode);
            } else {
                int parts = (subsequentConflicting.size() + CONFLICT_BATCH_SIZE - 1) / CONFLICT_BATCH_SIZE;
                for (int p = 0; p < parts; p++) {
                    int start = p * CONFLICT_BATCH_SIZE;
                    int end = Math.min(start + CONFLICT_BATCH_SIZE, subsequentConflicting.size());
                    List<RuleEntry> partEntries = subsequentConflicting.subList(start, end);
                    String partMethod = conflictMethod + "_p" + p;
                    clb.withMethodBody(partMethod, conflictType, ClassFile.ACC_PRIVATE, cobPart -> {
                        emitConflictChecks(cobPart, dispatchKind, inFingerprintBucket, streamableMode,
                                partEntries, cdHelper, cdNodeStore, constantPool, stylesheet, cdXPathNode);
                        cobPart.return_();
                    });
                    cobConf.aload(0); cobConf.aload(1); cobConf.aload(2); cobConf.iload(3); cobConf.aload(4);
                    cobConf.invokevirtual(thisClass, partMethod, conflictType);
                }
            }
            cobConf.return_();
        });

        cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4);
        cob.invokevirtual(thisClass, conflictMethod, conflictType);
    }

    private static void emitConflictChecks(
            CodeBuilder cob,
            byte dispatchKind,
            boolean inFingerprintBucket,
            boolean streamableMode,
            List<RuleEntry> entries,
            ClassDesc cdHelper,
            ClassDesc cdNodeStore,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            ClassDesc cdXPathNode
    ) {
        for (RuleEntry other : entries) {
            XPathNode resolvedOther = resolvePatternAst(other.patternAst(), other.rule().matchPattern(),
                    other.rule().xpathDefaultNamespace(), other.rule().inScopeNamespaces(), stylesheet);
            boolean otherGuaranteed = PatternBytecodeCompiler.isGuaranteedMatch(resolvedOther, dispatchKind, inFingerprintBucket);
            Label checkNextOther = otherGuaranteed ? null : cob.newLabel();
            if (!otherGuaranteed) {
                PatternBytecodeCompiler.emitPatternCheck(cob, resolvedOther, dispatchKind, inFingerprintBucket,
                        streamableMode, checkNextOther, cdNodeStore, cdHelper, cdXPathNode, constantPool);
            }

            cob.aload(4); // mode
            cob.iload(3); // contextNode
            cob.invokestatic(cdHelper, "raiseMultipleMatchError",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_int));
            if (!otherGuaranteed) {
                cob.labelBinding(checkNextOther);
            }
        }
    }
}
