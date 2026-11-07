package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.runtime.transform.Executable;
import de.lyca.dagny.runtime.fn.DecimalFormatResolver;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import java.util.Set;
import java.util.HashSet;

import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.compiler.xslt.eval.AstInstructionEvaluator;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;


import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;

import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.compiler.xpath.analyzer.ConstantFolder;
import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;

import java.lang.classfile.instruction.SwitchCase;
import de.lyca.dagny.compiler.xslt.dispatch.Int2ObjectMap;
import de.lyca.dagny.compiler.xslt.dispatch.ModeRuleSet;
import de.lyca.dagny.compiler.xslt.dispatch.RuleBook;
import de.lyca.dagny.compiler.xslt.dispatch.RuleChain;
import de.lyca.dagny.compiler.xslt.dispatch.RuleEntry;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.lang.classfile.ClassFile;
import java.lang.classfile.TypeKind;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DynamicConstantDesc;
import java.lang.invoke.MethodHandles;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Bytecode compiler synthesizing native JVM classes for XSLT stylesheets using the Java 25 Class-File API (JEP 484).
 */
public final class BytecodeCompiler {

    static {
        CompilerRuntimeBridge.initialize();
    }

    private static final AtomicLong CLASS_COUNTER = new AtomicLong(1);
    private final ThreadLocal<Map<MergeInstruction, Integer>> currentMergeIndexMap = ThreadLocal.withInitial(IdentityHashMap::new);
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
        TextNodeCompiler.stripWhitespace(stylesheet);
        String className = "de.lyca.dagny.runtime.transform.GeneratedStylesheet_" + CLASS_COUNTER.getAndIncrement();
        Executable executable = buildExecutable(stylesheet, this.namePool);
        int execIdx = constantPool.registerObject(executable);
        try {
            byte[] bytes = generateClassBytes(stylesheet, className, constantPool, executable, execIdx);
            List<Object> constants = constantPool.build();
            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(CompiledStylesheet.class, MethodHandles.lookup())
                    .defineHiddenClassWithClassData(bytes, constants, true, MethodHandles.Lookup.ClassOption.NESTMATE);
            Class<?> clazz = lookup.lookupClass();
            Constructor<?> constructor = clazz.getDeclaredConstructor();
            return (CompiledStylesheet) constructor.newInstance();
        } catch (Throwable e) {
            if (e instanceof RuntimeException re) throw re;
            throw new IllegalStateException("Failed to instantiate compiled stylesheet: " + className, e);
        }
    }

    
        static boolean isStreamableExpr(XPathNode ast) {
        if (ast == null) return true;
        if (ast instanceof WildcardExpr || ast instanceof StepExpr) return true;
        if (ast instanceof ContextItemExpr) return true;
        if (ast instanceof FilterExpr filter) {
            return isStreamableExpr(filter.expr());
        }
        if (ast instanceof PathExpr path) {
            return path.initialExpr() == null || path.initialExpr() instanceof ContextItemExpr;
        }
        if (ast instanceof FunctionCallExpr fn) {
            if ("outermost".equals(fn.localName()) || "snapshot".equals(fn.localName()) || "copy-of".equals(fn.localName())) {
                return fn.arguments().size() == 1 && isStreamableExpr(fn.arguments().get(0));
            }
            return false;
        }
        if (ast instanceof SimpleMapExpr map) {
            return isStreamableExpr(map.left());
        }
        if (ast instanceof SequenceConstructorExpr seq) {
            return seq.items().stream().anyMatch(BytecodeCompiler::isStreamableExpr);
        }
        return false;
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
        TextNodeCompiler.stripWhitespace(stylesheet);
        ClassDesc thisClass = ClassDesc.of(className);
        ClassDesc superClass = ConstantDescs.CD_Object;
        ClassDesc compiledStylesheetInterface = ClassDesc.of("de.lyca.dagny.runtime.transform.CompiledStylesheet");

        ClassDesc cdController = ClassDesc.of("de.lyca.dagny.runtime.transform.Controller");
        ClassDesc cdNodeStore = ClassDesc.of("de.lyca.dagny.runtime.nodestore.NodeStore");
        ClassDesc cdXmlSerializer = ClassDesc.of("de.lyca.dagny.runtime.serializer.XmlSerializer");
        ClassDesc cdCharSequence = ClassDesc.of("java.lang.CharSequence");
        ClassDesc cdHelper = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformRuntime");
        ClassDesc cdXPathNode = ConstantDescs.CD_Object;
        ClassDesc cdAvt = ConstantDescs.CD_Object;
        ClassDesc cdStreamingDispatcher = ClassDesc.of("de.lyca.dagny.runtime.streaming.StreamingTemplateDispatcher");
        ClassDesc cdCompiledStylesheet = ClassDesc.of("de.lyca.dagny.runtime.transform.CompiledStylesheet");
        XPathNode wildcardChildrenAst = XPathParser.parse("?*");
        XPathNode attributeAst = XPathParser.parse("@*");
        ChunkManager chunkManager = new ChunkManager();

        MethodTypeDesc templateType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer);
        MethodTypeDesc applyTemplatesType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer);
        MethodTypeDesc transformType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, cdXmlSerializer);
        MethodTypeDesc transformWithModeType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_String, cdXmlSerializer);
        MethodTypeDesc transformWithModeAndTemplateType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXmlSerializer);
        MethodTypeDesc transformControllerType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, cdXmlSerializer);
        MethodTypeDesc transformControllerWithModeType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_String, cdXmlSerializer);
        MethodTypeDesc transformControllerWithModeAndTemplateType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXmlSerializer);
        MethodTypeDesc applyTemplatesSelectType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, cdXPathNode, ConstantDescs.CD_String, cdXmlSerializer
        );
        MethodTypeDesc applyTemplatesSelectAndSortType = MethodTypeDesc.of(
                ConstantDescs.CD_void,
                cdController,
                cdNodeStore,
                ConstantDescs.CD_int,
                cdXPathNode,
                cdXPathNode.arrayType(),
                ConstantDescs.CD_String.arrayType(),
                ConstantDescs.CD_String.arrayType(),
                ConstantDescs.CD_String.arrayType(),
                ConstantDescs.CD_String.arrayType(),
                ConstantDescs.CD_String.arrayType(),
                ConstantDescs.CD_String,
                ConstantDescs.CD_String,
                cdXmlSerializer
        );
        MethodTypeDesc forEachType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, cdXPathNode, cdXmlSerializer
        );

        MethodTypeDesc analyzeStringType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, cdXPathNode, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXmlSerializer
        );
        ClassDesc cdSegment = ClassDesc.of("de.lyca.dagny.runtime.grouping.AnalyzeStringSegment");
        ClassDesc cdGroupState = ClassDesc.of("de.lyca.dagny.runtime.grouping.GroupExecutionState");
        ClassDesc cdGroupingRuntime = ClassDesc.of("de.lyca.dagny.runtime.grouping.GroupingRuntime");
        ClassDesc cdIterateExecutionState = ClassDesc.of("de.lyca.dagny.runtime.transform.IterateRuntime$IterateExecutionState");
        ClassDesc cdForEachExecutionState = ClassDesc.of("de.lyca.dagny.runtime.transform.ForEachExecutionState");
        ClassDesc cdItem = ClassDesc.of("de.lyca.dagny.runtime.xdm.Item");
        ClassDesc cdCopyRuntime = ClassDesc.of("de.lyca.dagny.runtime.transform.CopyRuntime");
        ClassDesc cdDocumentRuntime = ClassDesc.of("de.lyca.dagny.runtime.transform.DocumentRuntime");
        ClassDesc cdStreamingSourceRuntime = ClassDesc.of("de.lyca.dagny.runtime.streaming.StreamingSourceRuntime");
        ClassDesc cdStaxStreamCursor = ClassDesc.of("de.lyca.dagny.runtime.streaming.StaxStreamCursor");
        ClassDesc cdStreamContext = ClassDesc.of("de.lyca.dagny.runtime.streaming.StreamContext");

        // Collect all instruction bodies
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

        // Collect all for-each instructions
        List<ForEachInstruction> forEachList = new ArrayList<>();
        for (List<XsltInstruction> body : allInstructionBodies) {
            collectForEach(body, forEachList);
        }
        Map<ForEachInstruction, Integer> forEachIndexMap = new IdentityHashMap<>();
        for (int i = 0; i < forEachList.size(); i++) {
            forEachIndexMap.put(forEachList.get(i), i);
        }

        // Collect all for-each-group instructions
        List<ForEachGroupInstruction> forEachGroupList = new ArrayList<>();
        for (List<XsltInstruction> body : allInstructionBodies) {
            collectForEachGroup(body, forEachGroupList);
        }
        Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap = new IdentityHashMap<>();
        for (int i = 0; i < forEachGroupList.size(); i++) {
            forEachGroupIndexMap.put(forEachGroupList.get(i), i);
        }

        // Collect all iterate instructions
        List<IterateInstruction> iterateList = new ArrayList<>();
        for (List<XsltInstruction> body : allInstructionBodies) {
            collectIterate(body, iterateList);
        }
        Map<IterateInstruction, Integer> iterateIndexMap = new IdentityHashMap<>();
        for (int i = 0; i < iterateList.size(); i++) {
            iterateIndexMap.put(iterateList.get(i), i);
        }
        // Collect all analyze-string instructions
        List<AnalyzeStringInstruction> analyzeStringList = new ArrayList<>();
        for (List<XsltInstruction> body : allInstructionBodies) {
            collectAnalyzeString(body, analyzeStringList);
        }
        Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap = new IdentityHashMap<>();
        for (int i = 0; i < analyzeStringList.size(); i++) {
            analyzeStringIndexMap.put(analyzeStringList.get(i), i);
        }

        // Collect all source-document instructions
        List<SourceDocumentInstruction> sourceDocumentList = new ArrayList<>();
        for (List<XsltInstruction> body : allInstructionBodies) {
            collectSourceDocument(body, sourceDocumentList);
        }
        Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap = new IdentityHashMap<>();
        for (int i = 0; i < sourceDocumentList.size(); i++) {
            sourceDocumentIndexMap.put(sourceDocumentList.get(i), i);
        }

        // Collect all merge instructions
        List<MergeInstruction> mergeList = new ArrayList<>();
        for (List<XsltInstruction> body : allInstructionBodies) {
            collectMerge(body, mergeList);
        }
        currentMergeIndexMap.get().clear();
        for (int i = 0; i < mergeList.size(); i++) {
            currentMergeIndexMap.get().put(mergeList.get(i), i);
        }

        // Map named templates to their generated method names
        Map<String, String> namedTemplateMethodMap = new HashMap<>();
        Map<String, Integer> namedTemplatePrecedenceMap = new HashMap<>();
        Map<String, String> namedTemplateVisibilityMap = new HashMap<>();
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
                        vis = "private";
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

        // Sort rules according to W3C conflict resolution: highest priority first, then declaration order descending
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

        Map<Integer, Integer> originalIndexToRank = new HashMap<>();
        for (int rank = 0; rank < sortedRules.size(); rank++) {
            originalIndexToRank.put(sortedRules.get(rank).originalIndex(), rank);
        }

        RuleBook ruleBook = RuleBook.fromStylesheet(stylesheet, namePool);
        boolean hasFailMode = stylesheet.modes().isEmpty() || stylesheet.modes().stream().anyMatch(m -> !"use-last".equals(m.onMultipleMatch()));

        return ClassFile.of().build(thisClass, clb -> {
            clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
            clb.withSuperclass(superClass);
            clb.withInterfaceSymbols(compiledStylesheetInterface);

            // Default constructor <init>()V
            clb.withMethodBody(ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void), ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.invokespecial(superClass, ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.return_();
            });



            // Synthesize dedicated bytecode methods for each template rule: template_0, template_1, ...
            for (int i = 0; i < stylesheet.templates().size(); i++) {
                final int tmplIdx = i;
                TemplateRule rule = stylesheet.templates().get(i);
                int ruleRank = originalIndexToRank.getOrDefault(i, -1);
                clb.withMethodBody("template_" + i, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    if ("abstract".equals(rule.visibility()) || ("hidden".equals(rule.visibility()) && (rule.body() == null || rule.body().stream().allMatch(c_ -> c_ instanceof ParamInstruction)))) {
                        cob.loadConstant(rule.name() != null ? rule.name() : "");
                        cob.invokestatic(cdHelper, "throwAbstractTemplateError", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        cob.return_();
                        return;
                    }
                    if (rule.backwardsCompatible()) {
                        cob.iconst_1();
                        cob.invokestatic(cdHelper, "pushBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
                    }
                    cob.aload(1);
                    cob.iload(3);
                    cob.loadConstant(rule.importPrecedence());
                    cob.loadConstant(rule.minImportPrecedence());
                    cob.loadConstant(ruleRank);
                    cob.loadConstant(rule.declarationId());
                    cob.loadConstant(rule.priority());
                    if (rule.asType() != null) {
                        cob.loadConstant(rule.asType().toString());
                    } else {
                        cob.aconst_null();
                    }
                    cob.invokestatic(cdHelper, "enterTemplate", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_double, ConstantDescs.CD_String));
                    if (rule.contextItemAbsent()) {
                        cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    if (rule.contextItemAs() != null || "required".equals(rule.contextItemUse())) {
                        cob.aload(1); // controller
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        if (rule.contextItemAs() != null) {
                            cob.loadConstant(rule.contextItemAs());
                        } else {
                            cob.aconst_null();
                        }
                        cob.loadConstant(rule.contextItemUse() != null ? rule.contextItemUse() : "required");
                        cob.invokestatic(cdHelper, "validateContextItem", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    }
                    if (rule.defaultCollation() != null) {
                        cob.loadConstant(rule.defaultCollation());
                        cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    if (rule.declaringStylesheet() != null) {
                        cob.loadConstant(className);
                        cob.loadConstant(tmplIdx);
                        cob.aload(1);
                        cob.invokestatic(cdHelper, "pushTemplatePackage", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_int, cdController));
                    }
                    if (rule.baseUri() != null) {
                        cob.loadConstant(rule.baseUri());
                        cob.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    int oldTmplSer = -1;
                    if (rule.asType() != null) {
                        oldTmplSer = cob.allocateLocal(java.lang.classfile.TypeKind.REFERENCE);
                        cob.aload(4);
                        cob.astore(oldTmplSer);
                        cob.loadConstant(1);
                        cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean));
                        cob.astore(4);
                        cob.invokestatic(cdHelper, "enterTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    emitInstructions(cob, thisClass, rule.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), chunkManager);
                    if (rule.asType() != null) {
                        cob.invokestatic(cdHelper, "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.aload(1);
                        cob.aload(4);
                        cob.invokestatic(cdHelper, "captureTemplateSequence", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdXmlSerializer));
                        cob.aload(oldTmplSer);
                        cob.astore(4);
                    }
                    if (rule.baseUri() != null) {
                        cob.loadConstant(rule.baseUri());
                        cob.invokestatic(cdHelper, "popBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    if (rule.defaultCollation() != null) {
                        cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    if (rule.contextItemAbsent()) {
                        cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    cob.aload(1);
                    cob.aload(4);
                    cob.invokestatic(cdHelper, "exitTemplate", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdXmlSerializer));
                    if (rule.backwardsCompatible()) {
                        cob.invokestatic(cdHelper, "popBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    if (rule.declaringStylesheet() != null) {
                        cob.aload(1);
                        cob.invokestatic(cdHelper, "popTemplatePackage", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                    }
                    cob.return_();
                });
            }



            // Synthesize dedicated bytecode methods for each stylesheet function: function_0, function_1, ...
            for (int i = 0; i < stylesheet.functions().size(); i++) {
                FunctionDefinition fn = stylesheet.functions().get(i);
                final int fnIdx = i;
                clb.withMethodBody("function_" + fnIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    if ("abstract".equals(fn.visibility())) {
                        cob.loadConstant(fn.name() != null ? fn.name() : "");
                        cob.invokestatic(cdHelper, "throwAbstractFunctionError", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        cob.return_();
                        return;
                    }
                    if (fn.declaringStylesheet() != null) {
                        cob.loadConstant(className);
                        cob.loadConstant(fnIdx);
                        cob.aload(1);
                        cob.invokestatic(cdHelper, "pushFunctionPackage", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_int, cdController));
                    }
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, fn.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), chunkManager);
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    if (fn.declaringStylesheet() != null) {
                        cob.aload(1);
                        cob.invokestatic(cdHelper, "popTemplatePackage", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                    }
                    cob.return_();
                });
            }

            // Synthesize methods for each ForEachInstruction: forEach_i and forEachBody_i
            for (int i = 0; i < forEachList.size(); i++) {
                ForEachInstruction fe = forEachList.get(i);
                final int feIdx = i;

                // forEach_i(Controller controller, NodeStore store, int contextNode, String select, XmlSerializer serializer)
                clb.withMethodBody("forEach_" + feIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                    Label lNonStreaming = cob.newLabel();
                    boolean streamableSelect = isStreamableExpr(fe.selectAst());
                    if (streamableSelect) {
                        cob.aload(1); // controller
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.invokestatic(cdStreamingDispatcher, "isStreaming", MethodTypeDesc.of(ConstantDescs.CD_boolean, cdController, cdNodeStore, ConstantDescs.CD_int));
                        cob.ifeq(lNonStreaming);

                        cob.aload(0); // this
                        cob.aload(1); // controller
                        cob.loadConstant(feIdx);
                        cob.aload(4); // select
                        cob.aload(5); // serializer
                        cob.invokestatic(cdStreamingDispatcher, "runStreamingForEach", MethodTypeDesc.of(
                                ConstantDescs.CD_void,
                                cdCompiledStylesheet, cdController, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer
                        ));
                        cob.return_();

                        cob.labelBinding(lNonStreaming);
                    }
                    if (fe.defaultCollation() != null) {
                        cob.loadConstant(fe.defaultCollation());
                        cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    if (fe.sorts() != null && !fe.sorts().isEmpty()) {
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.aload(4); // select
                        cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                        cob.astore(6); // nodes array in slot 6

                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.aload(6); // nodes
                        emitXPathNodeArray(cob, constantPool, fe.sorts().stream().map(s -> resolveAst(s.selectAst(), s.select(), stylesheet)).toArray(XPathNode[]::new), cdXPathNode);
                        emitStringArray(cob, fe.sorts().stream().map(SortInstruction::order).toList());
                        emitStringArray(cob, fe.sorts().stream().map(SortInstruction::dataType).toList());
                        emitStringArray(cob, fe.sorts().stream().map(SortInstruction::lang).toList());
                        emitStringArray(cob, fe.sorts().stream().map(SortInstruction::caseOrder).toList());
                        emitStringArray(cob, fe.sorts().stream().map(SortInstruction::collation).toList());
                        if (fe.defaultCollation() != null) cob.ldc(fe.defaultCollation()); else cob.aconst_null();
                        cob.invokestatic(cdHelper, "sortNodes", MethodTypeDesc.of(
                                ConstantDescs.CD_int.arrayType(),
                                cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int.arrayType(),
                                cdXPathNode.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
                                ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
                                ConstantDescs.CD_String
                        ));
                        cob.astore(6); // sorted nodes in slot 6

                        // int j = 0 (slot 7)
                        cob.iconst_0();
                        cob.istore(7);

                        Label loopCheck = cob.newLabel();
                        Label loopBody = cob.newLabel();

                        cob.goto_(loopCheck);

                        cob.labelBinding(loopBody);
                        // pushIteration(j + 1, nodes.length)
                        cob.iload(7);
                        cob.iconst_1();
                        cob.iadd();
                        cob.aload(6);
                        cob.arraylength();
                        cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                        // this.forEachBody_i(controller, store, nodes[j], serializer)
                        cob.aload(0); // this
                        cob.aload(1); // controller
                        cob.aload(2); // store
                        cob.aload(6); // nodes
                        cob.iload(7); // j
                        cob.iaload(); // nodes[j]
                        cob.aload(5); // serializer
                        cob.invokevirtual(thisClass, "forEachBody_" + feIdx, templateType);

                        // popIteration()
                        cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                        // j++
                        cob.iinc(7, 1);

                        cob.labelBinding(loopCheck);
                        cob.iload(7); // j
                        cob.aload(6); // nodes
                        cob.arraylength();
                        cob.if_icmplt(loopBody);
                    } else {
                        // prepareForEach(controller, store, contextNode, select)
                        cob.aload(1); // controller
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.aload(4); // select
                        cob.invokestatic(cdHelper, "prepareForEach", MethodTypeDesc.of(cdForEachExecutionState, cdController, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                        cob.astore(6); // state in slot 6

                        Label loopCheck = cob.newLabel();
                        Label loopBody = cob.newLabel();

                        cob.goto_(loopCheck);

                        cob.labelBinding(loopBody);
                        // pushIteration(state.position(), state.size(), state.currentItem())
                        cob.aload(6);
                        cob.invokevirtual(cdForEachExecutionState, "position", MethodTypeDesc.of(ConstantDescs.CD_int));
                        cob.aload(6);
                        cob.invokevirtual(cdForEachExecutionState, "size", MethodTypeDesc.of(ConstantDescs.CD_int));
                        cob.aload(6);
                        cob.invokevirtual(cdForEachExecutionState, "currentItem", MethodTypeDesc.of(cdItem));
                        cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int, cdItem));

                        // this.forEachBody_i(controller, state.currentStore(), state.currentNodeId(), serializer)
                        cob.aload(0); // this
                        cob.aload(1); // controller
                        cob.aload(6); // state
                        cob.invokevirtual(cdForEachExecutionState, "currentStore", MethodTypeDesc.of(cdNodeStore));
                        cob.aload(6); // state
                        cob.invokevirtual(cdForEachExecutionState, "currentNodeId", MethodTypeDesc.of(ConstantDescs.CD_int));
                        cob.aload(5); // serializer
                        cob.invokevirtual(thisClass, "forEachBody_" + feIdx, templateType);

                        // popIteration()
                        cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                        cob.labelBinding(loopCheck);
                        cob.aload(6); // state
                        cob.invokevirtual(cdForEachExecutionState, "advance", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                        cob.ifne(loopBody);
                    }

                    if (fe.defaultCollation() != null) {
                        cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    cob.return_();
                });

                // forEachBody_i(Controller controller, NodeStore store, int contextNode, XmlSerializer serializer)
                clb.withMethodBody("forEachBody_" + feIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterFocusEstablished", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "enterTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.aload(1);
                    cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    if (fe.defaultCollation() != null) {
                        cob.loadConstant(fe.defaultCollation());
                        cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    emitInstructions(cob, thisClass, fe.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), chunkManager);
                    if (fe.defaultCollation() != null) {
                        cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    cob.aload(1);
                    cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });
            }

            // Synthesize methods for each ForEachGroupInstruction: forEachGroup_i and forEachGroupBody_i

            for (int i = 0; i < forEachGroupList.size(); i++) {
                ForEachGroupInstruction feg = forEachGroupList.get(i);
                final int fegIdx = i;

                // forEachGroup_i(Controller controller, NodeStore store, int contextNode, String select, XmlSerializer serializer)
                clb.withMethodBody("forEachGroup_" + fegIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(4); // select
                    emitXPathNode(cob, constantPool, resolveAst(feg.groupByAst(), feg.groupBy(), stylesheet), cdXPathNode);
                    emitXPathNode(cob, constantPool, resolveAst(feg.groupAdjacentAst(), feg.groupAdjacent(), stylesheet), cdXPathNode);
                    emitPatternNode(cob, constantPool, resolvePatternAst(feg.groupStartingWithAst(), feg.groupStartingWith(), null, stylesheet), cdXPathNode);
                    emitPatternNode(cob, constantPool, resolvePatternAst(feg.groupEndingWithAst(), feg.groupEndingWith(), null, stylesheet), cdXPathNode);
                    if (feg.collation() != null) cob.ldc(feg.collation()); else cob.aconst_null();
                    if (feg.defaultCollation() != null) cob.ldc(feg.defaultCollation()); else cob.aconst_null();
                    cob.loadConstant(feg.composite() ? 1 : 0);

                    if (feg.sorts() != null && !feg.sorts().isEmpty()) {
                        emitXPathNodeArray(cob, constantPool, feg.sorts().stream().map(s -> resolveAst(s.selectAst(), s.select(), stylesheet)).toArray(XPathNode[]::new), cdXPathNode);
                        emitStringArray(cob, feg.sorts().stream().map(SortInstruction::order).toList());
                        emitStringArray(cob, feg.sorts().stream().map(SortInstruction::dataType).toList());
                    } else {
                        cob.aconst_null();
                        cob.aconst_null();
                        cob.aconst_null();
                    }

                    cob.invokestatic(cdGroupingRuntime, "prepareForEachGroup", MethodTypeDesc.of(
                            cdGroupState,
                            cdNodeStore,
                            ConstantDescs.CD_int,
                            ConstantDescs.CD_Object,
                            ConstantDescs.CD_Object,
                            ConstantDescs.CD_Object,
                            ConstantDescs.CD_Object,
                            ConstantDescs.CD_Object,
                            ConstantDescs.CD_String,
                            ConstantDescs.CD_String,
                            ConstantDescs.CD_boolean,
                            ConstantDescs.CD_Object.arrayType(),
                            ConstantDescs.CD_String.arrayType(),
                            ConstantDescs.CD_String.arrayType()
                    ));
                    cob.astore(6); // GroupExecutionState in slot 6

                    // int g = 0 in slot 7
                    cob.iconst_0();
                    cob.istore(7);

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();

                    cob.goto_(loopCheck);

                    cob.labelBinding(loopBody);
                    // state.enterGroup(g, bindGroup, bindGroupingKey)
                    cob.aload(6);
                    cob.iload(7);
                    if (feg.bindGroup() != null) cob.ldc(feg.bindGroup()); else cob.aconst_null();
                    if (feg.bindGroupingKey() != null) cob.ldc(feg.bindGroupingKey()); else cob.aconst_null();
                    cob.invokevirtual(cdGroupState, "enterGroup", MethodTypeDesc.of(
                            ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String
                    ));

                    // this.forEachGroupBody_i(controller, store, state.getGroupInitialNode(g), serializer)
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.aload(6); // state
                    cob.iload(7); // g
                    cob.invokevirtual(cdGroupState, "getGroupInitialNode", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "forEachGroupBody_" + fegIdx, templateType);

                    // state.exitGroup()
                    cob.aload(6);
                    cob.invokevirtual(cdGroupState, "exitGroup", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // g++
                    cob.iinc(7, 1);

                    cob.labelBinding(loopCheck);
                    cob.iload(7);
                    cob.aload(6);
                    cob.invokevirtual(cdGroupState, "groupCount", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.if_icmplt(loopBody);

                    cob.return_();
                });

                // forEachGroupBody_i(Controller controller, NodeStore store, int contextNode, XmlSerializer serializer)
                clb.withMethodBody("forEachGroupBody_" + fegIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterFocusEstablished", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "enterTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.aload(1);
                    cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, feg.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), chunkManager);
                    cob.aload(1);
                    cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });
            }

            // Synthesize methods for each IterateInstruction: iterate_i, iterateBody_i, and optionally iterateOnCompletion_i
            for (int i = 0; i < iterateList.size(); i++) {
                IterateInstruction iter = iterateList.get(i);
                final int iterIdx = i;

                // iterate_i(Controller controller, NodeStore store, int contextNode, String select, XmlSerializer serializer)
                clb.withMethodBody("iterate_" + iterIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                    // pushIterateScope()
                    cob.invokestatic(cdHelper, "pushIterateScope", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // Initialize iteration parameters
                    for (ParamInstruction param : iter.params()) {
                        if (param.select() != null || param.selectAst() != null) {
                            cob.aload(2); // store
                            cob.iload(3); // contextNode
                            cob.loadConstant(param.name());
                            emitXPathNode(cob, constantPool, resolveAst(param.selectAst(), param.select(), stylesheet), cdXPathNode);
                            if (param.asType() != null) {
                                cob.loadConstant(param.asType().toString());
                                cob.invokestatic(cdHelper, "bindIterateParam", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "bindIterateParam", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                            }
                        } else {
                            StringBuilder sb = new StringBuilder();
                            for (XsltInstruction child : param.body()) {
                                if (child instanceof LiteralText lt) sb.append(lt.text());
                                else if (child instanceof TextInstruction ti) sb.append(ti.text());
                            }
                            cob.loadConstant(param.name());
                            if (param.body().isEmpty() && param.asType() != null) {
                                cob.aconst_null();
                            } else {
                                cob.loadConstant(sb.toString());
                            }
                            if (param.asType() != null) {
                                cob.loadConstant(param.asType().toString());
                                cob.invokestatic(cdHelper, "bindIterateParamLiteral", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "bindIterateParamLiteral", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                        }
                    }

                    Label lNonStreamingIter = cob.newLabel();
                    boolean streamableSelect = isStreamableExpr(iter.selectAst());
                    if (streamableSelect) {
                        cob.aload(1); // controller
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.invokestatic(cdStreamingDispatcher, "isStreaming", MethodTypeDesc.of(ConstantDescs.CD_boolean, cdController, cdNodeStore, ConstantDescs.CD_int));
                        cob.ifeq(lNonStreamingIter);

                        cob.aload(0); // this
                        cob.aload(1); // controller
                        cob.loadConstant(iterIdx);
                        cob.aload(4); // select
                        cob.aload(5); // serializer
                        cob.loadConstant(iter.onCompletion() != null ? 1 : 0);
                        cob.invokestatic(cdStreamingDispatcher, "runStreamingIterate", MethodTypeDesc.of(
                                ConstantDescs.CD_void,
                                cdCompiledStylesheet, cdController, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer, ConstantDescs.CD_boolean
                        ));
                        cob.invokestatic(cdHelper, "popIterateScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.return_();

                        cob.labelBinding(lNonStreamingIter);
                    }
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(4); // select
                    cob.invokestatic(cdHelper, "prepareIterate", MethodTypeDesc.of(cdIterateExecutionState, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                    cob.astore(6); // IterateExecutionState in slot 6

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();
                    Label loopBreak = cob.newLabel();
                    Label loopEnd = cob.newLabel();

                    cob.goto_(loopCheck);

                    cob.labelBinding(loopBody);
                    // pushIteration(state.position(), state.size())
                    cob.aload(6);
                    cob.invokevirtual(cdIterateExecutionState, "position", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.aload(6);
                    cob.invokevirtual(cdIterateExecutionState, "size", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                    // this.iterateBody_i(controller, store, state.currentContextNode(), serializer)
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.aload(6); // state
                    cob.invokevirtual(cdIterateExecutionState, "currentContextNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "iterateBody_" + iterIdx, templateType);

                    // popIteration()
                    cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // Check if break occurred:
                    cob.invokestatic(cdHelper, "isIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                    cob.ifne(loopBreak);

                    // Advance next iteration parameters
                    cob.invokestatic(cdHelper, "advanceIterateParams", MethodTypeDesc.of(ConstantDescs.CD_void));

                    cob.labelBinding(loopCheck);
                    cob.aload(6); // state
                    cob.invokevirtual(cdIterateExecutionState, "advance", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                    cob.ifne(loopBody);

                    // Loop completed normally (no break): state.close() and execute on-completion if present
                    cob.aload(6); // state
                    cob.invokevirtual(cdIterateExecutionState, "close", MethodTypeDesc.of(ConstantDescs.CD_void));

                    if (iter.onCompletion() != null) {
                        cob.aload(0); // this
                        cob.aload(1); // controller
                        cob.aload(2); // store
                        cob.loadConstant(-1); // context item is undefined in on-completion
                        cob.aload(5); // serializer
                        cob.invokevirtual(thisClass, "iterateOnCompletion_" + iterIdx, templateType);
                    }
                    cob.goto_(loopEnd);

                    cob.labelBinding(loopBreak);
                    cob.aload(6); // state
                    cob.invokevirtual(cdIterateExecutionState, "close", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "clearIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_void));

                    cob.labelBinding(loopEnd);
                    cob.invokestatic(cdHelper, "popIterateScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });

                // iterateBody_i(Controller controller, NodeStore store, int contextNode, XmlSerializer serializer)
                clb.withMethodBody("iterateBody_" + iterIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, iter.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), chunkManager);
                    cob.invokestatic(cdHelper, "exitIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });

                // iterateOnCompletion_i(Controller controller, NodeStore store, int contextNode, XmlSerializer serializer)
                if (iter.onCompletion() != null) {
                    clb.withMethodBody("iterateOnCompletion_" + iterIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                        cob.invokestatic(cdHelper, "enterIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void));
                        if (iter.onCompletion().select() != null || iter.onCompletion().selectAst() != null) {
                            cob.aload(2); // store
                            cob.iload(3); // contextNode
                            emitXPathNode(cob, constantPool, resolveAst(iter.onCompletion().selectAst(), iter.onCompletion().select(), stylesheet), cdXPathNode);
                            cob.aload(4); // serializer
                            cob.invokestatic(cdCopyRuntime, "sequence",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer));
                        }
                        if (iter.onCompletion().body() != null && !iter.onCompletion().body().isEmpty()) {
                            emitInstructions(cob, thisClass, iter.onCompletion().body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), chunkManager);
                        }
                        cob.invokestatic(cdHelper, "exitIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.return_();
                    });
                }
            }

            for (int i = 0; i < analyzeStringList.size(); i++) {
                final int asiIdx = i;
                AnalyzeStringInstruction asi = analyzeStringList.get(i);

                // analyzeStringMatching_i(Controller controller, NodeStore store, int contextNode, XmlSerializer serializer)
                if (asi.matchingSubstring() != null && !asi.matchingSubstring().isEmpty()) {
                    clb.withMethodBody("analyzeStringMatching_" + asiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                        emitInstructions(cob, thisClass, asi.matchingSubstring(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), chunkManager);
                        cob.return_();
                    });
                }

                // analyzeStringNonMatching_i(Controller controller, NodeStore store, int contextNode, XmlSerializer serializer)
                if (asi.nonMatchingSubstring() != null && !asi.nonMatchingSubstring().isEmpty()) {
                    clb.withMethodBody("analyzeStringNonMatching_" + asiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                        emitInstructions(cob, thisClass, asi.nonMatchingSubstring(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), chunkManager);
                        cob.return_();
                    });
                }

                clb.withMethodBody("analyzeString_" + asiIdx, analyzeStringType, ClassFile.ACC_PUBLIC, cob -> {
                    // Args: 0: this, 1: controller, 2: store, 3: contextNode, 4: select, 5: regex, 6: flags, 7: serializer
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(4); // select
                    cob.aload(5); // regex
                    cob.aload(6); // flags
                    cob.invokestatic(cdGroupingRuntime, "prepareAnalyzeStringSegments", MethodTypeDesc.of(
                            ClassDesc.of("java.util.List"), cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_String, ConstantDescs.CD_String
                    ));
                    cob.astore(8); // segments list in slot 8

                    cob.aload(8);
                    cob.invokeinterface(ClassDesc.of("java.util.List"), "size", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.istore(9); // totalSegments in slot 9

                    cob.iconst_0();
                    cob.istore(10); // s = 0 in slot 10

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();

                    cob.goto_(loopCheck);
                    cob.labelBinding(loopBody);

                    cob.aload(8);
                    cob.iload(10);
                    cob.invokeinterface(ClassDesc.of("java.util.List"), "get", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_int));
                    cob.checkcast(cdSegment);
                    cob.astore(11); // segment in slot 11

                    cob.aload(11);
                    cob.invokevirtual(cdSegment, "synthId", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.istore(12); // synthId in slot 12

                    // pushIteration(s + 1, totalSegments)
                    cob.iload(10);
                    cob.iconst_1();
                    cob.iadd();
                    cob.iload(9);
                    cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                    cob.aload(1);
                    cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));

                    cob.aload(11);
                    cob.invokevirtual(cdSegment, "groups", MethodTypeDesc.of(ConstantDescs.CD_String.arrayType()));
                    cob.invokestatic(cdHelper, "pushRegexGroups", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String.arrayType()));

                    Label isNonMatch = cob.newLabel();
                    Label endBranch = cob.newLabel();

                    cob.aload(11);
                    cob.invokevirtual(cdSegment, "isMatch", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                    cob.ifeq(isNonMatch);

                    // matching branch: call analyzeStringMatching_i(controller, store, synthId, serializer)
                    if (asi.matchingSubstring() != null && !asi.matchingSubstring().isEmpty()) {
                        cob.aload(0); // this
                        cob.aload(1); // controller
                        cob.aload(2); // store
                        cob.iload(12); // synthId (contextNode)
                        cob.aload(7); // serializer
                        cob.invokevirtual(thisClass, "analyzeStringMatching_" + asiIdx, templateType);
                    }
                    cob.goto_(endBranch);

                    cob.labelBinding(isNonMatch);
                    // non-matching branch: call analyzeStringNonMatching_i(controller, store, synthId, serializer)
                    if (asi.nonMatchingSubstring() != null && !asi.nonMatchingSubstring().isEmpty()) {
                        cob.aload(0); // this
                        cob.aload(1); // controller
                        cob.aload(2); // store
                        cob.iload(12); // synthId (contextNode)
                        cob.aload(7); // serializer
                        cob.invokevirtual(thisClass, "analyzeStringNonMatching_" + asiIdx, templateType);
                    }

                    cob.labelBinding(endBranch);
                    cob.invokestatic(cdHelper, "popRegexGroups", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.aload(1);
                    cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                    cob.iinc(10, 1); // s++

                    cob.labelBinding(loopCheck);
                    cob.iload(10);
                    cob.iload(9);
                    cob.if_icmplt(loopBody);

                    cob.return_();
                });
            }

            SourceDocumentInstructionCompiler.emitSourceDocumentMethods(
                    clb, thisClass, templateType, sourceDocumentList,
                    cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt,
                    cdDocumentRuntime, cdStreamingSourceRuntime, cdStaxStreamCursor, cdStreamContext,
                    constantPool, stylesheet,
                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                    sourceDocumentIndexMap, namedTemplateMethodMap, currentMergeIndexMap.get(), chunkManager
            );

            // Synthesize methods for each MergeInstruction: merge_i and mergeAction_i
            ClassDesc cdMergeState = ClassDesc.of("de.lyca.dagny.runtime.transform.MergeExecutionState");
            ClassDesc cdMergePreparer = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformRuntime$MergePreparer");
            MethodTypeDesc mergeType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, cdMergePreparer, cdXmlSerializer);

            for (int i = 0; i < mergeList.size(); i++) {
                MergeInstruction mi = mergeList.get(i);
                final int miIdx = i;

                // merge_i(Controller controller, NodeStore store, int contextNode, MergePreparer preparer, XmlSerializer serializer)
                clb.withMethodBody("merge_" + miIdx, mergeType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(4); // preparer
                    cob.invokestatic(cdHelper, "prepareMerge", MethodTypeDesc.of(
                            cdMergeState, cdNodeStore, ConstantDescs.CD_int, cdMergePreparer
                    ));
                    cob.astore(6); // state in slot 6

                    // int g = 0 in slot 7
                    cob.iconst_0();
                    cob.istore(7);

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();

                    cob.goto_(loopCheck);

                    cob.labelBinding(loopBody);

                    // state.enterGroup(g)
                    cob.aload(6);
                    cob.iload(7);
                    cob.invokevirtual(cdMergeState, "enterGroup", MethodTypeDesc.of(
                            ConstantDescs.CD_void, ConstantDescs.CD_int
                    ));

                    // this.mergeAction_i(controller, state.getGroupInitialStore(g), state.getGroupInitialNode(g), serializer)
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(6); // state
                    cob.iload(7); // g
                    cob.invokevirtual(cdMergeState, "getGroupInitialStore", MethodTypeDesc.of(cdNodeStore, ConstantDescs.CD_int));
                    cob.aload(6); // state
                    cob.iload(7); // g
                    cob.invokevirtual(cdMergeState, "getGroupInitialNode", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "mergeAction_" + miIdx, templateType);

                    // state.exitGroup()
                    cob.aload(6);
                    cob.invokevirtual(cdMergeState, "exitGroup", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // g++
                    cob.iinc(7, 1);

                    cob.labelBinding(loopCheck);
                    cob.iload(7);
                    cob.aload(6);
                    cob.invokevirtual(cdMergeState, "groupCount", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.if_icmplt(loopBody);

                    cob.return_();
                });

                // mergeAction_i(Controller controller, NodeStore store, int contextNode, XmlSerializer serializer)
                clb.withMethodBody("mergeAction_" + miIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.aload(1);
                    cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, mi.actionChildren(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                            forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                            sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), chunkManager);
                    cob.aload(1);
                    cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });
            }

            // Synthesize methods for dynamic global variables
            for (int i = 0; i < stylesheet.globalVariables().size(); i++) {
                VariableInstruction gv = stylesheet.globalVariables().get(i);
                if (gv.select() == null) {
                    boolean allText = gv.body() == null || gv.body().stream().allMatch(BytecodeCompiler::isTrulyStatic);
                    if (!allText) {
                        final int gvIdx = i;
                        clb.withMethodBody("init_global_var_" + gvIdx, templateType, ClassFile.ACC_PUBLIC, cobVar -> {
                            cobVar.invokestatic(cdHelper, "enterTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void));
                            if (gv.baseUri() != null) {
                                cobVar.loadConstant(gv.baseUri());
                                cobVar.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                            }
                            emitInstructions(cobVar, thisClass, gv.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), chunkManager);
                            cobVar.loadConstant(gv.name());
                            cobVar.aload(4); // serializer in slot 4
                            if (gv.asType() != null) {
                                cobVar.loadConstant(gv.asType().toString());
                            } else {
                                cobVar.aconst_null();
                            }
                            cobVar.invokestatic(cdHelper, "bindCapturedVariable",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdXmlSerializer, ConstantDescs.CD_String));
                            if (gv.baseUri() != null) {
                                cobVar.loadConstant(gv.baseUri());
                                cobVar.invokestatic(cdHelper, "popBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                            }
                            cobVar.invokestatic(cdHelper, "exitTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void));
                            cobVar.return_();
                        });
                    }
                }
            }

            MethodTypeDesc applyTemplatesSelectWithoutCtrlType = MethodTypeDesc.of(
                    ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXPathNode, ConstantDescs.CD_String, cdXmlSerializer
            );
            MethodTypeDesc applyTemplatesSelectAndSortWithoutCtrlType = MethodTypeDesc.of(
                    ConstantDescs.CD_void,
                    cdNodeStore,
                    ConstantDescs.CD_int,
                    cdXPathNode,
                    cdXPathNode.arrayType(),
                    ConstantDescs.CD_String.arrayType(),
                    ConstantDescs.CD_String.arrayType(),
                    ConstantDescs.CD_String.arrayType(),
                    ConstantDescs.CD_String.arrayType(),
                    ConstantDescs.CD_String.arrayType(),
                    ConstantDescs.CD_String,
                    ConstantDescs.CD_String,
                    cdXmlSerializer
            );
            MethodTypeDesc applyTemplatesWithoutCtrlType = MethodTypeDesc.of(
                    ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer
            );

            // Synthesize applyTemplatesWithSelect(Controller, NodeStore, int, String, String, XmlSerializer)V
            clb.withMethodBody("applyTemplatesWithSelect", applyTemplatesSelectType, ClassFile.ACC_PUBLIC, cob -> {
                Label lNonStreamingAts = cob.newLabel();
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.invokestatic(cdStreamingDispatcher, "isStreaming", MethodTypeDesc.of(ConstantDescs.CD_boolean, cdController, cdNodeStore, ConstantDescs.CD_int));
                cob.ifeq(lNonStreamingAts);

                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(4); // select
                cob.aload(5); // mode
                cob.aload(6); // serializer
                cob.invokestatic(cdStreamingDispatcher, "dispatchApplyTemplates", MethodTypeDesc.of(
                        ConstantDescs.CD_void,
                        cdCompiledStylesheet, cdController, ConstantDescs.CD_Object, ConstantDescs.CD_String, cdXmlSerializer
                ));
                cob.return_();

                cob.labelBinding(lNonStreamingAts);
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
                cob.astore(7); // nodes array in slot 7

                // int i = 0 (slot 8)
                cob.iconst_0();
                cob.istore(8);

                Label loopCheck = cob.newLabel();
                Label loopBody = cob.newLabel();

                cob.goto_(loopCheck);

                cob.labelBinding(loopBody);
                cob.iload(8);
                cob.iconst_1();
                cob.iadd();
                cob.aload(7);
                cob.arraylength();
                cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                // this.applyTemplates(controller, store, nodes[i], mode, serializer)
                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.aload(7); // nodes
                cob.iload(8); // i
                cob.iaload(); // nodes[i]
                cob.aload(5); // mode
                cob.aload(6); // serializer
                cob.invokevirtual(thisClass, "applyTemplates", applyTemplatesType);

                cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                // i++
                cob.iinc(8, 1);

                cob.labelBinding(loopCheck);
                cob.iload(8); // i
                cob.aload(7); // nodes
                cob.arraylength();
                cob.if_icmplt(loopBody);

                cob.return_();
            });

            // Delegating overload: applyTemplatesWithSelect(NodeStore, int, String, String, XmlSerializer)
            clb.withMethodBody("applyTemplatesWithSelect", applyTemplatesSelectWithoutCtrlType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.aconst_null();
                cob.aload(1);
                cob.iload(2);
                cob.aload(3);
                cob.aload(4);
                cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.return_();
            });

            TemplateDispatchCompiler.emitTemplateDispatchMethods(
                    clb, thisClass,
                    applyTemplatesSelectType, applyTemplatesSelectWithoutCtrlType,
                    applyTemplatesSelectAndSortType, applyTemplatesSelectAndSortWithoutCtrlType,
                    applyTemplatesType, applyTemplatesWithoutCtrlType, templateType,
                    cdNodeStore, cdXPathNode, cdHelper, cdController, cdXmlSerializer,
                    ruleBook, stylesheet, className, hasFailMode, constantPool, sortedRules, wildcardChildrenAst, attributeAst
            );
            TransformMethodCompiler.compileTransformMethods(
                    clb,
                    thisClass,
                    stylesheet,
                    className,
                    cdController,
                    cdNodeStore,
                    cdXmlSerializer,
                    cdHelper,
                    cdXPathNode,
                    compiledStylesheetInterface,
                    constantPool,
                    execIdx,
                    namedTemplateMethodMap,
                    namedTemplateVisibilityMap,
                    templateType,
                    applyTemplatesType,
                    transformControllerWithModeAndTemplateType,
                    transformControllerWithModeType,
                    transformControllerType,
                    transformWithModeAndTemplateType,
                    transformWithModeType,
                    transformType
            );
            // Synthesize boolean isModeStreamable(String mode)
            clb.withMethodBody("isModeStreamable", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String), ClassFile.ACC_PUBLIC, cob -> {
                List<String> streamableModes = new ArrayList<>();
                if (stylesheet.modes() != null) {
                    for (de.lyca.dagny.compiler.xslt.model.ModeDeclaration md : stylesheet.modes()) {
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

            // Synthesize invokeForEachBody
            clb.withMethodBody("invokeForEachBody", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, cdController, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer), ClassFile.ACC_PUBLIC, cob -> {
                if (forEachList.isEmpty()) {
                    cob.return_();
                    return;
                }
                Label defLabel = cob.newLabel();
                List<SwitchCase> cases = new ArrayList<>(forEachList.size());
                Map<Integer, Label> caseLabels = new HashMap<>();
                for (int i = 0; i < forEachList.size(); i++) {
                    Label l = cob.newLabel();
                    caseLabels.put(i, l);
                    cases.add(SwitchCase.of(i, l));
                }
                cob.iload(1); // index
                cob.tableswitch(0, forEachList.size() - 1, defLabel, cases);
                for (int i = 0; i < forEachList.size(); i++) {
                    cob.labelBinding(caseLabels.get(i));
                    cob.aload(0); // this
                    cob.aload(2); // controller
                    cob.aload(3); // store
                    cob.iload(4); // contextNode
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "forEachBody_" + i, templateType);
                    cob.return_();
                }
                cob.labelBinding(defLabel);
                cob.return_();
            });

            // Synthesize invokeIterateBody
            clb.withMethodBody("invokeIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, cdController, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer), ClassFile.ACC_PUBLIC, cob -> {
                if (iterateList.isEmpty()) {
                    cob.return_();
                    return;
                }
                Label defLabel = cob.newLabel();
                List<SwitchCase> cases = new ArrayList<>(iterateList.size());
                Map<Integer, Label> caseLabels = new HashMap<>();
                for (int i = 0; i < iterateList.size(); i++) {
                    Label l = cob.newLabel();
                    caseLabels.put(i, l);
                    cases.add(SwitchCase.of(i, l));
                }
                cob.iload(1); // index
                cob.tableswitch(0, iterateList.size() - 1, defLabel, cases);
                for (int i = 0; i < iterateList.size(); i++) {
                    cob.labelBinding(caseLabels.get(i));
                    cob.aload(0); // this
                    cob.aload(2); // controller
                    cob.aload(3); // store
                    cob.iload(4); // contextNode
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "iterateBody_" + i, templateType);
                    cob.return_();
                }
                cob.labelBinding(defLabel);
                cob.return_();
            });

            // Synthesize invokeIterateOnCompletion
            clb.withMethodBody("invokeIterateOnCompletion", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, cdController, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer), ClassFile.ACC_PUBLIC, cob -> {
                List<Integer> onCompIndices = new ArrayList<>();
                for (int i = 0; i < iterateList.size(); i++) {
                    if (iterateList.get(i).onCompletion() != null) {
                        onCompIndices.add(i);
                    }
                }
                if (onCompIndices.isEmpty()) {
                    cob.return_();
                    return;
                }
                for (int idx : onCompIndices) {
                    Label next = cob.newLabel();
                    cob.iload(1);
                    cob.loadConstant(idx);
                    cob.if_icmpne(next);
                    cob.aload(0); // this
                    cob.aload(2); // controller
                    cob.aload(3); // store
                    cob.iload(4); // contextNode
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "iterateOnCompletion_" + idx, templateType);
                    cob.return_();
                    cob.labelBinding(next);
                }
                cob.return_();
            });

            // Synthesize invokeTemplate
            clb.withMethodBody("invokeTemplate", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, cdController, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer), ClassFile.ACC_PUBLIC, cob -> {
                int count = stylesheet.templates().size();
                if (count == 0) {
                    cob.return_();
                    return;
                }
                Label defLabel = cob.newLabel();
                List<SwitchCase> cases = new ArrayList<>(count);
                Map<Integer, Label> caseLabels = new HashMap<>();
                for (int i = 0; i < count; i++) {
                    Label l = cob.newLabel();
                    caseLabels.put(i, l);
                    cases.add(SwitchCase.of(i, l));
                }
                cob.iload(1); // index
                cob.tableswitch(0, count - 1, defLabel, cases);
                for (int i = 0; i < count; i++) {
                    cob.labelBinding(caseLabels.get(i));
                    cob.aload(0); // this
                    cob.aload(2); // controller
                    cob.aload(3); // store
                    cob.iload(4); // contextNode
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "template_" + i, templateType);
                    cob.return_();
                }
                cob.labelBinding(defLabel);
                cob.return_();
            });

            // Synthesize invokeFunction
            MethodTypeDesc invokeFunctionType = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, cdController, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer);
            clb.withMethodBody("invokeFunction", invokeFunctionType, ClassFile.ACC_PUBLIC, cob -> {
                int count = stylesheet.functions().size();
                if (count == 0) {
                    cob.return_();
                    return;
                }
                Label defLabel = cob.newLabel();
                List<SwitchCase> cases = new ArrayList<>(count);
                Map<Integer, Label> caseLabels = new HashMap<>();
                for (int i = 0; i < count; i++) {
                    Label l = cob.newLabel();
                    caseLabels.put(i, l);
                    cases.add(SwitchCase.of(i, l));
                }
                cob.iload(1); // index
                cob.tableswitch(0, count - 1, defLabel, cases);
                for (int i = 0; i < count; i++) {
                    cob.labelBinding(caseLabels.get(i));
                    cob.aload(0); // this
                    cob.aload(2); // controller
                    cob.aload(3); // store
                    cob.iload(4); // contextNode
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "function_" + i, templateType);
                    cob.return_();
                }
                cob.labelBinding(defLabel);
                cob.return_();
            });

            // Entry point: getWhitespaceFilter()Lde/lyca/dagny/runtime/loader/WhitespaceFilter;
            ClassDesc cdWhitespaceFilter = ClassDesc.of("de.lyca.dagny.runtime.loader.WhitespaceFilter");
            ClassDesc cdExecutable = ClassDesc.of("de.lyca.dagny.runtime.transform.Executable");
            clb.withMethodBody("getWhitespaceFilter", MethodTypeDesc.of(cdWhitespaceFilter), ClassFile.ACC_PUBLIC, cob -> {
                emitLoadConstant(cob, execIdx, cdExecutable);
                cob.invokevirtual(cdExecutable, "getWhitespaceFilter", MethodTypeDesc.of(cdWhitespaceFilter));
                cob.areturn();
            });
            clb.withMethodBody("getExecutable", MethodTypeDesc.of(cdExecutable), ClassFile.ACC_PUBLIC, cob -> {
                emitLoadConstant(cob, execIdx, cdExecutable);
                cob.areturn();
            });
            while (chunkManager.hasPendingChunks()) {
                ChunkManager.ChunkMethod chunk = chunkManager.pollNextChunk();
                clb.withMethodBody(chunk.name(), templateType, ClassFile.ACC_PRIVATE, cob -> {
                    if (chunk.emitter() != null) {
                        chunk.emitter().emit(cob);
                    } else {
                        InstructionBytecodeCompiler.emitInstructions(cob, thisClass, chunk.instructions(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), currentMergeIndexMap.get(), chunkManager);
                    }
                    cob.return_();
                });
            }
        });
    }

    private void collectSourceDocument(List<XsltInstruction> instructions, List<SourceDocumentInstruction> result) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof SourceDocumentInstruction sdi) {
                result.add(sdi);
            }
            DynamicContextRegistrar.visitChildren(inst, children -> collectSourceDocument(children, result));
        }
    }

    private void collectMerge(List<XsltInstruction> instructions, List<MergeInstruction> result) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof MergeInstruction mi) {
                result.add(mi);
            }
            DynamicContextRegistrar.visitChildren(inst, children -> collectMerge(children, result));
        }
    }

    private void collectForEach(List<XsltInstruction> instructions, List<ForEachInstruction> result) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof ForEachInstruction fe) {
                result.add(fe);
            }
            DynamicContextRegistrar.visitChildren(inst, children -> collectForEach(children, result));
        }
    }

    private void collectForEachGroup(List<XsltInstruction> instructions, List<ForEachGroupInstruction> result) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof ForEachGroupInstruction feg) {
                result.add(feg);
            }
            DynamicContextRegistrar.visitChildren(inst, children -> collectForEachGroup(children, result));
        }
    }

    private void collectIterate(List<XsltInstruction> instructions, List<IterateInstruction> result) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof IterateInstruction iter) {
                result.add(iter);
            }
            DynamicContextRegistrar.visitChildren(inst, children -> collectIterate(children, result));
        }
    }

    private void collectAnalyzeString(List<XsltInstruction> instructions, List<AnalyzeStringInstruction> result) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof AnalyzeStringInstruction asi) {
                result.add(asi);
            }
            DynamicContextRegistrar.visitChildren(inst, children -> collectAnalyzeString(children, result));
        }
    }

    static void emitStringArray(CodeBuilder cob, List<String> list) {
        cob.loadConstant(list.size());
        cob.anewarray(ConstantDescs.CD_String);
        for (int i = 0; i < list.size(); i++) {
            cob.dup();
            cob.loadConstant(i);
            cob.loadConstant(list.get(i) != null ? list.get(i) : "");
            cob.aastore();
        }
    }

    public static void emitLoadConstant(CodeBuilder cob, int index, ClassDesc targetType) {
        DynamicConstantDesc<Object> condy = DynamicConstantDesc.ofNamed(
                ConstantDescs.BSM_CLASS_DATA_AT,
                "_",
                ConstantDescs.CD_Object,
                index
        );
        cob.ldc(condy);
        if (!ConstantDescs.CD_Object.equals(targetType)) {
            cob.checkcast(targetType);
        }
    }

    static XPathNode resolveAst(XPathNode ast, String expr, Stylesheet stylesheet) {
        XPathNode node = ast;
        if (node == null && expr != null && !expr.isEmpty()) {
            if (stylesheet != null && stylesheet.namespaces() != null && !stylesheet.namespaces().isEmpty()) {
                node = XPathParser.parse(expr, null, stylesheet.namespaces());
            } else {
                node = XPathParser.parse(expr);
            }
        }
        if (node != null) {
            return ConstantFolder.foldExpression(node);
        }
        return null;
    }

    static XPathNode resolvePatternAst(XPathNode ast, String pattern, String defaultNamespace, Stylesheet stylesheet) {
        XPathNode node = ast;
        if (node == null && pattern != null && !pattern.isEmpty()) {
            if (stylesheet != null && stylesheet.namespaces() != null && !stylesheet.namespaces().isEmpty()) {
                node = XPathParser.parse(pattern, defaultNamespace, stylesheet.namespaces());
            } else {
                node = XPathParser.parse(pattern, defaultNamespace);
            }
        }
        if (node != null) {
            return ConstantFolder.foldExpression(node);
        }
        return null;
    }

    static void emitPatternNode(CodeBuilder cob, StylesheetConstantPool pool, XPathNode pattern, ClassDesc cdXPathNode) {
        if (pattern == null) {
            cob.aconst_null();
            return;
        }
        switch (pattern) {
            case ArgumentPlaceholder aph -> emitLoadConstant(cob, pool.registerPattern(aph), cdXPathNode);
            case ArrayConstructorExpr ace -> emitLoadConstant(cob, pool.registerPattern(ace), cdXPathNode);
            case ArrowExpr ae -> emitLoadConstant(cob, pool.registerPattern(ae), cdXPathNode);
            case BinaryExpr bin -> emitLoadConstant(cob, pool.registerPattern(bin), cdXPathNode);
            case CastExpr ce -> emitLoadConstant(cob, pool.registerPattern(ce), cdXPathNode);
            case CastableExpr ce -> emitLoadConstant(cob, pool.registerPattern(ce), cdXPathNode);
            case ContextItemExpr ci -> emitLoadConstant(cob, pool.registerPattern(ci), cdXPathNode);
            case DynamicFunctionCallExpr dfc -> emitLoadConstant(cob, pool.registerPattern(dfc), cdXPathNode);
            case EmptySequenceExpr es -> emitLoadConstant(cob, pool.registerPattern(es), cdXPathNode);
            case FilterExpr fe -> emitLoadConstant(cob, pool.registerPattern(fe), cdXPathNode);
            case ForExpr fe -> emitLoadConstant(cob, pool.registerPattern(fe), cdXPathNode);
            case FunctionCallExpr fn -> emitLoadConstant(cob, pool.registerPattern(fn), cdXPathNode);
            case IfExpr ife -> emitLoadConstant(cob, pool.registerPattern(ife), cdXPathNode);
            case InlineFunctionExpr ife -> emitLoadConstant(cob, pool.registerPattern(ife), cdXPathNode);
            case InstanceOfExpr ioe -> emitLoadConstant(cob, pool.registerPattern(ioe), cdXPathNode);
            case LetExpr le -> emitLoadConstant(cob, pool.registerPattern(le), cdXPathNode);
            case LiteralExpr lit -> emitLoadConstant(cob, pool.registerPattern(lit), cdXPathNode);
            case LookupExpr lke -> emitLoadConstant(cob, pool.registerPattern(lke), cdXPathNode);
            case MapConstructorExpr mce -> emitLoadConstant(cob, pool.registerPattern(mce), cdXPathNode);
            case NamedFunctionRefExpr nfr -> emitLoadConstant(cob, pool.registerPattern(nfr), cdXPathNode);
            case PathExpr pe -> emitLoadConstant(cob, pool.registerPattern(pe), cdXPathNode);
            case QuantifiedExpr qe -> emitLoadConstant(cob, pool.registerPattern(qe), cdXPathNode);
            case SequenceConstructorExpr sce -> emitLoadConstant(cob, pool.registerPattern(sce), cdXPathNode);
            case SimpleMapExpr sme -> emitLoadConstant(cob, pool.registerPattern(sme), cdXPathNode);
            case StepExpr se -> emitLoadConstant(cob, pool.registerPattern(se), cdXPathNode);
            case TreatExpr te -> emitLoadConstant(cob, pool.registerPattern(te), cdXPathNode);
            case UnaryExpr un -> emitLoadConstant(cob, pool.registerPattern(un), cdXPathNode);
            case VariableRefExpr vr -> emitLoadConstant(cob, pool.registerPattern(vr), cdXPathNode);
            case WildcardExpr wc -> emitLoadConstant(cob, pool.registerPattern(wc), cdXPathNode);
        }
    }

    static void emitXPathNode(CodeBuilder cob, StylesheetConstantPool pool, XPathNode ast, ClassDesc cdXPathNode) {
        if (ast == null) {
            cob.aconst_null();
            return;
        }
        switch (ast) {
            case ArgumentPlaceholder aph -> emitLoadConstant(cob, pool.registerXPath(aph), cdXPathNode);
            case ArrayConstructorExpr ace -> emitLoadConstant(cob, pool.registerXPath(ace), cdXPathNode);
            case ArrowExpr ae -> emitLoadConstant(cob, pool.registerXPath(ae), cdXPathNode);
            case BinaryExpr bin -> emitLoadConstant(cob, pool.registerXPath(bin), cdXPathNode);
            case CastExpr ce -> emitLoadConstant(cob, pool.registerXPath(ce), cdXPathNode);
            case CastableExpr ce -> emitLoadConstant(cob, pool.registerXPath(ce), cdXPathNode);
            case ContextItemExpr ci -> emitLoadConstant(cob, pool.registerXPath(ci), cdXPathNode);
            case DynamicFunctionCallExpr dfc -> emitLoadConstant(cob, pool.registerXPath(dfc), cdXPathNode);
            case EmptySequenceExpr es -> emitLoadConstant(cob, pool.registerXPath(es), cdXPathNode);
            case FilterExpr fe -> emitLoadConstant(cob, pool.registerXPath(fe), cdXPathNode);
            case ForExpr fe -> emitLoadConstant(cob, pool.registerXPath(fe), cdXPathNode);
            case FunctionCallExpr fn -> emitLoadConstant(cob, pool.registerXPath(fn), cdXPathNode);
            case IfExpr ife -> emitLoadConstant(cob, pool.registerXPath(ife), cdXPathNode);
            case InlineFunctionExpr ife -> emitLoadConstant(cob, pool.registerXPath(ife), cdXPathNode);
            case InstanceOfExpr ioe -> emitLoadConstant(cob, pool.registerXPath(ioe), cdXPathNode);
            case LetExpr le -> emitLoadConstant(cob, pool.registerXPath(le), cdXPathNode);
            case LiteralExpr lit -> emitLoadConstant(cob, pool.registerXPath(lit), cdXPathNode);
            case LookupExpr lke -> emitLoadConstant(cob, pool.registerXPath(lke), cdXPathNode);
            case MapConstructorExpr mce -> emitLoadConstant(cob, pool.registerXPath(mce), cdXPathNode);
            case NamedFunctionRefExpr nfr -> emitLoadConstant(cob, pool.registerXPath(nfr), cdXPathNode);
            case PathExpr pe -> emitLoadConstant(cob, pool.registerXPath(pe), cdXPathNode);
            case QuantifiedExpr qe -> emitLoadConstant(cob, pool.registerXPath(qe), cdXPathNode);
            case SequenceConstructorExpr sce -> emitLoadConstant(cob, pool.registerXPath(sce), cdXPathNode);
            case SimpleMapExpr sme -> emitLoadConstant(cob, pool.registerXPath(sme), cdXPathNode);
            case StepExpr se -> emitLoadConstant(cob, pool.registerXPath(se), cdXPathNode);
            case TreatExpr te -> emitLoadConstant(cob, pool.registerXPath(te), cdXPathNode);
            case UnaryExpr un -> emitLoadConstant(cob, pool.registerXPath(un), cdXPathNode);
            case VariableRefExpr vr -> emitLoadConstant(cob, pool.registerXPath(vr), cdXPathNode);
            case WildcardExpr wc -> emitLoadConstant(cob, pool.registerXPath(wc), cdXPathNode);
        }
    }

    static void emitXPathNodeArray(CodeBuilder cob, StylesheetConstantPool pool, XPathNode[] asts, ClassDesc cdXPathNode) {
        if (asts == null) {
            cob.aconst_null();
            return;
        }
        cob.loadConstant(asts.length);
        cob.anewarray(cdXPathNode);
        for (int i = 0; i < asts.length; i++) {
            cob.dup();
            cob.loadConstant(i);
            emitXPathNode(cob, pool, asts[i], cdXPathNode);
            cob.aastore();
        }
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
                          String defaultMode) {
        emitInstructions(cob, thisClass, instructions, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence,
                cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap,
                iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap,
                namedTemplateMethodMap, defaultMode, null);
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
                          ChunkManager chunkManager) {
        InstructionBytecodeCompiler.emitInstructions(cob, thisClass, instructions, cdController, cdNodeStore,
                cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap.get(),
                chunkManager);
    }

    static boolean isTrulyStatic(XsltInstruction inst) {
        if (inst instanceof LiteralText || inst instanceof TextInstruction) {
            return true;
        }
        return false;
    }

    static List<VariableInstruction> sortGlobalVariables(List<VariableInstruction> vars) {
        if (vars == null || vars.size() <= 1) return vars;

        Map<String, VariableInstruction> byName = new java.util.LinkedHashMap<>();
        for (VariableInstruction v : vars) {
            byName.put(v.name(), v);
        }
        vars = new ArrayList<>(byName.values());

        Map<String, java.util.Set<String>> deps = new HashMap<>();
        for (VariableInstruction v : vars) {
            deps.put(v.name(), new java.util.HashSet<>());
        }

        java.util.regex.Pattern varRefPat = java.util.regex.Pattern.compile("\\$([a-zA-Z_][a-zA-Z0-9_.-]*)");
        for (VariableInstruction v : vars) {
            java.util.Set<String> d = deps.get(v.name());
            if (v.select() != null) {
                java.util.regex.Matcher m = varRefPat.matcher(v.select());
                while (m.find()) {
                    String ref = m.group(1);
                    if (byName.containsKey(ref) && !ref.equals(v.name())) {
                        d.add(ref);
                    }
                }
            }
        }

        List<VariableInstruction> result = new ArrayList<>();
        java.util.Set<String> resolved = new java.util.HashSet<>();

        boolean progress = true;
        while (result.size() < vars.size() && progress) {
            progress = false;
            for (VariableInstruction v : vars) {
                if (resolved.contains(v.name())) continue;
                java.util.Set<String> d = deps.get(v.name());
                if (resolved.containsAll(d)) {
                    result.add(v);
                    resolved.add(v.name());
                    progress = true;
                }
            }
        }

        for (VariableInstruction v : vars) {
            if (!resolved.contains(v.name())) {
                result.add(v);
            }
        }

        return result;
    }




    public static Executable buildExecutable(Stylesheet stylesheet) {
        return buildExecutable(stylesheet, null);
    }

    public static Executable buildExecutable(Stylesheet stylesheet, NamePool namePool) {
        StaticContext staticContext = new StaticContext(
                stylesheet.baseUri(),
                stylesheet.defaultCollation(),
                null,
                null,
                stylesheet.namespaces(),
                stylesheet.isBackwardsCompatible()
        );
        List<de.lyca.dagny.runtime.transform.FunctionDefinition> functions =
                stylesheet.functions() != null ? new ArrayList<>(stylesheet.functions()) : List.of();
        Map<StructuredQName, de.lyca.dagny.runtime.transform.KeyDefinition> keys = new LinkedHashMap<>();
        if (stylesheet.keys() != null) {
            int keyIdx = 0;
            for (var k : stylesheet.keys()) {
                keys.put(new StructuredQName("", String.valueOf(keyIdx++), k.name()), k);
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
                if (java.util.Objects.equals(t.mode(), mode) || ("#default".equals(mode) && t.mode() == null)) {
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
                stylesheet.stylesheetStore()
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
