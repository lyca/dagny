// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.Int2ObjectMap;
import de.lyca.dagny.compiler.xslt.dispatch.RuleChain;
import de.lyca.dagny.compiler.xslt.dispatch.RuleEntry;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.resolvePatternAst;

final class FingerprintSwitchCompiler {

    private static final int FINGERPRINT_BATCH_SIZE = 100;
    private static final int RULE_CHAIN_BATCH_SIZE = ModeDispatchCompiler.RULE_CHAIN_BATCH_SIZE;
    private static final int MAX_SWITCH_PART_WEIGHT = 100;

    private static final int PART_NOT_IN_TABLE = 0;
    private static final int PART_FALLTHROUGH_WILDCARDS = 2;
    private static final int PART_NO_MATCH_FINAL = 3;

    private FingerprintSwitchCompiler() {}

    static boolean shouldBatchSwitch(
            int[] fps,
            Int2ObjectMap<RuleChain> rules,
            RuleChain wildcards,
            byte dispatchKind,
            Stylesheet stylesheet
    ) {
        if (fps.length > FINGERPRINT_BATCH_SIZE) {
            return true;
        }
        int totalWeight = wildcards.size() * 8;
        for (int fp : fps) {
            totalWeight += estimateCaseWeight(rules.get(fp), wildcards, dispatchKind, stylesheet);
            if (totalWeight > MAX_SWITCH_PART_WEIGHT) {
                return true;
            }
        }
        return false;
    }

    private static int estimateCaseWeight(
            RuleChain specific,
            RuleChain wildcards,
            byte dispatchKind,
            Stylesheet stylesheet
    ) {
        boolean interleaved = !wildcards.isEmpty() && hasInterleavedWildcard(specific, wildcards);
        int chainLen = interleaved ? specific.size() + wildcards.size() : specific.size();
        if (chainLen > RULE_CHAIN_BATCH_SIZE) {
            return ((chainLen + RULE_CHAIN_BATCH_SIZE - 1) / RULE_CHAIN_BATCH_SIZE) * 2;
        }
        int weight = 0;
        for (RuleEntry e : specific) {
            weight += estimateEntryWeight(e, dispatchKind, stylesheet);
        }
        if (interleaved) {
            for (RuleEntry e : wildcards) {
                weight += estimateEntryWeight(e, dispatchKind, stylesheet);
            }
        }
        return weight;
    }

    private static int estimateEntryWeight(RuleEntry entry, byte dispatchKind, Stylesheet stylesheet) {
        XPathNode resolved = resolvePatternAst(entry.patternAst(), entry.rule().matchPattern(),
                entry.rule().xpathDefaultNamespace(), entry.rule().inScopeNamespaces(), stylesheet);
        if (PatternBytecodeCompiler.isGuaranteedMatch(resolved, dispatchKind, true)) {
            return entry.hasConflict() ? 3 : 1;
        }
        return 8;
    }

    private static List<int[]> partitionFingerprints(
            int[] fps,
            Int2ObjectMap<RuleChain> rules,
            RuleChain wildcards,
            byte dispatchKind,
            Stylesheet stylesheet
    ) {
        List<int[]> parts = new ArrayList<>();
        int start = 0;
        int currentWeight = 0;
        for (int i = 0; i < fps.length; i++) {
            int w = estimateCaseWeight(rules.get(fps[i]), wildcards, dispatchKind, stylesheet);
            int count = i - start;
            if (count > 0 && (count >= FINGERPRINT_BATCH_SIZE || currentWeight + w > MAX_SWITCH_PART_WEIGHT)) {
                parts.add(Arrays.copyOfRange(fps, start, i));
                start = i;
                currentWeight = 0;
            }
            currentWeight += w;
        }
        if (start < fps.length) {
            parts.add(Arrays.copyOfRange(fps, start, fps.length));
        }
        return parts;
    }

    static void emitFingerprintSwitchDirect(
            CodeBuilder cob,
            byte dispatchKind,
            int[] fps,
            Int2ObjectMap<RuleChain> rules,
            RuleChain wildcards,
            ClassDesc thisClass,
            MethodTypeDesc templateType,
            MethodTypeDesc applyTemplatesType,
            ClassDesc cdNodeStore,
            ClassDesc cdXPathNode,
            ClassDesc cdHelper,
            ClassDesc cdController,
            ClassDesc cdXmlSerializer,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            String className,
            boolean hasFailMode,
            boolean streamableMode,
            ClassBuilder clb,
            String casePrefix,
            String wcPrefix,
            AtomicInteger chainCounter
    ) {
        int fpSlot = cob.allocateLocal(TypeKind.INT);
        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.invokestatic(cdHelper, "getFingerprint", MethodTypeDesc.of(ConstantDescs.CD_int, cdNodeStore, ConstantDescs.CD_int));
        cob.istore(fpSlot);

        Label lblWildcards = cob.newLabel();
        List<SwitchCase> switchCases = new ArrayList<>(fps.length);
        Map<Integer, Label> caseLabels = new LinkedHashMap<>(fps.length);

        for (int fp : fps) {
            Label l = cob.newLabel();
            caseLabels.put(fp, l);
            switchCases.add(SwitchCase.of(fp, l));
        }

        cob.iload(fpSlot);
        cob.lookupswitch(lblWildcards, switchCases);

        for (int fp : fps) {
            cob.labelBinding(caseLabels.get(fp));
            RuleChain specific = rules.get(fp);
            emitSpecificAndWildcards(clb, cob, casePrefix, dispatchKind, specific, wildcards, lblWildcards, thisClass, templateType, applyTemplatesType,
                    cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer, constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
        }

        cob.labelBinding(lblWildcards);
        boolean wcAlwaysMatched = ModeDispatchCompiler.emitRuleChainOrBatched(
                clb, cob, wcPrefix, dispatchKind, false, wildcards, thisClass, templateType,
                cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer, constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
        if (!wcAlwaysMatched) {
            cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
            cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
            cob.return_();
        }
    }

    static void emitFingerprintSwitchBatched(
            ClassBuilder clb,
            CodeBuilder cob,
            byte dispatchKind,
            String methodPrefix,
            int[] fps,
            Int2ObjectMap<RuleChain> rules,
            RuleChain wildcards,
            ClassDesc thisClass,
            MethodTypeDesc templateType,
            MethodTypeDesc applyTemplatesType,
            ClassDesc cdNodeStore,
            ClassDesc cdXPathNode,
            ClassDesc cdHelper,
            ClassDesc cdController,
            ClassDesc cdXmlSerializer,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            String className,
            boolean hasFailMode,
            boolean streamableMode,
            AtomicInteger chainCounter
    ) {
        List<int[]> parts = partitionFingerprints(fps, rules, wildcards, dispatchKind, stylesheet);
        int numParts = parts.size();
        MethodTypeDesc partMethodType = MethodTypeDesc.of(
                ConstantDescs.CD_int,
                cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer, ConstantDescs.CD_int
        );

        for (int p = 0; p < numParts; p++) {
            int[] partFps = parts.get(p);
            final String partMethodName = methodPrefix + "_part_" + p;

            clb.withMethodBody(partMethodName, partMethodType, ClassFile.ACC_PRIVATE, cobPart -> {
                Label lblDefault = cobPart.newLabel();
                List<SwitchCase> switchCases = new ArrayList<>(partFps.length);
                Map<Integer, Label> caseLabels = new LinkedHashMap<>(partFps.length);

                for (int fp : partFps) {
                    Label l = cobPart.newLabel();
                    caseLabels.put(fp, l);
                    switchCases.add(SwitchCase.of(fp, l));
                }

                cobPart.iload(6); // fp in slot 6
                cobPart.lookupswitch(lblDefault, switchCases);

                for (int fp : partFps) {
                    cobPart.labelBinding(caseLabels.get(fp));
                    RuleChain specific = rules.get(fp);

                    if (wildcards.isEmpty() || !hasInterleavedWildcard(specific, wildcards)) {
                        boolean alwaysMatched = ModeDispatchCompiler.emitRuleChainReturnStatusOrBatched(
                                clb, cobPart, partMethodName, dispatchKind, true, specific, thisClass, templateType,
                                cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                                constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
                        if (!alwaysMatched) {
                            cobPart.loadConstant(PART_FALLTHROUGH_WILDCARDS);
                            cobPart.ireturn();
                        }
                    } else {
                        List<RuleEntry> combined = new ArrayList<>();
                        for (RuleEntry e : specific) combined.add(e);
                        for (RuleEntry e : wildcards) combined.add(e);
                        RuleChain combinedChain = RuleChain.sortAndMarkConflicts(combined);
                        boolean alwaysMatched = ModeDispatchCompiler.emitRuleChainReturnStatusOrBatched(
                                clb, cobPart, partMethodName, dispatchKind, true, combinedChain, thisClass, templateType,
                                cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                                constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
                        if (!alwaysMatched) {
                            cobPart.loadConstant(PART_NO_MATCH_FINAL);
                            cobPart.ireturn();
                        }
                    }
                }

                cobPart.labelBinding(lblDefault);
                cobPart.loadConstant(PART_NOT_IN_TABLE);
                cobPart.ireturn();
            });
        }

        int fpSlot = cob.allocateLocal(TypeKind.INT);
        int statusSlot = cob.allocateLocal(TypeKind.INT);
        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.invokestatic(cdHelper, "getFingerprint", MethodTypeDesc.of(ConstantDescs.CD_int, cdNodeStore, ConstantDescs.CD_int));
        cob.istore(fpSlot);

        Label lMatched = cob.newLabel();
        Label lblWildcards = cob.newLabel();
        Label lblBuiltin = cob.newLabel();

        for (int p = 0; p < numParts; p++) {
            cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5); cob.iload(fpSlot);
            cob.invokevirtual(thisClass, methodPrefix + "_part_" + p, partMethodType);
            cob.istore(statusSlot);

            Label tryNextPart = cob.newLabel();
            cob.iload(statusSlot);
            cob.ifeq(tryNextPart); // 0 == NOT_IN_TABLE

            cob.iload(statusSlot);
            cob.iconst_1();
            cob.if_icmpeq(lMatched); // 1 == MATCHED

            cob.iload(statusSlot);
            cob.loadConstant(PART_NO_MATCH_FINAL);
            cob.if_icmpeq(lblBuiltin); // 3 == NO_MATCH_FINAL

            // status == 2 (FALLTHROUGH_WILDCARDS)
            cob.goto_(lblWildcards);

            cob.labelBinding(tryNextPart);
        }

        cob.labelBinding(lblWildcards);
        boolean wcAlwaysMatched = ModeDispatchCompiler.emitRuleChainOrBatched(
                clb, cob, methodPrefix + "_wc", dispatchKind, false, wildcards, thisClass, templateType,
                cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);

        if (!wcAlwaysMatched) {
            cob.labelBinding(lblBuiltin);
            cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
            cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
        } else {
            Label lDone = cob.newLabel();
            cob.goto_(lDone);
            cob.labelBinding(lblBuiltin);
            cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
            cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
            cob.labelBinding(lDone);
        }

        cob.labelBinding(lMatched);
        cob.return_();
    }

    private static boolean hasInterleavedWildcard(RuleChain specific, RuleChain wildcards) {
        for (RuleEntry s : specific) {
            for (RuleEntry w : wildcards) {
                int cmp = RuleEntry.COMPARATOR.compare(s, w);
                if (cmp > 0) {
                    return true;
                }
                if (s.importPrecedence() == w.importPrecedence()
                        && Double.compare(s.priority(), w.priority()) == 0
                        && !s.isSameDeclaration(w)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void emitSpecificAndWildcards(
            ClassBuilder clb,
            CodeBuilder cob,
            String prefix,
            byte dispatchKind,
            RuleChain specific,
            RuleChain wildcards,
            Label lblWildcards,
            ClassDesc thisClass,
            MethodTypeDesc templateType,
            MethodTypeDesc applyTemplatesType,
            ClassDesc cdNodeStore,
            ClassDesc cdXPathNode,
            ClassDesc cdHelper,
            ClassDesc cdController,
            ClassDesc cdXmlSerializer,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            String className,
            boolean hasFailMode,
            boolean streamableMode,
            AtomicInteger chainCounter
    ) {
        if (wildcards.isEmpty() || !hasInterleavedWildcard(specific, wildcards)) {
            boolean alwaysMatched = ModeDispatchCompiler.emitRuleChainOrBatched(
                    clb, cob, prefix, dispatchKind, true, specific, thisClass, templateType,
                    cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            if (!alwaysMatched) {
                cob.goto_(lblWildcards);
            }
        } else {
            List<RuleEntry> combined = new ArrayList<>();
            for (RuleEntry e : specific) combined.add(e);
            for (RuleEntry e : wildcards) combined.add(e);
            RuleChain combinedChain = RuleChain.sortAndMarkConflicts(combined);
            boolean alwaysMatched = ModeDispatchCompiler.emitRuleChainOrBatched(
                    clb, cob, prefix, dispatchKind, true, combinedChain, thisClass, templateType,
                    cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            if (!alwaysMatched) {
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            }
        }
    }
}
