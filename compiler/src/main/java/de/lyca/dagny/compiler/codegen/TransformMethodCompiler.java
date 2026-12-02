// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Compiles the primary transform entry points, batched global variable initializers,
 * mode validation, and initial template dispatch.
 */
final class TransformMethodCompiler {

    private static final int GLOBAL_VAR_BATCH_SIZE = 40;
    private static final int MODE_BATCH_SIZE = 50;
    private static final int INITIAL_TEMPLATE_BATCH_SIZE = 50;

    private TransformMethodCompiler() {}

    static void compileTransformMethods(
            ClassBuilder clb,
            ClassDesc thisClass,
            Stylesheet stylesheet,
            String className,
            ClassDesc cdController,
            ClassDesc cdNodeStore,
            ClassDesc cdXmlSerializer,
            ClassDesc cdHelper,
            ClassDesc cdXPathNode,
            ClassDesc compiledStylesheetInterface,
            StylesheetConstantPool constantPool,
            int execIdx,
            Map<String, String> namedTemplateMethodMap,
            Map<String, String> namedTemplateVisibilityMap,
            MethodTypeDesc templateType,
            MethodTypeDesc applyTemplatesType,
            MethodTypeDesc transformControllerWithModeAndTemplateType,
            MethodTypeDesc transformControllerWithModeType,
            MethodTypeDesc transformControllerType,
            MethodTypeDesc transformWithModeAndTemplateType,
            MethodTypeDesc transformWithModeType,
            MethodTypeDesc transformType
    ) {
        List<VariableInstruction> sortedGlobals = BytecodeCompiler.sortGlobalVariables(stylesheet.globalVariables(), stylesheet.functions(), stylesheet.templates(), stylesheet.attributeSets(), stylesheet.namespaces());
        int globalBatches = (sortedGlobals.size() + GLOBAL_VAR_BATCH_SIZE - 1) / GLOBAL_VAR_BATCH_SIZE;

        MethodTypeDesc initBatchType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int);
        for (int b = 0; b < globalBatches; b++) {
            int start = b * GLOBAL_VAR_BATCH_SIZE;
            int end = Math.min(start + GLOBAL_VAR_BATCH_SIZE, sortedGlobals.size());
            List<VariableInstruction> batch = sortedGlobals.subList(start, end);
            final int batchIdx = b;

            clb.withMethodBody("initGlobalVariables_batch_" + batchIdx, initBatchType, ClassFile.ACC_PRIVATE, cob -> {
                for (VariableInstruction gv : batch) {
                    emitGlobalVariableInit(cob, thisClass, gv, stylesheet, constantPool, cdController, cdNodeStore, cdXmlSerializer, cdHelper, cdXPathNode, templateType);
                }
                cob.return_();
            });
        }

        compileModeValidationMethods(clb, thisClass, stylesheet, cdHelper);
        compileEffectiveModeResolver(clb, stylesheet);
        compileInitialTemplateDispatchMethods(clb, thisClass, stylesheet, cdController, cdNodeStore, cdXmlSerializer, cdHelper, namedTemplateMethodMap, namedTemplateVisibilityMap, templateType);

        MethodTypeDesc dispatchInitialTemplateType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_String, cdXmlSerializer
        );

        // Primary entry point: transform(Controller, NodeStore, String, String, XmlSerializer)V
        clb.withMethodBody("transform", transformControllerWithModeAndTemplateType, ClassFile.ACC_PUBLIC, cob -> {
            cob.aload(1); // controller
            cob.invokestatic(cdHelper, "initTransform", MethodTypeDesc.of(cdController, cdController));
            cob.astore(1); // ensure slot 1 has active controller

            boolean hasDefaultCollation = stylesheet.defaultCollation() != null;
            if (hasDefaultCollation) {
                cob.loadConstant(stylesheet.defaultCollation());
                cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
            }

            Consumer<CodeBuilder> emitBody = bodyCob -> {
                ClassDesc cdExecutable = ClassDesc.of("de.lyca.dagny.runtime.transform.Executable");
                bodyCob.aload(1); // controller
                BytecodeCompiler.emitLoadConstant(bodyCob, execIdx, cdExecutable);
                bodyCob.invokevirtual(cdController, "bindExecutableIfAbsent", MethodTypeDesc.of(ConstantDescs.CD_void, cdExecutable));

                bodyCob.aload(0);
                bodyCob.invokestatic(cdHelper, "setActiveStylesheet", MethodTypeDesc.of(ConstantDescs.CD_void, compiledStylesheetInterface));

                bodyCob.aload(2); // store in slot 2
                bodyCob.invokestatic(cdHelper, "getInitialContextNode", MethodTypeDesc.of(ConstantDescs.CD_int, cdNodeStore));
                bodyCob.istore(8); // initNode in slot 8

                if (stylesheet.globalContextItemUse() != null || (stylesheet.globalContextItemAs() != null && !stylesheet.globalContextItemAs().isEmpty()) || stylesheet.libraryGlobalContextItemRequired()) {
                    bodyCob.aload(1); // controller
                    bodyCob.aload(2); // store
                    bodyCob.iload(8); // initNode
                    if (stylesheet.globalContextItemUse() != null) {
                        bodyCob.loadConstant(stylesheet.globalContextItemUse());
                    } else {
                        bodyCob.aconst_null();
                    }
                    if (stylesheet.globalContextItemAs() != null && !stylesheet.globalContextItemAs().isEmpty()) {
                        bodyCob.loadConstant(stylesheet.globalContextItemAs());
                    } else {
                        bodyCob.aconst_null();
                    }
                    bodyCob.loadConstant(stylesheet.libraryGlobalContextItemRequired() ? 1 : 0);
                    bodyCob.invokestatic(cdHelper, "validateGlobalContextItem", MethodTypeDesc.of(ConstantDescs.CD_int, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_boolean));
                    bodyCob.istore(8);
                }

                // Invoke batched global variable initializers
                for (int b = 0; b < globalBatches; b++) {
                    bodyCob.aload(0);
                    bodyCob.aload(1);
                    bodyCob.aload(2);
                    bodyCob.iload(8);
                    bodyCob.invokevirtual(thisClass, "initGlobalVariables_batch_" + b, initBatchType);
                }

                // Resolve effective initial mode in slot 6
                bodyCob.aload(0);
                bodyCob.aload(3); // initialMode in slot 3
                bodyCob.invokevirtual(thisClass, "resolveEffectiveInitialMode", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                bodyCob.astore(6);

                bodyCob.aload(1); // controller
                bodyCob.aload(2); // store
                bodyCob.loadConstant(className);
                bodyCob.aload(6); // initial mode
                bodyCob.aload(4); // initial template
                bodyCob.invokestatic(cdHelper, "initInitialDocumentAccumulators", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));

                bodyCob.loadConstant(className);
                bodyCob.aload(6); // initial mode
                bodyCob.invokestatic(cdHelper, "checkModeTyped", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));

                // Validate initial mode
                bodyCob.aload(0);
                bodyCob.aload(3); // initialMode
                bodyCob.invokevirtual(thisClass, "validateInitialMode", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));

                Label tryDefaultTemplate = bodyCob.newLabel();
                Label doneLabel = bodyCob.newLabel();
                bodyCob.aload(4); // initialTemplate in slot 4
                bodyCob.ifnull(tryDefaultTemplate);

                // Dispatch explicit initial template
                bodyCob.aload(0);
                bodyCob.aload(1);
                bodyCob.aload(2);
                bodyCob.aload(4);
                bodyCob.aload(5);
                bodyCob.invokevirtual(thisClass, "dispatchInitialTemplate", dispatchInitialTemplateType);
                bodyCob.goto_(doneLabel);

                bodyCob.labelBinding(tryDefaultTemplate);
                String defInitial = namedTemplateMethodMap.get("xsl:initial-template");
                String defInitialKey = "xsl:initial-template";
                if (defInitial == null) {
                    for (String k : namedTemplateMethodMap.keySet()) {
                        if ("xsl:initial-template".equals(k) || "Q{http://www.w3.org/1999/XSL/Transform}initial-template".equals(k)
                                || k.endsWith(":initial-template")) {
                            defInitial = namedTemplateMethodMap.get(k);
                            defInitialKey = k;
                            break;
                        }
                    }
                }
                if (defInitial != null) {
                    if (stylesheet.isPackage() && "private".equals(namedTemplateVisibilityMap.get(defInitialKey))) {
                        bodyCob.loadConstant(defInitialKey);
                        bodyCob.invokestatic(cdHelper, "throwInitialTemplatePrivate", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    } else {
                        bodyCob.aload(0);
                        bodyCob.aload(1);
                        bodyCob.aload(2);
                        bodyCob.aload(1); // controller
                        bodyCob.invokevirtual(cdController, "initialContextNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                        bodyCob.aload(5); // serializer
                        bodyCob.invokevirtual(thisClass, defInitial, templateType);
                    }
                } else {
                    bodyCob.aload(0); // this
                    bodyCob.aload(1); // controller
                    bodyCob.aload(2); // store
                    bodyCob.aload(2); // store
                    bodyCob.invokestatic(cdHelper, "getInitialContextNode", MethodTypeDesc.of(ConstantDescs.CD_int, cdNodeStore));
                    bodyCob.aload(6); // effective initial mode in slot 6
                    bodyCob.aload(5); // serializer in slot 5
                    bodyCob.invokevirtual(thisClass, "applyTemplates", applyTemplatesType);
                }
                bodyCob.labelBinding(doneLabel);
            };

            if (hasDefaultCollation) {
                cob.trying(tryBlock -> emitBody.accept(tryBlock), catches -> catches.catchingAll(catchBlock -> {
                    int exSlot = catchBlock.allocateLocal(TypeKind.REFERENCE);
                    catchBlock.astore(exSlot);
                    catchBlock.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                    catchBlock.aload(exSlot);
                    catchBlock.athrow();
                }));
                cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
            } else {
                emitBody.accept(cob);
            }
            cob.return_();
        });

        // Overloaded entry points for transform
        clb.withMethodBody("transform", transformControllerWithModeType, ClassFile.ACC_PUBLIC, cob -> {
            cob.aload(0);
            cob.aload(1);
            cob.aload(2);
            cob.aload(3);
            cob.aconst_null();
            cob.aload(4);
            cob.invokevirtual(thisClass, "transform", transformControllerWithModeAndTemplateType);
            cob.return_();
        });

        clb.withMethodBody("transform", transformControllerType, ClassFile.ACC_PUBLIC, cob -> {
            cob.aload(0);
            cob.aload(1);
            cob.aload(2);
            cob.aconst_null();
            cob.aconst_null();
            cob.aload(3);
            cob.invokevirtual(thisClass, "transform", transformControllerWithModeAndTemplateType);
            cob.return_();
        });

        clb.withMethodBody("transform", transformWithModeAndTemplateType, ClassFile.ACC_PUBLIC, cob -> {
            cob.aload(0);
            cob.aload(1);
            cob.aload(2);
            cob.aload(3);
            cob.aload(4);
            cob.invokestatic(cdHelper, "runCompiledStylesheet",
                    MethodTypeDesc.of(ConstantDescs.CD_void, compiledStylesheetInterface, cdNodeStore, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXmlSerializer));
            cob.return_();
        });

        clb.withMethodBody("transform", transformWithModeType, ClassFile.ACC_PUBLIC, cob -> {
            cob.aload(0);
            cob.aload(1);
            cob.aload(2);
            cob.aconst_null();
            cob.aload(3);
            cob.invokestatic(cdHelper, "runCompiledStylesheet",
                    MethodTypeDesc.of(ConstantDescs.CD_void, compiledStylesheetInterface, cdNodeStore, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXmlSerializer));
            cob.return_();
        });

        clb.withMethodBody("transform", transformType, ClassFile.ACC_PUBLIC, cob -> {
            cob.aload(0);
            cob.aload(1);
            cob.aconst_null();
            cob.aconst_null();
            cob.aload(2);
            cob.invokestatic(cdHelper, "runCompiledStylesheet",
                    MethodTypeDesc.of(ConstantDescs.CD_void, compiledStylesheetInterface, cdNodeStore, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXmlSerializer));
            cob.return_();
        });
    }

    private static void emitGlobalVariableInit(
            CodeBuilder cob,
            ClassDesc thisClass,
            VariableInstruction gv,
            Stylesheet stylesheet,
            StylesheetConstantPool constantPool,
            ClassDesc cdController,
            ClassDesc cdNodeStore,
            ClassDesc cdXmlSerializer,
            ClassDesc cdHelper,
            ClassDesc cdXPathNode,
            MethodTypeDesc templateType
    ) {
        if (gv.isParam() && (gv.required() || (gv.asType() != null && !gv.asType().allowsEmpty() && gv.select() == null && gv.selectAst() == null && (gv.body() == null || gv.body().isEmpty())))) {
            cob.aload(1);
            cob.loadConstant(gv.name());
            cob.loadConstant(gv.required() ? (stylesheet.version() != null ? stylesheet.version() : "3.0") : "3.0");
            cob.invokestatic(cdHelper, "validateRequiredGlobalParam",
                    MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_String, ConstantDescs.CD_String));
        }
        if ("abstract".equals(gv.visibility())) {
            cob.loadConstant(gv.name());
            cob.invokestatic(cdHelper, "bindAbstractVariable", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
            return;
        }
        if (gv.backwardsCompatible()) {
            cob.iconst_1();
            cob.invokestatic(cdHelper, "setInstructionBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
        }
        if (gv.baseUri() != null) {
            cob.loadConstant(gv.baseUri());
            cob.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
        }
        if (gv.contextItemAbsent()) {
            cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
            cob.iconst_0();
            cob.iconst_0();
            cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));
        }
        if (gv.select() != null || gv.selectAst() != null) {
            int ctxSlot = 3;
            if (gv.contextItemAbsent()) {
                ctxSlot = cob.allocateLocal(TypeKind.INT);
                cob.iconst_m1();
                cob.istore(ctxSlot);
            }
            var selectAst = BytecodeCompiler.resolveAst(gv.selectAst(), gv.select(), gv.xpathDefaultNamespace(), gv.inScopeNamespaces(), stylesheet);
            VariableBytecodeCompiler.emitVariableBinding(cob, cdController, cdHelper, constantPool, gv, selectAst, ctxSlot);
        } else {
            boolean allText = gv.asType() == null && (gv.body() == null || gv.body().stream().allMatch(BytecodeCompiler::isTrulyStatic));
            if (allText) {
                StringBuilder sb = new StringBuilder();
                for (XsltInstruction child : gv.body()) {
                    StaticContentSerializer.serializeStaticContent(child, sb);
                }
                cob.aload(1); // controller in slot 1
                cob.loadConstant(gv.name());
                cob.loadConstant(sb.toString());
                if (gv.asType() != null) {
                    cob.loadConstant(gv.asType().toString());
                    cob.invokevirtual(cdController, "bindVariableLiteral",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                } else {
                    cob.invokevirtual(cdController, "bindVariableLiteral",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                }
            } else {
                Label skipInit = cob.newLabel();
                cob.aload(1); // controller
                ClassDesc cdFrame = ClassDesc.of("de.lyca.dagny.runtime.transform.Frame");
                cob.invokevirtual(cdController, "globalFrame", MethodTypeDesc.of(cdFrame));
                cob.loadConstant(gv.name());
                cob.invokevirtual(cdFrame, "getVariable", MethodTypeDesc.of(ClassDesc.of("de.lyca.dagny.runtime.xdm.Sequence"), ConstantDescs.CD_String));
                cob.ifnonnull(skipInit);

                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                if (gv.contextItemAbsent()) {
                    cob.iconst_m1();
                } else {
                    cob.iload(3); // initNode in slot 3
                }
                cob.loadConstant(gv.asType() != null ? 1 : 0);
                cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean)); // serializer
                int origGvIdx = stylesheet.globalVariables().indexOf(gv);
                cob.loadConstant(gv.name());
                cob.invokestatic(cdHelper, "startEvaluatingVariable", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                cob.invokevirtual(thisClass, "init_global_var_" + origGvIdx, templateType);

                cob.labelBinding(skipInit);
            }
        }
        if (gv.contextItemAbsent()) {
            cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));
            cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
        }
        if (gv.baseUri() != null) {
            cob.loadConstant(gv.baseUri());
            cob.invokestatic(cdHelper, "popBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
        }
        if (gv.backwardsCompatible()) {
            cob.invokestatic(cdHelper, "clearInstructionBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void));
        }
    }

    private static void compileEffectiveModeResolver(ClassBuilder clb, Stylesheet stylesheet) {
        String defMode = stylesheet.defaultMode() != null ? stylesheet.defaultMode() : "#default";
        clb.withMethodBody("resolveEffectiveInitialMode", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String), ClassFile.ACC_PRIVATE, cob -> {
            Label hasMode = cob.newLabel();
            cob.aload(1); // initialMode
            cob.ifnonnull(hasMode);
            cob.loadConstant(defMode);
            cob.areturn();

            cob.labelBinding(hasMode);
            cob.aload(1);
            cob.loadConstant("#default");
            cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
            Label notDefKeyword = cob.newLabel();
            cob.ifeq(notDefKeyword);
            cob.loadConstant(defMode);
            cob.areturn();

            cob.labelBinding(notDefKeyword);
            cob.aload(1);
            cob.loadConstant("#unnamed");
            cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
            Label notUnnKeyword = cob.newLabel();
            cob.ifeq(notUnnKeyword);
            cob.loadConstant("#default");
            cob.areturn();

            cob.labelBinding(notUnnKeyword);
            cob.aload(1);
            cob.areturn();
        });
    }

    private record ModeCheck(String modeName, boolean isPrivate) {}

    private static void compileModeValidationMethods(
            ClassBuilder clb,
            ClassDesc thisClass,
            Stylesheet stylesheet,
            ClassDesc cdHelper
    ) {
        // Collect all distinct modes that can match
        Set<String> seenModes = new LinkedHashSet<>();
        List<ModeCheck> modeChecks = new ArrayList<>();

        for (ModeDeclaration m : stylesheet.modes()) {
            String normM = m.name();
            if (normM == null || normM.isEmpty() || "#unnamed".equals(normM)) {
                normM = "#default";
            }
            if ("#default".equals(normM)) continue;
            if (seenModes.add(normM)) {
                boolean isPrivate = !m.eligibleInitialMode();
                modeChecks.add(new ModeCheck(normM, isPrivate));
            }
        }

        for (TemplateRule tr : stylesheet.templates()) {
            if (tr.mode() != null && !tr.mode().isEmpty() && !"#default".equals(tr.mode()) && !"#unnamed".equals(tr.mode())) {
                if (seenModes.add(tr.mode())) {
                    boolean isPrivate = false;
                    modeChecks.add(new ModeCheck(tr.mode(), isPrivate));
                }
            }
        }

        int modeBatches = (modeChecks.size() + MODE_BATCH_SIZE - 1) / MODE_BATCH_SIZE;
        MethodTypeDesc modeBatchType = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String, ConstantDescs.CD_String);

        for (int b = 0; b < modeBatches; b++) {
            int start = b * MODE_BATCH_SIZE;
            int end = Math.min(start + MODE_BATCH_SIZE, modeChecks.size());
            List<ModeCheck> batch = modeChecks.subList(start, end);
            final int batchIdx = b;

            clb.withMethodBody("validateInitialMode_batch_" + batchIdx, modeBatchType, ClassFile.ACC_PRIVATE, cob -> {
                for (ModeCheck check : batch) {
                    Label nextMode = cob.newLabel();
                    cob.aload(1); // normM in slot 1
                    cob.loadConstant(check.modeName());
                    cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                    cob.ifeq(nextMode);
                    if (check.isPrivate()) {
                        cob.aload(2); // initialMode in slot 2
                        cob.invokestatic(cdHelper, "throwInitialModePrivateOrNotFound", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    cob.iconst_1();
                    cob.ireturn();
                    cob.labelBinding(nextMode);
                }
                cob.iconst_0();
                cob.ireturn();
            });
        }

        clb.withMethodBody("validateInitialMode", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String), ClassFile.ACC_PRIVATE, cob -> {
            Label modeValidated = cob.newLabel();
            cob.aload(1); // initialMode in slot 1
            cob.ifnull(modeValidated);

            cob.aload(1);
            cob.invokestatic(cdHelper, "normalizeMode", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
            cob.astore(2); // normM in slot 2

            cob.aload(2);
            cob.loadConstant("#default");
            cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
            cob.ifne(modeValidated);

            if (stylesheet.defaultMode() != null && !stylesheet.defaultMode().equals("#default")) {
                cob.aload(2);
                cob.loadConstant(stylesheet.defaultMode());
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifne(modeValidated);
            }

            for (int b = 0; b < modeBatches; b++) {
                cob.aload(0);
                cob.aload(2); // normM
                cob.aload(1); // initialMode
                cob.invokevirtual(thisClass, "validateInitialMode_batch_" + b, modeBatchType);
                cob.ifne(modeValidated);
            }

            // Not matched any valid mode:
            cob.aload(1);
            cob.invokestatic(cdHelper, "throwInitialModePrivateOrNotFound", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));

            cob.labelBinding(modeValidated);
            cob.return_();
        });
    }

    private static void compileInitialTemplateDispatchMethods(
            ClassBuilder clb,
            ClassDesc thisClass,
            Stylesheet stylesheet,
            ClassDesc cdController,
            ClassDesc cdNodeStore,
            ClassDesc cdXmlSerializer,
            ClassDesc cdHelper,
            Map<String, String> namedTemplateMethodMap,
            Map<String, String> namedTemplateVisibilityMap,
            MethodTypeDesc templateType
    ) {
        List<Map.Entry<String, String>> entries = new ArrayList<>(namedTemplateMethodMap.entrySet());
        int tmplBatches = (entries.size() + INITIAL_TEMPLATE_BATCH_SIZE - 1) / INITIAL_TEMPLATE_BATCH_SIZE;

        MethodTypeDesc tmplBatchType = MethodTypeDesc.of(
                ConstantDescs.CD_boolean, cdController, cdNodeStore, ConstantDescs.CD_String, cdXmlSerializer
        );

        for (int b = 0; b < tmplBatches; b++) {
            int start = b * INITIAL_TEMPLATE_BATCH_SIZE;
            int end = Math.min(start + INITIAL_TEMPLATE_BATCH_SIZE, entries.size());
            List<Map.Entry<String, String>> batch = entries.subList(start, end);
            final int batchIdx = b;

            clb.withMethodBody("dispatchInitialTemplate_batch_" + batchIdx, tmplBatchType, ClassFile.ACC_PRIVATE, cob -> {
                for (Map.Entry<String, String> entry : batch) {
                    Label nextTmpl = cob.newLabel();
                    cob.aload(3); // initialTemplate in slot 3
                    cob.loadConstant(entry.getKey());
                    cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                    cob.ifeq(nextTmpl);
                    if (stylesheet.isPackage() && "private".equals(namedTemplateVisibilityMap.get(entry.getKey()))) {
                        cob.aload(3);
                        cob.invokestatic(cdHelper, "throwInitialTemplatePrivate", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    } else {
                        cob.aload(0); // this
                        cob.aload(1); // controller
                        cob.aload(2); // store
                        cob.aload(1); // controller
                        cob.invokevirtual(cdController, "initialContextNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                        cob.aload(4); // serializer
                        cob.invokevirtual(thisClass, entry.getValue(), templateType);
                    }
                    cob.iconst_1();
                    cob.ireturn();
                    cob.labelBinding(nextTmpl);
                }
                cob.iconst_0();
                cob.ireturn();
            });
        }

        MethodTypeDesc dispatchInitialTemplateType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_String, cdXmlSerializer
        );

        clb.withMethodBody("dispatchInitialTemplate", dispatchInitialTemplateType, ClassFile.ACC_PRIVATE, cob -> {
            Label notInitGlobals = cob.newLabel();
            cob.aload(3); // initialTemplate
            cob.loadConstant("__dagny_init_globals_only__");
            cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
            cob.ifeq(notInitGlobals);
            cob.return_();

            cob.labelBinding(notInitGlobals);
            for (int b = 0; b < tmplBatches; b++) {
                cob.aload(0);
                cob.aload(1);
                cob.aload(2);
                cob.aload(3);
                cob.aload(4);
                cob.invokevirtual(thisClass, "dispatchInitialTemplate_batch_" + b, tmplBatchType);
                Label notMatched = cob.newLabel();
                cob.ifeq(notMatched);
                cob.return_();
                cob.labelBinding(notMatched);
            }

            // Not found in any batch
            cob.aload(3);
            cob.invokestatic(cdHelper, "throwInitialTemplateNotFound", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
            cob.return_();
        });
    }
}
