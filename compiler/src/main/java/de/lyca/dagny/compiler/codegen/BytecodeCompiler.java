// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.RuleBook;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.transform.CompiledBodyIndexTable;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Executable;
import de.lyca.dagny.runtime.transform.PackageLocator;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bytecode compiler synthesizing native JVM classes for XSLT stylesheets using the Java 25 Class-File API (JEP 484).
 */
public final class BytecodeCompiler {

    private static final AtomicLong CLASS_COUNTER = new AtomicLong(1);
    private static final XPathNode WILDCARD_CHILDREN_AST = XPathParser.parse("?*");
    private static final XPathNode ATTRIBUTE_AST = XPathParser.parse("@*");
    private final NamePool namePool;

    public BytecodeCompiler() {
        this(NamePool.getDefault().createChildPool());
    }

    public BytecodeCompiler(NamePool namePool) {
        this.namePool = namePool != null ? namePool : NamePool.getDefault().createChildPool();
    }

    public NamePool getNamePool() {
        return namePool;
    }

    public CompiledStylesheet compile(Stylesheet stylesheet) {
        StylesheetConstantPool constantPool = new StylesheetConstantPool();
        return compile(stylesheet, constantPool);
    }

    public CompiledStylesheet compile(Stylesheet stylesheet, StylesheetConstantPool constantPool) {
        return compile(stylesheet, constantPool, this.namePool.createChildPool());
    }

    public CompiledStylesheet compile(Stylesheet stylesheet, NamePool compilePool) {
        return compile(stylesheet, new StylesheetConstantPool(), compilePool);
    }

    public CompiledStylesheet compile(Stylesheet stylesheet, NamePool compilePool, PackageLocator packageLocator) {
        return compile(stylesheet, new StylesheetConstantPool(), compilePool, packageLocator);
    }

    public CompiledStylesheet compile(Stylesheet stylesheet, StylesheetConstantPool constantPool, NamePool compilePool) {
        return compile(stylesheet, constantPool, compilePool, PackageLocator.EMPTY);
    }

    public CompiledStylesheet compile(Stylesheet stylesheet, StylesheetConstantPool constantPool, NamePool compilePool, PackageLocator packageLocator) {
        NamePool targetPool = compilePool != null ? compilePool : this.namePool.createChildPool();
        String className = "de.lyca.dagny.runtime.transform.GeneratedStylesheet_" + CLASS_COUNTER.getAndIncrement();
        AuxBodyBytecodeCompiler.AuxBodyCollection auxBodies = AuxBodyBytecodeCompiler.collect(stylesheet);
        Executable executable = StylesheetMetadataBytecodeCompiler.buildExecutable(stylesheet, targetPool, packageLocator, auxBodies);
        int execIdx = constantPool.registerObject(executable);
        try {
            byte[] bytes = generateClassBytes(stylesheet, className, constantPool, executable, execIdx, targetPool, auxBodies);
            List<Object> constants = constantPool.build();
            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(CompiledStylesheet.class, MethodHandles.lookup())
                    .defineHiddenClassWithClassData(bytes, constants, true, MethodHandles.Lookup.ClassOption.NESTMATE);
            Class<?> clazz = lookup.lookupClass();
            Constructor<?> constructor = clazz.getDeclaredConstructor();
            CompiledStylesheet compiled = (CompiledStylesheet) constructor.newInstance();
            executable.bindCompiledStylesheet(compiled);
            if (targetPool != NamePool.getDefault() && !targetPool.isFrozen()) {
                targetPool.freeze();
            }
            return compiled;
        } catch (Throwable e) {
            if (e instanceof RuntimeException re) throw re;
            throw new IllegalStateException("Failed to instantiate compiled stylesheet: " + className, e);
        }
    }

    static boolean isStreamableExpr(XPathNode ast) {
        return AstConstantBytecodeHelper.isStreamableExpr(ast);
    }

    public byte[] generateClassBytes(Stylesheet stylesheet, String className) {
        return generateClassBytes(stylesheet, className, new StylesheetConstantPool());
    }

    public byte[] generateClassBytes(Stylesheet stylesheet, String className, StylesheetConstantPool constantPool) {
        Executable exec = buildExecutable(stylesheet, this.namePool);
        int execIdx = constantPool.registerObject(exec);
        return generateClassBytes(stylesheet, className, constantPool, exec, execIdx);
    }

    public byte[] generateClassBytes(Stylesheet stylesheet, String className, StylesheetConstantPool constantPool, Executable executable, int execIdx) {
        NamePool pool = executable != null && executable.namePool() != null ? executable.namePool() : this.namePool;
        return generateClassBytes(stylesheet, className, constantPool, executable, execIdx, pool);
    }

    public byte[] generateClassBytes(Stylesheet stylesheet, String className, StylesheetConstantPool constantPool, Executable executable, int execIdx, NamePool compilationNamePool) {
        return generateClassBytes(stylesheet, className, constantPool, executable, execIdx, compilationNamePool, null);
    }

    private byte[] generateClassBytes(
            Stylesheet stylesheet,
            String className,
            StylesheetConstantPool constantPool,
            Executable executable,
            int execIdx,
            NamePool compilationNamePool,
            AuxBodyBytecodeCompiler.AuxBodyCollection precomputedAuxBodies
    ) {
        ClassDesc thisClass = ClassDesc.of(className);
        ClassDesc superClass = ConstantDescs.CD_Object;
        ClassDesc compiledStylesheetInterface = MethodDescriptors.CD_COMPILED_STYLESHEET;

        ClassDesc cdController = MethodDescriptors.CD_CONTROLLER;
        ClassDesc cdExecutionEntry = MethodDescriptors.CD_EXECUTION_ENTRY;
        ClassDesc cdNodeStore = MethodDescriptors.CD_NODE_STORE;
        ClassDesc cdXmlSerializer = MethodDescriptors.CD_XML_SERIALIZER;
        ClassDesc cdCharSequence = CodegenPoolCache.CD_CHAR_SEQUENCE;
        ClassDesc cdHelper = MethodDescriptors.CD_TRANSFORM_RUNTIME;
        ClassDesc cdXPathNode = ConstantDescs.CD_Object;
        ClassDesc cdAvt = ConstantDescs.CD_Object;
        ClassDesc cdStreamingDispatcher = MethodDescriptors.CD_STREAMING_DISPATCHER;
        ClassDesc cdCompiledStylesheet = MethodDescriptors.CD_COMPILED_STYLESHEET;
        constantPool.locationTable().reset(stylesheet.baseUri());
        ChunkManager chunkManager = new ChunkManager(constantPool.locationTable());
        constantPool.setNamePool(compilationNamePool != null ? compilationNamePool : this.namePool);
        constantPool.enableCompiledFunctions(thisClass, stylesheet.functions(), stylesheet.namespaces());
        constantPool.enableInlineFunctions(thisClass);

        MethodTypeDesc templateType = MethodDescriptors.MTD_TEMPLATE;
        MethodTypeDesc applyTemplatesType = MethodDescriptors.MTD_APPLY_TEMPLATES;
        MethodTypeDesc transformPrimaryType = MethodDescriptors.MTD_TRANSFORM_PRIMARY;
        MethodTypeDesc applyTemplatesSelectType = MethodDescriptors.MTD_APPLY_TEMPLATES_SELECT;
        MethodTypeDesc applyTemplatesSelectAndSortType = MethodDescriptors.MTD_APPLY_TEMPLATES_SELECT_AND_SORT;
        MethodTypeDesc forEachType = MethodDescriptors.MTD_FOR_EACH;
        MethodTypeDesc analyzeStringType = MethodDescriptors.MTD_ANALYZE_STRING;
        MethodTypeDesc applyTemplatesSelectWithoutCtrlType = MethodDescriptors.MTD_APPLY_TEMPLATES_SELECT_NO_CTRL;
        MethodTypeDesc applyTemplatesSelectAndSortWithoutCtrlType = MethodDescriptors.MTD_APPLY_TEMPLATES_SELECT_AND_SORT_NO_CTRL;
        MethodTypeDesc applyTemplatesWithoutCtrlType = MethodDescriptors.MTD_APPLY_TEMPLATES_NO_CTRL;
        ClassDesc cdDocumentRuntime = MethodDescriptors.CD_DOCUMENT_RUNTIME;
        ClassDesc cdStreamingSourceRuntime = MethodDescriptors.CD_STREAMING_SOURCE_RUNTIME;
        ClassDesc cdStaxStreamCursor = MethodDescriptors.CD_STAX_STREAM_CURSOR;
        ClassDesc cdStreamContext = MethodDescriptors.CD_STREAM_CONTEXT;

        AuxBodyBytecodeCompiler.AuxBodyCollection auxBodies = precomputedAuxBodies != null
                ? precomputedAuxBodies
                : AuxBodyBytecodeCompiler.collect(stylesheet);
        constantPool.setSortBodyIndices(auxBodies.sortIndices());

        List<List<XsltInstruction>> allInstructionBodies = collectAllInstructionBodies(stylesheet, auxBodies);
        AuxExprPatternBytecodeCompiler.AuxCollection auxExprPatterns =
                AuxExprPatternBytecodeCompiler.collect(stylesheet, allInstructionBodies);
        constantPool.setAuxExprPatterns(auxExprPatterns);
        CompiledBodyIndexTable unifiedIndexTable = new CompiledBodyIndexTable(
                auxBodies.allKeyed(), auxExprPatterns.xpathIndices(),
                auxExprPatterns.runtimePatternIndices(), auxExprPatterns.avtIndices());
        constantPool.setUnifiedIndexTable(unifiedIndexTable);

        AstConstantBytecodeHelper.FlowInstructionCollections flows =
                AstConstantBytecodeHelper.collectFlowInstructions(allInstructionBodies);
        List<ForEachInstruction> forEachList = flows.forEachList();
        Map<ForEachInstruction, Integer> forEachIndexMap = flows.forEachIndexMap();
        List<ForEachGroupInstruction> forEachGroupList = flows.forEachGroupList();
        Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap = flows.forEachGroupIndexMap();
        List<IterateInstruction> iterateList = flows.iterateList();
        Map<IterateInstruction, Integer> iterateIndexMap = flows.iterateIndexMap();
        List<AnalyzeStringInstruction> analyzeStringList = flows.analyzeStringList();
        Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap = flows.analyzeStringIndexMap();
        List<SourceDocumentInstruction> sourceDocumentList = flows.sourceDocumentList();
        Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap = flows.sourceDocumentIndexMap();
        List<MergeInstruction> mergeList = flows.mergeList();
        CompilationContext ctx = new CompilationContext();
        for (int i = 0; i < mergeList.size(); i++) {
            ctx.putMergeIndex(mergeList.get(i), i);
        }

        Map<String, String> namedTemplateMethodMap = new HashMap<>();
        Map<String, String> namedTemplateVisibilityMap = new HashMap<>();
        collectNamedTemplates(stylesheet, namedTemplateMethodMap, namedTemplateVisibilityMap);

        List<PrioritizedRule> sortedRules = sortMatchRules(stylesheet);
        Map<Integer, Integer> originalIndexToRank = HashMap.newHashMap(sortedRules.size());
        for (int rank = 0; rank < sortedRules.size(); rank++) {
            originalIndexToRank.put(sortedRules.get(rank).originalIndex(), rank);
        }

        NamePool rulePool = compilationNamePool != null ? compilationNamePool : this.namePool;
        RuleBook ruleBook = RuleBook.fromStylesheet(stylesheet, rulePool);
        boolean hasFailMode = stylesheet.modes().isEmpty() || stylesheet.modes().stream().anyMatch(m -> !"use-last".equals(m.onMultipleMatch()));

        return ClassFile.of().build(thisClass, clb -> {
            CodegenPoolCache poolCache = new CodegenPoolCache(clb.constantPool(), thisClass);
            constantPool.setPoolCache(poolCache);
            try {
            clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
            clb.withSuperclass(superClass);
            clb.withInterfaceSymbols(compiledStylesheetInterface);
            String baseUri = stylesheet.baseUri();
            if (baseUri != null && !baseUri.isEmpty()) {
                int slash = Math.max(baseUri.lastIndexOf(47), baseUri.lastIndexOf(92));
                String sourceFileName = slash >= 0 ? baseUri.substring(slash + 1) : baseUri;
                if (!sourceFileName.isEmpty()) {
                    clb.with(java.lang.classfile.attribute.SourceFileAttribute.of(clb.constantPool().utf8Entry(sourceFileName)));
                }
            }

            clb.withMethodBody(ConstantDescs.INIT_NAME, ConstantDescs.MTD_void, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.invokespecial(superClass, ConstantDescs.INIT_NAME, ConstantDescs.MTD_void);
                cob.return_();
            });

            TemplateBodyBytecodeCompiler.emitTemplateMethods(
                    clb, thisClass, className, templateType, cdController, cdNodeStore, cdXmlSerializer,
                    cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, originalIndexToRank,
                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap,
                    analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, ctx, chunkManager
            );

            FunctionBytecodeCompiler.emitFunctionMethods(
                    clb, thisClass, cdCharSequence, cdHelper, cdXPathNode, cdAvt,
                    constantPool, stylesheet,
                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                    sourceDocumentIndexMap, namedTemplateMethodMap, ctx, chunkManager
            );

            AuxBodyBytecodeCompiler.emitAuxBodyMethods(
                    clb, thisClass, cdCharSequence, cdHelper, cdXPathNode, cdAvt,
                    constantPool, stylesheet, auxBodies, unifiedIndexTable,
                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                    sourceDocumentIndexMap, namedTemplateMethodMap, ctx, chunkManager
            );

            AuxExprPatternBytecodeCompiler.emitAuxExprAndPatternMethods(
                    clb, thisClass, constantPool, unifiedIndexTable, auxExprPatterns
            );

            FlowInstructionCompiler.emitFlowMethods(
                    clb, thisClass, templateType, forEachType, analyzeStringType,
                    cdStreamingDispatcher, cdCompiledStylesheet, cdController, cdNodeStore, cdXmlSerializer,
                    cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                    forEachList, forEachGroupList, iterateList, analyzeStringList, mergeList,
                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap,
                    sourceDocumentIndexMap, namedTemplateMethodMap, ctx, chunkManager
            );

            SourceDocumentInstructionCompiler.emitSourceDocumentMethods(
                    clb, thisClass, templateType, sourceDocumentList,
                    cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt,
                    cdDocumentRuntime, cdStreamingSourceRuntime, cdStaxStreamCursor, cdStreamContext,
                    constantPool, stylesheet,
                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                    sourceDocumentIndexMap, namedTemplateMethodMap, ctx, chunkManager
            );

            StylesheetMetadataBytecodeCompiler.emitGlobalVariableInitMethods(
                    clb, thisClass, templateType, cdController, cdNodeStore, cdXmlSerializer,
                    cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap,
                    analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, ctx, chunkManager
            );

            TemplateBodyBytecodeCompiler.emitApplyTemplatesWithSelect(
                    clb, thisClass, applyTemplatesSelectType, applyTemplatesSelectWithoutCtrlType, applyTemplatesType,
                    cdStreamingDispatcher, cdCompiledStylesheet, cdController, cdNodeStore, cdXPathNode, cdHelper
            );

            TemplateDispatchCompiler.emitTemplateDispatchMethods(
                    clb, thisClass,
                    applyTemplatesSelectType, applyTemplatesSelectWithoutCtrlType,
                    applyTemplatesSelectAndSortType, applyTemplatesSelectAndSortWithoutCtrlType,
                    applyTemplatesType, applyTemplatesWithoutCtrlType, templateType,
                    cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    ruleBook, stylesheet, className, hasFailMode, constantPool, sortedRules, WILDCARD_CHILDREN_AST, ATTRIBUTE_AST
            );
            TransformMethodCompiler.compileTransformMethods(
                    clb, thisClass, stylesheet, className, cdController, cdNodeStore, cdXmlSerializer,
                    cdHelper, cdXPathNode, compiledStylesheetInterface, constantPool, execIdx,
                    namedTemplateMethodMap, namedTemplateVisibilityMap, templateType, applyTemplatesType,
                    cdExecutionEntry, transformPrimaryType
            );

            StylesheetMetadataBytecodeCompiler.emitMetadataAccessors(clb, stylesheet, execIdx);

            TemplateBodyBytecodeCompiler.emitBodyDispatchers(
                    clb, thisClass, templateType, cdController, cdNodeStore, cdXmlSerializer,
                    forEachList, iterateList, stylesheet, constantPool
            );

            FunctionBytecodeCompiler.emitInvokeFunctionMethod(clb, thisClass, stylesheet);

            int processedInline = 0;
            int processedXPathChunks = 0;
            while (chunkManager.hasPendingChunks()
                    || processedInline < constantPool.inlineFunctionCount()
                    || processedXPathChunks < constantPool.xpathChunkCount()) {
                while (chunkManager.hasPendingChunks()) {
                    ChunkManager.ChunkMethod chunk = chunkManager.pollNextChunk();
                    MethodTypeDesc methodType = chunk.methodType() != null ? chunk.methodType() : templateType;
                    clb.withMethodBody(chunk.name(), methodType, ClassFile.ACC_PRIVATE, cob -> {
                        constantPool.locationTable().enterMethod(chunk.name());
                        if (chunk.triggerLocation() != null) {
                            constantPool.locationTable().emitLocation(cob, chunk.triggerLocation());
                        }
                        if (chunk.emitter() != null) {
                            chunk.emitter().emit(cob);
                        } else {
                            InstructionBytecodeCompiler.emitInstructions(
                                    cob, thisClass, chunk.instructions(), cdController, cdNodeStore, cdXmlSerializer,
                                    cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap,
                                    analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                                    stylesheet.defaultMode(), ctx, chunkManager
                            );
                        }
                        constantPool.locationTable().exitMethod();
                        if (chunk.methodType() == null) {
                            cob.return_();
                        }
                    });
                }
                processedInline = FunctionBytecodeCompiler.emitPendingInlineFunctions(clb, constantPool, processedInline);
                processedXPathChunks = FunctionBytecodeCompiler.emitPendingXPathChunks(clb, constantPool, processedXPathChunks);
            }

            FunctionBytecodeCompiler.emitInvokeInlineFunctionMethod(clb, thisClass, constantPool);
            if (constantPool.locationTable().needsTable()) {
                constantPool.locationTable().emitLocationTableMethod(clb);
            }
            } finally {
                constantPool.setPoolCache(null);
            }
        });
    }

    private static List<List<XsltInstruction>> collectAllInstructionBodies(Stylesheet stylesheet, AuxBodyBytecodeCompiler.AuxBodyCollection auxBodies) {
        List<List<XsltInstruction>> allInstructionBodies = new ArrayList<>();
        for (TemplateRule rule : stylesheet.templates()) {
            if (rule.body() != null) allInstructionBodies.add(rule.body());
        }
        for (VariableInstruction gv : stylesheet.globalVariables()) {
            if (gv.body() != null) allInstructionBodies.add(gv.body());
        }
        for (FunctionDefinition fn : stylesheet.functions()) {
            if (fn.body() != null) allInstructionBodies.add(fn.body());
        }
        allInstructionBodies.addAll(auxBodies.bodies());
        return allInstructionBodies;
    }

    private static void collectNamedTemplates(Stylesheet stylesheet, Map<String, String> namedTemplateMethodMap, Map<String, String> namedTemplateVisibilityMap) {
        Map<String, Integer> namedTemplatePrecedenceMap = new HashMap<>();
        for (int i = 0; i < stylesheet.templates().size(); i++) {
            TemplateRule rule = stylesheet.templates().get(i);
            if (rule.name() != null && !rule.name().isEmpty()) {
                int prec = rule.importPrecedence();
                Integer prevPrec = namedTemplatePrecedenceMap.get(rule.name());
                if (prevPrec == null || prec > prevPrec || (prec == prevPrec && !"private".equals(rule.visibility()))) {
                    namedTemplateMethodMap.put(rule.name(), "template_" + i);
                    namedTemplatePrecedenceMap.put(rule.name(), prec);
                    String vis = rule.visibility();
                    if (vis == null && stylesheet.isPackage()) {
                        boolean isUnnamedPkgMatchTemplate = (stylesheet.packageName() == null || stylesheet.packageName().isEmpty())
                                && rule.matchPattern() != null && !rule.matchPattern().isEmpty();
                        vis = isUnnamedPkgMatchTemplate ? "public" : "private";
                    }
                    namedTemplateVisibilityMap.put(rule.name(), vis);
                    if (rule.name().equals("Q{http://www.w3.org/1999/XSL/Transform}initial-template")) {
                        namedTemplateMethodMap.put("xsl:initial-template", "template_" + i);
                        namedTemplateVisibilityMap.put("xsl:initial-template", vis);
                    }
                    if (rule.name().startsWith("Q{") && rule.name().contains("}")) {
                        String local = rule.name().substring(rule.name().indexOf('}') + 1);
                        namedTemplateMethodMap.put(local, "template_" + i);
                        namedTemplateVisibilityMap.put(local, vis);
                    }
                }
            }
        }
    }

    private static List<PrioritizedRule> sortMatchRules(Stylesheet stylesheet) {
        List<PrioritizedRule> sortedRules = new ArrayList<>();
        for (int i = 0; i < stylesheet.templates().size(); i++) {
            TemplateRule r = stylesheet.templates().get(i);
            if (r.matchPattern() != null) {
                sortedRules.add(new PrioritizedRule(r, i, i));
            }
        }
        sortedRules.sort(Comparator
                .<PrioritizedRule>comparingInt(r -> r.rule().importPrecedence())
                .thenComparingDouble(r -> r.rule().priority())
                .thenComparingInt(PrioritizedRule::declarationOrder)
                .reversed());
        return sortedRules;
    }

    static void emitStringArray(CodeBuilder cob, List<String> list) {
        AstConstantBytecodeHelper.emitStringArray(cob, list);
    }

    static void emitNullableStringArray(CodeBuilder cob, List<String> list) {
        AstConstantBytecodeHelper.emitNullableStringArray(cob, list);
    }

    public static void emitLoadConstant(CodeBuilder cob, int index, ClassDesc targetType) {
        AstConstantBytecodeHelper.emitLoadConstant(cob, index, targetType);
    }

    static XPathNode resolveAst(XPathNode ast, String expr, Stylesheet stylesheet) {
        return AstConstantBytecodeHelper.resolveAst(ast, expr, null, Map.of(), stylesheet);
    }

    static XPathNode resolveAst(XPathNode ast, String expr, String defaultNamespace, Map<String, String> localNamespaces, Stylesheet stylesheet) {
        return AstConstantBytecodeHelper.resolveAst(ast, expr, defaultNamespace, localNamespaces, stylesheet);
    }

    static XPathNode resolvePatternAst(XPathNode ast, String pattern, String defaultNamespace, Stylesheet stylesheet) {
        return AstConstantBytecodeHelper.resolvePatternAst(ast, pattern, defaultNamespace, Map.of(), stylesheet);
    }

    static XPathNode resolvePatternAst(XPathNode ast, String pattern, String defaultNamespace, Map<String, String> localNamespaces, Stylesheet stylesheet) {
        return AstConstantBytecodeHelper.resolvePatternAst(ast, pattern, defaultNamespace, localNamespaces, stylesheet);
    }

    static void emitPatternNode(CodeBuilder cob, StylesheetConstantPool pool, XPathNode pattern, ClassDesc cdXPathNode) {
        AstConstantBytecodeHelper.emitPatternNode(cob, pool, pattern, cdXPathNode);
    }

    static void emitXPathNode(CodeBuilder cob, StylesheetConstantPool pool, XPathNode ast, ClassDesc cdXPathNode) {
        AstConstantBytecodeHelper.emitXPathNode(cob, pool, ast, cdXPathNode);
    }

    static void emitXPathNodeArray(CodeBuilder cob, StylesheetConstantPool pool, XPathNode[] asts, ClassDesc cdXPathNode) {
        AstConstantBytecodeHelper.emitXPathNodeArray(cob, pool, asts, cdXPathNode);
    }

    static void emitSortSelectArray(CodeBuilder cob, StylesheetConstantPool pool, List<SortInstruction> sorts, Stylesheet stylesheet, ClassDesc cdXPathNode) {
        AstConstantBytecodeHelper.emitSortSelectArray(cob, pool, sorts, stylesheet, cdXPathNode);
    }

    void emitInstructions(CodeBuilder cob, ClassDesc thisClass, List<XsltInstruction> instructions,
                          ClassDesc cdController, ClassDesc cdNodeStore, ClassDesc cdXmlSerializer,
                          ClassDesc cdCharSequence, ClassDesc cdHelper, ClassDesc cdXPathNode,
                          ClassDesc cdAvt, StylesheetConstantPool constantPool, Stylesheet stylesheet,
                          Map<ForEachInstruction, Integer> forEachIndexMap,
                          Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
                          Map<IterateInstruction, Integer> iterateIndexMap,
                          Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
                          MethodTypeDesc analyzeStringType,
                          Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
                          Map<String, String> namedTemplateMethodMap,
                          String defaultMode,
                          CompilationContext ctx,
                          ChunkManager chunkManager) {
        InstructionBytecodeCompiler.emitInstructions(cob, thisClass, instructions, cdController, cdNodeStore,
                cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, ctx.mergeIndexMap(),
                chunkManager);
    }

    static boolean isTrulyStatic(XsltInstruction inst) {
        return AstConstantBytecodeHelper.isTrulyStatic(inst);
    }

    static List<VariableInstruction> sortGlobalVariables(List<VariableInstruction> vars) {
        return GlobalVariableDependencySorter.sort(vars, Map.of());
    }

    static List<VariableInstruction> sortGlobalVariables(List<VariableInstruction> vars, Map<String, String> stylesheetNamespaces) {
        return GlobalVariableDependencySorter.sort(vars, stylesheetNamespaces);
    }

    static List<VariableInstruction> sortGlobalVariables(List<VariableInstruction> vars, List<FunctionDefinition> functions, Map<String, String> stylesheetNamespaces) {
        return GlobalVariableDependencySorter.sort(vars, functions, stylesheetNamespaces);
    }

    static List<VariableInstruction> sortGlobalVariables(
            List<VariableInstruction> vars,
            List<FunctionDefinition> functions,
            List<TemplateRule> templates,
            List<AttributeSetDefinition> attributeSets,
            Map<String, String> stylesheetNamespaces
    ) {
        return GlobalVariableDependencySorter.sort(vars, functions, templates, attributeSets, stylesheetNamespaces);
    }

    public static Executable buildExecutable(Stylesheet stylesheet) {
        return StylesheetMetadataBytecodeCompiler.buildExecutable(stylesheet, null);
    }

    public static Executable buildExecutable(Stylesheet stylesheet, NamePool namePool) {
        return StylesheetMetadataBytecodeCompiler.buildExecutable(stylesheet, namePool);
    }

    public static Executable buildExecutable(Stylesheet stylesheet, NamePool namePool, PackageLocator packageLocator) {
        return StylesheetMetadataBytecodeCompiler.buildExecutable(stylesheet, namePool, packageLocator);
    }
}
