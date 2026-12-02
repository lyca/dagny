// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.dispatch.Int2ObjectMap;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.ModeRuleSet;
import de.lyca.dagny.compiler.xslt.dispatch.RuleBook;
import de.lyca.dagny.compiler.xslt.dispatch.RuleChain;
import de.lyca.dagny.compiler.xslt.dispatch.RuleEntry;
import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.nodestore.NodeKind;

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

/**
 * Compiles mode-isolated and partitioned template pattern matching methods for all node kinds.
 */
final class ModeDispatchCompiler {

    private static final int FINGERPRINT_BATCH_SIZE = 100;
    private static final int RULE_CHAIN_BATCH_SIZE = 15;
    private static final int CONFLICT_BATCH_SIZE = 15;
    private static final int MAX_SWITCH_PART_WEIGHT = 100;

    private static final int RETURN_VOID = 0;
    private static final int RETURN_BOOL_TRUE = 1;
    private static final int RETURN_PART_MATCHED = 2;

    private static final int PART_NOT_IN_TABLE = 0;
    private static final int PART_MATCHED = 1;
    private static final int PART_FALLTHROUGH_WILDCARDS = 2;
    private static final int PART_NO_MATCH_FINAL = 3;

    private ModeDispatchCompiler() {}

    static void compileKindMethods(
            ClassBuilder clb,
            ClassDesc thisClass,
            RuleBook ruleBook,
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
            boolean hasFailMode
    ) {
        byte[] dispatchKinds = new byte[] {
                NodeKind.DOCUMENT,
                NodeKind.ELEMENT,
                NodeKind.ATTRIBUTE,
                NodeKind.TEXT,
                NodeKind.COMMENT,
                NodeKind.PROCESSING_INSTRUCTION,
                NodeKind.NAMESPACE,
                NodeKind.ANY
        };
        String[] kindMethodNames = new String[] {
                "applyTemplates_document",
                "applyTemplates_element",
                "applyTemplates_attribute",
                "applyTemplates_text",
                "applyTemplates_comment",
                "applyTemplates_pi",
                "applyTemplates_namespace",
                "applyTemplates_item"
        };

        AtomicInteger chainMethodCounter = new AtomicInteger(1);

        for (int k = 0; k < dispatchKinds.length; k++) {
            final byte kind = dispatchKinds[k];
            final String methodName = kindMethodNames[k];
            compileSingleKind(clb, kind, methodName, ruleBook, thisClass, templateType, applyTemplatesType,
                    cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    constantPool, stylesheet, className, hasFailMode, chainMethodCounter);
        }
    }

    private static void compileSingleKind(
            ClassBuilder clb,
            byte kind,
            String methodName,
            RuleBook ruleBook,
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
            AtomicInteger chainCounter
    ) {
        if (ruleBook.modeRuleSets().isEmpty()) {
            clb.withMethodBody(methodName, applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            });
            return;
        }

        if (ruleBook.modeRuleSets().size() == 1 && ruleBook.modeRuleSets().containsKey("#default")) {
            ModeRuleSet defaultSet = ruleBook.defaultModeRuleSet();
            String modeMethodName = methodName + "_mode_default";
            boolean streamableMode = isModeStreamable(stylesheet, "#default");
            clb.withMethodBody(modeMethodName, applyTemplatesType, ClassFile.ACC_PRIVATE, cob -> {
                emitKindDispatchForMode(clb, cob, modeMethodName, kind, defaultSet, thisClass, templateType, applyTemplatesType,
                        cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                        constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            });

            clb.withMethodBody(methodName, applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
                if (!ruleBook.hasAllModeRules()) {
                    Label execRules = cob.newLabel();
                    cob.aload(4); // mode
                    cob.loadConstant("#default");
                    cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                    cob.ifne(execRules);

                    cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                    cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                    cob.return_();

                    cob.labelBinding(execRules);
                }
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, modeMethodName, applyTemplatesType);
                cob.return_();
            });
            return;
        }

        // Multiple modes or rules with #all: synthesize dedicated private method for each mode
        List<Map.Entry<String, ModeRuleSet>> entries = new ArrayList<>(ruleBook.modeRuleSets().entrySet());
        for (int mIdx = 0; mIdx < entries.size(); mIdx++) {
            Map.Entry<String, ModeRuleSet> entry = entries.get(mIdx);
            String modeMethodName = methodName + "_mode_" + mIdx;
            ModeRuleSet modeSet = entry.getValue();
            boolean streamableMode = isModeStreamable(stylesheet, entry.getKey());

            clb.withMethodBody(modeMethodName, applyTemplatesType, ClassFile.ACC_PRIVATE, cob -> {
                emitKindDispatchForMode(clb, cob, modeMethodName, kind, modeSet, thisClass, templateType, applyTemplatesType,
                        cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                        constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            });
        }

        if (ruleBook.hasAllModeRules()) {
            String fallbackMethodName = methodName + "_mode_fallback_all";
            ModeRuleSet fallbackSet = ruleBook.getModeRuleSet("#fallback_all#");
            boolean streamableMode = hasAnyStreamableMode(stylesheet);
            clb.withMethodBody(fallbackMethodName, applyTemplatesType, ClassFile.ACC_PRIVATE, cob -> {
                emitKindDispatchForMode(clb, cob, fallbackMethodName, kind, fallbackSet, thisClass, templateType, applyTemplatesType,
                        cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                        constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            });
        }

        // Public kind method dispatches across modes
        clb.withMethodBody(methodName, applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
            for (int mIdx = 0; mIdx < entries.size(); mIdx++) {
                String modeName = entries.get(mIdx).getKey();
                Label nextMode = cob.newLabel();
                cob.aload(4); // mode
                cob.loadConstant(modeName);
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(nextMode);

                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, methodName + "_mode_" + mIdx, applyTemplatesType);
                cob.return_();

                cob.labelBinding(nextMode);
            }
            if (ruleBook.hasAllModeRules()) {
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, methodName + "_mode_fallback_all", applyTemplatesType);
                cob.return_();
            } else {
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            }
        });
    }

    private static void emitKindDispatchForMode(
            ClassBuilder clb,
            CodeBuilder cob,
            String modeMethodName,
            byte kind,
            ModeRuleSet modeSet,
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
        switch (kind) {
            case NodeKind.ELEMENT -> emitElementKindDispatch(clb, cob, modeMethodName, modeSet, thisClass, templateType, applyTemplatesType,
                    cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer, constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            case NodeKind.ATTRIBUTE -> emitAttributeKindDispatch(clb, cob, modeMethodName, modeSet, thisClass, templateType, applyTemplatesType,
                    cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer, constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            case NodeKind.TEXT -> emitKindRuleChainAndBuiltin(clb, cob, modeMethodName + "_text", NodeKind.TEXT, modeSet.getEffectiveRulesForKind(NodeKind.TEXT),
                    thisClass, templateType, applyTemplatesType, cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            case NodeKind.DOCUMENT -> emitKindRuleChainAndBuiltin(clb, cob, modeMethodName + "_doc", NodeKind.DOCUMENT, modeSet.getEffectiveRulesForKind(NodeKind.DOCUMENT),
                    thisClass, templateType, applyTemplatesType, cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            case NodeKind.COMMENT -> emitKindRuleChainAndBuiltin(clb, cob, modeMethodName + "_comment", NodeKind.COMMENT, modeSet.getEffectiveRulesForKind(NodeKind.COMMENT),
                    thisClass, templateType, applyTemplatesType, cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            case NodeKind.PROCESSING_INSTRUCTION -> emitKindRuleChainAndBuiltin(clb, cob, modeMethodName + "_pi", NodeKind.PROCESSING_INSTRUCTION, modeSet.getEffectiveRulesForKind(NodeKind.PROCESSING_INSTRUCTION),
                    thisClass, templateType, applyTemplatesType, cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            case NodeKind.NAMESPACE -> emitKindRuleChainAndBuiltin(clb, cob, modeMethodName + "_ns", NodeKind.NAMESPACE, modeSet.getEffectiveRulesForKind(NodeKind.NAMESPACE),
                    thisClass, templateType, applyTemplatesType, cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            case NodeKind.ANY -> emitKindRuleChainAndBuiltin(clb, cob, modeMethodName + "_any", NodeKind.ANY, modeSet.anyNodeRules(),
                    thisClass, templateType, applyTemplatesType, cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            default -> {
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            }
        }
    }

    private static void emitKindRuleChainAndBuiltin(
            ClassBuilder clb,
            CodeBuilder cob,
            String prefix,
            byte dispatchKind,
            RuleChain chain,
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
        boolean alwaysMatched = emitRuleChainOrBatched(clb, cob, prefix, dispatchKind, false, chain, thisClass, templateType,
                cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer, constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
        if (!alwaysMatched) {
            cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
            cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
            cob.return_();
        }
    }

    private static void emitElementKindDispatch(
            ClassBuilder clb,
            CodeBuilder cob,
            String modeMethodName,
            ModeRuleSet modeSet,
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
        Int2ObjectMap<RuleChain> elementRules = modeSet.elementRules();
        RuleChain wildcards = modeSet.effectiveElementWildcards();

        if (elementRules.isEmpty()) {
            boolean alwaysMatched = emitRuleChainOrBatched(clb, cob, modeMethodName + "_elem_wc", NodeKind.ELEMENT, false, wildcards, thisClass, templateType,
                    cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer, constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            if (!alwaysMatched) {
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            }
            return;
        }

        int[] fps = elementRules.keys();
        Arrays.sort(fps);

        if (!shouldBatchSwitch(fps, elementRules, wildcards, NodeKind.ELEMENT, stylesheet)) {
            emitFingerprintSwitchDirect(cob, NodeKind.ELEMENT, fps, elementRules, wildcards, thisClass, templateType, applyTemplatesType,
                    cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer, constantPool, stylesheet, className, hasFailMode,
                    streamableMode, clb, modeMethodName + "_elem", modeMethodName + "_elem_wc", chainCounter);
        } else {
            emitFingerprintSwitchBatched(clb, cob, NodeKind.ELEMENT, modeMethodName + "_elem", fps, elementRules, wildcards, thisClass,
                    templateType, applyTemplatesType, cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
        }
    }

    private static void emitAttributeKindDispatch(
            ClassBuilder clb,
            CodeBuilder cob,
            String modeMethodName,
            ModeRuleSet modeSet,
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
        Int2ObjectMap<RuleChain> attributeRules = modeSet.attributeRules();
        RuleChain wildcards = modeSet.effectiveAttributeWildcards();

        if (attributeRules.isEmpty()) {
            boolean alwaysMatched = emitRuleChainOrBatched(clb, cob, modeMethodName + "_attr_wc", NodeKind.ATTRIBUTE, false, wildcards, thisClass, templateType,
                    cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer, constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
            if (!alwaysMatched) {
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            }
            return;
        }

        int[] fps = attributeRules.keys();
        Arrays.sort(fps);

        if (!shouldBatchSwitch(fps, attributeRules, wildcards, NodeKind.ATTRIBUTE, stylesheet)) {
            emitFingerprintSwitchDirect(cob, NodeKind.ATTRIBUTE, fps, attributeRules, wildcards, thisClass, templateType, applyTemplatesType,
                    cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer, constantPool, stylesheet, className, hasFailMode,
                    streamableMode, clb, modeMethodName + "_attr", modeMethodName + "_attr_wc", chainCounter);
        } else {
            emitFingerprintSwitchBatched(clb, cob, NodeKind.ATTRIBUTE, modeMethodName + "_attr", fps, attributeRules, wildcards, thisClass,
                    templateType, applyTemplatesType, cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
        }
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

    private static boolean shouldBatchSwitch(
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

    private static void emitFingerprintSwitchDirect(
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
        boolean wcAlwaysMatched = emitRuleChainOrBatched(clb, cob, wcPrefix, dispatchKind, false, wildcards, thisClass, templateType,
                cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer, constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
        if (!wcAlwaysMatched) {
            cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
            cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
            cob.return_();
        }
    }

    private static void emitFingerprintSwitchBatched(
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
                        boolean alwaysMatched = emitRuleChainReturnStatusOrBatched(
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
                        boolean alwaysMatched = emitRuleChainReturnStatusOrBatched(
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
        boolean wcAlwaysMatched = emitRuleChainOrBatched(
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
            boolean alwaysMatched = emitRuleChainOrBatched(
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
            boolean alwaysMatched = emitRuleChainOrBatched(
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

    private static boolean emitRuleChainOrBatched(
            ClassBuilder clb,
            CodeBuilder cob,
            String prefix,
            byte dispatchKind,
            boolean inFingerprintBucket,
            RuleChain chain,
            ClassDesc thisClass,
            MethodTypeDesc templateType,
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
        if (chain.size() <= RULE_CHAIN_BATCH_SIZE) {
            return emitRuleChainEntries(clb, cob, prefix, dispatchKind, inFingerprintBucket, chain, chain, 0, RETURN_VOID,
                    thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, cdController,
                    constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
        }
        return invokeBatchedRuleChain(clb, cob, prefix, dispatchKind, inFingerprintBucket, chain, RETURN_VOID,
                thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
    }

    private static boolean emitRuleChainReturnStatusOrBatched(
            ClassBuilder clb,
            CodeBuilder cob,
            String prefix,
            byte dispatchKind,
            boolean inFingerprintBucket,
            RuleChain chain,
            ClassDesc thisClass,
            MethodTypeDesc templateType,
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
        if (chain.size() <= RULE_CHAIN_BATCH_SIZE) {
            return emitRuleChainEntries(clb, cob, prefix, dispatchKind, inFingerprintBucket, chain, chain, 0, RETURN_PART_MATCHED,
                    thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, cdController,
                    constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
        }
        return invokeBatchedRuleChain(clb, cob, prefix, dispatchKind, inFingerprintBucket, chain, RETURN_PART_MATCHED,
                thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
    }

    private static boolean invokeBatchedRuleChain(
            ClassBuilder clb,
            CodeBuilder cob,
            String prefix,
            byte dispatchKind,
            boolean inFingerprintBucket,
            RuleChain chain,
            int callerReturnMode,
            ClassDesc thisClass,
            MethodTypeDesc templateType,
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
        int batches = (chain.size() + RULE_CHAIN_BATCH_SIZE - 1) / RULE_CHAIN_BATCH_SIZE;
        MethodTypeDesc batchType = MethodTypeDesc.of(
                ConstantDescs.CD_boolean,
                cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer
        );

        for (int b = 0; b < batches; b++) {
            int start = b * RULE_CHAIN_BATCH_SIZE;
            int end = Math.min(start + RULE_CHAIN_BATCH_SIZE, chain.size());
            List<RuleEntry> subList = new ArrayList<>(end - start);
            for (int i = start; i < end; i++) {
                subList.add(chain.get(i));
            }
            RuleChain subChain = new RuleChain(subList.toArray(RuleEntry[]::new));
            final String batchMethod = prefix + "_batch_" + chainCounter.getAndIncrement();

            final boolean[] batchGuaranteed = {false};
            clb.withMethodBody(batchMethod, batchType, ClassFile.ACC_PRIVATE, cobBatch -> {
                batchGuaranteed[0] = emitRuleChainEntries(clb, cobBatch, batchMethod, dispatchKind, inFingerprintBucket,
                        chain, subChain, start, RETURN_BOOL_TRUE, thisClass, templateType, cdNodeStore, cdXPathNode,
                        cdHelper, cdController, constantPool, stylesheet, className, hasFailMode, streamableMode, chainCounter);
                if (!batchGuaranteed[0]) {
                    cobBatch.iconst_0();
                    cobBatch.ireturn();
                }
            });

            cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
            cob.invokevirtual(thisClass, batchMethod, batchType);
            if (batchGuaranteed[0]) {
                cob.pop();
                emitCallerMatchedReturn(cob, callerReturnMode);
                return true;
            }
            Label nextBatch = cob.newLabel();
            cob.ifeq(nextBatch);
            emitCallerMatchedReturn(cob, callerReturnMode);
            cob.labelBinding(nextBatch);
        }
        return false;
    }

    private static void emitCallerMatchedReturn(CodeBuilder cob, int returnMode) {
        switch (returnMode) {
            case RETURN_VOID -> cob.return_();
            case RETURN_BOOL_TRUE -> {
                cob.iconst_1();
                cob.ireturn();
            }
            case RETURN_PART_MATCHED -> {
                cob.loadConstant(PART_MATCHED);
                cob.ireturn();
            }
            default -> throw new IllegalArgumentException("Unknown returnMode: " + returnMode);
        }
    }

    private static boolean emitRuleChainEntries(
            ClassBuilder clb,
            CodeBuilder cob,
            String prefix,
            byte dispatchKind,
            boolean inFingerprintBucket,
            RuleChain fullChain,
            RuleChain subChain,
            int globalOffset,
            int returnMode,
            ClassDesc thisClass,
            MethodTypeDesc templateType,
            ClassDesc cdNodeStore,
            ClassDesc cdXPathNode,
            ClassDesc cdHelper,
            ClassDesc cdController,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            String className,
            boolean hasFailMode,
            boolean streamableMode,
            AtomicInteger chainCounter
    ) {
        for (int j = 0; j < subChain.size(); j++) {
            RuleEntry entry = subChain.get(j);
            XPathNode resolvedPattern = resolvePatternAst(entry.patternAst(), entry.rule().matchPattern(),
                    entry.rule().xpathDefaultNamespace(), entry.rule().inScopeNamespaces(), stylesheet);
            boolean guaranteed = PatternBytecodeCompiler.isGuaranteedMatch(resolvedPattern, dispatchKind, inFingerprintBucket);
            Label nextRule = guaranteed ? null : cob.newLabel();

            if (!guaranteed) {
                PatternBytecodeCompiler.emitPatternCheck(cob, resolvedPattern, dispatchKind, inFingerprintBucket,
                        streamableMode, nextRule, cdNodeStore, cdHelper, cdXPathNode, constantPool);
            }

            if (hasFailMode && entry.hasConflict()) {
                emitConflictChecking(clb, cob, prefix, dispatchKind, inFingerprintBucket, streamableMode,
                        fullChain, globalOffset + j, entry, className, thisClass, cdController,
                        cdHelper, cdNodeStore, constantPool, stylesheet, cdXPathNode, chainCounter);
            }

            cob.aload(4); // mode
            cob.invokestatic(cdHelper, "pushMode", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
            cob.aload(0); // this
            cob.aload(1); // controller
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.aload(5); // serializer
            cob.invokevirtual(thisClass, "template_" + entry.templateIndex(), templateType);
            cob.invokestatic(cdHelper, "popMode", MethodTypeDesc.of(ConstantDescs.CD_void));
            emitCallerMatchedReturn(cob, returnMode);

            if (guaranteed) {
                return true;
            }
            cob.labelBinding(nextRule);
        }
        return false;
    }

    private static void emitConflictChecking(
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

    private static boolean isModeStreamable(Stylesheet stylesheet, String modeName) {
        if (stylesheet == null || stylesheet.modes() == null) {
            return false;
        }
        boolean isDefault = "#default".equals(modeName);
        for (ModeDeclaration md : stylesheet.modes()) {
            if (!md.streamable()) {
                continue;
            }
            String mdName = md.name();
            if (isDefault) {
                if (mdName == null || "#unnamed".equals(mdName) || "#default".equals(mdName)) {
                    return true;
                }
            } else if (modeName.equals(mdName)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnyStreamableMode(Stylesheet stylesheet) {
        if (stylesheet == null || stylesheet.modes() == null) {
            return false;
        }
        for (ModeDeclaration md : stylesheet.modes()) {
            if (md.streamable()) {
                return true;
            }
        }
        return false;
    }
}
