package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.Int2ObjectMap;
import de.lyca.dagny.compiler.xslt.dispatch.ModeRuleSet;
import de.lyca.dagny.compiler.xslt.dispatch.RuleBook;
import de.lyca.dagny.compiler.xslt.dispatch.RuleChain;
import de.lyca.dagny.compiler.xslt.dispatch.RuleEntry;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.nodestore.NodeKind;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.*;

import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.emitPatternNode;
import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.resolvePatternAst;

final class ModeDispatchCompiler {
    private ModeDispatchCompiler() {}

    static void emitKindMethod(CodeBuilder cob, byte kind, RuleBook ruleBook, ClassDesc thisClass,
                                       MethodTypeDesc templateType, MethodTypeDesc applyTemplatesType,
                                       ClassDesc cdNodeStore, ClassDesc cdXPathNode, ClassDesc cdHelper,
                                       StylesheetConstantPool constantPool, Stylesheet stylesheet,
                                       String className, boolean hasFailMode) {
        if (ruleBook.modeRuleSets().isEmpty()) {
            cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
            cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
            cob.return_();
            return;
        }

        if (ruleBook.modeRuleSets().size() == 1 && ruleBook.modeRuleSets().containsKey("#default")) {
            ModeRuleSet defaultSet = ruleBook.defaultModeRuleSet();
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
                emitKindDispatchForMode(cob, kind, defaultSet, thisClass, templateType, applyTemplatesType,
                        cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
            } else {
                emitKindDispatchForMode(cob, kind, defaultSet, thisClass, templateType, applyTemplatesType,
                        cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
            }
        } else {
            for (Map.Entry<String, ModeRuleSet> entry : ruleBook.modeRuleSets().entrySet()) {
                String modeName = entry.getKey();
                ModeRuleSet modeSet = entry.getValue();
                Label nextMode = cob.newLabel();
                cob.aload(4); // mode
                cob.loadConstant(modeName);
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(nextMode);

                emitKindDispatchForMode(cob, kind, modeSet, thisClass, templateType, applyTemplatesType,
                        cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
                cob.return_();

                cob.labelBinding(nextMode);
            }
            if (ruleBook.hasAllModeRules()) {
                ModeRuleSet fallbackSet = ruleBook.getModeRuleSet("#fallback_all#");
                emitKindDispatchForMode(cob, kind, fallbackSet, thisClass, templateType, applyTemplatesType,
                        cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
            } else {
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            }
        }
    }

    private static void emitKindDispatchForMode(CodeBuilder cob, byte kind, ModeRuleSet modeSet, ClassDesc thisClass,
                                                MethodTypeDesc templateType, MethodTypeDesc applyTemplatesType,
                                                ClassDesc cdNodeStore, ClassDesc cdXPathNode, ClassDesc cdHelper,
                                                StylesheetConstantPool constantPool, Stylesheet stylesheet,
                                                String className, boolean hasFailMode) {
        switch (kind) {
            case NodeKind.ELEMENT -> emitElementKindDispatch(cob, modeSet, thisClass, templateType, applyTemplatesType,
                    cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
            case NodeKind.ATTRIBUTE -> emitAttributeKindDispatch(cob, modeSet, thisClass, templateType, applyTemplatesType,
                    cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
            case NodeKind.TEXT -> {
                emitRuleChain(cob, modeSet.getEffectiveRulesForKind(NodeKind.TEXT), thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            }
            case NodeKind.DOCUMENT -> {
                emitRuleChain(cob, modeSet.getEffectiveRulesForKind(NodeKind.DOCUMENT), thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            }
            case NodeKind.COMMENT -> {
                emitRuleChain(cob, modeSet.getEffectiveRulesForKind(NodeKind.COMMENT), thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                emitRuleChain(cob, modeSet.getEffectiveRulesForKind(NodeKind.PROCESSING_INSTRUCTION), thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            }
            case NodeKind.NAMESPACE -> {
                emitRuleChain(cob, modeSet.getEffectiveRulesForKind(NodeKind.NAMESPACE), thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            }
            case NodeKind.ANY -> {
                emitRuleChain(cob, modeSet.anyNodeRules(), thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            }
            default -> {
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            }
        }
    }

    private static void emitElementKindDispatch(CodeBuilder cob, ModeRuleSet modeSet, ClassDesc thisClass,
                                                MethodTypeDesc templateType, MethodTypeDesc applyTemplatesType,
                                                ClassDesc cdNodeStore, ClassDesc cdXPathNode, ClassDesc cdHelper,
                                                StylesheetConstantPool constantPool, Stylesheet stylesheet,
                                                String className, boolean hasFailMode) {
        Int2ObjectMap<RuleChain> elementRules = modeSet.elementRules();
        RuleChain wildcards = modeSet.effectiveElementWildcards();

        if (elementRules.isEmpty()) {
            emitRuleChain(cob, wildcards, thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
            cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
            cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
            cob.return_();
            return;
        }

        int[] fps = elementRules.keys();
        Arrays.sort(fps);

        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.invokestatic(cdHelper, "getFingerprint", MethodTypeDesc.of(ConstantDescs.CD_int, cdNodeStore, ConstantDescs.CD_int));
        cob.istore(6); // fp in slot 6

        Label lblWildcards = cob.newLabel();
        List<SwitchCase> switchCases = new ArrayList<>(fps.length);
        Map<Integer, Label> caseLabels = new LinkedHashMap<>(fps.length);

        for (int fp : fps) {
            Label l = cob.newLabel();
            caseLabels.put(fp, l);
            switchCases.add(SwitchCase.of(fp, l));
        }

        cob.iload(6);
        cob.lookupswitch(lblWildcards, switchCases);

        for (int fp : fps) {
            cob.labelBinding(caseLabels.get(fp));
            RuleChain specific = elementRules.get(fp);
            emitSpecificAndWildcards(cob, specific, wildcards, lblWildcards, thisClass, templateType, applyTemplatesType,
                    cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
        }

        cob.labelBinding(lblWildcards);
        emitRuleChain(cob, wildcards, thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
        cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
        cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
        cob.return_();
    }

    private static void emitAttributeKindDispatch(CodeBuilder cob, ModeRuleSet modeSet, ClassDesc thisClass,
                                                  MethodTypeDesc templateType, MethodTypeDesc applyTemplatesType,
                                                  ClassDesc cdNodeStore, ClassDesc cdXPathNode, ClassDesc cdHelper,
                                                  StylesheetConstantPool constantPool, Stylesheet stylesheet,
                                                  String className, boolean hasFailMode) {
        Int2ObjectMap<RuleChain> attributeRules = modeSet.attributeRules();
        RuleChain wildcards = modeSet.effectiveAttributeWildcards();

        if (attributeRules.isEmpty()) {
            emitRuleChain(cob, wildcards, thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
            cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
            cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
            cob.return_();
            return;
        }

        int[] fps = attributeRules.keys();
        Arrays.sort(fps);

        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.invokestatic(cdHelper, "getFingerprint", MethodTypeDesc.of(ConstantDescs.CD_int, cdNodeStore, ConstantDescs.CD_int));
        cob.istore(6); // fp in slot 6

        Label lblWildcards = cob.newLabel();
        List<SwitchCase> switchCases = new ArrayList<>(fps.length);
        Map<Integer, Label> caseLabels = new LinkedHashMap<>(fps.length);

        for (int fp : fps) {
            Label l = cob.newLabel();
            caseLabels.put(fp, l);
            switchCases.add(SwitchCase.of(fp, l));
        }

        cob.iload(6);
        cob.lookupswitch(lblWildcards, switchCases);

        for (int fp : fps) {
            cob.labelBinding(caseLabels.get(fp));
            RuleChain specific = attributeRules.get(fp);
            emitSpecificAndWildcards(cob, specific, wildcards, lblWildcards, thisClass, templateType, applyTemplatesType,
                    cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
        }

        cob.labelBinding(lblWildcards);
        emitRuleChain(cob, wildcards, thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
        cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
        cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
        cob.return_();
    }

    private static void emitSpecificAndWildcards(CodeBuilder cob, RuleChain specific, RuleChain wildcards,
                                                 Label lblWildcards, ClassDesc thisClass,
                                                 MethodTypeDesc templateType, MethodTypeDesc applyTemplatesType,
                                                 ClassDesc cdNodeStore, ClassDesc cdXPathNode, ClassDesc cdHelper,
                                                 StylesheetConstantPool constantPool, Stylesheet stylesheet,
                                                 String className, boolean hasFailMode) {
        if (wildcards.isEmpty()) {
            emitRuleChain(cob, specific, thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
            cob.goto_(lblWildcards);
            return;
        }

        boolean hasInterleavedWildcard = false;
        for (RuleEntry s : specific) {
            for (RuleEntry w : wildcards) {
                int cmp = RuleEntry.COMPARATOR.compare(s, w);
                if (cmp > 0 || (cmp == 0 && s.conflictsWith(w))) {
                    hasInterleavedWildcard = true;
                    break;
                }
            }
            if (hasInterleavedWildcard) break;
        }

        if (!hasInterleavedWildcard) {
            emitRuleChain(cob, specific, thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
            cob.goto_(lblWildcards);
        } else {
            List<RuleEntry> combined = new ArrayList<>();
            for (RuleEntry e : specific) combined.add(e);
            for (RuleEntry e : wildcards) combined.add(e);
            RuleChain combinedChain = RuleChain.sortAndMarkConflicts(combined);
            emitRuleChain(cob, combinedChain, thisClass, templateType, cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
            cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
            cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
            cob.return_();
        }
    }

    private static void emitRuleChain(CodeBuilder cob, RuleChain chain, ClassDesc thisClass,
                                      MethodTypeDesc templateType, ClassDesc cdNodeStore, ClassDesc cdXPathNode,
                                      ClassDesc cdHelper, StylesheetConstantPool constantPool,
                                      Stylesheet stylesheet, String className, boolean hasFailMode) {
        for (int j = 0; j < chain.size(); j++) {
            RuleEntry entry = chain.get(j);
            Label nextRule = cob.newLabel();

            cob.aload(2); // store
            cob.iload(3); // contextNode
            emitPatternNode(cob, constantPool, resolvePatternAst(entry.patternAst(), entry.rule().matchPattern(), entry.rule().xpathDefaultNamespace(), stylesheet), cdXPathNode);
            cob.invokestatic(cdHelper, "matchesPattern",
                    MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
            cob.ifeq(nextRule);

            if (hasFailMode && entry.hasConflict()) {
                List<RuleEntry> conflictGroup = chain.getConflictGroup(entry.conflictGroupId());
                List<RuleEntry> subsequentConflicting = new ArrayList<>();
                for (RuleEntry other : conflictGroup) {
                    if (other != entry && entry.conflictsWith(other)) {
                        subsequentConflicting.add(other);
                    }
                }
                if (!subsequentConflicting.isEmpty()) {
                    Label proceedToExecute = cob.newLabel();
                    cob.loadConstant(className);
                    cob.aload(4); // mode
                    cob.invokestatic(cdHelper, "getModeOnMultipleMatch", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    cob.loadConstant("use-last");
                    cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                    cob.ifne(proceedToExecute);

                    for (RuleEntry other : subsequentConflicting) {
                        Label checkNextOther = cob.newLabel();
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        emitPatternNode(cob, constantPool, resolvePatternAst(other.patternAst(), other.rule().matchPattern(), other.rule().xpathDefaultNamespace(), stylesheet), cdXPathNode);
                        cob.invokestatic(cdHelper, "matchesPattern", MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                        cob.ifeq(checkNextOther);

                        cob.aload(4); // mode
                        cob.iload(3); // contextNode
                        cob.invokestatic(cdHelper, "raiseMultipleMatchError", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_int));
                        cob.labelBinding(checkNextOther);
                    }
                    cob.labelBinding(proceedToExecute);
                }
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
            cob.return_();

            cob.labelBinding(nextRule);
        }
    }


}
