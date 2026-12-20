// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.fn.DecimalFormatResolver;
import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.Executable;
import de.lyca.dagny.runtime.transform.ExecutableFunction;
import de.lyca.dagny.runtime.transform.ExecutableKeyDefinition;
import de.lyca.dagny.runtime.transform.PackageLocator;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.transform.TransformRuntime;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Emits stylesheet metadata accessors, global variable initializer methods, and constructs
 * the runtime {@link Executable} and {@link TransformRuntime.ModeConfig} for compiled stylesheets.
 */
final class StylesheetMetadataBytecodeCompiler {

    private StylesheetMetadataBytecodeCompiler() {}

    static void emitGlobalVariableInitMethods(
            ClassBuilder clb,
            ClassDesc thisClass,
            MethodTypeDesc templateType,
            ClassDesc cdController,
            ClassDesc cdNodeStore,
            ClassDesc cdXmlSerializer,
            ClassDesc cdCharSequence,
            ClassDesc cdHelper,
            ClassDesc cdXPathNode,
            ClassDesc cdAvt,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            Map<ForEachInstruction, Integer> forEachIndexMap,
            Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap,
            Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            MethodTypeDesc analyzeStringType,
            Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap,
            CompilationContext ctx,
            ChunkManager chunkManager
    ) {
        for (int i = 0; i < stylesheet.globalVariables().size(); i++) {
            VariableInstruction gv = stylesheet.globalVariables().get(i);
            if (gv.select() == null) {
                boolean allText = gv.asType() == null && (gv.body() == null || gv.body().stream().allMatch(AstConstantBytecodeHelper::isTrulyStatic));
                if (!allText) {
                    final int gvIdx = i;
                    clb.withMethodBody("init_global_var_" + gvIdx, templateType, ClassFile.ACC_PUBLIC, cobVar -> {
                        constantPool.locationTable().enterMethod("init_global_var_" + gvIdx);
                        constantPool.locationTable().emit(cobVar, gv, stylesheet);
                        cobVar.invokestatic(cdHelper, "enterTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void));
                        if (gv.baseUri() != null) {
                            cobVar.loadConstant(gv.baseUri());
                            cobVar.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        }
                        InstructionBytecodeCompiler.emitInstructions(
                                cobVar, thisClass, gv.body(), cdController, cdNodeStore, cdXmlSerializer,
                                cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap,
                                analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                                stylesheet.defaultMode(), ctx, chunkManager
                        );
                        cobVar.loadConstant(gv.name());
                        cobVar.aload(4); // serializer in slot 4
                        XPathTypeBytecodeCompiler.emitLoadSequenceType(cobVar, gv.asType(), constantPool);
                        cobVar.invokestatic(cdHelper, "bindCapturedVariable",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdXmlSerializer, MethodDescriptors.CD_SEQUENCE_TYPE));
                        if (gv.baseUri() != null) {
                            cobVar.loadConstant(gv.baseUri());
                            cobVar.invokestatic(cdHelper, "popBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        }
                        cobVar.invokestatic(cdHelper, "exitTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void));
                        constantPool.locationTable().exitMethod();
                        cobVar.return_();
                    });
                }
            }
        }
    }

    static void emitMetadataAccessors(ClassBuilder clb, Stylesheet stylesheet, int execIdx) {
        // Synthesize boolean isModeStreamable(String mode)
        clb.withMethodBody("isModeStreamable", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String), ClassFile.ACC_PUBLIC, cob -> {
            List<String> streamableModes = new ArrayList<>();
            if (stylesheet.modes() != null) {
                for (ModeDeclaration md : stylesheet.modes()) {
                    if (md.streamable()) {
                        String mName = md.name();
                        if (mName == null || "#unnamed".equals(mName)) {
                            streamableModes.add("#default");
                        } else {
                            streamableModes.add(mName);
                        }
                    }
                }
            }
            if (streamableModes.isEmpty()) {
                cob.iconst_0();
                cob.ireturn();
                return;
            }
            for (String sm : streamableModes) {
                Label next = cob.newLabel();
                cob.loadConstant(sm);
                cob.aload(1); // mode
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(next);
                cob.iconst_1();
                cob.ireturn();
                cob.labelBinding(next);
            }
            cob.iconst_0();
            cob.ireturn();
        });

        ClassDesc cdWhitespaceFilter = ClassDesc.of("de.lyca.dagny.runtime.loader.WhitespaceFilter");
        ClassDesc cdExecutable = ClassDesc.of("de.lyca.dagny.runtime.transform.Executable");
        clb.withMethodBody("getWhitespaceFilter", MethodTypeDesc.of(cdWhitespaceFilter), ClassFile.ACC_PUBLIC, cob -> {
            AstConstantBytecodeHelper.emitLoadConstant(cob, execIdx, cdExecutable);
            cob.invokevirtual(cdExecutable, "getWhitespaceFilter", MethodTypeDesc.of(cdWhitespaceFilter));
            cob.areturn();
        });
        clb.withMethodBody("getExecutable", MethodTypeDesc.of(cdExecutable), ClassFile.ACC_PUBLIC, cob -> {
            AstConstantBytecodeHelper.emitLoadConstant(cob, execIdx, cdExecutable);
            cob.areturn();
        });
    }

    static Executable buildExecutable(Stylesheet stylesheet, NamePool namePool) {
        return buildExecutable(stylesheet, namePool, PackageLocator.EMPTY);
    }

    static Executable buildExecutable(Stylesheet stylesheet, NamePool namePool, PackageLocator packageLocator) {
        return buildExecutable(stylesheet, namePool, packageLocator, null);
    }

    static Executable buildExecutable(
            Stylesheet stylesheet,
            NamePool namePool,
            PackageLocator packageLocator,
            AuxBodyBytecodeCompiler.AuxBodyCollection precomputedAuxBodies
    ) {
        StaticContext staticContext = new StaticContext(
                stylesheet.baseUri(),
                stylesheet.defaultCollation(),
                null,
                null,
                stylesheet.namespaces(),
                stylesheet.isBackwardsCompatible()
        );
        List<de.lyca.dagny.runtime.transform.FunctionDefinition> functions;
        if (stylesheet.functions() != null && !stylesheet.functions().isEmpty()) {
            functions = new ArrayList<>(stylesheet.functions().size());
            for (int i = 0; i < stylesheet.functions().size(); i++) {
                FunctionDefinition fn = stylesheet.functions().get(i);
                functions.add(new ExecutableFunction(
                        i, fn.name(), fn.namespaceUri(), fn.arity(), fn.visibility(),
                        fn.declaredVisibility(), fn.cached(), fn.streamability(),
                        fn.parameterTypes(), fn.returnType()));
            }
        } else {
            functions = List.of();
        }
        AuxBodyBytecodeCompiler.AuxBodyCollection auxBodies = precomputedAuxBodies != null
                ? precomputedAuxBodies
                : AuxBodyBytecodeCompiler.collect(stylesheet);
        Map<StructuredQName, de.lyca.dagny.runtime.transform.KeyDefinition> keys = new LinkedHashMap<>();
        if (stylesheet.keys() != null) {
            int keyIdx = 0;
            for (var k : stylesheet.keys()) {
                int bodyIdx = auxBodies.keyBodyIndex(k);
                de.lyca.dagny.runtime.transform.KeyDefinition runtimeKey =
                        bodyIdx >= 0 ? new ExecutableKeyDefinition(bodyIdx, k) : k;
                keys.put(new StructuredQName("", String.valueOf(keyIdx++), k.name()), runtimeKey);
            }
        }
        Map<StructuredQName, de.lyca.dagny.runtime.transform.AccumulatorDefinition> accumulators = new LinkedHashMap<>();
        if (stylesheet.accumulators() != null) {
            int accIdx = 0;
            for (var a : stylesheet.accumulators()) {
                accumulators.put(new StructuredQName(a.qnameKey() != null ? a.qnameKey() : "", String.valueOf(accIdx++), a.name()), a);
            }
        }
        de.lyca.dagny.runtime.transform.RuleBook rules = mode -> {
            if (stylesheet.templates() == null) return List.of();
            List<de.lyca.dagny.runtime.transform.TemplateRule> list = new ArrayList<>();
            for (var t : stylesheet.templates()) {
                if (Objects.equals(t.mode(), mode) || ("#default".equals(mode) && t.mode() == null)) {
                    list.add(t);
                }
            }
            return list;
        };
        WhitespaceFilter whitespaceFilter = stylesheet.createWhitespaceFilter();
        List<de.lyca.dagny.runtime.transform.AttributeSetDefinition> attributeSets =
                stylesheet.attributeSets() != null ? new ArrayList<>(stylesheet.attributeSets()) : List.of();
        DynamicContextRegistrar.DynamicContexts dynamicContexts = DynamicContextRegistrar.collectDynamicContexts(stylesheet);
        TransformRuntime.ModeConfig modeConfig = buildModeConfig(stylesheet);
        Map<String, Integer> functionIndices = Executable.buildFunctionIndices(functions);

        DecimalFormatResolver decimalFormatResolver = name -> {
            Controller ctrl = Controller.current();
            Stylesheet currentSs = (ctrl != null && ctrl.currentPackageStylesheet() instanceof Stylesheet pkgSs)
                    ? pkgSs
                    : stylesheet;
            var df = currentSs.findDecimalFormat(name, currentSs.namespaces());
            return df != null ? df.toSymbolsDefinition() : null;
        };

        Map<Integer, Object> templatePackages = new HashMap<>();
        if (stylesheet.templates() != null) {
            for (int i = 0; i < stylesheet.templates().size(); i++) {
                TemplateRule tr = stylesheet.templates().get(i);
                if (tr.declaringStylesheet() != null) {
                    templatePackages.put(i, tr.declaringStylesheet());
                }
            }
        }
        Map<Integer, Object> functionPackages = new HashMap<>();
        if (stylesheet.functions() != null) {
            for (int i = 0; i < stylesheet.functions().size(); i++) {
                FunctionDefinition fn = stylesheet.functions().get(i);
                if (fn.declaringStylesheet() != null) {
                    functionPackages.put(i, fn.declaringStylesheet());
                }
            }
        }

        Map<Object, List<de.lyca.dagny.runtime.transform.KeyDefinition>> packageKeys = new IdentityHashMap<>();
        Map<Object, List<de.lyca.dagny.runtime.transform.AccumulatorDefinition>> packageAccumulators = new IdentityHashMap<>();
        for (Stylesheet pkg : AuxBodyBytecodeCompiler.collectUsedPackageStylesheets(stylesheet)) {
            List<de.lyca.dagny.runtime.transform.KeyDefinition> pkgKeyList = new ArrayList<>();
            if (pkg.keys() != null) {
                for (var k : pkg.keys()) {
                    int bodyIdx = auxBodies.keyBodyIndex(k);
                    pkgKeyList.add(bodyIdx >= 0 ? new ExecutableKeyDefinition(bodyIdx, k) : k);
                }
            }
            packageKeys.put(pkg, List.copyOf(pkgKeyList));
            packageAccumulators.put(pkg, pkg.accumulators() != null ? List.copyOf(pkg.accumulators()) : List.of());
        }

        return new Executable(
                staticContext,
                functions,
                keys,
                accumulators,
                rules,
                whitespaceFilter,
                attributeSets,
                dynamicContexts.elementContexts(),
                dynamicContexts.attributeContexts(),
                modeConfig,
                stylesheet,
                functionIndices,
                decimalFormatResolver,
                namePool,
                templatePackages,
                functionPackages,
                stylesheet.stylesheetStore(),
                packageKeys,
                packageAccumulators,
                CompilerRuntimeBridge.SERVICES,
                packageLocator != null ? packageLocator : PackageLocator.EMPTY
        );
    }

    private static TransformRuntime.ModeConfig buildModeConfig(Stylesheet stylesheet) {
        if (stylesheet.modes() == null) {
            return new TransformRuntime.ModeConfig(new String[0], new String[0], new String[0], stylesheet.isBackwardsCompatible());
        }
        List<String> names = stylesheet.modes().stream().map(ModeDeclaration::name).toList();
        List<String> onNoMatches = stylesheet.modes().stream().map(ModeDeclaration::onNoMatch).toList();
        List<String> onMultipleMatches = stylesheet.modes().stream().map(ModeDeclaration::onMultipleMatch).toList();
        List<String> typeds = stylesheet.modes().stream().map(m -> m.typed() != null ? m.typed() : "unspecified").toList();
        List<String> useAccumulators = stylesheet.modes().stream().map(m -> m.useAccumulators() != null ? String.join(" ", m.useAccumulators()) : "").toList();

        Map<String, Set<String>> modeAccs = new HashMap<>();
        Set<String> typedModes = new HashSet<>();
        for (int i = 0; i < names.size(); i++) {
            String mName = names.get(i);
            String norm = (mName == null || mName.isEmpty() || "#unnamed".equals(mName)) ? "#default" : mName;
            if (i < typeds.size()) {
                String t = typeds.get(i);
                if ("yes".equals(t) || "true".equals(t) || "1".equals(t) || "strict".equals(t) || "lax".equals(t)) {
                    typedModes.add(norm);
                }
            }
            if (i < useAccumulators.size()) {
                String raw = useAccumulators.get(i);
                if (raw != null && !raw.trim().isEmpty()) {
                    Set<String> accNames = new HashSet<>();
                    for (String token : raw.trim().split("\\s+")) {
                        if (!token.isEmpty()) accNames.add(token);
                    }
                    modeAccs.put(norm, accNames);
                }
            }
        }
        return new TransformRuntime.ModeConfig(
                names.toArray(String[]::new),
                onNoMatches.toArray(String[]::new),
                onMultipleMatches.toArray(String[]::new),
                stylesheet.isBackwardsCompatible(),
                modeAccs,
                typedModes
        );
    }
}
