// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.resolvePatternAst;
import de.lyca.dagny.compiler.xslt.dispatch.RuleBook;
import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.runtime.nodestore.NodeKind;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.classfile.instruction.SwitchCase;
import java.util.ArrayList;
import java.util.List;

final class TemplateDispatchCompiler {
    private static final ClassDesc cdCopyRuntime = ClassDesc.of("de.lyca.dagny.runtime.transform.CopyRuntime");
    private static final ClassDesc cdCharSequence = ClassDesc.of("java.lang.CharSequence");

    private TemplateDispatchCompiler() {}

    static void emitTemplateDispatchMethods(
            ClassBuilder clb, ClassDesc thisClass,
            MethodTypeDesc applyTemplatesSelectType, MethodTypeDesc applyTemplatesSelectWithoutCtrlType,
            MethodTypeDesc applyTemplatesSelectAndSortType, MethodTypeDesc applyTemplatesSelectAndSortWithoutCtrlType,
            MethodTypeDesc applyTemplatesType, MethodTypeDesc applyTemplatesWithoutCtrlType, MethodTypeDesc templateType,
            ClassDesc cdNodeStore, ClassDesc cdXPathNode, ClassDesc cdHelper, ClassDesc cdController, ClassDesc cdXmlSerializer,
            RuleBook ruleBook, Stylesheet stylesheet, String className, boolean hasFailMode, StylesheetConstantPool constantPool,
            List<PrioritizedRule> sortedRules, XPathNode wildcardChildrenAst, XPathNode attributeAst
    ) {
            // Synthesize applyTemplatesWithSelectAndSort
            clb.withMethodBody("applyTemplatesWithSelectAndSort", applyTemplatesSelectAndSortType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "resolveStore", MethodTypeDesc.of(cdNodeStore, cdNodeStore, ConstantDescs.CD_int));
                cob.astore(2); // resolved store
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "resolveNodeId", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                cob.istore(3); // resolved contextNode

                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(4); // select
                cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                cob.astore(14); // nodes in slot 14

                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(14); // nodes
                cob.aload(5); // sortSelects
                cob.aload(6); // sortOrders
                cob.aload(7); // sortDataTypes
                cob.aload(8); // sortLangs
                cob.aload(9); // sortCaseOrders
                cob.aload(10); // sortCollations
                cob.aload(11); // defaultCollation
                cob.invokestatic(cdHelper, "sortNodesResolved", MethodTypeDesc.of(
                        ConstantDescs.CD_int.arrayType(),
                        cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int.arrayType(),
                        ConstantDescs.CD_Object.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
                        ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
                        ConstantDescs.CD_String
                ));
                cob.astore(14); // sorted nodes in slot 14

                // int i = 0 (slot 15)
                cob.iconst_0();
                cob.istore(15);

                Label loopCheck = cob.newLabel();
                Label loopBody = cob.newLabel();

                cob.goto_(loopCheck);

                cob.labelBinding(loopBody);
                cob.iload(15);
                cob.iconst_1();
                cob.iadd();
                cob.aload(14);
                cob.arraylength();
                cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                // this.applyTemplates(controller, store, nodes[i], mode, serializer)
                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.aload(14); // nodes
                cob.iload(15); // i
                cob.iaload(); // nodes[i]
                cob.aload(12); // mode
                cob.aload(13); // serializer
                cob.invokevirtual(thisClass, "applyTemplates", applyTemplatesType);

                cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                // i++
                cob.iinc(15, 1);

                cob.labelBinding(loopCheck);
                cob.iload(15); // i
                cob.aload(14); // nodes
                cob.arraylength();
                cob.if_icmplt(loopBody);

                cob.return_();
            });

            // Delegating overload: applyTemplatesWithSelectAndSort without Controller
            clb.withMethodBody("applyTemplatesWithSelectAndSort", applyTemplatesSelectAndSortWithoutCtrlType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.aconst_null();
                cob.aload(1);
                cob.iload(2);
                cob.aload(3);
                cob.aload(4);
                cob.aload(5);
                cob.aload(6);
                cob.aload(7);
                cob.aload(8);
                cob.aload(9);
                cob.aload(10);
                cob.aload(11);
                cob.aload(12);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelectAndSort", applyTemplatesSelectAndSortType);
                cob.return_();
            });

            // Synthesize applyTemplates(Controller, NodeStore, int, String, XmlSerializer)V
            clb.withMethodBody("applyTemplates", applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(1); // controller
                cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "ensureController",
                        MethodTypeDesc.of(cdController, cdController));
                cob.astore(1);

                cob.aload(1); // controller
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "checkContextItemPresent", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int));

                cob.aload(4); // mode
                cob.invokestatic(cdHelper, "normalizeMode", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(4);

                cob.loadConstant(className);
                cob.aload(4); // mode
                cob.invokestatic(cdHelper, "checkModeTyped", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));

                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "resolveStore", MethodTypeDesc.of(cdNodeStore, cdController, cdNodeStore, ConstantDescs.CD_int));
                cob.astore(2);

                cob.aload(1); // controller
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "resolveNodeId", MethodTypeDesc.of(ConstantDescs.CD_int, cdController, ConstantDescs.CD_int));
                cob.istore(3);

                // byte kind = store.getNodeKind(contextNode);
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "getNodeKind", MethodTypeDesc.of(ConstantDescs.CD_byte, cdNodeStore, ConstantDescs.CD_int));
                cob.istore(6); // kind in slot 6

                Label lDoc = cob.newLabel();
                Label lElem = cob.newLabel();
                Label lAttr = cob.newLabel();
                Label lText = cob.newLabel();
                Label lComment = cob.newLabel();
                Label lPi = cob.newLabel();
                Label lNs = cob.newLabel();
                Label lDefault = cob.newLabel();

                List<SwitchCase> cases = List.of(
                        SwitchCase.of(NodeKind.DOCUMENT, lDoc),
                        SwitchCase.of(NodeKind.ELEMENT, lElem),
                        SwitchCase.of(NodeKind.ATTRIBUTE, lAttr),
                        SwitchCase.of(NodeKind.TEXT, lText),
                        SwitchCase.of(NodeKind.COMMENT, lComment),
                        SwitchCase.of(NodeKind.PROCESSING_INSTRUCTION, lPi),
                        SwitchCase.of(NodeKind.NAMESPACE, lNs)
                );

                cob.iload(6);
                cob.tableswitch(0, 6, lDefault, cases);

                cob.labelBinding(lDoc);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplates_document", applyTemplatesType);
                cob.return_();

                cob.labelBinding(lElem);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplates_element", applyTemplatesType);
                cob.return_();

                cob.labelBinding(lAttr);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplates_attribute", applyTemplatesType);
                cob.return_();

                cob.labelBinding(lText);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplates_text", applyTemplatesType);
                cob.return_();

                cob.labelBinding(lComment);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplates_comment", applyTemplatesType);
                cob.return_();

                cob.labelBinding(lPi);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplates_pi", applyTemplatesType);
                cob.return_();

                cob.labelBinding(lNs);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplates_namespace", applyTemplatesType);
                cob.return_();

                cob.labelBinding(lDefault);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplates_item", applyTemplatesType);
                cob.return_();
            });

            ModeDispatchCompiler.compileKindMethods(
                    clb, thisClass, ruleBook, templateType, applyTemplatesType,
                    cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    constantPool, stylesheet, className, hasFailMode
            );

            // Delegating overload: applyTemplates(NodeStore, int, String, XmlSerializer)
            clb.withMethodBody("applyTemplates", applyTemplatesWithoutCtrlType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.aconst_null();
                cob.aload(1);
                cob.iload(2);
                cob.aload(3);
                cob.aload(4);
                cob.invokevirtual(thisClass, "applyTemplates", applyTemplatesType);
                cob.return_();
            });

            // Synthesize batched applyImports
            List<PrioritizedRule> patternRules = sortedRules.stream().filter(pr -> pr.rule().matchPattern() != null).toList();
            int numApplyImportsBatches = (patternRules.size() + 79) / 80;
            MethodTypeDesc applyImportsBatchType = MethodTypeDesc.of(
                    ConstantDescs.CD_boolean, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer, ConstantDescs.CD_int, ConstantDescs.CD_int
            );

            for (int b = 0; b < numApplyImportsBatches; b++) {
                int start = b * 80;
                int end = Math.min(start + 80, patternRules.size());
                List<PrioritizedRule> batch = patternRules.subList(start, end);
                final int batchIdx = b;

                clb.withMethodBody("applyImports_batch_" + batchIdx, applyImportsBatchType, ClassFile.ACC_PRIVATE, cob -> {
                    for (PrioritizedRule pr : batch) {
                        TemplateRule r = pr.rule();
                        int i = pr.originalIndex();
                        Label nextRule = cob.newLabel();

                        cob.loadConstant(r.importPrecedence());
                        cob.iload(6); // currentPrecedence
                        cob.if_icmpge(nextRule);

                        cob.loadConstant(r.importPrecedence());
                        cob.iload(7); // currentMinPrecedence
                        cob.if_icmplt(nextRule);

                        if (!"#all".equals(r.mode())) {
                            cob.loadConstant(r.mode());
                            cob.aload(4); // mode
                            cob.invokevirtual(ConstantDescs.CD_String, "equals",
                                    MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                            cob.ifeq(nextRule);
                        }

                        XPathNode resolvedPattern = resolvePatternAst(
                                r.patternAst(), r.matchPattern(), r.xpathDefaultNamespace(), r.inScopeNamespaces(), stylesheet);
                        PatternBytecodeCompiler.emitPatternCheck(
                                cob, resolvedPattern, NodeKind.ANY, false,
                                isModePotentiallyStreamable(stylesheet, r.mode()),
                                nextRule, cdNodeStore, cdHelper, cdXPathNode, constantPool);

                        cob.aload(4); // mode
                        cob.invokestatic(cdHelper, "pushMode", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        cob.aload(0); // this
                        cob.aload(1); // controller
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.aload(5); // serializer
                        cob.invokevirtual(thisClass, "template_" + i, templateType);
                        cob.invokestatic(cdHelper, "popMode", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.iconst_1();
                        cob.ireturn();

                        cob.labelBinding(nextRule);
                    }
                    cob.iconst_0();
                    cob.ireturn();
                });
            }

            // Synthesize applyImports(Controller, NodeStore, int, String, XmlSerializer)V
            clb.withMethodBody("applyImports", applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(1); // controller
                cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "ensureController",
                        MethodTypeDesc.of(cdController, cdController));
                cob.astore(1);

                cob.aload(4); // mode
                cob.invokestatic(cdHelper, "normalizeMode", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(4);

                cob.invokestatic(cdHelper, "getCurrentPrecedence", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.istore(6); // currentPrecedence in slot 6

                cob.invokestatic(cdHelper, "getCurrentMinPrecedence", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.istore(8); // currentMinPrecedence in slot 8

                Label hasPrec = cob.newLabel();
                cob.iload(6);
                cob.ifge(hasPrec);
                cob.invokestatic(cdHelper, "raiseNoCurrentTemplateRuleError", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.labelBinding(hasPrec);

                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "getNodeKind", MethodTypeDesc.of(ConstantDescs.CD_byte, cdNodeStore, ConstantDescs.CD_int));
                cob.istore(7); // kind in slot 7

                for (int b = 0; b < numApplyImportsBatches; b++) {
                    cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                    cob.iload(6); cob.iload(8);
                    cob.invokevirtual(thisClass, "applyImports_batch_" + b, applyImportsBatchType);
                    Label nextBatch = cob.newLabel();
                    cob.ifeq(nextBatch);
                    cob.return_();
                    cob.labelBinding(nextBatch);
                }

                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(4); // mode
                cob.aload(5); // serializer
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            });

            // Delegating overload: applyImports(NodeStore, int, String, XmlSerializer)
            clb.withMethodBody("applyImports", applyTemplatesWithoutCtrlType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.aconst_null();
                cob.aload(1);
                cob.iload(2);
                cob.aload(3);
                cob.aload(4);
                cob.invokevirtual(thisClass, "applyImports", applyTemplatesType);
                cob.return_();
            });

            // Synthesize batched nextMatch
            record RankedRule(PrioritizedRule rule, int rank) {}
            List<RankedRule> rankedRules = new ArrayList<>();
            for (int rank = 0; rank < sortedRules.size(); rank++) {
                PrioritizedRule pr = sortedRules.get(rank);
                if (pr.rule().matchPattern() != null) {
                    rankedRules.add(new RankedRule(pr, rank));
                }
            }
            int numNextMatchBatches = (rankedRules.size() + 79) / 80;
            MethodTypeDesc nextMatchBatchType = MethodTypeDesc.of(
                    ConstantDescs.CD_boolean, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer
            );

            for (int b = 0; b < numNextMatchBatches; b++) {
                int start = b * 80;
                int end = Math.min(start + 80, rankedRules.size());
                List<RankedRule> batch = rankedRules.subList(start, end);
                final int batchIdx = b;

                clb.withMethodBody("nextMatch_batch_" + batchIdx, nextMatchBatchType, ClassFile.ACC_PRIVATE, cob -> {
                    for (RankedRule rr : batch) {
                        PrioritizedRule pr = rr.rule();
                        TemplateRule r = pr.rule();
                        int rank = rr.rank();
                        int i = pr.originalIndex();
                        Label nextRule = cob.newLabel();

                        cob.aload(1); // controller
                        cob.loadConstant(rank);
                        cob.loadConstant(r.declarationId());
                        cob.loadConstant(r.priority());
                        cob.invokestatic(cdHelper, "isNextMatchCandidate", MethodTypeDesc.of(ConstantDescs.CD_boolean, cdController, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_double));
                        cob.ifeq(nextRule);

                        if (!"#all".equals(r.mode())) {
                            cob.loadConstant(r.mode());
                            cob.aload(4); // mode
                            cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                            cob.ifeq(nextRule);
                        }

                        XPathNode resolvedPattern = resolvePatternAst(
                                r.patternAst(), r.matchPattern(), r.xpathDefaultNamespace(), r.inScopeNamespaces(), stylesheet);
                        PatternBytecodeCompiler.emitPatternCheck(
                                cob, resolvedPattern, NodeKind.ANY, false,
                                isModePotentiallyStreamable(stylesheet, r.mode()),
                                nextRule, cdNodeStore, cdHelper, cdXPathNode, constantPool);

                        // Matched!
                        cob.aload(1); // controller
                        cob.aload(4); // mode
                        cob.invokestatic(cdHelper, "pushMode", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_String));
                        cob.aload(0); // this
                        cob.aload(1); // controller
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.aload(5); // serializer
                        cob.invokevirtual(thisClass, "template_" + i, templateType);
                        cob.aload(1); // controller
                        cob.invokestatic(cdHelper, "popMode", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                        cob.iconst_1();
                        cob.ireturn();

                        cob.labelBinding(nextRule);
                    }
                    cob.iconst_0();
                    cob.ireturn();
                });
            }

            // Synthesize nextMatch(Controller, NodeStore, int, String, XmlSerializer)V
            clb.withMethodBody("nextMatch", applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(1); // controller
                cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "ensureController",
                        MethodTypeDesc.of(cdController, cdController));
                cob.astore(1);

                cob.aload(1); // controller
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "validateNextMatchContext", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int));

                cob.aload(4); // mode
                cob.invokestatic(cdHelper, "normalizeMode", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(4);

                cob.aload(1); // controller
                cob.invokestatic(cdHelper, "getCurrentRuleRank", MethodTypeDesc.of(ConstantDescs.CD_int, cdController));
                cob.istore(6); // currentRank in slot 6

                Label hasRank = cob.newLabel();
                cob.iload(6);
                cob.ifge(hasRank);
                cob.invokestatic(cdHelper, "raiseNoCurrentTemplateRuleError", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.labelBinding(hasRank);

                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "getNodeKind", MethodTypeDesc.of(ConstantDescs.CD_byte, cdNodeStore, ConstantDescs.CD_int));
                cob.istore(7); // kind in slot 7

                for (int b = 0; b < numNextMatchBatches; b++) {
                    cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aload(4); cob.aload(5);
                    cob.invokevirtual(thisClass, "nextMatch_batch_" + b, nextMatchBatchType);
                    Label nextBatch = cob.newLabel();
                    cob.ifeq(nextBatch);
                    cob.return_();
                    cob.labelBinding(nextBatch);
                }

                // If no rule matched, execute built-in rule for the mode
                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(4); // mode
                cob.aload(5); // serializer
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            });
            // Delegating overload: nextMatch(NodeStore, int, String, XmlSerializer)
            clb.withMethodBody("nextMatch", applyTemplatesWithoutCtrlType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.aconst_null();
                cob.aload(1);
                cob.iload(2);
                cob.aload(3);
                cob.aload(4);
                cob.invokevirtual(thisClass, "nextMatch", applyTemplatesType);
                cob.return_();
            });

            // Synthesize executeBuiltinRule(Controller, NodeStore, int, String, XmlSerializer)V
            clb.withMethodBody("executeBuiltinRule", applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
                Label nonArray = cob.newLabel();
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "isArrayItem", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int));
                cob.ifeq(nonArray);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3);
                InstructionBytecodeCompiler.emitSelectWithStreamingCheck(cob, wildcardChildrenAst, constantPool, cdController, cdNodeStore, cdXPathNode, false);
                cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.return_();
                cob.labelBinding(nonArray);

                Label nonMap = cob.newLabel();
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "isMapItem", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int));
                cob.ifeq(nonMap);
                cob.return_();
                cob.labelBinding(nonMap);

                cob.aload(1); // controller
                cob.loadConstant(className);
                cob.aload(4); // mode
                cob.invokestatic(cdHelper, "getModeOnNoMatch", MethodTypeDesc.of(ConstantDescs.CD_String, cdController, ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(6); // strategy in slot 6

                Label nonAtomic = cob.newLabel();
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "isAtomicItem", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int));
                cob.ifeq(nonAtomic);

                Label atomicSkip = cob.newLabel();
                cob.aload(6);
                cob.loadConstant("deep-skip");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifne(atomicSkip);

                cob.aload(6);
                cob.loadConstant("shallow-skip");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifne(atomicSkip);

                Label notFailAtomic = cob.newLabel();
                cob.aload(6);
                cob.loadConstant("fail");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(notFailAtomic);
                cob.aload(4); // mode
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "raiseNoMatchError", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_int));
                cob.return_();

                cob.labelBinding(notFailAtomic);
                cob.iload(3); // contextNode
                cob.aload(5); // serializer
                cob.invokestatic(cdHelper, "outputAtomicItem", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, cdXmlSerializer));
                cob.labelBinding(atomicSkip);
                cob.return_();

                cob.labelBinding(nonAtomic);

                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "getNodeKind", MethodTypeDesc.of(ConstantDescs.CD_byte, cdNodeStore, ConstantDescs.CD_int));
                cob.istore(7); // kind in slot 7

                Label checkShallowSkip = cob.newLabel();
                Label checkFail = cob.newLabel();
                Label checkShallowCopy = cob.newLabel();
                Label checkDeepCopy = cob.newLabel();
                Label checkTextOnlyCopy = cob.newLabel();

                // 1. deep-skip
                cob.aload(6);
                cob.loadConstant("deep-skip");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(checkShallowSkip);
                Label deepSkipNonDoc = cob.newLabel();
                cob.iload(7);
                cob.iconst_0(); // DOCUMENT
                cob.if_icmpne(deepSkipNonDoc);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aconst_null(); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.labelBinding(deepSkipNonDoc);
                cob.return_();

                // 2. shallow-skip
                cob.labelBinding(checkShallowSkip);
                cob.aload(6);
                cob.loadConstant("shallow-skip");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(checkFail);
                Label shallowSkipContainer = cob.newLabel();
                Label shallowSkipNonContainer = cob.newLabel();
                cob.iload(7);
                cob.iconst_0(); // DOCUMENT
                cob.if_icmpeq(shallowSkipContainer);
                cob.iload(7);
                cob.iconst_1(); // ELEMENT
                cob.if_icmpne(shallowSkipNonContainer);
                if (hasAnyAttributeRule(ruleBook) || isModePotentiallyStreamable(stylesheet, "#all")) {
                    cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3);
                    InstructionBytecodeCompiler.emitSelectWithStreamingCheck(cob, attributeAst, constantPool, cdController, cdNodeStore, cdXPathNode, true);
                    cob.aload(4); cob.aload(5);
                    cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                }
                cob.labelBinding(shallowSkipContainer);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aconst_null(); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.labelBinding(shallowSkipNonContainer);
                cob.return_();

                // 3. fail
                cob.labelBinding(checkFail);
                cob.aload(6);
                cob.loadConstant("fail");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(checkShallowCopy);
                Label failNonDoc = cob.newLabel();
                cob.iload(7);
                cob.iconst_0(); // DOCUMENT
                cob.if_icmpne(failNonDoc);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aconst_null(); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.return_();
                cob.labelBinding(failNonDoc);
                cob.aload(4); // mode
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "raiseNoMatchError", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_int));
                cob.return_();

                // 4. shallow-copy
                cob.labelBinding(checkShallowCopy);
                cob.aload(6);
                cob.loadConstant("shallow-copy");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(checkDeepCopy);
                Label scNotDoc = cob.newLabel();
                Label scNotElem = cob.newLabel();
                Label scNotAttr = cob.newLabel();
                Label scNotText = cob.newLabel();
                Label scEnd = cob.newLabel();

                cob.iload(7);
                cob.iconst_0(); // DOCUMENT
                cob.if_icmpne(scNotDoc);
                cob.aload(2); cob.iload(3); cob.aload(5);
                cob.invokestatic(cdCopyRuntime, "startDocumentShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aconst_null(); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.aload(5);
                cob.invokevirtual(cdXmlSerializer, "endDocument", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.return_();

                cob.labelBinding(scNotDoc);
                cob.iload(7);
                cob.iconst_1(); // ELEMENT
                cob.if_icmpne(scNotElem);
                cob.aload(2); cob.iload(3); cob.aload(5);
                cob.invokestatic(cdCopyRuntime, "startElementShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3);
                InstructionBytecodeCompiler.emitSelectWithStreamingCheck(cob, attributeAst, constantPool, cdController, cdNodeStore, cdXPathNode, true);
                cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aconst_null(); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.aload(2); cob.iload(3); cob.aload(5);
                cob.invokestatic(cdCopyRuntime, "endElementShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.return_();

                cob.labelBinding(scNotElem);
                cob.iload(7);
                cob.iconst_2(); // ATTRIBUTE
                cob.if_icmpne(scNotAttr);
                cob.aload(2); cob.iload(3); cob.aload(5);
                cob.invokestatic(cdCopyRuntime, "attributeShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.return_();

                cob.labelBinding(scNotAttr);
                cob.iload(7);
                cob.bipush(6); // NAMESPACE = 6
                Label scNotNs = cob.newLabel();
                cob.if_icmpne(scNotNs);
                cob.aload(2); cob.iload(3); cob.aload(5);
                cob.invokestatic(cdCopyRuntime, "namespaceShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.return_();

                cob.labelBinding(scNotNs);
                cob.iload(7);
                cob.iconst_3(); // TEXT
                cob.if_icmpne(scNotText);
                cob.aload(5);
                cob.aload(2); cob.iload(3);
                cob.invokestatic(cdHelper, "getTextRawValue", MethodTypeDesc.of(cdCharSequence, cdNodeStore, ConstantDescs.CD_int));
                cob.iconst_0();
                cob.invokevirtual(cdXmlSerializer, "characters", MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));
                cob.return_();

                cob.labelBinding(scNotText);
                cob.iload(7);
                cob.iconst_4(); // COMMENT = 4
                Label scNotComment = cob.newLabel();
                cob.if_icmpne(scNotComment);
                cob.aload(2); cob.iload(3); cob.aload(5);
                cob.invokestatic(cdCopyRuntime, "commentShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.return_();

                cob.labelBinding(scNotComment);
                cob.iload(7);
                cob.iconst_5(); // PI = 5
                cob.if_icmpne(scEnd);
                cob.aload(2); cob.iload(3); cob.aload(5);
                cob.invokestatic(cdCopyRuntime, "piShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.labelBinding(scEnd);
                cob.return_();

                // 5. deep-copy
                cob.labelBinding(checkDeepCopy);
                cob.aload(6);
                cob.loadConstant("deep-copy");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(checkTextOnlyCopy);
                Label dcNotDoc = cob.newLabel();
                cob.iload(7);
                cob.iconst_0(); // DOCUMENT
                cob.if_icmpne(dcNotDoc);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aconst_null(); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.return_();
                cob.labelBinding(dcNotDoc);
                cob.aload(2); cob.iload(3); cob.aload(5);
                cob.invokestatic(cdCopyRuntime, "serializeNodeSubtree", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.return_();

                // 6. text-only-copy (default)
                cob.labelBinding(checkTextOnlyCopy);
                Label tocContainer = cob.newLabel();
                Label tocNotElem = cob.newLabel();
                Label tocTextOrAttr = cob.newLabel();
                Label tocEnd = cob.newLabel();

                cob.iload(7);
                cob.iconst_0(); // DOCUMENT
                cob.if_icmpeq(tocContainer);
                cob.iload(7);
                cob.iconst_1(); // ELEMENT
                cob.if_icmpne(tocNotElem);
                cob.labelBinding(tocContainer);
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aconst_null(); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.return_();

                cob.labelBinding(tocNotElem);
                cob.iload(7);
                cob.iconst_2(); // ATTRIBUTE
                cob.if_icmpeq(tocTextOrAttr);
                cob.iload(7);
                cob.iconst_3(); // TEXT
                cob.if_icmpne(tocEnd);
                cob.labelBinding(tocTextOrAttr);
                cob.aload(5);
                cob.aload(2); cob.iload(3);
                cob.invokestatic(cdHelper, "getTextRawValue", MethodTypeDesc.of(cdCharSequence, cdNodeStore, ConstantDescs.CD_int));
                cob.iconst_0();
                cob.invokevirtual(cdXmlSerializer, "characters", MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));
                cob.labelBinding(tocEnd);
                cob.return_();
            });

            // Delegating overload: executeBuiltinRule without Controller
            clb.withMethodBody("executeBuiltinRule", applyTemplatesWithoutCtrlType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.aconst_null();
                cob.aload(1);
                cob.iload(2);
                cob.aload(3);
                cob.aload(4);
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            });
    }

    private static boolean hasAnyAttributeRule(RuleBook ruleBook) {
        if (ruleBook == null) {
            return true;
        }
        for (var modeSet : ruleBook.modeRuleSets().values()) {
            if (!modeSet.attributeRules().isEmpty() || !modeSet.effectiveAttributeWildcards().isEmpty()) {
                return true;
            }
        }
        if (ruleBook.hasAllModeRules()) {
            var allSet = ruleBook.getModeRuleSet("#fallback_all#");
            if (allSet != null && (!allSet.attributeRules().isEmpty() || !allSet.effectiveAttributeWildcards().isEmpty())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isModePotentiallyStreamable(Stylesheet stylesheet, String modeName) {
        if (stylesheet == null || stylesheet.modes() == null) {
            return false;
        }
        if ("#all".equals(modeName)) {
            for (ModeDeclaration md : stylesheet.modes()) {
                if (md.streamable()) {
                    return true;
                }
            }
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
            } else if (modeName != null && modeName.equals(mdName)) {
                return true;
            }
        }
        return false;
    }
}
