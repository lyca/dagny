package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;

import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;

import java.lang.classfile.ClassFile;
import java.lang.classfile.TypeKind;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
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

    private static final AtomicLong CLASS_COUNTER = new AtomicLong(1);
    private static final ThreadLocal<Integer> NEXT_LOCAL_SLOT = ThreadLocal.withInitial(() -> 20);
    private final ThreadLocal<Map<MergeInstruction, Integer>> currentMergeIndexMap = ThreadLocal.withInitial(IdentityHashMap::new);
    private final ByteArrayClassLoader classLoader;

    public BytecodeCompiler() {
        this(new ByteArrayClassLoader(BytecodeCompiler.class.getClassLoader()));
    }

    public BytecodeCompiler(ByteArrayClassLoader classLoader) {
        this.classLoader = classLoader;
    }

    public CompiledStylesheet compile(Stylesheet stylesheet) {
        TextNodeCompiler.stripWhitespace(stylesheet);
        String className = "de.lyca.dagny.generated.GeneratedStylesheet_" + CLASS_COUNTER.getAndIncrement();
        BytecodeRuntimeHelper.registerStylesheetFunctions(className, stylesheet.functions());
        BytecodeRuntimeHelper.registerStylesheet(className, stylesheet);
        BytecodeRuntimeHelper.registerStylesheetAttributeSets(className, stylesheet.attributeSets());
        BytecodeRuntimeHelper.registerStylesheetKeys(className, stylesheet.keys());
        BytecodeRuntimeHelper.registerStylesheetAccumulators(className, stylesheet.accumulators());
        BytecodeRuntimeHelper.registerWhitespaceFilter(className, stylesheet.createWhitespaceFilter());
        registerDynamicContexts(className, stylesheet);
        try {
            byte[] bytes = generateClassBytes(stylesheet, className);
            Class<?> clazz = classLoader.defineClass(className, bytes);
            Constructor<?> constructor = clazz.getDeclaredConstructor();
            return (CompiledStylesheet) constructor.newInstance();
        } catch (Throwable e) {
            BytecodeRuntimeHelper.unregisterStylesheet(className);
            if (e instanceof RuntimeException re) throw re;
            throw new IllegalStateException("Failed to instantiate compiled stylesheet: " + className, e);
        }
    }

    private record PrioritizedRule(TemplateRule rule, int originalIndex, int declarationOrder) {}

    public byte[] generateClassBytes(Stylesheet stylesheet, String className) {
        TextNodeCompiler.stripWhitespace(stylesheet);
        ClassDesc thisClass = ClassDesc.of(className);
        ClassDesc superClass = ConstantDescs.CD_Object;
        ClassDesc compiledStylesheetInterface = ClassDesc.of("de.lyca.dagny.runtime.transform.CompiledStylesheet");

        ClassDesc cdNodeStore = ClassDesc.of("de.lyca.dagny.runtime.nodestore.NodeStore");
        ClassDesc cdXmlSerializer = ClassDesc.of("de.lyca.dagny.runtime.serializer.XmlSerializer");
        ClassDesc cdCharSequence = ClassDesc.of("java.lang.CharSequence");
        ClassDesc cdHelper = ClassDesc.of("de.lyca.dagny.compiler.codegen.BytecodeRuntimeHelper");

        MethodTypeDesc templateType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer);
        MethodTypeDesc applyTemplatesType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer);
        MethodTypeDesc transformType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, cdXmlSerializer);
        MethodTypeDesc transformWithModeType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_String, cdXmlSerializer);
            MethodTypeDesc transformWithModeAndTemplateType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXmlSerializer);
        MethodTypeDesc applyTemplatesSelectType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXmlSerializer
        );
        MethodTypeDesc applyTemplatesSelectAndSortType = MethodTypeDesc.of(
                ConstantDescs.CD_void,
                cdNodeStore,
                ConstantDescs.CD_int,
                ConstantDescs.CD_String,
                ConstantDescs.CD_String.arrayType(),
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
                ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer
        );

        MethodTypeDesc analyzeStringType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXmlSerializer
        );
        ClassDesc cdSegment = cdHelper.nested("AnalyzeStringSegment");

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
        System.out.println("DEBUG compile: forEachGroupList size=" + forEachGroupList.size());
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
                TemplateRule rule = stylesheet.templates().get(i);
                int ruleRank = originalIndexToRank.getOrDefault(i, -1);
                clb.withMethodBody("template_" + i, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    if ("abstract".equals(rule.visibility())) {
                        cob.loadConstant(rule.name() != null ? rule.name() : "");
                        cob.invokestatic(cdHelper, "throwAbstractTemplateError", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        cob.return_();
                        return;
                    }
                    if (rule.backwardsCompatible()) {
                        cob.iconst_1();
                        cob.invokestatic(cdHelper, "pushBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
                    }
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
                    cob.invokestatic(cdHelper, "enterTemplate", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_double, ConstantDescs.CD_String));
                    if (rule.contextItemAbsent()) {
                        cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    if (rule.defaultCollation() != null) {
                        cob.loadConstant(rule.defaultCollation());
                        cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    if (rule.baseUri() != null) {
                        cob.loadConstant(rule.baseUri());
                        cob.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    emitInstructions(cob, thisClass, rule.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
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
                    cob.aload(3);
                    cob.invokestatic(cdHelper, "exitTemplate", MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer));
                    if (rule.backwardsCompatible()) {
                        cob.invokestatic(cdHelper, "popBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    cob.return_();
                });
            }

            // Synthesize methods for each ForEachInstruction: forEach_i and forEachBody_i
            for (int i = 0; i < forEachList.size(); i++) {
                ForEachInstruction fe = forEachList.get(i);
                final int feIdx = i;

                // forEach_i(NodeStore store, int contextNode, String select, XmlSerializer serializer)
                clb.withMethodBody("forEach_" + feIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                    if (fe.defaultCollation() != null) {
                        cob.loadConstant(fe.defaultCollation());
                        cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.aload(3); // select
                    if (fe.xpathDefaultNamespace() != null) {
                        cob.loadConstant(fe.xpathDefaultNamespace());
                    } else {
                        cob.aconst_null();
                    }
                    cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    cob.astore(5); // nodes array in slot 5

                    if (fe.sorts() != null && !fe.sorts().isEmpty()) {
                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.aload(5); // nodes
                        emitStringArray(cob, fe.sorts().stream().map(SortInstruction::select).toList());
                        emitStringArray(cob, fe.sorts().stream().map(SortInstruction::order).toList());
                        emitStringArray(cob, fe.sorts().stream().map(SortInstruction::dataType).toList());
                        emitStringArray(cob, fe.sorts().stream().map(SortInstruction::lang).toList());
                        emitStringArray(cob, fe.sorts().stream().map(SortInstruction::caseOrder).toList());
                        emitStringArray(cob, fe.sorts().stream().map(SortInstruction::collation).toList());
                        if (fe.defaultCollation() != null) cob.ldc(fe.defaultCollation()); else cob.aconst_null();
                        cob.invokestatic(cdHelper, "sortNodes", MethodTypeDesc.of(
                                ConstantDescs.CD_int.arrayType(),
                                cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int.arrayType(),
                                ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
                                ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
                                ConstantDescs.CD_String
                        ));
                        cob.astore(5); // sorted nodes in slot 5
                    }

                    // int j = 0 (slot 6)
                    cob.iconst_0();
                    cob.istore(6);

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();

                    cob.goto_(loopCheck);

                    cob.labelBinding(loopBody);
                    // pushIteration(j + 1, nodes.length)
                    cob.iload(6);
                    cob.iconst_1();
                    cob.iadd();
                    cob.aload(5);
                    cob.arraylength();
                    cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                    // this.forEachBody_i(store, nodes[j], serializer)
                    cob.aload(0); // this
                    cob.aload(1); // store
                    cob.aload(5); // nodes
                    cob.iload(6); // j
                    cob.iaload(); // nodes[j]
                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, "forEachBody_" + feIdx, templateType);

                    // popIteration()
                    cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // j++
                    cob.iinc(6, 1);

                    cob.labelBinding(loopCheck);
                    cob.iload(6); // j
                    cob.aload(5); // nodes
                    cob.arraylength();
                    cob.if_icmplt(loopBody);

                    if (fe.defaultCollation() != null) {
                        cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    cob.return_();
                });

                // forEachBody_i(NodeStore store, int contextNode, XmlSerializer serializer)
                clb.withMethodBody("forEachBody_" + feIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    if (fe.defaultCollation() != null) {
                        cob.loadConstant(fe.defaultCollation());
                        cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    emitInstructions(cob, thisClass, fe.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
                    if (fe.defaultCollation() != null) {
                        cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    cob.invokestatic(cdHelper, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });
            }

            // Synthesize methods for each ForEachGroupInstruction: forEachGroup_i and forEachGroupBody_i
            ClassDesc cdGroupState = cdHelper.nested("GroupExecutionState");
            for (int i = 0; i < forEachGroupList.size(); i++) {
                ForEachGroupInstruction feg = forEachGroupList.get(i);
                final int fegIdx = i;

                // forEachGroup_i(NodeStore store, int contextNode, String select, XmlSerializer serializer)
                clb.withMethodBody("forEachGroup_" + fegIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.aload(3); // select
                    if (feg.groupBy() != null) cob.ldc(feg.groupBy()); else cob.aconst_null();
                    if (feg.groupAdjacent() != null) cob.ldc(feg.groupAdjacent()); else cob.aconst_null();
                    if (feg.groupStartingWith() != null) cob.ldc(feg.groupStartingWith()); else cob.aconst_null();
                    if (feg.groupEndingWith() != null) cob.ldc(feg.groupEndingWith()); else cob.aconst_null();
                    if (feg.collation() != null) cob.ldc(feg.collation()); else cob.aconst_null();
                    if (feg.defaultCollation() != null) cob.ldc(feg.defaultCollation()); else cob.aconst_null();
                    cob.loadConstant(feg.composite() ? 1 : 0);

                    if (feg.sorts() != null && !feg.sorts().isEmpty()) {
                        emitStringArray(cob, feg.sorts().stream().map(SortInstruction::select).toList());
                        emitStringArray(cob, feg.sorts().stream().map(SortInstruction::order).toList());
                        emitStringArray(cob, feg.sorts().stream().map(SortInstruction::dataType).toList());
                    } else {
                        cob.aconst_null();
                        cob.aconst_null();
                        cob.aconst_null();
                    }

                    cob.invokestatic(cdHelper, "prepareForEachGroup", MethodTypeDesc.of(
                            cdGroupState,
                            cdNodeStore,
                            ConstantDescs.CD_int,
                            ConstantDescs.CD_String,
                            ConstantDescs.CD_String,
                            ConstantDescs.CD_String,
                            ConstantDescs.CD_String,
                            ConstantDescs.CD_String,
                            ConstantDescs.CD_String,
                            ConstantDescs.CD_String,
                            ConstantDescs.CD_boolean,
                            ConstantDescs.CD_String.arrayType(),
                            ConstantDescs.CD_String.arrayType(),
                            ConstantDescs.CD_String.arrayType()
                    ));
                    cob.astore(5); // GroupExecutionState in slot 5

                    // int g = 0 in slot 6
                    cob.iconst_0();
                    cob.istore(6);

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();

                    cob.goto_(loopCheck);

                    cob.labelBinding(loopBody);
                    // state.enterGroup(g, bindGroup, bindGroupingKey)
                    cob.aload(5);
                    cob.iload(6);
                    if (feg.bindGroup() != null) cob.ldc(feg.bindGroup()); else cob.aconst_null();
                    if (feg.bindGroupingKey() != null) cob.ldc(feg.bindGroupingKey()); else cob.aconst_null();
                    cob.invokevirtual(cdGroupState, "enterGroup", MethodTypeDesc.of(
                            ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String
                    ));

                    // this.forEachGroupBody_i(store, state.getGroupInitialNode(g), serializer)
                    cob.aload(0); // this
                    cob.aload(1); // store
                    cob.aload(5); // state
                    cob.iload(6); // g
                    cob.invokevirtual(cdGroupState, "getGroupInitialNode", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, "forEachGroupBody_" + fegIdx, templateType);

                    // state.exitGroup()
                    cob.aload(5);
                    cob.invokevirtual(cdGroupState, "exitGroup", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // g++
                    cob.iinc(6, 1);

                    cob.labelBinding(loopCheck);
                    cob.iload(6);
                    cob.aload(5);
                    cob.invokevirtual(cdGroupState, "groupCount", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.if_icmplt(loopBody);

                    cob.return_();
                });

                // forEachGroupBody_i(NodeStore store, int contextNode, XmlSerializer serializer)
                clb.withMethodBody("forEachGroupBody_" + fegIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, feg.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
                    cob.invokestatic(cdHelper, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });
            }

            // Synthesize methods for each IterateInstruction: iterate_i, iterateBody_i, and optionally iterateOnCompletion_i
            for (int i = 0; i < iterateList.size(); i++) {
                IterateInstruction iter = iterateList.get(i);
                final int iterIdx = i;

                // iterate_i(NodeStore store, int contextNode, String select, XmlSerializer serializer)
                clb.withMethodBody("iterate_" + iterIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.aload(3); // select
                    cob.aconst_null();
                    cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    cob.astore(5); // nodes array in slot 5

                    // pushIterateScope()
                    cob.invokestatic(cdHelper, "pushIterateScope", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // Initialize iteration parameters
                    for (ParamInstruction param : iter.params()) {
                        if (param.select() != null) {
                            cob.aload(1); // store
                            cob.iload(2); // contextNode
                            cob.loadConstant(param.name());
                            cob.loadConstant(param.select());
                            cob.invokestatic(cdHelper, "bindIterateParam", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        } else {
                            StringBuilder sb = new StringBuilder();
                            for (XsltInstruction child : param.body()) {
                                if (child instanceof LiteralText lt) sb.append(lt.text());
                                else if (child instanceof TextInstruction ti) sb.append(ti.text());
                            }
                            cob.loadConstant(param.name());
                            cob.loadConstant(sb.toString());
                            cob.invokestatic(cdHelper, "bindIterateParamLiteral", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        }
                    }

                    // int j = 0 (slot 6)
                    cob.iconst_0();
                    cob.istore(6);

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();
                    Label loopBreak = cob.newLabel();
                    Label loopEnd = cob.newLabel();

                    cob.goto_(loopCheck);

                    cob.labelBinding(loopBody);
                    // pushIteration(j + 1, nodes.length)
                    cob.iload(6);
                    cob.iconst_1();
                    cob.iadd();
                    cob.aload(5);
                    cob.arraylength();
                    cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                    // this.iterateBody_i(store, nodes[j], serializer)
                    cob.aload(0); // this
                    cob.aload(1); // store
                    cob.aload(5); // nodes
                    cob.iload(6); // j
                    cob.iaload(); // nodes[j]
                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, "iterateBody_" + iterIdx, templateType);

                    // popIteration()
                    cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // Check if break occurred:
                    cob.invokestatic(cdHelper, "isIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                    cob.ifne(loopBreak);

                    // Advance next iteration parameters
                    cob.invokestatic(cdHelper, "advanceIterateParams", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // j++
                    cob.iinc(6, 1);

                    cob.labelBinding(loopCheck);
                    cob.iload(6); // j
                    cob.aload(5); // nodes
                    cob.arraylength();
                    cob.if_icmplt(loopBody);

                    // Loop completed normally (no break): execute on-completion if present
                    if (iter.onCompletion() != null) {
                        cob.aload(0); // this
                        cob.aload(1); // store
                        cob.loadConstant(-1); // context item is undefined in on-completion
                        cob.aload(4); // serializer
                        cob.invokevirtual(thisClass, "iterateOnCompletion_" + iterIdx, templateType);
                    }
                    cob.goto_(loopEnd);

                    cob.labelBinding(loopBreak);
                    cob.invokestatic(cdHelper, "clearIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_void));

                    cob.labelBinding(loopEnd);
                    cob.invokestatic(cdHelper, "popIterateScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });

                // iterateBody_i(NodeStore store, int contextNode, XmlSerializer serializer)
                clb.withMethodBody("iterateBody_" + iterIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, iter.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
                    cob.invokestatic(cdHelper, "exitIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });

                // iterateOnCompletion_i(NodeStore store, int contextNode, XmlSerializer serializer)
                if (iter.onCompletion() != null) {
                    clb.withMethodBody("iterateOnCompletion_" + iterIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                        cob.invokestatic(cdHelper, "enterIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void));
                        if (iter.onCompletion().select() != null) {
                            cob.aload(1); // store
                            cob.iload(2); // contextNode
                            cob.loadConstant(iter.onCompletion().select());
                            cob.aload(3); // serializer
                            cob.invokestatic(cdHelper, "sequence",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer));
                        }
                        if (iter.onCompletion().body() != null && !iter.onCompletion().body().isEmpty()) {
                            emitInstructions(cob, thisClass, iter.onCompletion().body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
                        }
                        cob.invokestatic(cdHelper, "exitIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.return_();
                    });
                }
            }

            for (int i = 0; i < analyzeStringList.size(); i++) {
                final int asiIdx = i;
                AnalyzeStringInstruction asi = analyzeStringList.get(i);

                // analyzeStringMatching_i(NodeStore store, int contextNode, XmlSerializer serializer)
                if (asi.matchingSubstring() != null && !asi.matchingSubstring().isEmpty()) {
                    clb.withMethodBody("analyzeStringMatching_" + asiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                        emitInstructions(cob, thisClass, asi.matchingSubstring(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
                        cob.return_();
                    });
                }

                // analyzeStringNonMatching_i(NodeStore store, int contextNode, XmlSerializer serializer)
                if (asi.nonMatchingSubstring() != null && !asi.nonMatchingSubstring().isEmpty()) {
                    clb.withMethodBody("analyzeStringNonMatching_" + asiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                        emitInstructions(cob, thisClass, asi.nonMatchingSubstring(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
                        cob.return_();
                    });
                }

                clb.withMethodBody("analyzeString_" + asiIdx, analyzeStringType, ClassFile.ACC_PUBLIC, cob -> {
                    // Args: 0: this, 1: store, 2: contextNode, 3: select, 4: regex, 5: flags, 6: serializer
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.aload(3); // select
                    cob.aload(4); // regex
                    cob.aload(5); // flags
                    cob.invokestatic(cdHelper, "prepareAnalyzeStringSegments", MethodTypeDesc.of(
                            ClassDesc.of("java.util.List"), cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String
                    ));
                    cob.astore(7); // segments list in slot 7

                    cob.aload(7);
                    cob.invokeinterface(ClassDesc.of("java.util.List"), "size", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.istore(8); // totalSegments in slot 8

                    cob.iconst_0();
                    cob.istore(9); // s = 0 in slot 9

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();

                    cob.goto_(loopCheck);
                    cob.labelBinding(loopBody);

                    cob.aload(7);
                    cob.iload(9);
                    cob.invokeinterface(ClassDesc.of("java.util.List"), "get", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_int));
                    cob.checkcast(cdSegment);
                    cob.astore(10); // segment in slot 10

                    cob.aload(10);
                    cob.invokevirtual(cdSegment, "synthId", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.istore(11); // synthId in slot 11

                    // pushIteration(s + 1, totalSegments)
                    cob.iload(9);
                    cob.iconst_1();
                    cob.iadd();
                    cob.iload(8);
                    cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                    cob.invokestatic(cdHelper, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));

                    cob.aload(10);
                    cob.invokevirtual(cdSegment, "groups", MethodTypeDesc.of(ConstantDescs.CD_String.arrayType()));
                    cob.invokestatic(cdHelper, "pushRegexGroups", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String.arrayType()));

                    Label isNonMatch = cob.newLabel();
                    Label endBranch = cob.newLabel();

                    cob.aload(10);
                    cob.invokevirtual(cdSegment, "isMatch", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                    cob.ifeq(isNonMatch);

                    // matching branch: call analyzeStringMatching_i(store, synthId, serializer)
                    if (asi.matchingSubstring() != null && !asi.matchingSubstring().isEmpty()) {
                        cob.aload(0); // this
                        cob.aload(1); // store
                        cob.iload(11); // synthId (contextNode)
                        cob.aload(6); // serializer
                        cob.invokevirtual(thisClass, "analyzeStringMatching_" + asiIdx, templateType);
                    }
                    cob.goto_(endBranch);

                    cob.labelBinding(isNonMatch);
                    // non-matching branch: call analyzeStringNonMatching_i(store, synthId, serializer)
                    if (asi.nonMatchingSubstring() != null && !asi.nonMatchingSubstring().isEmpty()) {
                        cob.aload(0); // this
                        cob.aload(1); // store
                        cob.iload(11); // synthId (contextNode)
                        cob.aload(6); // serializer
                        cob.invokevirtual(thisClass, "analyzeStringNonMatching_" + asiIdx, templateType);
                    }

                    cob.labelBinding(endBranch);
                    cob.invokestatic(cdHelper, "popRegexGroups", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                    cob.iinc(9, 1); // s++

                    cob.labelBinding(loopCheck);
                    cob.iload(9);
                    cob.iload(8);
                    cob.if_icmplt(loopBody);

                    cob.return_();
                });
            }

            for (int i = 0; i < sourceDocumentList.size(); i++) {
                final int sdiIdx = i;
                SourceDocumentInstruction sdi = sourceDocumentList.get(i);

                clb.withMethodBody("sourceDocument_" + sdiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant(sdi.hrefAvt() != null ? sdi.hrefAvt() : "");
                    cob.loadConstant(sdi.baseUri() != null ? sdi.baseUri() : "");
                    cob.invokestatic(cdHelper, "loadSourceDocument",
                            MethodTypeDesc.of(cdNodeStore, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    cob.astore(4); // loadedStore in slot 4

                    if (sdi.children() != null && !sdi.children().isEmpty()) {
                        cob.aload(4);
                        cob.invokeinterface(cdNodeStore, "getDocumentNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                        cob.istore(5); // docNode in slot 5

                        cob.iconst_1();
                        cob.iconst_1();
                        cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                        cob.aload(0); // this
                        cob.aload(4); // loadedStore
                        cob.iload(5); // docNode
                        cob.aload(3); // serializer
                        cob.invokevirtual(thisClass, "sourceDocumentBody_" + sdiIdx, templateType);

                        cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    cob.return_();
                });

                clb.withMethodBody("sourceDocumentBody_" + sdiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, sdi.children(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                            forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                            sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
                    cob.invokestatic(cdHelper, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });
            }

            // Synthesize methods for each MergeInstruction: merge_i and mergeAction_i
            ClassDesc cdMergeState = cdHelper.nested("MergeExecutionState");
            MethodTypeDesc mergeType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, cdXmlSerializer);

            for (int i = 0; i < mergeList.size(); i++) {
                MergeInstruction mi = mergeList.get(i);
                final int miIdx = i;

                // merge_i(NodeStore store, int contextNode, int mergeId, XmlSerializer serializer)
                clb.withMethodBody("merge_" + miIdx, mergeType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.iload(3); // mergeId
                    cob.invokestatic(cdHelper, "prepareMerge", MethodTypeDesc.of(
                            cdMergeState, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int
                    ));
                    cob.astore(5); // state in slot 5

                    // int g = 0 in slot 6
                    cob.iconst_0();
                    cob.istore(6);

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();

                    cob.goto_(loopCheck);

                    cob.labelBinding(loopBody);

                    // state.enterGroup(g)
                    cob.aload(5);
                    cob.iload(6);
                    cob.invokevirtual(cdMergeState, "enterGroup", MethodTypeDesc.of(
                            ConstantDescs.CD_void, ConstantDescs.CD_int
                    ));

                    // this.mergeAction_i(state.getGroupInitialStore(g), state.getGroupInitialNode(g), serializer)
                    cob.aload(0); // this
                    cob.aload(5); // state
                    cob.iload(6); // g
                    cob.invokevirtual(cdMergeState, "getGroupInitialStore", MethodTypeDesc.of(cdNodeStore, ConstantDescs.CD_int));
                    cob.aload(5); // state
                    cob.iload(6); // g
                    cob.invokevirtual(cdMergeState, "getGroupInitialNode", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, "mergeAction_" + miIdx, templateType);

                    // state.exitGroup()
                    cob.aload(5);
                    cob.invokevirtual(cdMergeState, "exitGroup", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // g++
                    cob.iinc(6, 1);

                    cob.labelBinding(loopCheck);
                    cob.iload(6);
                    cob.aload(5);
                    cob.invokevirtual(cdMergeState, "groupCount", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.if_icmplt(loopBody);

                    cob.return_();
                });

                // mergeAction_i(NodeStore store, int contextNode, XmlSerializer serializer)
                clb.withMethodBody("mergeAction_" + miIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, mi.actionChildren(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                            forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                            sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
                    cob.invokestatic(cdHelper, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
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
                            if (gv.baseUri() != null) {
                                cobVar.loadConstant(gv.baseUri());
                                cobVar.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                            }
                            emitInstructions(cobVar, thisClass, gv.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
                            cobVar.loadConstant(gv.name());
                            cobVar.aload(3);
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
                            cobVar.return_();
                        });
                    }
                }
            }

            // Synthesize applyTemplatesWithSelect(NodeStore store, int contextNode, String select, String mode, XmlSerializer serializer)V
            clb.withMethodBody("applyTemplatesWithSelect", applyTemplatesSelectType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "resolveStore", MethodTypeDesc.of(cdNodeStore, cdNodeStore, ConstantDescs.CD_int));
                cob.astore(1); // resolved store
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "resolveNodeId", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                cob.istore(2); // resolved contextNode

                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.aload(3); // select
                cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                cob.astore(6); // nodes array in slot 6

                // int i = 0 (slot 7)
                cob.iconst_0();
                cob.istore(7);

                Label loopCheck = cob.newLabel();
                Label loopBody = cob.newLabel();

                cob.goto_(loopCheck);

                cob.labelBinding(loopBody);
                cob.iload(7);
                cob.iconst_1();
                cob.iadd();
                cob.aload(6);
                cob.arraylength();
                cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                // this.applyTemplates(store, nodes[i], mode, serializer)
                cob.aload(0); // this
                cob.aload(1); // store
                cob.aload(6); // nodes
                cob.iload(7); // i
                cob.iaload(); // nodes[i]
                cob.aload(4); // mode
                cob.aload(5); // serializer
                cob.invokevirtual(thisClass, "applyTemplates", applyTemplatesType);

                cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                // i++
                cob.iinc(7, 1);

                cob.labelBinding(loopCheck);
                cob.iload(7); // i
                cob.aload(6); // nodes
                cob.arraylength();
                cob.if_icmplt(loopBody);

                cob.return_();
            });

            // Synthesize applyTemplatesWithSelectAndSort
            clb.withMethodBody("applyTemplatesWithSelectAndSort", applyTemplatesSelectAndSortType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "resolveStore", MethodTypeDesc.of(cdNodeStore, cdNodeStore, ConstantDescs.CD_int));
                cob.astore(1); // resolved store
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "resolveNodeId", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                cob.istore(2); // resolved contextNode

                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.aload(3); // select
                cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                cob.astore(13); // nodes in slot 13

                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.aload(13); // nodes
                cob.aload(4); // sortSelects
                cob.aload(5); // sortOrders
                cob.aload(6); // sortDataTypes
                cob.aload(7); // sortLangs
                cob.aload(8); // sortCaseOrders
                cob.aload(9); // sortCollations
                cob.aload(10); // defaultCollation
                cob.invokestatic(cdHelper, "sortNodes", MethodTypeDesc.of(
                        ConstantDescs.CD_int.arrayType(),
                        cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int.arrayType(),
                        ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
                        ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
                        ConstantDescs.CD_String
                ));
                cob.astore(13); // sorted nodes in slot 13

                // int i = 0 (slot 14)
                cob.iconst_0();
                cob.istore(14);

                Label loopCheck = cob.newLabel();
                Label loopBody = cob.newLabel();

                cob.goto_(loopCheck);

                cob.labelBinding(loopBody);
                cob.iload(14);
                cob.iconst_1();
                cob.iadd();
                cob.aload(13);
                cob.arraylength();
                cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                // this.applyTemplates(store, nodes[i], mode, serializer)
                cob.aload(0); // this
                cob.aload(1); // store
                cob.aload(13); // nodes
                cob.iload(14); // i
                cob.iaload(); // nodes[i]
                cob.aload(11); // mode
                cob.aload(12); // serializer
                cob.invokevirtual(thisClass, "applyTemplates", applyTemplatesType);

                cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                // i++
                cob.iinc(14, 1);

                cob.labelBinding(loopCheck);
                cob.iload(14); // i
                cob.aload(13); // nodes
                cob.arraylength();
                cob.if_icmplt(loopBody);

                cob.return_();
            });

            // Synthesize applyTemplates(NodeStore store, int contextNode, String mode, XmlSerializer serializer)V
            clb.withMethodBody("applyTemplates", applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
                Label validContext = cob.newLabel();
                cob.iload(2); // contextNode
                cob.ifge(validContext);
                cob.invokestatic(cdHelper, "throwAbsentContextItem", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.labelBinding(validContext);

                cob.aload(3); // mode
                cob.invokestatic(cdHelper, "normalizeMode", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(3);

                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "resolveStore", MethodTypeDesc.of(cdNodeStore, cdNodeStore, ConstantDescs.CD_int));
                cob.astore(1);

                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "resolveNodeId", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                cob.istore(2);

                // byte kind = store.getNodeKind(contextNode);
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "getNodeKind", MethodTypeDesc.of(ConstantDescs.CD_byte, cdNodeStore, ConstantDescs.CD_int));
                cob.istore(5); // kind in slot 5

                // Group sortedRules by (importPrecedence, priority)
                List<List<PrioritizedRule>> priorityGroups = new ArrayList<>();
                List<PrioritizedRule> currentGroup = new ArrayList<>();
                Integer currentPrecedence = null;
                Double currentPriority = null;
                for (PrioritizedRule pr : sortedRules) {
                    if (pr.rule().matchPattern() == null) continue;
                    if (currentPriority == null || currentPrecedence == null
                            || pr.rule().importPrecedence() != currentPrecedence
                            || Double.compare(pr.rule().priority(), currentPriority) != 0) {
                        if (!currentGroup.isEmpty()) {
                            priorityGroups.add(currentGroup);
                            currentGroup = new ArrayList<>();
                        }
                        currentPrecedence = pr.rule().importPrecedence();
                        currentPriority = pr.rule().priority();
                    }
                    currentGroup.add(pr);
                }
                if (!currentGroup.isEmpty()) {
                    priorityGroups.add(currentGroup);
                }

                // Prioritized user template rules dispatch with on-multiple-match conflict resolution
                for (List<PrioritizedRule> group : priorityGroups) {
                    for (int j = 0; j < group.size(); j++) {
                        PrioritizedRule pr = group.get(j);
                        TemplateRule r = pr.rule();
                        int i = pr.originalIndex();
                        String pattern = r.matchPattern();
                        Label nextRule = cob.newLabel();

                        // Check mode applicability: #all or exact mode match
                        if (!"#all".equals(r.mode())) {
                            cob.loadConstant(r.mode());
                            cob.aload(3); // mode
                            cob.invokevirtual(ConstantDescs.CD_String, "equals",
                                    MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                            cob.ifeq(nextRule);
                        }

                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.loadConstant(pattern);
                        if (r.xpathDefaultNamespace() != null) {
                            cob.loadConstant(r.xpathDefaultNamespace());
                        } else {
                            cob.aconst_null();
                        }
                        cob.invokestatic(cdHelper, "matchesPattern",
                                MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        cob.ifeq(nextRule);

                        // If there are other same-priority rules after this one, check on-multiple-match
                        boolean hasFailMode = stylesheet.modes().stream().anyMatch(m -> !"use-last".equals(m.onMultipleMatch()));
                        if (hasFailMode && j < group.size() - 1) {
                            List<PrioritizedRule> otherRules = new ArrayList<>();
                            for (int k = j + 1; k < group.size(); k++) {
                                otherRules.add(group.get(k));
                            }
                            Label proceedToExecute = cob.newLabel();
                            cob.loadConstant(className);
                            cob.aload(3); // mode
                            cob.invokestatic(cdHelper, "getModeOnMultipleMatch", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            cob.loadConstant("use-last");
                            cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                            cob.ifne(proceedToExecute); // If use-last, jump directly to execution

                            // If fail or error, check if another same-priority rule also matches
                            for (PrioritizedRule otherPr : otherRules) {
                                if (otherPr.rule().body() == pr.rule().body()) {
                                    continue;
                                }
                                Label checkNextOther = cob.newLabel();
                                if (!"#all".equals(otherPr.rule().mode())) {
                                    cob.loadConstant(otherPr.rule().mode());
                                    cob.aload(3); // mode
                                    cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                                    cob.ifeq(checkNextOther);
                                }
                                cob.aload(1); // store
                                cob.iload(2); // contextNode
                                cob.loadConstant(otherPr.rule().matchPattern());
                                if (otherPr.rule().xpathDefaultNamespace() != null) {
                                    cob.loadConstant(otherPr.rule().xpathDefaultNamespace());
                                } else {
                                    cob.aconst_null();
                                }
                                cob.invokestatic(cdHelper, "matchesPattern", MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                                cob.ifeq(checkNextOther);
                                // Another rule matched -> raise XTDE0540
                                cob.aload(3); // mode
                                cob.iload(2); // contextNode
                                cob.invokestatic(cdHelper, "raiseMultipleMatchError", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_int));
                                cob.labelBinding(checkNextOther);
                            }
                            cob.labelBinding(proceedToExecute);
                        }

                        // Matched!
                        cob.aload(3); // mode
                        cob.invokestatic(cdHelper, "pushMode", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        cob.aload(0); // this
                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.aload(4); // serializer
                        cob.invokevirtual(thisClass, "template_" + i, templateType);
                        cob.invokestatic(cdHelper, "popMode", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.return_();

                        cob.labelBinding(nextRule);
                    }
                }

                // If no user template rule matched, execute built-in rules for the mode:
                cob.aload(0); // this
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.aload(3); // mode
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            });

            // Synthesize applyImports(NodeStore store, int contextNode, String mode, XmlSerializer serializer)V
            clb.withMethodBody("applyImports", applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(3); // mode
                cob.invokestatic(cdHelper, "normalizeMode", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(3);

                cob.invokestatic(cdHelper, "getCurrentPrecedence", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.istore(5); // currentPrecedence in slot 5

                cob.invokestatic(cdHelper, "getCurrentMinPrecedence", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.istore(7); // currentMinPrecedence in slot 7

                Label hasPrec = cob.newLabel();
                cob.iload(5);
                cob.ifge(hasPrec);
                cob.invokestatic(cdHelper, "raiseNoCurrentTemplateRuleError", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.labelBinding(hasPrec);

                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "getNodeKind", MethodTypeDesc.of(ConstantDescs.CD_byte, cdNodeStore, ConstantDescs.CD_int));
                cob.istore(6); // kind in slot 6

                for (PrioritizedRule pr : sortedRules) {
                    TemplateRule r = pr.rule();
                    if (r.matchPattern() == null) continue;
                    int i = pr.originalIndex();
                    String pattern = r.matchPattern();
                    Label nextRule = cob.newLabel();

                    cob.loadConstant(r.importPrecedence());
                    cob.iload(5);
                    cob.if_icmpge(nextRule);

                    cob.loadConstant(r.importPrecedence());
                    cob.iload(7);
                    cob.if_icmplt(nextRule);

                    if (!"#all".equals(r.mode())) {
                        cob.loadConstant(r.mode());
                        cob.aload(3); // mode
                        cob.invokevirtual(ConstantDescs.CD_String, "equals",
                                MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                        cob.ifeq(nextRule);
                    }

                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant(pattern);
                    if (r.xpathDefaultNamespace() != null) {
                        cob.loadConstant(r.xpathDefaultNamespace());
                    } else {
                        cob.aconst_null();
                    }
                    cob.invokestatic(cdHelper, "matchesPattern",
                            MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    cob.ifeq(nextRule);

                    cob.aload(3); // mode
                    cob.invokestatic(cdHelper, "pushMode", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    cob.aload(0); // this
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, "template_" + i, templateType);
                    cob.invokestatic(cdHelper, "popMode", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();

                    cob.labelBinding(nextRule);
                }

                cob.aload(0); // this
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.aload(3); // mode
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            });


            // Synthesize nextMatch(NodeStore store, int contextNode, String mode, XmlSerializer serializer)V
            clb.withMethodBody("nextMatch", applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(3); // mode
                cob.invokestatic(cdHelper, "normalizeMode", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(3);

                cob.invokestatic(cdHelper, "getCurrentRuleRank", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.istore(5); // currentRank in slot 5

                Label hasRank = cob.newLabel();
                cob.iload(5);
                cob.ifge(hasRank);
                cob.invokestatic(cdHelper, "raiseNoCurrentTemplateRuleError", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.labelBinding(hasRank);

                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "getNodeKind", MethodTypeDesc.of(ConstantDescs.CD_byte, cdNodeStore, ConstantDescs.CD_int));
                cob.istore(6); // kind in slot 6

                for (int rank = 0; rank < sortedRules.size(); rank++) {
                    PrioritizedRule pr = sortedRules.get(rank);
                    TemplateRule r = pr.rule();
                    if (r.matchPattern() == null) continue;
                    int i = pr.originalIndex();
                    String pattern = r.matchPattern();
                    Label nextRule = cob.newLabel();

                    cob.loadConstant(rank);
                    cob.loadConstant(r.declarationId());
                    cob.loadConstant(r.priority());
                    cob.invokestatic(cdHelper, "isNextMatchCandidate", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_double));
                    cob.ifeq(nextRule);

                    if (!"#all".equals(r.mode())) {
                        cob.loadConstant(r.mode());
                        cob.aload(3); // mode
                        cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                        cob.ifeq(nextRule);
                    }

                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant(pattern);
                    if (r.xpathDefaultNamespace() != null) {
                        cob.loadConstant(r.xpathDefaultNamespace());
                    } else {
                        cob.aconst_null();
                    }
                    cob.invokestatic(cdHelper, "matchesPattern", MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    cob.ifeq(nextRule);

                    // Matched!
                    cob.aload(3); // mode
                    cob.invokestatic(cdHelper, "pushMode", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    cob.aload(0); // this
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, "template_" + i, templateType);
                    cob.invokestatic(cdHelper, "popMode", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();

                    cob.labelBinding(nextRule);
                }

                // If no rule matched, execute built-in rule for the mode
                cob.aload(0); // this
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.aload(3); // mode
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
                cob.return_();
            });

            // Synthesize executeBuiltinRule(NodeStore store, int contextNode, String mode, XmlSerializer serializer)V
            clb.withMethodBody("executeBuiltinRule", applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
                Label nonArray = cob.newLabel();
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "isArrayItem", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int));
                cob.ifeq(nonArray);
                cob.aload(0); cob.aload(1); cob.iload(2); cob.loadConstant("?*"); cob.aload(3); cob.aload(4);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.return_();
                cob.labelBinding(nonArray);

                Label nonMap = cob.newLabel();
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "isMapItem", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int));
                cob.ifeq(nonMap);
                cob.return_();
                cob.labelBinding(nonMap);

                cob.loadConstant(className);
                cob.aload(3); // mode
                cob.invokestatic(cdHelper, "getModeOnNoMatch", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(5); // strategy in slot 5

                Label nonAtomic = cob.newLabel();
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "isAtomicItem", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int));
                cob.ifeq(nonAtomic);

                Label atomicSkip = cob.newLabel();
                cob.aload(5);
                cob.loadConstant("deep-skip");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifne(atomicSkip);

                cob.aload(5);
                cob.loadConstant("shallow-skip");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifne(atomicSkip);

                Label notFailAtomic = cob.newLabel();
                cob.aload(5);
                cob.loadConstant("fail");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(notFailAtomic);
                cob.aload(3); // mode
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "raiseNoMatchError", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_int));
                cob.return_();

                cob.labelBinding(notFailAtomic);
                cob.iload(2); // contextNode
                cob.aload(4); // serializer
                cob.invokestatic(cdHelper, "outputAtomicItem", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, cdXmlSerializer));

                cob.labelBinding(atomicSkip);
                cob.return_();

                cob.labelBinding(nonAtomic);

                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "getNodeKind", MethodTypeDesc.of(ConstantDescs.CD_byte, cdNodeStore, ConstantDescs.CD_int));
                cob.istore(6); // kind in slot 6

                Label checkShallowSkip = cob.newLabel();
                Label checkFail = cob.newLabel();
                Label checkShallowCopy = cob.newLabel();
                Label checkDeepCopy = cob.newLabel();
                Label checkTextOnlyCopy = cob.newLabel();

                // 1. deep-skip
                cob.aload(5);
                cob.loadConstant("deep-skip");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(checkShallowSkip);
                Label deepSkipNonDoc = cob.newLabel();
                cob.iload(6);
                cob.iconst_0(); // DOCUMENT
                cob.if_icmpne(deepSkipNonDoc);
                cob.aload(0); cob.aload(1); cob.iload(2); cob.aconst_null(); cob.aload(3); cob.aload(4);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.labelBinding(deepSkipNonDoc);
                cob.return_();

                // 2. shallow-skip
                cob.labelBinding(checkShallowSkip);
                cob.aload(5);
                cob.loadConstant("shallow-skip");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(checkFail);
                Label shallowSkipContainer = cob.newLabel();
                Label shallowSkipNonContainer = cob.newLabel();
                cob.iload(6);
                cob.iconst_0(); // DOCUMENT
                cob.if_icmpeq(shallowSkipContainer);
                cob.iload(6);
                cob.iconst_1(); // ELEMENT
                cob.if_icmpne(shallowSkipNonContainer);
                cob.aload(0); cob.aload(1); cob.iload(2); cob.loadConstant("@*"); cob.aload(3); cob.aload(4);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.labelBinding(shallowSkipContainer);
                cob.aload(0); cob.aload(1); cob.iload(2); cob.aconst_null(); cob.aload(3); cob.aload(4);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.labelBinding(shallowSkipNonContainer);
                cob.return_();

                // 3. fail
                cob.labelBinding(checkFail);
                cob.aload(5);
                cob.loadConstant("fail");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(checkShallowCopy);
                Label failNonDoc = cob.newLabel();
                cob.iload(6);
                cob.iconst_0(); // DOCUMENT
                cob.if_icmpne(failNonDoc);
                cob.aload(0); cob.aload(1); cob.iload(2); cob.aconst_null(); cob.aload(3); cob.aload(4);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.return_();
                cob.labelBinding(failNonDoc);
                cob.aload(3); // mode
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "raiseNoMatchError", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_int));
                cob.return_();

                // 4. shallow-copy
                cob.labelBinding(checkShallowCopy);
                cob.aload(5);
                cob.loadConstant("shallow-copy");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(checkDeepCopy);
                Label scNotDoc = cob.newLabel();
                Label scNotElem = cob.newLabel();
                Label scNotAttr = cob.newLabel();
                Label scNotText = cob.newLabel();
                Label scEnd = cob.newLabel();

                cob.iload(6);
                cob.iconst_0(); // DOCUMENT
                cob.if_icmpne(scNotDoc);
                cob.aload(0); cob.aload(1); cob.iload(2); cob.aconst_null(); cob.aload(3); cob.aload(4);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.return_();

                cob.labelBinding(scNotDoc);
                cob.iload(6);
                cob.iconst_1(); // ELEMENT
                cob.if_icmpne(scNotElem);
                cob.aload(1); cob.iload(2); cob.aload(4);
                cob.invokestatic(cdHelper, "startElementShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.aload(0); cob.aload(1); cob.iload(2); cob.loadConstant("@*"); cob.aload(3); cob.aload(4);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.aload(0); cob.aload(1); cob.iload(2); cob.aconst_null(); cob.aload(3); cob.aload(4);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.aload(1); cob.iload(2); cob.aload(4);
                cob.invokestatic(cdHelper, "endElementShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.return_();

                cob.labelBinding(scNotElem);
                cob.iload(6);
                cob.iconst_2(); // ATTRIBUTE
                cob.if_icmpne(scNotAttr);
                cob.aload(1); cob.iload(2); cob.aload(4);
                cob.invokestatic(cdHelper, "attributeShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.return_();

                cob.labelBinding(scNotAttr);
                cob.iload(6);
                cob.bipush(6); // NAMESPACE = 6
                Label scNotNs = cob.newLabel();
                cob.if_icmpne(scNotNs);
                cob.aload(1); cob.iload(2); cob.aload(4);
                cob.invokestatic(cdHelper, "namespaceShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.return_();

                cob.labelBinding(scNotNs);
                cob.iload(6);
                cob.iconst_3(); // TEXT
                cob.if_icmpne(scNotText);
                cob.aload(4); cob.aload(1); cob.iload(2);
                cob.invokeinterface(cdNodeStore, "getRawValue", MethodTypeDesc.of(cdCharSequence, ConstantDescs.CD_int));
                cob.iconst_0();
                cob.invokevirtual(cdXmlSerializer, "characters", MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));
                cob.return_();

                cob.labelBinding(scNotText);
                cob.iload(6);
                cob.iconst_4(); // COMMENT = 4
                Label scNotComment = cob.newLabel();
                cob.if_icmpne(scNotComment);
                cob.aload(1); cob.iload(2); cob.aload(4);
                cob.invokestatic(cdHelper, "commentShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.return_();

                cob.labelBinding(scNotComment);
                cob.iload(6);
                cob.iconst_5(); // PI = 5
                cob.if_icmpne(scEnd);
                cob.aload(1); cob.iload(2); cob.aload(4);
                cob.invokestatic(cdHelper, "piShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.labelBinding(scEnd);
                cob.return_();

                // 5. deep-copy
                cob.labelBinding(checkDeepCopy);
                cob.aload(5);
                cob.loadConstant("deep-copy");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(checkTextOnlyCopy);
                Label dcNotDoc = cob.newLabel();
                cob.iload(6);
                cob.iconst_0(); // DOCUMENT
                cob.if_icmpne(dcNotDoc);
                cob.aload(0); cob.aload(1); cob.iload(2); cob.aconst_null(); cob.aload(3); cob.aload(4);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.return_();
                cob.labelBinding(dcNotDoc);
                cob.aload(1); cob.iload(2); cob.aload(4);
                cob.invokestatic(cdHelper, "serializeNodeSubtree", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.return_();

                // 6. text-only-copy (default)
                cob.labelBinding(checkTextOnlyCopy);
                Label tocContainer = cob.newLabel();
                Label tocNotElem = cob.newLabel();
                Label tocTextOrAttr = cob.newLabel();
                Label tocEnd = cob.newLabel();

                cob.iload(6);
                cob.iconst_0(); // DOCUMENT
                cob.if_icmpeq(tocContainer);
                cob.iload(6);
                cob.iconst_1(); // ELEMENT
                cob.if_icmpne(tocNotElem);
                cob.labelBinding(tocContainer);
                cob.aload(0); cob.aload(1); cob.iload(2); cob.aconst_null(); cob.aload(3); cob.aload(4);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.return_();

                cob.labelBinding(tocNotElem);
                cob.iload(6);
                cob.iconst_2(); // ATTRIBUTE
                cob.if_icmpeq(tocTextOrAttr);
                cob.iload(6);
                cob.iconst_3(); // TEXT
                cob.if_icmpne(tocEnd);
                cob.labelBinding(tocTextOrAttr);
                cob.aload(4); cob.aload(1); cob.iload(2);
                cob.invokeinterface(cdNodeStore, "getRawValue", MethodTypeDesc.of(cdCharSequence, ConstantDescs.CD_int));
                cob.iconst_0();
                cob.invokevirtual(cdXmlSerializer, "characters", MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));
                cob.labelBinding(tocEnd);
                cob.return_();
            });

            // Overloaded entry point: transform(NodeStore, String, String, XmlSerializer)V
            clb.withMethodBody("transform", transformWithModeAndTemplateType, ClassFile.ACC_PUBLIC, cob -> {
                cob.invokestatic(cdHelper, "initTransform", MethodTypeDesc.of(ConstantDescs.CD_void));
                if (stylesheet.defaultCollation() != null) {
                    cob.loadConstant(stylesheet.defaultCollation());
                    cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                cob.aload(0);
                cob.invokestatic(cdHelper, "setActiveStylesheet", MethodTypeDesc.of(ConstantDescs.CD_void, compiledStylesheetInterface));
                cob.loadConstant(className);
                cob.invokestatic(cdHelper, "initStylesheetKeys", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                cob.loadConstant(className);
                cob.invokestatic(cdHelper, "initStylesheetAccumulators", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                cob.loadConstant(className);
                cob.invokestatic(cdHelper, "initStylesheetFunctions", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                cob.loadConstant(className);
                cob.invokestatic(cdHelper, "initStylesheet", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));

                cob.loadConstant(className);
                emitStringArray(cob, stylesheet.modes().stream().map(ModeDeclaration::name).toList());
                emitStringArray(cob, stylesheet.modes().stream().map(ModeDeclaration::onNoMatch).toList());
                emitStringArray(cob, stylesheet.modes().stream().map(ModeDeclaration::onMultipleMatch).toList());
                boolean isBc = false;
                try {
                    isBc = Double.parseDouble(stylesheet.version()) < 3.0;
                } catch (Exception ignored) {}
                cob.loadConstant(isBc ? 1 : 0);
                cob.invokestatic(cdHelper, "initStylesheetModes",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_boolean));

                if (isBc) {
                    Label hasInitTmpl = cob.newLabel();
                    Label doneInitNode = cob.newLabel();
                    cob.aload(3); // initialTemplate
                    cob.ifnonnull(hasInitTmpl);
                    cob.aload(1);
                    cob.invokeinterface(cdNodeStore, "getDocumentNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.istore(7);
                    cob.goto_(doneInitNode);
                    cob.labelBinding(hasInitTmpl);
                    cob.iconst_m1();
                    cob.istore(7);
                    cob.labelBinding(doneInitNode);
                } else {
                    cob.aload(1);
                    cob.invokeinterface(cdNodeStore, "getDocumentNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.istore(7);
                }

                // Bind global variables
                List<VariableInstruction> sortedGlobals = sortGlobalVariables(stylesheet.globalVariables());
                for (int i = 0; i < sortedGlobals.size(); i++) {
                    VariableInstruction gv = sortedGlobals.get(i);
                    if ("abstract".equals(gv.visibility())) {
                        cob.loadConstant(gv.name());
                        cob.invokestatic(cdHelper, "bindAbstractVariable", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        continue;
                    }
                    if (gv.backwardsCompatible()) {
                        cob.iconst_1();
                        cob.invokestatic(cdHelper, "setInstructionBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
                    }
                    if (gv.baseUri() != null) {
                        cob.loadConstant(gv.baseUri());
                        cob.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    if (gv.select() != null) {
                        cob.aload(1); // store
                        if (gv.contextItemAbsent()) {
                            cob.iconst_m1();
                        } else {
                            cob.iload(7); // contextNode
                        }
                        cob.loadConstant(gv.name());
                        cob.loadConstant(gv.select());
                        if (gv.asType() != null) {
                            cob.loadConstant(gv.asType().toString());
                            cob.invokestatic(cdHelper, "bindVariable",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindVariable",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        }
                    } else {
                        boolean allText = gv.body() == null || gv.body().stream().allMatch(BytecodeCompiler::isTrulyStatic);
                        if (allText) {
                            StringBuilder sb = new StringBuilder();
                            for (XsltInstruction child : gv.body()) {
                                serializeStaticContent(child, sb);
                            }
                            cob.loadConstant(gv.name());
                            cob.loadConstant(sb.toString());
                            if (gv.asType() != null) {
                                cob.loadConstant(gv.asType().toString());
                                cob.invokestatic(cdHelper, "bindVariableLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "bindVariableLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                        } else {
                            cob.aload(0); // this
                            cob.aload(1); // store
                            cob.aload(1); // store
                            cob.invokeinterface(cdNodeStore, "getDocumentNode", MethodTypeDesc.of(ConstantDescs.CD_int)); // contextNode
                            cob.loadConstant(gv.asType() != null ? 1 : 0);
                            cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean)); // serializer
                            int origGvIdx = stylesheet.globalVariables().indexOf(gv);
                            cob.loadConstant(gv.name());
                            cob.invokestatic(cdHelper, "startEvaluatingVariable", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                            cob.invokevirtual(thisClass, "init_global_var_" + origGvIdx, templateType);
                        }
                    }
                    if (gv.baseUri() != null) {
                        cob.loadConstant(gv.baseUri());
                        cob.invokestatic(cdHelper, "popBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    if (gv.backwardsCompatible()) {
                        cob.invokestatic(cdHelper, "clearInstructionBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                }

                Label hasMode = cob.newLabel();
                Label modeReady = cob.newLabel();
                cob.aload(2); // initialMode
                cob.ifnonnull(hasMode);
                cob.loadConstant(stylesheet.defaultMode());
                cob.goto_(modeReady);
                cob.labelBinding(hasMode);
                cob.aload(2); // initialMode
                cob.loadConstant("#default");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                Label notDefKeyword = cob.newLabel();
                cob.ifeq(notDefKeyword);
                cob.loadConstant(stylesheet.defaultMode());
                cob.goto_(modeReady);
                cob.labelBinding(notDefKeyword);
                cob.aload(2); // initialMode
                cob.loadConstant("#unnamed");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                Label notUnnKeyword = cob.newLabel();
                cob.ifeq(notUnnKeyword);
                cob.loadConstant("#default");
                cob.goto_(modeReady);
                cob.labelBinding(notUnnKeyword);
                cob.aload(2); // initialMode
                cob.labelBinding(modeReady);
                cob.astore(5); // effective mode in slot 5

                Label modeValidated = cob.newLabel();
                cob.aload(2);
                cob.ifnull(modeValidated);
                cob.aload(2);
                cob.invokestatic(cdHelper, "normalizeMode", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(6);
                cob.aload(6);
                cob.loadConstant("#default");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifne(modeValidated);

                if (stylesheet.defaultMode() != null && !stylesheet.defaultMode().equals("#default")) {
                    cob.aload(6);
                    cob.loadConstant(stylesheet.defaultMode());
                    cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                    cob.ifne(modeValidated);
                }

                for (de.lyca.dagny.compiler.xslt.model.ModeDeclaration m : stylesheet.modes()) {
                    String normM = m.name();
                    if (normM == null || normM.isEmpty() || "#unnamed".equals(normM)) {
                        normM = "#default";
                    }
                    if ("#default".equals(normM)) continue;
                    Label nextMode = cob.newLabel();
                    cob.aload(6);
                    cob.loadConstant(normM);
                    cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                    cob.ifeq(nextMode);
                    if (stylesheet.declaredModesRequired() && "private".equals(m.visibility())) {
                        cob.aload(2);
                        cob.invokestatic(cdHelper, "throwInitialModePrivateOrNotFound", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    cob.goto_(modeValidated);
                    cob.labelBinding(nextMode);
                }
                for (de.lyca.dagny.compiler.xslt.model.TemplateRule tr : stylesheet.templates()) {
                    if (tr.mode() != null && !tr.mode().isEmpty() && !"#default".equals(tr.mode()) && !"#unnamed".equals(tr.mode())) {
                        Label nextTm = cob.newLabel();
                        cob.aload(6);
                        cob.loadConstant(tr.mode());
                        cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                        cob.ifeq(nextTm);
                        cob.goto_(modeValidated);
                        cob.labelBinding(nextTm);
                    }
                }
                cob.aload(2);
                cob.invokestatic(cdHelper, "throwInitialModePrivateOrNotFound", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                cob.labelBinding(modeValidated);

                Label tryDefaultTemplate = cob.newLabel();
                cob.aload(3); // initialTemplate
                cob.ifnull(tryDefaultTemplate);

                Label notInitGlobals = cob.newLabel();
                cob.aload(3);
                cob.loadConstant("__dagny_init_globals_only__");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(notInitGlobals);
                cob.return_();
                cob.labelBinding(notInitGlobals);

                // Explicit initialTemplate provided
                for (Map.Entry<String, String> entry : namedTemplateMethodMap.entrySet()) {
                    Label nextTmpl = cob.newLabel();
                    cob.aload(3);
                    cob.loadConstant(entry.getKey());
                    cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                    cob.ifeq(nextTmpl);
                    if (stylesheet.isPackage() && "private".equals(namedTemplateVisibilityMap.get(entry.getKey()))) {
                        cob.aload(3);
                        cob.invokestatic(cdHelper, "throwInitialTemplatePrivate", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        cob.return_();
                    } else {
                        cob.aload(0); cob.aload(1);
                        cob.aload(1);
                        cob.invokeinterface(cdNodeStore, "getDocumentNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                        cob.aload(4); // serializer
                        cob.invokevirtual(thisClass, entry.getValue(), templateType);
                        cob.return_();
                    }
                    cob.labelBinding(nextTmpl);
                }
                // Initial template not found
                cob.aload(3);
                cob.invokestatic(cdHelper, "throwInitialTemplateNotFound", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                cob.return_();

                cob.labelBinding(tryDefaultTemplate);
                String defInitial = namedTemplateMethodMap.get("xsl:initial-template");
                if (defInitial != null) {
                    if (stylesheet.isPackage() && "private".equals(namedTemplateVisibilityMap.get("xsl:initial-template"))) {
                        cob.loadConstant("xsl:initial-template");
                        cob.invokestatic(cdHelper, "throwInitialTemplatePrivate", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        cob.return_();
                    } else {
                        cob.aload(0); cob.aload(1); cob.aload(1);
                        cob.invokeinterface(cdNodeStore, "getDocumentNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                        cob.aload(4); // serializer
                        cob.invokevirtual(thisClass, defInitial, templateType);
                        cob.return_();
                    }
                } else {
                    cob.aload(0); // this
                    cob.aload(1); // store
                    cob.aload(1); // store
                    cob.invokestatic(cdHelper, "getInitialContextNode", MethodTypeDesc.of(ConstantDescs.CD_int, cdNodeStore));
                    cob.aload(5); // effective initial mode
                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, "applyTemplates", applyTemplatesType);
                    cob.return_();
                }
            });

            // Overloaded entry point: transform(NodeStore, String, XmlSerializer)V
            clb.withMethodBody("transform", transformWithModeType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.aload(1);
                cob.aload(2);
                cob.aconst_null();
                cob.aload(3);
                cob.invokevirtual(thisClass, "transform", transformWithModeAndTemplateType);
                cob.return_();
            });

            // Entry point: transform(NodeStore, XmlSerializer)V delegates to transform(store, null, null, serializer)
            clb.withMethodBody("transform", transformType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0); // this
                cob.aload(1); // store
                cob.aconst_null();
                cob.aconst_null();
                cob.aload(2); // serializer
                cob.invokevirtual(thisClass, "transform", transformWithModeAndTemplateType);
                cob.return_();
            });
            // Entry point: getWhitespaceFilter()Lde/lyca/dagny/runtime/loader/WhitespaceFilter;
            ClassDesc cdWhitespaceFilter = ClassDesc.of("de.lyca.dagny.runtime.loader.WhitespaceFilter");
            clb.withMethodBody("getWhitespaceFilter", MethodTypeDesc.of(cdWhitespaceFilter), ClassFile.ACC_PUBLIC, cob -> {
                cob.loadConstant(className);
                cob.invokestatic(cdHelper, "getWhitespaceFilter", MethodTypeDesc.of(cdWhitespaceFilter, ConstantDescs.CD_String));
                cob.areturn();
            });
        });
    }

    private void registerDynamicContexts(String className, Stylesheet stylesheet) {
        for (TemplateRule tr : stylesheet.templates()) {
            registerDynamicContextsInInstructions(className, tr.body());
        }
        for (FunctionDefinition fd : stylesheet.functions()) {
            registerDynamicContextsInInstructions(className, fd.body());
        }
        for (VariableInstruction gv : stylesheet.globalVariables()) {
            registerDynamicContextsInInstructions(className, gv.body());
        }
        for (AccumulatorDefinition acc : stylesheet.accumulators()) {
            for (AccumulatorRule rule : acc.rules()) {
                registerDynamicContextsInInstructions(className, rule.body());
            }
        }
        for (AttributeSetDefinition asd : stylesheet.attributeSets()) {
            for (AttributeInstruction attr : asd.attributes()) {
                BytecodeRuntimeHelper.registerAttributeContext(className, attr.id(), attr.inScopeNamespaces());
                registerDynamicContextsInInstructions(className, attr.children());
            }
        }
    }

    private void registerDynamicContextsInInstructions(String className, List<XsltInstruction> instructions) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof ElementInstruction elem) {
                BytecodeRuntimeHelper.registerElementContext(className, elem.id(), elem.inScopeNamespaces(), elem.defaultNamespace());
                registerDynamicContextsInInstructions(className, elem.children());
            } else if (inst instanceof AttributeInstruction attr) {
                BytecodeRuntimeHelper.registerAttributeContext(className, attr.id(), attr.inScopeNamespaces());
                registerDynamicContextsInInstructions(className, attr.children());
            } else if (inst instanceof LiteralResultElement lre) {
                registerDynamicContextsInInstructions(className, lre.children());
            } else if (inst instanceof ForEachInstruction fe) {
                registerDynamicContextsInInstructions(className, fe.body());
            } else if (inst instanceof ForEachGroupInstruction feg) {
                registerDynamicContextsInInstructions(className, feg.body());
            } else if (inst instanceof IterateInstruction it) {
                registerDynamicContextsInInstructions(className, it.body());
                if (it.onCompletion() != null) registerDynamicContextsInInstructions(className, it.onCompletion().body());
            } else if (inst instanceof IfInstruction ifInst) {
                registerDynamicContextsInInstructions(className, ifInst.body());
            } else if (inst instanceof ChooseInstruction choose) {
                for (var w : choose.whenClauses()) registerDynamicContextsInInstructions(className, w.body());
                if (choose.otherwise() != null) registerDynamicContextsInInstructions(className, choose.otherwise());
            } else if (inst instanceof TryCatchInstruction tc) {
                registerDynamicContextsInInstructions(className, tc.tryBody());
                for (var c : tc.catchClauses()) registerDynamicContextsInInstructions(className, c.body());
            } else if (inst instanceof FallbackInstruction fb) {
                registerDynamicContextsInInstructions(className, fb.instructions());
            } else if (inst instanceof SequenceInstruction seq) {
                registerDynamicContextsInInstructions(className, seq.children());
            } else if (inst instanceof DocumentInstruction docInst) {
                registerDynamicContextsInInstructions(className, docInst.children());
            } else if (inst instanceof MapInstruction mapInst) {
                registerDynamicContextsInInstructions(className, mapInst.children());
            } else if (inst instanceof MapEntryInstruction mapEntry) {
                registerDynamicContextsInInstructions(className, mapEntry.children());
            } else if (inst instanceof AnalyzeStringInstruction asi) {
                registerDynamicContextsInInstructions(className, asi.matchingSubstring());
                registerDynamicContextsInInstructions(className, asi.nonMatchingSubstring());
                registerDynamicContextsInInstructions(className, asi.fallbacks());
            } else if (inst instanceof MergeInstruction mi) {
                registerDynamicContextsInInstructions(className, mi.actionChildren());
                registerDynamicContextsInInstructions(className, mi.fallbacks());
            } else if (inst instanceof SourceDocumentInstruction sdi) {
                registerDynamicContextsInInstructions(className, sdi.children());
                registerDynamicContextsInInstructions(className, sdi.fallbacks());
            } else if (inst instanceof CopyInstruction cp) {
                registerDynamicContextsInInstructions(className, cp.children());
            } else if (inst instanceof CommentInstruction comm) {
                registerDynamicContextsInInstructions(className, comm.children());
            } else if (inst instanceof ProcessingInstructionInstruction pi) {
                registerDynamicContextsInInstructions(className, pi.children());
            } else if (inst instanceof WherePopulatedInstruction wp) {
                registerDynamicContextsInInstructions(className, wp.children());
            } else if (inst instanceof AssertInstruction ai) {
                registerDynamicContextsInInstructions(className, ai.children());
            } else if (inst instanceof ConditionalSequenceInstruction cs) {
                registerDynamicContextsInInstructions(className, cs.instructions());
            } else if (inst instanceof ForkInstruction fork) {
                registerDynamicContextsInInstructions(className, fork.children());
                registerDynamicContextsInInstructions(className, fork.fallbacks());
            } else if (inst instanceof ResultDocumentInstruction rd) {
                registerDynamicContextsInInstructions(className, rd.children());
            } else if (inst instanceof VariableInstruction varInst) {
                registerDynamicContextsInInstructions(className, varInst.body());
            } else if (inst instanceof ParamInstruction paramInst) {
                registerDynamicContextsInInstructions(className, paramInst.body());
            } else if (inst instanceof WithParamInstruction withParam) {
                registerDynamicContextsInInstructions(className, withParam.body());
            } else if (inst instanceof MessageInstruction msg) {
                registerDynamicContextsInInstructions(className, msg.body());
            }
        }
    }

    private static void visitChildren(XsltInstruction inst, Consumer<List<XsltInstruction>> visitor) {
        if (inst == null) return;
        if (inst instanceof FallbackInstruction fb) {
            visitor.accept(fb.instructions());
        } else if (inst instanceof LiteralResultElement elem) {
            visitor.accept(elem.children());
        } else if (inst instanceof ElementInstruction dynElem) {
            visitor.accept(dynElem.children());
        } else if (inst instanceof NamespaceInstruction ns) {
            visitor.accept(ns.children());
        } else if (inst instanceof ResultDocumentInstruction rd) {
            visitor.accept(rd.children());
        } else if (inst instanceof WherePopulatedInstruction wp) {
            visitor.accept(wp.children());
        } else if (inst instanceof ForkInstruction fork) {
            visitor.accept(fork.children());
        } else if (inst instanceof AssertInstruction ai) {
            visitor.accept(ai.children());
        } else if (inst instanceof ConditionalSequenceInstruction cs) {
            visitor.accept(cs.instructions());
        } else if (inst instanceof CommentInstruction comm) {
            visitor.accept(comm.children());
        } else if (inst instanceof ProcessingInstructionInstruction pi) {
            visitor.accept(pi.children());
        } else if (inst instanceof AttributeInstruction attr) {
            visitor.accept(attr.children());
        } else if (inst instanceof CopyInstruction copyInst) {
            visitor.accept(copyInst.children());
        } else if (inst instanceof IfInstruction ifInst) {
            visitor.accept(ifInst.body());
        } else if (inst instanceof ChooseInstruction chooseInst) {
            for (var whenClause : chooseInst.whenClauses()) {
                visitor.accept(whenClause.body());
            }
            if (chooseInst.otherwise() != null) {
                visitor.accept(chooseInst.otherwise());
            }
        } else if (inst instanceof TryCatchInstruction tc) {
            visitor.accept(tc.tryBody());
            for (var cc : tc.catchClauses()) {
                visitor.accept(cc.body());
            }
        } else if (inst instanceof VariableInstruction var) {
            visitor.accept(var.body());
        } else if (inst instanceof ParamInstruction param) {
            visitor.accept(param.body());
        } else if (inst instanceof WithParamInstruction withParam) {
            visitor.accept(withParam.body());
        } else if (inst instanceof CallTemplateInstruction call) {
            for (WithParamInstruction wp : call.withParams()) {
                visitor.accept(wp.body());
            }
        } else if (inst instanceof SequenceInstruction seq) {
            visitor.accept(seq.children());
        } else if (inst instanceof DocumentInstruction docInst) {
            visitor.accept(docInst.children());
        } else if (inst instanceof MapInstruction mapInst) {
            visitor.accept(mapInst.children());
        } else if (inst instanceof MapEntryInstruction mapEntry) {
            visitor.accept(mapEntry.children());
        } else if (inst instanceof AnalyzeStringInstruction asi) {
            visitor.accept(asi.matchingSubstring());
            visitor.accept(asi.nonMatchingSubstring());
            visitor.accept(asi.fallbacks());
        } else if (inst instanceof EvaluateInstruction evalInst) {
            for (WithParamInstruction wp : evalInst.withParams()) {
                visitor.accept(wp.body());
            }
        } else if (inst instanceof ValueOfInstruction val) {
            visitor.accept(val.body());
        } else if (inst instanceof MessageInstruction msg) {
            visitor.accept(msg.body());
        } else if (inst instanceof OnEmptyInstruction oe) {
            visitor.accept(oe.children());
        } else if (inst instanceof OnNonEmptyInstruction one) {
            visitor.accept(one.children());
        } else if (inst instanceof BreakInstruction brk) {
            visitor.accept(brk.body());
        } else if (inst instanceof SourceDocumentInstruction sdi) {
            visitor.accept(sdi.children());
            visitor.accept(sdi.fallbacks());
        } else if (inst instanceof MergeInstruction mi) {
            visitor.accept(mi.actionChildren());
            visitor.accept(mi.fallbacks());
        } else if (inst instanceof ForEachInstruction fe) {
            visitor.accept(fe.body());
        } else if (inst instanceof ForEachGroupInstruction feg) {
            visitor.accept(feg.body());
        } else if (inst instanceof IterateInstruction iter) {
            visitor.accept(iter.body());
            if (iter.onCompletion() != null) {
                visitor.accept(iter.onCompletion().body());
            }
        }
    }

    private void collectSourceDocument(List<XsltInstruction> instructions, List<SourceDocumentInstruction> result) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof SourceDocumentInstruction sdi) {
                result.add(sdi);
            }
            visitChildren(inst, children -> collectSourceDocument(children, result));
        }
    }

    private void collectMerge(List<XsltInstruction> instructions, List<MergeInstruction> result) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof MergeInstruction mi) {
                result.add(mi);
            }
            visitChildren(inst, children -> collectMerge(children, result));
        }
    }

    private void collectForEach(List<XsltInstruction> instructions, List<ForEachInstruction> result) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof ForEachInstruction fe) {
                result.add(fe);
            }
            visitChildren(inst, children -> collectForEach(children, result));
        }
    }

    private void collectForEachGroup(List<XsltInstruction> instructions, List<ForEachGroupInstruction> result) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof ForEachGroupInstruction feg) {
                result.add(feg);
            }
            visitChildren(inst, children -> collectForEachGroup(children, result));
        }
    }

    private void collectIterate(List<XsltInstruction> instructions, List<IterateInstruction> result) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof IterateInstruction iter) {
                result.add(iter);
            }
            visitChildren(inst, children -> collectIterate(children, result));
        }
    }

    private void collectAnalyzeString(List<XsltInstruction> instructions, List<AnalyzeStringInstruction> result) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof AnalyzeStringInstruction asi) {
                result.add(asi);
            }
            visitChildren(inst, children -> collectAnalyzeString(children, result));
        }
    }

    private static void emitStringArray(CodeBuilder cob, List<String> list) {
        cob.loadConstant(list.size());
        cob.anewarray(ConstantDescs.CD_String);
        for (int i = 0; i < list.size(); i++) {
            cob.dup();
            cob.loadConstant(i);
            cob.loadConstant(list.get(i) != null ? list.get(i) : "");
            cob.aastore();
        }
    }

        private static String escapeXmlAttr(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("\"", "&quot;")
                .replace("<", "&lt;")
                .replace("\n", "&#xa;")
                .replace("\r", "&#xd;")
                .replace("\t", "&#x9;");
    }

    private static String escapeXmlText(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case 13 -> sb.append("&#xd;");
                default -> {
                    if (c < 0x20 && c != 9 && c != 10) {
                        sb.append("&#").append((int) c).append(";");
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    private static void serializeStaticContent(XsltInstruction inst, StringBuilder sb) {
        if (inst instanceof LiteralText lt) {
            sb.append(escapeXmlText(lt.text()));
        } else if (inst instanceof TextInstruction ti) {
            sb.append(escapeXmlText(ti.text()));
        } else if (inst instanceof ElementInstruction el) {
            String name = el.nameAvt();
            if (name == null || name.contains("{")) {
                name = "elem";
            }
            sb.append("<").append(name);
            if (el.namespaceAvt() != null && !el.namespaceAvt().isEmpty() && !el.namespaceAvt().contains("{")) {
                sb.append(" xmlns=\"").append(el.namespaceAvt()).append("\"");
            }
            if (el.children() == null || el.children().isEmpty()) {
                sb.append("/>");
            } else {
                sb.append(">");
                for (XsltInstruction child : el.children()) {
                    serializeStaticContent(child, sb);
                }
                sb.append("</").append(name).append(">");
            }
        } else if (inst instanceof ProcessingInstructionInstruction pi) {
            sb.append("<?").append(pi.nameAvt()).append(" ");
            if (pi.select() != null) {
                String val = pi.select().trim();
                if ((val.startsWith("'") && val.endsWith("'")) || (val.startsWith("\"") && val.endsWith("\""))) {
                    sb.append(val.substring(1, val.length() - 1));
                } else {
                    sb.append(val);
                }
            }
            if (pi.children() != null) {
                for (XsltInstruction c : pi.children()) {
                    serializeStaticContent(c, sb);
                }
            }
            sb.append("?>");
        } else if (inst instanceof CommentInstruction ci) {
            sb.append("<!--");
            if (ci.select() != null) {
                String val = ci.select().trim();
                if ((val.startsWith("'") && val.endsWith("'")) || (val.startsWith("\"") && val.endsWith("\""))) {
                    sb.append(val.substring(1, val.length() - 1));
                } else {
                    sb.append(val);
                }
            }
            if (ci.children() != null) {
                for (XsltInstruction c : ci.children()) {
                    serializeStaticContent(c, sb);
                }
            }
            sb.append("-->");
        } else if (inst instanceof ValueOfInstruction vi) {
            if (vi.select() != null) {
                String val = vi.select().trim();
                if ((val.startsWith("'") && val.endsWith("'")) || (val.startsWith("\"") && val.endsWith("\""))) {
                    sb.append(val.substring(1, val.length() - 1));
                }
            }
        } else if (inst instanceof ForkInstruction fork) {
            if (fork.children() != null) {
                for (XsltInstruction child : fork.children()) {
                    serializeStaticContent(child, sb);
                }
            }
        } else if (inst instanceof SequenceInstruction si) {
            if (si.select() != null) {
                String val = si.select().trim();
                if ((val.startsWith("'") && val.endsWith("'")) || (val.startsWith("\"") && val.endsWith("\""))) {
                    sb.append(val.substring(1, val.length() - 1));
                }
            }
        } else if (inst instanceof LiteralResultElement lre) {
            sb.append("<");
            if (lre.prefix() != null && !lre.prefix().isEmpty()) {
                sb.append(lre.prefix()).append(":");
            }
            sb.append(lre.localName());
            java.util.Set<String> childNsPrefixes = new java.util.HashSet<>();
            if (lre.children() != null) {
                for (XsltInstruction child : lre.children()) {
                    if (child instanceof NamespaceInstruction ns) {
                        String prefix = ns.nameAvt() != null ? ns.nameAvt() : "";
                        childNsPrefixes.add(prefix);
                    }
                }
            }
            boolean elemPrefixEmitted = false;
            if (lre.inScopeNamespaces() != null && !lre.inScopeNamespaces().isEmpty()) {
                for (var entry : lre.inScopeNamespaces().entrySet()) {
                    String p = entry.getKey();
                    String u = entry.getValue();
                    if ("xml".equals(p) || "xmlns".equals(p)) continue;
                    if (childNsPrefixes.contains(p)) continue;
                    if (p.equals(lre.prefix() != null ? lre.prefix() : "")) elemPrefixEmitted = true;
                    if (p.isEmpty()) {
                        sb.append(" xmlns=\"").append(u).append("\"");
                    } else {
                        sb.append(" xmlns:").append(p).append("=\"").append(u).append("\"");
                    }
                }
            }
            if (!elemPrefixEmitted && lre.uri() != null && !lre.uri().isEmpty()) {
                if (lre.prefix() != null && !lre.prefix().isEmpty()) {
                    sb.append(" xmlns:").append(lre.prefix()).append("=\"").append(lre.uri()).append("\"");
                } else {
                    sb.append(" xmlns=\"").append(lre.uri()).append("\"");
                }
            }
            if (lre.attributes() != null) {
                for (var attr : lre.attributes().entrySet()) {
                    String val = attr.getValue().toPattern();
                    sb.append(" ").append(attr.getKey()).append("=\"").append(escapeXmlAttr(val)).append("\"");
                }
            }
            if (lre.children() != null) {
                for (XsltInstruction child : lre.children()) {
                    if (child instanceof NamespaceInstruction ns) {
                        String prefix = ns.nameAvt();
                        String uri = ns.select();
                        if (uri == null && ns.children() != null) {
                            for (XsltInstruction c : ns.children()) {
                                if (c instanceof LiteralText lt) uri = lt.text();
                                else if (c instanceof TextInstruction ti) uri = ti.text();
                            }
                        }
                        if (prefix == null || prefix.isEmpty()) {
                            sb.append(" xmlns=\"").append(uri != null ? uri : "").append("\"");
                        } else {
                            sb.append(" xmlns:").append(prefix).append("=\"").append(uri != null ? uri : "").append("\"");
                        }
                    }
                }
            }
            if (lre.children() == null || lre.children().isEmpty()) {
                sb.append("/>");
            } else {
                sb.append(">");
                for (XsltInstruction child : lre.children()) {
                    if (child instanceof NamespaceInstruction) continue;
                    serializeStaticContent(child, sb);
                }
                sb.append("</");
                if (lre.prefix() != null && !lre.prefix().isEmpty()) {
                    sb.append(lre.prefix()).append(":");
                }
                sb.append(lre.localName()).append(">");
            }
        }
    }

    private static void emitPassParam(CodeBuilder cob, ClassDesc cdNodeStore, ClassDesc cdHelper, WithParamInstruction wp) {
        if (wp.select() != null) {
            cob.aload(1); // store
            cob.iload(2); // contextNode
            cob.loadConstant(wp.name());
            cob.loadConstant(wp.select());
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
                cob.invokestatic(cdHelper, "passParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(cdHelper, "passParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
            }
        } else if (wp.body() != null && !wp.body().isEmpty() && wp.body().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction)) {
            StringBuilder sb = new StringBuilder();
            for (XsltInstruction child : wp.body()) {
                if (child instanceof LiteralText lt) sb.append(lt.text());
                else if (child instanceof TextInstruction ti) sb.append(ti.text());
            }
            cob.loadConstant(wp.name());
            cob.loadConstant(sb.toString());
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
                cob.invokestatic(cdHelper, "passParamLiteral",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(cdHelper, "passParamLiteral",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
            }
        } else {
            int id = System.identityHashCode(wp);
            BytecodeRuntimeHelper.registerWithParamBody(id, wp.body());
            cob.aload(1); // store
            cob.iload(2); // contextNode
            cob.loadConstant(wp.name());
            cob.loadConstant(id);
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
            } else {
                cob.aconst_null();
            }
            cob.invokestatic(cdHelper, "passParamBody",
                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_String));
        }
    }

    private static void emitPassTunnelParam(CodeBuilder cob, ClassDesc cdNodeStore, ClassDesc cdHelper, WithParamInstruction wp) {
        if (wp.select() != null) {
            cob.aload(1); // store
            cob.iload(2); // contextNode
            cob.loadConstant(wp.name());
            cob.loadConstant(wp.select());
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
                cob.invokestatic(cdHelper, "passTunnelParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(cdHelper, "passTunnelParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
            }
        } else if (wp.body() != null && !wp.body().isEmpty() && wp.body().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction)) {
            StringBuilder sb = new StringBuilder();
            for (XsltInstruction child : wp.body()) {
                if (child instanceof LiteralText lt) sb.append(lt.text());
                else if (child instanceof TextInstruction ti) sb.append(ti.text());
            }
            cob.loadConstant(wp.name());
            cob.loadConstant(sb.toString());
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
                cob.invokestatic(cdHelper, "passTunnelParamLiteral",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(cdHelper, "passTunnelParamLiteral",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
            }
        } else {
            int id = System.identityHashCode(wp);
            BytecodeRuntimeHelper.registerWithParamBody(id, wp.body());
            cob.aload(1); // store
            cob.iload(2); // contextNode
            cob.loadConstant(wp.name());
            cob.loadConstant(id);
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
            } else {
                cob.aconst_null();
            }
            cob.invokestatic(cdHelper, "passTunnelParamBody",
                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_String));
        }
    }

    private void emitInstructions(CodeBuilder cob, ClassDesc thisClass, List<XsltInstruction> instructions,
                                  ClassDesc cdNodeStore, ClassDesc cdXmlSerializer,
                                  ClassDesc cdCharSequence, ClassDesc cdHelper,
                                  Map<ForEachInstruction, Integer> forEachIndexMap,
                                  Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
                                  Map<IterateInstruction, Integer> iterateIndexMap,
                                  Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
                                  MethodTypeDesc analyzeStringType,
                                  Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
                                  Map<String, String> namedTemplateMethodMap,
                                  String defaultMode) {
        MethodTypeDesc templateType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer);
        MethodTypeDesc applyTemplatesType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer);
        MethodTypeDesc applyTemplatesSelectType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXmlSerializer
        );
        MethodTypeDesc applyTemplatesSelectAndSortType = MethodTypeDesc.of(
                ConstantDescs.CD_void,
                cdNodeStore,
                ConstantDescs.CD_int,
                ConstantDescs.CD_String,
                ConstantDescs.CD_String.arrayType(),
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
                ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer
        );

        for (XsltInstruction inst : instructions) {
            if (inst instanceof VariableInstruction var) {
                if (var.backwardsCompatible()) {
                    cob.iconst_1();
                    cob.invokestatic(cdHelper, "setInstructionBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
                }
                if (var.baseUri() != null) {
                    cob.loadConstant(var.baseUri());
                    cob.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                if (var.select() != null) {
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant(var.name());
                    cob.loadConstant(var.select());
                    if (var.asType() != null) {
                        cob.loadConstant(var.asType().toString());
                        cob.invokestatic(cdHelper, "bindVariable",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    } else {
                        cob.invokestatic(cdHelper, "bindVariable",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    }
                } else {
                    boolean allText = var.body() == null || var.body().stream().allMatch(BytecodeCompiler::isTrulyStatic);
                    if (allText) {
                        StringBuilder sb = new StringBuilder();
                        if (var.body() != null) {
                            boolean allPureText = var.body().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
                            for (XsltInstruction child : var.body()) {
                                if (allPureText) {
                                    if (child instanceof LiteralText lt) sb.append(lt.text());
                                    else if (child instanceof TextInstruction ti) sb.append(ti.text());
                                } else {
                                    serializeStaticContent(child, sb);
                                }
                            }
                        }
                        cob.loadConstant(var.name());
                        cob.loadConstant(sb.toString());
                        if (var.asType() != null) {
                            cob.loadConstant(var.asType().toString());
                            cob.invokestatic(cdHelper, "bindVariableLiteral",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindVariableLiteral",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        }
                    } else {
                        int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                        cob.aload(3);
                        cob.astore(oldSer);
                        cob.loadConstant(var.asType() != null ? 1 : 0);
                        cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean));
                        cob.astore(3);
                        cob.invokestatic(cdHelper, "enterTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                        emitInstructions(cob, thisClass, var.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                        cob.invokestatic(cdHelper, "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.loadConstant(var.name());
                        cob.aload(3);
                        if (var.asType() != null) {
                            cob.loadConstant(var.asType().toString());
                        } else {
                            cob.aconst_null();
                        }
                        cob.invokestatic(cdHelper, "bindCapturedVariable",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdXmlSerializer, ConstantDescs.CD_String));
                        cob.aload(oldSer);
                        cob.astore(3);
                    }
                }
                if (var.baseUri() != null) {
                    cob.loadConstant(var.baseUri());
                    cob.invokestatic(cdHelper, "popBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                if (var.backwardsCompatible()) {
                    cob.invokestatic(cdHelper, "clearInstructionBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

            } else if (inst instanceof ParamInstruction param) {
                if (param.tunnel()) {
                    if (param.required()) {
                        cob.loadConstant(param.name());
                        cob.invokestatic(cdHelper, "checkRequiredTunnelParam",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.loadConstant(param.name());
                        cob.aconst_null();
                        if (param.asType() != null) {
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        }
                    } else
                    if (param.select() != null) {
                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.loadConstant(param.name());
                        cob.loadConstant(param.select());
                        if (param.asType() != null) {
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        }
                    } else {
                        boolean allText = param.body() == null || param.body().stream().allMatch(BytecodeCompiler::isTrulyStatic);
                        if (allText) {
                            StringBuilder sb = new StringBuilder();
                            if (param.body() != null) {
                                boolean allPureText = param.body().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
                                for (XsltInstruction child : param.body()) {
                                    if (allPureText) {
                                        if (child instanceof LiteralText lt) sb.append(lt.text());
                                        else if (child instanceof TextInstruction ti) sb.append(ti.text());
                                    } else {
                                        serializeStaticContent(child, sb);
                                    }
                                }
                            }
                            cob.loadConstant(param.name());
                            cob.loadConstant(sb.toString());
                            if (param.asType() != null) {
                                cob.loadConstant(param.asType().toString());
                                cob.invokestatic(cdHelper, "bindTunnelParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "bindTunnelParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                        } else {
                            Label skipTunnelDefault = cob.newLabel();
                            cob.loadConstant(param.name());
                            cob.invokestatic(cdHelper, "isTunnelParamBound", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String));
                            cob.ifne(skipTunnelDefault);

                            int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                            cob.aload(3);
                            cob.astore(oldSer);
                            cob.loadConstant(param.asType() != null ? 1 : 0);
                            cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean));
                            cob.astore(3);
                            emitInstructions(cob, thisClass, param.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                            cob.aload(3);
                            cob.invokestatic(cdHelper, "finishCaptureSerializer", MethodTypeDesc.of(ConstantDescs.CD_String, cdXmlSerializer));
                            int valLocal = cob.allocateLocal(TypeKind.REFERENCE);
                            cob.astore(valLocal);
                            cob.aload(oldSer);
                            cob.astore(3);

                            cob.loadConstant(param.name());
                            cob.aload(valLocal);
                            if (param.asType() != null) {
                                cob.loadConstant(param.asType().toString());
                                cob.invokestatic(cdHelper, "bindTunnelParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "bindTunnelParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                            cob.labelBinding(skipTunnelDefault);
                        }
                    }
                } else {
                    if (param.required()) {
                        cob.loadConstant(param.name());
                        cob.invokestatic(cdHelper, "checkRequiredParam",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    } else
                    if (param.select() != null) {
                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.loadConstant(param.name());
                        cob.loadConstant(param.select());
                        if (param.asType() != null) {
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        }
                    } else {
                        boolean allText = param.body() == null || param.body().stream().allMatch(BytecodeCompiler::isTrulyStatic);
                        if (allText) {
                            StringBuilder sb = new StringBuilder();
                            if (param.body() != null) {
                                boolean allPureText = param.body().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
                                for (XsltInstruction child : param.body()) {
                                    if (allPureText) {
                                        if (child instanceof LiteralText lt) sb.append(lt.text());
                                        else if (child instanceof TextInstruction ti) sb.append(ti.text());
                                    } else {
                                        serializeStaticContent(child, sb);
                                    }
                                }
                            }
                            cob.loadConstant(param.name());
                            cob.loadConstant(sb.toString());
                            if (param.asType() != null) {
                                cob.loadConstant(param.asType().toString());
                                cob.invokestatic(cdHelper, "bindParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "bindParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                        } else {
                            Label skipNonTunnelDefault = cob.newLabel();
                            cob.loadConstant(param.name());
                            cob.invokestatic(cdHelper, "isParamBound", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String));
                            cob.ifne(skipNonTunnelDefault);

                            int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                            cob.aload(3);
                            cob.astore(oldSer);
                            cob.loadConstant(param.asType() != null ? 1 : 0);
                            cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean));
                            cob.astore(3);
                            emitInstructions(cob, thisClass, param.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                            cob.aload(3);
                            cob.invokestatic(cdHelper, "finishCaptureSerializer", MethodTypeDesc.of(ConstantDescs.CD_String, cdXmlSerializer));
                            int valLocal = cob.allocateLocal(TypeKind.REFERENCE);
                            cob.astore(valLocal);
                            cob.aload(oldSer);
                            cob.astore(3);

                            cob.loadConstant(param.name());
                            cob.aload(valLocal);
                            if (param.asType() != null) {
                                cob.loadConstant(param.asType().toString());
                                cob.invokestatic(cdHelper, "bindParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "bindParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                            cob.labelBinding(skipNonTunnelDefault);
                        }
                    }
                }

            } else if (inst instanceof CallTemplateInstruction call) {
                String targetMethod = namedTemplateMethodMap.get(call.name());
                if (targetMethod != null) {
                    List<WithParamInstruction> nonTunnel = call.withParams() != null
                            ? call.withParams().stream().filter(wp -> !wp.tunnel()).toList()
                            : List.of();
                    List<WithParamInstruction> tunnel = call.withParams() != null
                            ? call.withParams().stream().filter(WithParamInstruction::tunnel).toList()
                            : List.of();

                    if (!nonTunnel.isEmpty()) {
                        cob.invokestatic(cdHelper, "pushPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                        for (WithParamInstruction wp : nonTunnel) {
                            emitPassParam(cob, cdNodeStore, cdHelper, wp);
                        }
                    }

                    if (!tunnel.isEmpty()) {
                        cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                        for (WithParamInstruction wp : tunnel) {
                            emitPassTunnelParam(cob, cdNodeStore, cdHelper, wp);
                        }
                    }

                    cob.aload(0); // this
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.aload(3); // serializer
                    cob.invokevirtual(thisClass, targetMethod, templateType);

                    if (!tunnel.isEmpty()) {
                        cob.invokestatic(cdHelper, "popTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    if (!nonTunnel.isEmpty()) {
                        cob.invokestatic(cdHelper, "popPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                }

            } else if (inst instanceof DocumentInstruction docInst) {
                int docId = System.identityHashCode(docInst);
                BytecodeRuntimeHelper.registerDocumentInstruction(docId, docInst);
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(docId);
                cob.aload(3); // serializer
                cob.invokestatic(cdHelper, "emitDocument",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, cdXmlSerializer));
            } else if (inst instanceof MapInstruction mapInst) {
                int mapId = System.identityHashCode(mapInst);
                BytecodeRuntimeHelper.registerMapInstruction(mapId, mapInst);
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(mapId);
                cob.aload(3); // serializer
                cob.invokestatic(cdHelper, "emitMap",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, cdXmlSerializer));
            } else if (inst instanceof MapEntryInstruction mapEntry) {
                int entryId = System.identityHashCode(mapEntry);
                BytecodeRuntimeHelper.registerMapEntryInstruction(entryId, mapEntry);
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(entryId);
                cob.aload(3); // serializer
                cob.invokestatic(cdHelper, "emitMapEntry",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, cdXmlSerializer));
            } else if (inst instanceof SequenceInstruction seq) {
                if (seq.select() != null) {
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant(seq.select());
                    cob.aload(3); // serializer
                    cob.invokestatic(cdHelper, "sequence",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer));
                }
                if (seq.children() != null && !seq.children().isEmpty()) {
                    emitInstructions(cob, thisClass, seq.children(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                }

            } else if (inst instanceof LiteralResultElement elem) {
                if (elem.backwardsCompatible() != null) {
                    cob.loadConstant(elem.backwardsCompatible() ? 1 : 0);
                    cob.invokestatic(cdHelper, "pushBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
                }
                if (elem.baseUri() != null) {
                    cob.loadConstant(elem.baseUri());
                    cob.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                cob.aload(3);
                cob.loadConstant(elem.prefix() != null ? elem.prefix() : "");
                cob.loadConstant(elem.localName());
                cob.loadConstant(elem.uri() != null ? elem.uri() : "");
                cob.invokevirtual(cdXmlSerializer, "startElement",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));

                if (elem.uri() != null && !elem.uri().isEmpty()) {
                    cob.aload(3);
                    cob.loadConstant(elem.prefix() != null ? elem.prefix() : "");
                    cob.loadConstant(elem.uri());
                    cob.invokevirtual(cdXmlSerializer, "namespace",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                } else if (elem.prefix() != null && !elem.prefix().isEmpty() && elem.inScopeNamespaces() != null && elem.inScopeNamespaces().containsKey(elem.prefix())) {
                    cob.aload(3);
                    cob.loadConstant(elem.prefix());
                    cob.loadConstant(elem.inScopeNamespaces().get(elem.prefix()));
                    cob.invokevirtual(cdXmlSerializer, "namespace",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                }
                if (elem.inScopeNamespaces() != null && elem.attributes() != null) {
                    for (String attrKey : elem.attributes().keySet()) {
                        int colon = attrKey.indexOf(58);
                        if (colon > 0) {
                            String p = attrKey.substring(0, colon);
                            if (!"xml".equals(p) && !"xmlns".equals(p) && elem.inScopeNamespaces().containsKey(p)) {
                                cob.aload(3);
                                cob.loadConstant(p);
                                cob.loadConstant(elem.inScopeNamespaces().get(p));
                                cob.invokevirtual(cdXmlSerializer, "namespace",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                        }
                    }
                }



                if (elem.useAttributeSets() != null && !elem.useAttributeSets().isEmpty()) {
                    cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    emitStringArray(cob, elem.useAttributeSets());
                    cob.aload(3); // serializer
                    cob.invokestatic(cdHelper, "applyAttributeSets",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String.arrayType(), cdXmlSerializer));
                }

                for (var attr : elem.attributes().entrySet()) {
                    AttributeValueTemplate avt = attr.getValue();
                    if (!avt.hasExpressions()) {
                        StringBuilder sb = new StringBuilder();
                        for (var part : avt.parts()) {
                            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                                sb.append(lit.text());
                            }
                        }
                        cob.aload(3);
                        cob.loadConstant(attr.getKey());
                        cob.loadConstant(sb.toString());
                        cob.invokevirtual(cdXmlSerializer, "attribute",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    } else {
                        cob.aload(3); // serializer
                        cob.loadConstant(attr.getKey());
                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.loadConstant(avt.toPattern());
                        cob.invokestatic(cdHelper, "evaluateAvt",
                                MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                        cob.invokevirtual(cdXmlSerializer, "attribute",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    }
                }

                if (elem.defaultCollation() != null) {
                    cob.loadConstant(elem.defaultCollation());
                    cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                emitInstructions(cob, thisClass, elem.children(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                if (elem.defaultCollation() != null) {
                    cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

                cob.aload(3);
                cob.loadConstant(elem.prefix() != null ? elem.prefix() : "");
                cob.loadConstant(elem.localName());
                cob.invokevirtual(cdXmlSerializer, "endElement",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                if (elem.baseUri() != null) {
                    cob.loadConstant(elem.baseUri());
                    cob.invokestatic(cdHelper, "popBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                if (elem.backwardsCompatible() != null) {
                    cob.invokestatic(cdHelper, "popBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

            } else if (inst instanceof LiteralText text) {
                TextNodeCompiler.compileLiteralText(cob, text);

            } else if (inst instanceof TextInstruction textInst) {
                TextNodeCompiler.compileTextInstruction(cob, textInst);

            } else if (inst instanceof NamespaceInstruction nsInst) {
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(nsInst.nameAvt());
                String selectExpr = nsInst.select();
                String staticText = "";
                if (selectExpr == null && nsInst.children() != null) {
                    for (XsltInstruction child : nsInst.children()) {
                        if (child instanceof ValueOfInstruction voi) {
                            selectExpr = voi.select();
                            break;
                        } else if (child instanceof LiteralText lt) {
                            staticText += lt.text();
                        } else if (child instanceof TextInstruction ti) {
                            staticText += ti.text();
                        }
                    }
                }
                if (selectExpr != null && !selectExpr.isEmpty()) {
                    cob.loadConstant(selectExpr);
                } else {
                    cob.aconst_null();
                }
                cob.loadConstant(staticText);
                cob.aload(3); // serializer
                cob.invokestatic(cdHelper, "emitNamespace",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXmlSerializer));

            } else if (inst instanceof ResultDocumentInstruction rd) {
                cob.aload(3); // current serializer
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(rd.hrefAvt() != null ? rd.hrefAvt() : "");
                if (rd.format() != null) cob.loadConstant(rd.format()); else cob.aconst_null();
                if (rd.method() != null) cob.loadConstant(rd.method()); else cob.aconst_null();
                if (rd.indent() != null) cob.loadConstant(rd.indent()); else cob.aconst_null();
                if (rd.omitXmlDeclaration() != null) cob.loadConstant(rd.omitXmlDeclaration()); else cob.aconst_null();
                if (rd.encoding() != null) cob.loadConstant(rd.encoding()); else cob.aconst_null();
                if (rd.byteOrderMark() != null) cob.loadConstant(rd.byteOrderMark()); else cob.aconst_null();
                if (rd.cdataSectionElements() != null) cob.loadConstant(rd.cdataSectionElements()); else cob.aconst_null();
                if (rd.doctypePublic() != null) cob.loadConstant(rd.doctypePublic()); else cob.aconst_null();
                if (rd.doctypeSystem() != null) cob.loadConstant(rd.doctypeSystem()); else cob.aconst_null();
                if (rd.mediaType() != null) cob.loadConstant(rd.mediaType()); else cob.aconst_null();
                if (rd.standalone() != null) cob.loadConstant(rd.standalone()); else cob.aconst_null();
                if (rd.outputVersion() != null) cob.loadConstant(rd.outputVersion()); else cob.aconst_null();
                if (rd.useCharacterMaps() != null) cob.loadConstant(rd.useCharacterMaps()); else cob.aconst_null();

                // Serialize in-scope namespaces into prefix=uri pairs separated by space
                if (rd.inScopeNamespaces() != null && !rd.inScopeNamespaces().isEmpty()) {
                    StringBuilder nsSb = new StringBuilder();
                    for (var entry : rd.inScopeNamespaces().entrySet()) {
                        if (!nsSb.isEmpty()) nsSb.append(' ');
                        nsSb.append(entry.getKey()).append('=').append(entry.getValue());
                    }
                    cob.loadConstant(nsSb.toString());
                } else {
                    cob.aconst_null();
                }

                if (rd.htmlVersion() != null) cob.loadConstant(rd.htmlVersion()); else cob.aconst_null();
                if (rd.allowDuplicateNames() != null) cob.loadConstant(rd.allowDuplicateNames()); else cob.aconst_null();

                cob.invokestatic(cdHelper, "pushResultDocument",
                        MethodTypeDesc.of(cdXmlSerializer, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(3); // replace slot 3 with target serializer

                if (rd.children() != null && !rd.children().isEmpty()) {
                    emitInstructions(cob, thisClass, rd.children(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                }

                // Close result document and restore previous serializer
                cob.aload(3); // target serializer to close
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(rd.hrefAvt() != null ? rd.hrefAvt() : "");
                cob.invokestatic(cdHelper, "popResultDocument",
                        MethodTypeDesc.of(cdXmlSerializer, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                cob.astore(3); // restore previous serializer in slot 3

            } else if (inst instanceof AttributeInstruction attr) {
                if (attr.select() == null && attr.children() != null && !attr.children().isEmpty()) {
                    int savedSlot = NEXT_LOCAL_SLOT.get();
                    int recorderSlot = savedSlot + 1;
                    NEXT_LOCAL_SLOT.set(savedSlot + 2);
                    try {
                        // Save real serializer to savedSlot
                        cob.aload(3);
                        cob.astore(savedSlot);

                        // Create RecordingXmlSerializer in slot 3 and recorderSlot
                        ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                        cob.new_(cdRecorder);
                        cob.dup();
                        cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.dup();
                        cob.astore(recorderSlot);
                        cob.astore(3);

                        ClassDesc cdStringValue = ClassDesc.of("de.lyca.dagny.runtime.xdm.StringValue");
                        ClassDesc cdItem = ClassDesc.of("de.lyca.dagny.runtime.xdm.Item");
                        cob.invokestatic(cdHelper, "pushValueOfCaptureFrame", MethodTypeDesc.of(ConstantDescs.CD_void));
                        emitInstructions(cob, thisClass, attr.children(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                        // Restore real serializer
                        cob.aload(savedSlot);
                        cob.astore(3);

                        // Pass arguments to attributeDynamic
                        cob.aload(3); // serializer
                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                        cob.loadConstant(attr.id());
                        cob.loadConstant(attr.nameAvt());
                        cob.loadConstant(attr.namespaceAvt() != null ? attr.namespaceAvt() : "");

                        // Load recordedText as value
                        cob.loadConstant(" ");
                        cob.aload(recorderSlot);
                        cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
                        cob.invokestatic(cdHelper, "popValueOfCapture", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));

                        cob.invokestatic(cdHelper, "attributeDynamic",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                        ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    } finally {
                        NEXT_LOCAL_SLOT.set(savedSlot);
                    }
                } else {
                    cob.aload(3); // serializer
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                    cob.loadConstant(attr.id());
                    cob.loadConstant(attr.nameAvt());
                    cob.loadConstant(attr.namespaceAvt() != null ? attr.namespaceAvt() : "");

                    String selectVal = attr.select();
                    if (selectVal != null && !selectVal.isEmpty()) {
                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.loadConstant(selectVal);
                        cob.invokestatic(cdHelper, "evaluateString",
                                MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                    } else {
                        cob.loadConstant("");
                    }

                    cob.invokestatic(cdHelper, "attributeDynamic",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                    ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                }

            } else if (inst instanceof ElementInstruction dynElem) {
                cob.aload(3); // serializer
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                cob.loadConstant(dynElem.id());
                cob.loadConstant(dynElem.nameAvt());
                cob.loadConstant(dynElem.namespaceAvt() != null ? dynElem.namespaceAvt() : "");
                cob.invokestatic(cdHelper, "startElementDynamic",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));

                if (dynElem.useAttributeSets() != null && !dynElem.useAttributeSets().isEmpty()) {
                    cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    emitStringArray(cob, dynElem.useAttributeSets());
                    cob.aload(3); // serializer
                    cob.invokestatic(cdHelper, "applyAttributeSets",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String.arrayType(), cdXmlSerializer));
                }

                emitInstructions(cob, thisClass, dynElem.children(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

                cob.aload(3); // serializer
                cob.invokevirtual(cdXmlSerializer, "endElement", MethodTypeDesc.of(ConstantDescs.CD_void));

            } else if (inst instanceof CopyInstruction copyInst) {
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(copyInst.copyNamespaces() ? 1 : 0);
                cob.aload(3); // serializer
                cob.invokestatic(cdHelper, "copyStart",
                        MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_boolean, cdXmlSerializer));
                var skipCopyChildrenLabel = cob.newLabel();
                cob.ifeq(skipCopyChildrenLabel);

                if (copyInst.useAttributeSets() != null && !copyInst.useAttributeSets().isEmpty()) {
                    cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    emitStringArray(cob, copyInst.useAttributeSets());
                    cob.aload(3); // serializer
                    cob.invokestatic(cdHelper, "applyAttributeSets",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String.arrayType(), cdXmlSerializer));
                }

                if (copyInst.select() != null) {
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                }
                emitInstructions(cob, thisClass, copyInst.children(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                if (copyInst.select() != null) {
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.aload(3); // serializer
                cob.invokestatic(cdHelper, "copyEnd",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.labelBinding(skipCopyChildrenLabel);

            } else if (inst instanceof CopyOfInstruction copyOfInst) {
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(copyOfInst.select());
                cob.loadConstant(copyOfInst.copyNamespaces() ? 1 : 0);
                cob.aload(3); // serializer
                cob.invokestatic(cdHelper, "copyOf",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_boolean, cdXmlSerializer));

            } else if (inst instanceof ValueOfInstruction val) {
                if (val.baseUri() != null) {
                    cob.loadConstant(val.baseUri());
                    cob.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                if (val.body() != null && !val.body().isEmpty()) {
                    int savedSlot = NEXT_LOCAL_SLOT.get();
                    int recorderSlot = savedSlot + 1;
                    NEXT_LOCAL_SLOT.set(savedSlot + 2);
                    try {
                        // Save real serializer to savedSlot
                        cob.aload(3);
                        cob.astore(savedSlot);

                        // Create RecordingXmlSerializer in slot 3 and recorderSlot
                        ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                        cob.new_(cdRecorder);
                        cob.dup();
                        cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.dup();
                        cob.astore(recorderSlot);
                        cob.astore(3);

                        cob.invokestatic(cdHelper, "pushValueOfCaptureFrame", MethodTypeDesc.of(ConstantDescs.CD_void));
                        // Emit val.body() into slot 3 (recorder)
                        emitInstructions(cob, thisClass, val.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

                        // Restore real serializer
                        cob.aload(savedSlot);
                        cob.astore(3);

                        cob.loadConstant(val.separator() != null ? val.separator() : (val.select() != null ? " " : ""));
                        cob.aload(recorderSlot);
                        cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
                        cob.invokestatic(cdHelper, "popValueOfCapture", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        int textSlot = NEXT_LOCAL_SLOT.get();
                        NEXT_LOCAL_SLOT.set(textSlot + 1);
                        cob.astore(textSlot);

                        cob.aload(3);
                        cob.aload(textSlot);
                        if (val.disableOutputEscaping()) {
                            cob.iconst_1();
                        } else {
                            cob.iconst_0();
                        }
                        cob.invokestatic(cdHelper, "emitText", MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdCharSequence, ConstantDescs.CD_boolean));
                    } finally {
                        NEXT_LOCAL_SLOT.set(savedSlot);
                    }
                } else {
                    if (val.defaultCollation() != null) {
                        cob.loadConstant(val.defaultCollation());
                        cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant(val.select() != null ? val.select() : ".");
                    if (val.disableOutputEscaping()) {
                        cob.iconst_1();
                    } else {
                        cob.iconst_0();
                    }
                    cob.loadConstant(val.separator() != null ? val.separator() : " ");
                    cob.aload(3); // serializer
                    cob.invokestatic(cdHelper, "valueOf",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_boolean, ConstantDescs.CD_String, cdXmlSerializer));
                    if (val.defaultCollation() != null) {
                        cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                }
                if (val.baseUri() != null) {
                    cob.loadConstant(val.baseUri());
                    cob.invokestatic(cdHelper, "popBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }

            } else if (inst instanceof EvaluateInstruction evalInst) {
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(evalInst.id());
                cob.aload(3); // serializer
                cob.invokestatic(cdHelper, "evaluateDynamic",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, cdXmlSerializer));

            } else if (inst instanceof ApplyImportsInstruction applyImports) {
                List<WithParamInstruction> nonTunnel = applyImports.withParams() != null
                        ? applyImports.withParams().stream().filter(wp -> !wp.tunnel()).toList()
                        : List.of();
                List<WithParamInstruction> tunnel = applyImports.withParams() != null
                        ? applyImports.withParams().stream().filter(WithParamInstruction::tunnel).toList()
                        : List.of();

                if (!nonTunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : nonTunnel) {
                        emitPassParam(cob, cdNodeStore, cdHelper, wp);
                    }
                }
                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : tunnel) {
                        emitPassTunnelParam(cob, cdNodeStore, cdHelper, wp);
                    }
                }

                cob.aload(0); // this
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "getCurrentMode", MethodTypeDesc.of(ConstantDescs.CD_String));
                cob.aload(3); // serializer
                cob.invokevirtual(thisClass, "applyImports", applyTemplatesType);

                if (!nonTunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "popPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                }
                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "popTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

            } else if (inst instanceof NextMatchInstruction nextMatch) {
                List<WithParamInstruction> nonTunnel = nextMatch.withParams() != null
                        ? nextMatch.withParams().stream().filter(wp -> !wp.tunnel()).toList()
                        : List.of();
                List<WithParamInstruction> tunnel = nextMatch.withParams() != null
                        ? nextMatch.withParams().stream().filter(WithParamInstruction::tunnel).toList()
                        : List.of();

                if (!nonTunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : nonTunnel) {
                        emitPassParam(cob, cdNodeStore, cdHelper, wp);
                    }
                }
                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : tunnel) {
                        emitPassTunnelParam(cob, cdNodeStore, cdHelper, wp);
                    }
                }

                cob.aload(0); // this
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.invokestatic(cdHelper, "getCurrentMode", MethodTypeDesc.of(ConstantDescs.CD_String));
                cob.aload(3); // serializer
                cob.invokevirtual(thisClass, "nextMatch", applyTemplatesType);

                if (!nonTunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "popPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                }
                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "popTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

            } else if (inst instanceof ApplyTemplatesInstruction apply) {
                List<WithParamInstruction> nonTunnel = apply.withParams() != null
                        ? apply.withParams().stream().filter(wp -> !wp.tunnel()).toList()
                        : List.of();
                List<WithParamInstruction> tunnel = apply.withParams() != null
                        ? apply.withParams().stream().filter(WithParamInstruction::tunnel).toList()
                        : List.of();

                if (!nonTunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : nonTunnel) {
                        emitPassParam(cob, cdNodeStore, cdHelper, wp);
                    }
                }

                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : tunnel) {
                        emitPassTunnelParam(cob, cdNodeStore, cdHelper, wp);
                    }
                }

                if (apply.sorts() != null && !apply.sorts().isEmpty()) {
                    cob.aload(0); // this
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    if (apply.select() != null) {
                        cob.loadConstant(apply.select());
                    } else {
                        cob.aconst_null();
                    }

                    emitStringArray(cob, apply.sorts().stream().map(SortInstruction::select).toList());
                    emitStringArray(cob, apply.sorts().stream().map(SortInstruction::order).toList());
                    emitStringArray(cob, apply.sorts().stream().map(SortInstruction::dataType).toList());
                    emitStringArray(cob, apply.sorts().stream().map(SortInstruction::lang).toList());
                    emitStringArray(cob, apply.sorts().stream().map(SortInstruction::caseOrder).toList());
                    emitStringArray(cob, apply.sorts().stream().map(SortInstruction::collation).toList());
                    if (apply.defaultCollation() != null) cob.ldc(apply.defaultCollation()); else cob.aconst_null();

                    if ("#current".equals(apply.mode())) {
                        cob.invokestatic(cdHelper, "getCurrentMode", MethodTypeDesc.of(ConstantDescs.CD_String));
                    } else if ("#unnamed".equals(apply.mode())) {
                        cob.loadConstant("#default");
                    } else if (apply.mode() != null && !"#default".equals(apply.mode())) {
                        cob.loadConstant(apply.mode());
                    } else {
                        cob.loadConstant(defaultMode);
                    }

                    cob.aload(3); // serializer
                    cob.invokevirtual(thisClass, "applyTemplatesWithSelectAndSort", applyTemplatesSelectAndSortType);
                } else {
                    cob.aload(0); // this
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    if (apply.select() != null) {
                        cob.loadConstant(apply.select());
                    } else {
                        cob.aconst_null();
                    }

                    if ("#current".equals(apply.mode())) {
                        cob.invokestatic(cdHelper, "getCurrentMode", MethodTypeDesc.of(ConstantDescs.CD_String));
                    } else if ("#unnamed".equals(apply.mode())) {
                        cob.loadConstant("#default");
                    } else if (apply.mode() != null && !"#default".equals(apply.mode())) {
                        cob.loadConstant(apply.mode());
                    } else {
                        cob.loadConstant(defaultMode);
                    }

                    cob.aload(3); // serializer
                    cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                }

                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "popTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                }
                if (!nonTunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "popPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

            } else if (inst instanceof ForEachInstruction fe) {
                int feIdx = forEachIndexMap.get(fe);
                cob.aload(0); // this
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(fe.select());
                cob.aload(3); // serializer
                cob.invokevirtual(thisClass, "forEach_" + feIdx, forEachType);

            } else if (inst instanceof ForEachGroupInstruction feg) {
                int fegIdx = forEachGroupIndexMap.get(feg);
                cob.aload(0); // this
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(feg.select());
                cob.aload(3); // serializer
                cob.invokevirtual(thisClass, "forEachGroup_" + fegIdx, forEachType);

            } else if (inst instanceof IfInstruction ifInst) {
                Label endIf = cob.newLabel();
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(ifInst.test());
                cob.invokestatic(cdHelper, "test",
                        MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                cob.ifeq(endIf);

                emitInstructions(cob, thisClass, ifInst.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

                cob.labelBinding(endIf);

            } else if (inst instanceof ChooseInstruction chooseInst) {
                Label endChoose = cob.newLabel();

                for (ChooseInstruction.WhenClause whenClause : chooseInst.whenClauses()) {
                    Label nextClause = cob.newLabel();
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant(whenClause.test());
                    cob.invokestatic(cdHelper, "test",
                            MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                    cob.ifeq(nextClause);

                    emitInstructions(cob, thisClass, whenClause.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                    cob.goto_(endChoose);

                    cob.labelBinding(nextClause);
                }

                if (chooseInst.otherwise() != null && !chooseInst.otherwise().isEmpty()) {
                    emitInstructions(cob, thisClass, chooseInst.otherwise(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                }

                cob.labelBinding(endChoose);

            } else if (inst instanceof CommentInstruction commentInst) {
                if (commentInst.select() != null) {
                    cob.aload(3); // serializer
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant("");
                    cob.loadConstant(commentInst.select());
                    cob.invokestatic(cdHelper, "comment",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                } else if (commentInst.children() != null && !commentInst.children().isEmpty()) {
                    boolean allStatic = commentInst.children().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
                    if (allStatic) {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction c : commentInst.children()) {
                            if (c instanceof LiteralText lt) sb.append(lt.text());
                            else if (c instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        cob.aload(3); // serializer
                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.loadConstant(sb.toString());
                        cob.loadConstant("");
                        cob.invokestatic(cdHelper, "comment",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    } else {
                        int savedSlot = NEXT_LOCAL_SLOT.get();
                        int recorderSlot = savedSlot + 1;
                        NEXT_LOCAL_SLOT.set(savedSlot + 2);
                        try {
                            cob.aload(3);
                            cob.astore(savedSlot);

                            ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                            cob.new_(cdRecorder);
                            cob.dup();
                            cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                            cob.dup();
                            cob.astore(recorderSlot);
                            cob.astore(3);

                            cob.invokestatic(cdHelper, "enterTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                            emitInstructions(cob, thisClass, commentInst.children(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                            cob.invokestatic(cdHelper, "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));

                            cob.aload(savedSlot);
                            cob.astore(3);

                            cob.aload(3);
                            cob.aload(1);
                            cob.iload(2);
                            cob.aload(recorderSlot);
                            cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
                            cob.loadConstant("");
                            cob.invokestatic(cdHelper, "comment",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        } finally {
                            NEXT_LOCAL_SLOT.set(savedSlot);
                        }
                    }
                } else {
                    cob.aload(3);
                    cob.aload(1);
                    cob.iload(2);
                    cob.loadConstant("");
                    cob.loadConstant("");
                    cob.invokestatic(cdHelper, "comment",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                }

            } else if (inst instanceof ProcessingInstructionInstruction piInst) {
                if (piInst.select() != null) {
                    cob.aload(3); // serializer
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant(piInst.nameAvt());
                    cob.loadConstant("");
                    cob.loadConstant(piInst.select());
                    cob.invokestatic(cdHelper, "processingInstruction",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                } else if (piInst.children() != null && !piInst.children().isEmpty()) {
                    boolean allStatic = piInst.children().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
                    if (allStatic) {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction c : piInst.children()) {
                            if (c instanceof LiteralText lt) sb.append(lt.text());
                            else if (c instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        cob.aload(3); // serializer
                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.loadConstant(piInst.nameAvt());
                        cob.loadConstant(sb.toString());
                        cob.loadConstant("");
                        cob.invokestatic(cdHelper, "processingInstruction",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    } else {
                        int savedSlot = NEXT_LOCAL_SLOT.get();
                        int recorderSlot = savedSlot + 1;
                        NEXT_LOCAL_SLOT.set(savedSlot + 2);
                        try {
                            cob.aload(3);
                            cob.astore(savedSlot);

                            ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                            cob.new_(cdRecorder);
                            cob.dup();
                            cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                            cob.dup();
                            cob.astore(recorderSlot);
                            cob.astore(3);

                            cob.invokestatic(cdHelper, "enterTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                            emitInstructions(cob, thisClass, piInst.children(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                            cob.invokestatic(cdHelper, "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));

                            cob.aload(savedSlot);
                            cob.astore(3);

                            cob.aload(3);
                            cob.aload(1);
                            cob.iload(2);
                            cob.loadConstant(piInst.nameAvt());
                            cob.aload(recorderSlot);
                            cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
                            cob.loadConstant("");
                            cob.invokestatic(cdHelper, "processingInstruction",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        } finally {
                            NEXT_LOCAL_SLOT.set(savedSlot);
                        }
                    }
                } else {
                    cob.aload(3);
                    cob.aload(1);
                    cob.iload(2);
                    cob.loadConstant(piInst.nameAvt());
                    cob.loadConstant("");
                    cob.loadConstant("");
                    cob.invokestatic(cdHelper, "processingInstruction",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                }

            } else if (inst instanceof WherePopulatedInstruction wp) {
                int savedSlot = NEXT_LOCAL_SLOT.get();
                NEXT_LOCAL_SLOT.set(savedSlot + 1);
                try {
                    cob.aload(3);
                    cob.astore(savedSlot);

                    ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");

                    for (XsltInstruction child : wp.children()) {
                        cob.new_(cdRecorder);
                        cob.dup();
                        cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.astore(3);

                        emitInstructions(cob, thisClass, List.of(child), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

                        Label skipLabel = cob.newLabel();
                        cob.aload(3);
                        cob.invokevirtual(cdRecorder, "isPopulated", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                        cob.ifeq(skipLabel);

                        cob.aload(3);
                        cob.aload(savedSlot);
                        cob.invokevirtual(cdRecorder, "replay", MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer));

                        cob.labelBinding(skipLabel);
                    }

                    cob.aload(savedSlot);
                    cob.astore(3);
                } finally {
                    NEXT_LOCAL_SLOT.set(savedSlot);
                }

            } else if (inst instanceof NumberInstruction num) {
                cob.aload(3); // serializer
                cob.aload(1); // store
                cob.iload(2); // contextNode
                if (num.value() != null) {
                    cob.loadConstant(num.value());
                } else {
                    cob.aconst_null();
                }
                if (num.select() != null) {
                    cob.loadConstant(num.select());
                } else {
                    cob.aconst_null();
                }
                cob.loadConstant(num.level() != null ? num.level() : "single");
                if (num.count() != null) {
                    cob.loadConstant(num.count());
                } else {
                    cob.aconst_null();
                }
                if (num.from() != null) {
                    cob.loadConstant(num.from());
                } else {
                    cob.aconst_null();
                }
                cob.loadConstant(num.formatAvt() != null ? num.formatAvt() : "1");
                if (num.langAvt() != null) {
                    cob.loadConstant(num.langAvt());
                } else {
                    cob.aconst_null();
                }
                if (num.letterValueAvt() != null) {
                    cob.loadConstant(num.letterValueAvt());
                } else {
                    cob.aconst_null();
                }
                if (num.ordinalAvt() != null) {
                    cob.loadConstant(num.ordinalAvt());
                } else {
                    cob.aconst_null();
                }
                if (num.startAtAvt() != null) {
                    cob.loadConstant(num.startAtAvt());
                } else {
                    cob.aconst_null();
                }
                if (num.groupingSeparatorAvt() != null) {
                    cob.loadConstant(num.groupingSeparatorAvt());
                } else {
                    cob.aconst_null();
                }
                if (num.groupingSizeAvt() != null) {
                    cob.loadConstant(num.groupingSizeAvt());
                } else {
                    cob.aconst_null();
                }
                cob.loadConstant(num.backwardsCompatible() ? 1 : 0);
                cob.invokestatic(cdHelper, "executeNumber",
                        MethodTypeDesc.of(ConstantDescs.CD_void,
                                cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_boolean));
            } else if (inst instanceof AssertInstruction assertInst) {
                String staticVal = "";
                String selectVal = assertInst.select();
                if (assertInst.children() != null) {
                    for (XsltInstruction c : assertInst.children()) {
                        if (c instanceof ValueOfInstruction voi) {
                            selectVal = voi.select();
                            break;
                        } else if (c instanceof LiteralText lt) {
                            staticVal += lt.text();
                        } else if (c instanceof TextInstruction ti) {
                            staticVal += ti.text();
                        }
                    }
                }
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(assertInst.test());
                if (assertInst.errorCodeAvt() != null) {
                    cob.loadConstant(assertInst.errorCodeAvt());
                } else {
                    cob.aconst_null();
                }
                cob.loadConstant(staticVal);
                if (selectVal != null) {
                    cob.loadConstant(selectVal);
                } else {
                    cob.aconst_null();
                }
                cob.invokestatic(cdHelper, "executeAssert", MethodTypeDesc.of(
                        ConstantDescs.CD_void,
                        cdNodeStore,
                        ConstantDescs.CD_int,
                        ConstantDescs.CD_String,
                        ConstantDescs.CD_String,
                        ConstantDescs.CD_String,
                        ConstantDescs.CD_String
                ));

            } else if (inst instanceof ConditionalSequenceInstruction condSeq) {
                int savedSlot = NEXT_LOCAL_SLOT.get();
                int recorderSlot = savedSlot + 1;
                NEXT_LOCAL_SLOT.set(savedSlot + 2);
                try {
                    // Save real serializer to savedSlot
                    cob.aload(3);
                    cob.astore(savedSlot);

                    // Create RecordingXmlSerializer in slot 3
                    ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                    cob.new_(cdRecorder);
                    cob.dup();
                    cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.astore(3);

                    boolean hasOnNonEmpty = false;
                    List<XsltInstruction> regularInsts = new ArrayList<>();
                    List<XsltInstruction> onEmptyInsts = new ArrayList<>();
                    for (XsltInstruction child : condSeq.instructions()) {
                        if (child instanceof OnEmptyInstruction) {
                            onEmptyInsts.add(child);
                        } else if (child instanceof OnNonEmptyInstruction) {
                            hasOnNonEmpty = true;
                        } else {
                            regularInsts.add(child);
                        }
                    }

                    // Emit regular instructions writing to slot 3 (recorder)
                    emitInstructions(cob, thisClass, regularInsts, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

                    Label emptyLabel = cob.newLabel();
                    Label endLabel = cob.newLabel();

                    // Check recorder.hasContent()
                    cob.aload(3);
                    cob.invokevirtual(cdRecorder, "hasContent", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                    cob.ifeq(emptyLabel);

                    // Non-empty case:
                    if (!hasOnNonEmpty) {
                        cob.aload(3); // recorder
                        cob.aload(savedSlot); // real serializer
                        cob.invokevirtual(cdRecorder, "replay", MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer));
                        cob.aload(savedSlot);
                        cob.astore(3);
                    } else {
                        // restore real serializer to slot 3
                        cob.aload(savedSlot);
                        cob.astore(3);

                        List<XsltInstruction> execList = new ArrayList<>();
                        for (XsltInstruction child : condSeq.instructions()) {
                            if (child instanceof OnNonEmptyInstruction onne) {
                                if (onne.select() != null) {
                                    execList.add(new ValueOfInstruction(onne.select(), null, false));
                                } else {
                                    execList.addAll(onne.children());
                                }
                            } else if (!(child instanceof OnEmptyInstruction)) {
                                execList.add(child);
                            }
                        }
                        emitInstructions(cob, thisClass, execList, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                    }
                    cob.goto_(endLabel);

                    // Empty case:
                    cob.labelBinding(emptyLabel);
                    cob.aload(savedSlot);
                    cob.astore(3);

                    List<XsltInstruction> execList = new ArrayList<>();
                    for (XsltInstruction child : onEmptyInsts) {
                        if (child instanceof OnEmptyInstruction one) {
                            if (one.select() != null) {
                                execList.add(new ValueOfInstruction(one.select(), null, false));
                            } else {
                                execList.addAll(one.children());
                            }
                        }
                    }
                    emitInstructions(cob, thisClass, execList, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

                    cob.labelBinding(endLabel);
                    cob.aload(savedSlot);
                    cob.astore(3);
                } finally {
                    NEXT_LOCAL_SLOT.set(savedSlot);
                }

            } else if (inst instanceof MessageInstruction msg) {
                cob.invokestatic(cdHelper, "enterMessage", MethodTypeDesc.of(ConstantDescs.CD_void));

                // Evaluate select string
                if (msg.select() != null) {
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant(msg.select());
                    cob.invokestatic(cdHelper, "evaluateMessage",
                            MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                } else {
                    cob.aconst_null();
                }

                // Evaluate body string
                if (msg.body() != null && !msg.body().isEmpty()) {
                    boolean simpleText = msg.body().stream().allMatch(child ->
                            child instanceof LiteralText || child instanceof TextInstruction || child instanceof ValueOfInstruction);
                    if (simpleText) {
                        cob.new_(ClassDesc.of("java.lang.StringBuilder"));
                        cob.dup();
                        cob.invokespecial(ClassDesc.of("java.lang.StringBuilder"), ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void));
                        for (XsltInstruction child : msg.body()) {
                            if (child instanceof LiteralText lt) {
                                cob.loadConstant(lt.text());
                                cob.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "append",
                                        MethodTypeDesc.of(ClassDesc.of("java.lang.StringBuilder"), ConstantDescs.CD_String));
                            } else if (child instanceof TextInstruction ti) {
                                cob.loadConstant(ti.text());
                                cob.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "append",
                                        MethodTypeDesc.of(ClassDesc.of("java.lang.StringBuilder"), ConstantDescs.CD_String));
                            } else if (child instanceof ValueOfInstruction val) {
                                cob.aload(1); // store
                                cob.iload(2); // contextNode
                                cob.loadConstant(val.select() != null ? val.select() : ".");
                                cob.invokestatic(cdHelper, "evaluateMessage",
                                        MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                                cob.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "append",
                                        MethodTypeDesc.of(ClassDesc.of("java.lang.StringBuilder"), ConstantDescs.CD_String));
                            }
                        }
                        cob.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "toString",
                                MethodTypeDesc.of(ConstantDescs.CD_String));
                    } else {
                        int savedSer = NEXT_LOCAL_SLOT.get();
                        NEXT_LOCAL_SLOT.set(savedSer + 1);
                        cob.aload(3);
                        cob.astore(savedSer);
                        cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer));
                        cob.astore(3);
                        cob.invokestatic(cdHelper, "enterTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                        emitInstructions(cob, thisClass, msg.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                        cob.invokestatic(cdHelper, "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.aload(3);
                        cob.invokestatic(cdHelper, "finishCaptureSerializer", MethodTypeDesc.of(ConstantDescs.CD_String, cdXmlSerializer));
                        int bodyValSlot = NEXT_LOCAL_SLOT.get();
                        NEXT_LOCAL_SLOT.set(bodyValSlot + 1);
                        cob.astore(bodyValSlot);
                        cob.aload(savedSer);
                        cob.astore(3);
                        cob.aload(bodyValSlot);
                    }
                } else {
                    cob.aconst_null();
                }

                cob.invokestatic(cdHelper, "combineMessage",
                        MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));

                // Evaluate terminate AVT
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(msg.terminateAvt() != null ? msg.terminateAvt() : "no");
                cob.invokestatic(cdHelper, "evaluateAvt",
                        MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));

                // Evaluate error-code AVT
                if (msg.errorCodeAvt() != null) {
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant(msg.errorCodeAvt());
                    cob.invokestatic(cdHelper, "evaluateAvt",
                            MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                } else {
                    cob.aconst_null();
                }

                // Emit message
                cob.invokestatic(cdHelper, "emitMessage",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));

                cob.invokestatic(cdHelper, "exitMessage", MethodTypeDesc.of(ConstantDescs.CD_void));

            } else if (inst instanceof AnalyzeStringInstruction asi) {
                int asiIdx = analyzeStringIndexMap.get(asi);
                cob.aload(0); // this
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(asi.select() != null ? asi.select() : "");
                cob.loadConstant(asi.regexAvt() != null ? asi.regexAvt() : "");
                cob.loadConstant(asi.flagsAvt() != null ? asi.flagsAvt() : "");
                cob.aload(3); // serializer
                cob.invokevirtual(thisClass, "analyzeString_" + asiIdx, analyzeStringType);

            } else if (inst instanceof TryCatchInstruction tc) {
                // Save original serializer before try block so it is visible in exception handler frame
                cob.aload(3);
                cob.astore(10);

                cob.invokestatic(cdHelper, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));

                cob.trying(tryBlock -> {

                    // Create buffering serializer
                    tryBlock.invokestatic(cdHelper, "createBufferingWriter",
                            MethodTypeDesc.of(ClassDesc.of("java.io.StringWriter")));
                    tryBlock.astore(11);
                    tryBlock.aload(11);
                    tryBlock.invokestatic(cdHelper, "createBufferingSerializer",
                            MethodTypeDesc.of(cdXmlSerializer, ClassDesc.of("java.io.StringWriter")));
                    tryBlock.astore(3); // replace slot 3 with buffer serializer

                    if (tc.select() != null) {
                        tryBlock.aload(1); // store
                        tryBlock.iload(2); // contextNode
                        tryBlock.loadConstant(tc.select());
                        tryBlock.invokestatic(cdHelper, "evaluateString",
                                MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                        tryBlock.astore(12);
                        tryBlock.aload(3);
                        tryBlock.aload(12);
                        tryBlock.iconst_0();
                        tryBlock.invokevirtual(cdXmlSerializer, "characters",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));
                    }

                    if (tc.tryBody() != null && !tc.tryBody().isEmpty()) {
                        emitInstructions(tryBlock, thisClass, tc.tryBody(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                    }

                    // Flush buffer to original serializer
                    tryBlock.aload(10);
                    tryBlock.aload(11);
                    tryBlock.invokestatic(cdHelper, "flushBufferingSerializer",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, ClassDesc.of("java.io.StringWriter")));

                    // Restore original serializer in slot 3
                    tryBlock.aload(10);
                    tryBlock.astore(3);

                    // Pop try scope on normal completion
                    tryBlock.invokestatic(cdHelper, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));

                }, catches -> catches.catching(ClassDesc.of("java.lang.Throwable"), catchBlock -> {
                    // Throwable on stack
                    catchBlock.astore(13); // Throwable in slot 13

                    // Restore original serializer in slot 3
                    catchBlock.aload(10);
                    catchBlock.astore(3);

                    // Pop try scope and push catch scope
                    catchBlock.invokestatic(cdHelper, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    catchBlock.invokestatic(cdHelper, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // Bind error variables (:code, :description, etc.)
                    catchBlock.aload(13);
                    catchBlock.invokestatic(cdHelper, "bindErrorVariables",
                            MethodTypeDesc.of(ConstantDescs.CD_String, ClassDesc.of("java.lang.Throwable")));
                    catchBlock.astore(14); // errorCode in slot 14

                    Label endCatchBlock = catchBlock.newLabel();

                    for (TryCatchInstruction.CatchClause cc : tc.catchClauses()) {
                        Label nextCatch = catchBlock.newLabel();
                        catchBlock.aload(14);
                        catchBlock.loadConstant(cc.errors());
                        catchBlock.invokestatic(cdHelper, "matchesErrorCode",
                                MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        catchBlock.ifeq(nextCatch);

                        // Matched!
                        if (cc.select() != null) {
                            catchBlock.aload(1); // store
                            catchBlock.iload(2); // contextNode
                            catchBlock.loadConstant(cc.select());
                            catchBlock.invokestatic(cdHelper, "evaluateString",
                                    MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                            catchBlock.astore(15);
                            catchBlock.aload(3);
                            catchBlock.aload(15);
                            catchBlock.iconst_0();
                            catchBlock.invokevirtual(cdXmlSerializer, "characters",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));
                        }

                        if (cc.body() != null && !cc.body().isEmpty()) {
                            emitInstructions(catchBlock, thisClass, cc.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                        }

                        catchBlock.invokestatic(cdHelper, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                        catchBlock.goto_(endCatchBlock);
                        catchBlock.labelBinding(nextCatch);
                    }

                    // If no catch clause matched, pop scope and rethrow
                    catchBlock.invokestatic(cdHelper, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    catchBlock.aload(13);
                    catchBlock.athrow();

                    catchBlock.labelBinding(endCatchBlock);
                }));

            } else if (inst instanceof IterateInstruction iter) {
                int iterIdx = iterateIndexMap.get(iter);
                cob.aload(0); // this
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(iter.select());
                cob.aload(3); // serializer
                cob.invokevirtual(thisClass, "iterate_" + iterIdx, forEachType);

            } else if (inst instanceof NextIterationInstruction nextIter) {
                for (WithParamInstruction wp : nextIter.withParams()) {
                    if (wp.select() != null) {
                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.loadConstant(wp.name());
                        cob.loadConstant(wp.select());
                        cob.invokestatic(cdHelper, "setNextIterateParam",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    } else {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction child : wp.body()) {
                            if (child instanceof LiteralText lt) sb.append(lt.text());
                            else if (child instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        cob.loadConstant(wp.name());
                        cob.loadConstant(sb.toString());
                        cob.invokestatic(cdHelper, "setNextIterateParamLiteral",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    }
                }

            } else if (inst instanceof BreakInstruction brk) {
                if (brk.select() != null) {
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant(brk.select());
                    cob.aload(3); // serializer
                    cob.invokestatic(cdHelper, "sequence",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer));
                }
                if (brk.body() != null && !brk.body().isEmpty()) {
                    emitInstructions(cob, thisClass, brk.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                }
                cob.invokestatic(cdHelper, "triggerIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.return_();

            } else if (inst instanceof ForkInstruction fork) {
                if (fork.children() != null && !fork.children().isEmpty()) {
                    emitInstructions(cob, thisClass, fork.children(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                }

            } else if (inst instanceof FallbackInstruction fb) {
                emitInstructions(cob, thisClass, fb.instructions(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

            } else if (inst instanceof SourceDocumentInstruction sdi) {
                Integer sdiIdx = sourceDocumentIndexMap.get(sdi);
                if (sdiIdx != null) {
                    cob.aload(0); // this
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.aload(3); // serializer
                    cob.invokevirtual(thisClass, "sourceDocument_" + sdiIdx, templateType);
                } else if (sdi.fallbacks() != null && !sdi.fallbacks().isEmpty()) {
                    emitInstructions(cob, thisClass, sdi.fallbacks(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                }
            } else if (inst instanceof MergeInstruction mi) {
                int miIdx = currentMergeIndexMap.get().get(mi);
                int mergeId = System.identityHashCode(mi);
                BytecodeRuntimeHelper.registerMergeInstruction(mergeId, mi);
                cob.aload(0); // this
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(mergeId);
                cob.aload(3); // serializer
                cob.invokevirtual(thisClass, "merge_" + miIdx, MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, cdXmlSerializer));
            } else if (inst instanceof UnsupportedInstruction ui) {
                cob.loadConstant(ui.name());
                cob.invokestatic(cdHelper, "raiseUnsupportedInstruction", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
            }
        }
    }

    private static boolean isTrulyStatic(XsltInstruction inst) {
        if (inst instanceof LiteralText || inst instanceof TextInstruction) {
            return true;
        }
        return false;
    }

    private static List<VariableInstruction> sortGlobalVariables(List<VariableInstruction> vars) {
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

    public static final class ByteArrayClassLoader extends ClassLoader {
        public ByteArrayClassLoader(ClassLoader parent) {
            super(parent);
        }

        public Class<?> defineClass(String name, byte[] b) {
            return defineClass(name, b, 0, b.length);
        }
    }
}
