package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;


import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;

import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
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

    private static final AtomicLong CLASS_COUNTER = new AtomicLong(1);
    private static final ThreadLocal<Integer> NEXT_LOCAL_SLOT = ThreadLocal.withInitial(() -> 20);
    private final ThreadLocal<Map<MergeInstruction, Integer>> currentMergeIndexMap = ThreadLocal.withInitial(IdentityHashMap::new);
    public BytecodeCompiler() {
    }

    public CompiledStylesheet compile(Stylesheet stylesheet) {
        StylesheetConstantPool constantPool = new StylesheetConstantPool();
        return compile(stylesheet, constantPool);
    }

    public CompiledStylesheet compile(Stylesheet stylesheet, StylesheetConstantPool constantPool) {
        TextNodeCompiler.stripWhitespace(stylesheet);
        String className = "de.lyca.dagny.runtime.transform.GeneratedStylesheet_" + CLASS_COUNTER.getAndIncrement();
        TransformRuntime.registerStylesheetFunctions(className, stylesheet.functions());
        TransformRuntime.registerStylesheetInitializer(className, ctrl -> {
            ctrl.setAttachment("stylesheet", stylesheet);
            if (stylesheet.baseUri() != null) {
                ctrl.pushBaseUri(stylesheet.baseUri());
            }
            if (stylesheet.stylesheetStore() != null) {
                ctrl.setStylesheetStore(stylesheet.stylesheetStore());
            }
            ctrl.setDecimalFormatResolver(name -> {
                var df = stylesheet.findDecimalFormat(name, stylesheet.namespaces());
                return df != null ? df.toSymbolsDefinition() : null;
            });
        });
        TransformRuntime.registerStylesheetAttributeSets(className, stylesheet.attributeSets());
        TransformRuntime.registerStylesheetKeys(className, stylesheet.keys());
        TransformRuntime.registerStylesheetAccumulators(className, stylesheet.accumulators());
        TransformRuntime.registerWhitespaceFilter(className, stylesheet.createWhitespaceFilter());
        registerDynamicContexts(className, stylesheet);
        try {
            byte[] bytes = generateClassBytes(stylesheet, className, constantPool);
            List<Object> constants = constantPool.build();
            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(CompiledStylesheet.class, MethodHandles.lookup())
                    .defineHiddenClassWithClassData(bytes, constants, true, MethodHandles.Lookup.ClassOption.NESTMATE);
            Class<?> clazz = lookup.lookupClass();
            Constructor<?> constructor = clazz.getDeclaredConstructor();
            return (CompiledStylesheet) constructor.newInstance();
        } catch (Throwable e) {
            TransformRuntime.unregisterStylesheet(className);
            if (e instanceof RuntimeException re) throw re;
            throw new IllegalStateException("Failed to instantiate compiled stylesheet: " + className, e);
        }
    }

    private record PrioritizedRule(TemplateRule rule, int originalIndex, int declarationOrder) {}

    public byte[] generateClassBytes(Stylesheet stylesheet, String className) {
        return generateClassBytes(stylesheet, className, new StylesheetConstantPool());
    }

    public byte[] generateClassBytes(Stylesheet stylesheet, String className, StylesheetConstantPool constantPool) {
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
        XPathNode wildcardChildrenAst = XPathParser.parse("?*");
        XPathNode attributeAst = XPathParser.parse("@*");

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
        ClassDesc cdCopyRuntime = ClassDesc.of("de.lyca.dagny.runtime.transform.CopyRuntime");
        ClassDesc cdDocumentRuntime = ClassDesc.of("de.lyca.dagny.runtime.transform.DocumentRuntime");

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

        RuleBook ruleBook = RuleBook.fromStylesheet(stylesheet);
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
                    cob.aload(1);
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
                    cob.invokestatic(cdHelper, "enterTemplate", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_double, ConstantDescs.CD_String));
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
                    emitInstructions(cob, thisClass, rule.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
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
                    cob.return_();
                });
            }

            // Synthesize methods for each ForEachInstruction: forEach_i and forEachBody_i
            for (int i = 0; i < forEachList.size(); i++) {
                ForEachInstruction fe = forEachList.get(i);
                final int feIdx = i;

                // forEach_i(Controller controller, NodeStore store, int contextNode, String select, XmlSerializer serializer)
                clb.withMethodBody("forEach_" + feIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                    if (fe.defaultCollation() != null) {
                        cob.loadConstant(fe.defaultCollation());
                        cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(4); // select
                    cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                    cob.astore(6); // nodes array in slot 6

                    if (fe.sorts() != null && !fe.sorts().isEmpty()) {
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
                    }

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

                    if (fe.defaultCollation() != null) {
                        cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    cob.return_();
                });

                // forEachBody_i(Controller controller, NodeStore store, int contextNode, XmlSerializer serializer)
                clb.withMethodBody("forEachBody_" + feIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.aload(1);
                    cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    if (fe.defaultCollation() != null) {
                        cob.loadConstant(fe.defaultCollation());
                        cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    emitInstructions(cob, thisClass, fe.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
                    if (fe.defaultCollation() != null) {
                        cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    cob.aload(1);
                    cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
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
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.aload(1);
                    cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, feg.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
                    cob.aload(1);
                    cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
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
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(4); // select
                    cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                    cob.astore(6); // nodes array in slot 6

                    // pushIterateScope()
                    cob.invokestatic(cdHelper, "pushIterateScope", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // Initialize iteration parameters
                    for (ParamInstruction param : iter.params()) {
                        if (param.select() != null || param.selectAst() != null) {
                            cob.aload(2); // store
                            cob.iload(3); // contextNode
                            cob.loadConstant(param.name());
                            emitXPathNode(cob, constantPool, resolveAst(param.selectAst(), param.select(), stylesheet), cdXPathNode);
                            cob.invokestatic(cdHelper, "bindIterateParam", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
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

                    // int j = 0 (slot 7)
                    cob.iconst_0();
                    cob.istore(7);

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();
                    Label loopBreak = cob.newLabel();
                    Label loopEnd = cob.newLabel();

                    cob.goto_(loopCheck);

                    cob.labelBinding(loopBody);
                    // pushIteration(j + 1, nodes.length)
                    cob.iload(7);
                    cob.iconst_1();
                    cob.iadd();
                    cob.aload(6);
                    cob.arraylength();
                    cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                    // this.iterateBody_i(controller, store, nodes[j], serializer)
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.aload(6); // nodes
                    cob.iload(7); // j
                    cob.iaload(); // nodes[j]
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "iterateBody_" + iterIdx, templateType);

                    // popIteration()
                    cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // Check if break occurred:
                    cob.invokestatic(cdHelper, "isIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                    cob.ifne(loopBreak);

                    // Advance next iteration parameters
                    cob.invokestatic(cdHelper, "advanceIterateParams", MethodTypeDesc.of(ConstantDescs.CD_void));

                    // j++
                    cob.iinc(7, 1);

                    cob.labelBinding(loopCheck);
                    cob.iload(7); // j
                    cob.aload(6); // nodes
                    cob.arraylength();
                    cob.if_icmplt(loopBody);

                    // Loop completed normally (no break): execute on-completion if present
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
                    cob.invokestatic(cdHelper, "clearIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_void));

                    cob.labelBinding(loopEnd);
                    cob.invokestatic(cdHelper, "popIterateScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });

                // iterateBody_i(Controller controller, NodeStore store, int contextNode, XmlSerializer serializer)
                clb.withMethodBody("iterateBody_" + iterIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, iter.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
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
                            emitInstructions(cob, thisClass, iter.onCompletion().body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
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
                        emitInstructions(cob, thisClass, asi.matchingSubstring(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
                        cob.return_();
                    });
                }

                // analyzeStringNonMatching_i(Controller controller, NodeStore store, int contextNode, XmlSerializer serializer)
                if (asi.nonMatchingSubstring() != null && !asi.nonMatchingSubstring().isEmpty()) {
                    clb.withMethodBody("analyzeStringNonMatching_" + asiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                        emitInstructions(cob, thisClass, asi.nonMatchingSubstring(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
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

            for (int i = 0; i < sourceDocumentList.size(); i++) {
                final int sdiIdx = i;
                SourceDocumentInstruction sdi = sourceDocumentList.get(i);

                clb.withMethodBody("sourceDocument_" + sdiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant(sdi.hrefAvt() != null ? sdi.hrefAvt() : "");
                    cob.loadConstant(sdi.baseUri() != null ? sdi.baseUri() : "");
                    cob.invokestatic(cdDocumentRuntime, "loadSourceDocument",
                            MethodTypeDesc.of(cdNodeStore, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    cob.astore(5); // loadedStore in slot 5

                    if (sdi.children() != null && !sdi.children().isEmpty()) {
                        cob.aload(5);
                        cob.invokeinterface(cdNodeStore, "getDocumentNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                        cob.istore(6); // docNode in slot 6

                        cob.iconst_1();
                        cob.iconst_1();
                        cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                        cob.aload(0); // this
                        cob.aload(1); // controller
                        cob.aload(5); // loadedStore
                        cob.iload(6); // docNode
                        cob.aload(4); // serializer
                        cob.invokevirtual(thisClass, "sourceDocumentBody_" + sdiIdx, templateType);

                        cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    cob.return_();
                });

                clb.withMethodBody("sourceDocumentBody_" + sdiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.aload(1);
                    cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, sdi.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                            forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                            sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
                    cob.aload(1);
                    cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });
            }

            // Synthesize methods for each MergeInstruction: merge_i and mergeAction_i
            ClassDesc cdMergeState = ClassDesc.of("de.lyca.dagny.runtime.transform.MergeExecutionState");
            MethodTypeDesc mergeType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, cdXmlSerializer);

            for (int i = 0; i < mergeList.size(); i++) {
                MergeInstruction mi = mergeList.get(i);
                final int miIdx = i;

                // merge_i(Controller controller, NodeStore store, int contextNode, int mergeId, XmlSerializer serializer)
                clb.withMethodBody("merge_" + miIdx, mergeType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.iload(4); // mergeId
                    cob.invokestatic(cdHelper, "prepareMerge", MethodTypeDesc.of(
                            cdMergeState, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int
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
                            sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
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
                            if (gv.baseUri() != null) {
                                cobVar.loadConstant(gv.baseUri());
                                cobVar.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                            }
                            emitInstructions(cobVar, thisClass, gv.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode());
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
                cob.invokestatic(cdHelper, "sortNodes", MethodTypeDesc.of(
                        ConstantDescs.CD_int.arrayType(),
                        cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int.arrayType(),
                        cdXPathNode.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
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
                Label validContext = cob.newLabel();
                cob.iload(3); // contextNode
                cob.ifge(validContext);
                cob.invokestatic(cdHelper, "throwAbsentContextItem", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.labelBinding(validContext);

                cob.aload(4); // mode
                cob.invokestatic(cdHelper, "normalizeMode", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(4);

                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "resolveStore", MethodTypeDesc.of(cdNodeStore, cdNodeStore, ConstantDescs.CD_int));
                cob.astore(2);

                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "resolveNodeId", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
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

            // Synthesize dedicated sub-methods for indexed node-kind dispatch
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
            for (int k = 0; k < dispatchKinds.length; k++) {
                final byte kind = dispatchKinds[k];
                final String methodName = kindMethodNames[k];
                clb.withMethodBody(methodName, applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
                    emitKindMethod(cob, kind, ruleBook, thisClass, templateType, applyTemplatesType,
                            cdNodeStore, cdXPathNode, cdHelper, constantPool, stylesheet, className, hasFailMode);
                });
            }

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

            // Synthesize applyImports(Controller, NodeStore, int, String, XmlSerializer)V
            clb.withMethodBody("applyImports", applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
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

                for (PrioritizedRule pr : sortedRules) {
                    TemplateRule r = pr.rule();
                    if (r.matchPattern() == null) continue;
                    int i = pr.originalIndex();
                    String pattern = r.matchPattern();
                    Label nextRule = cob.newLabel();

                    cob.loadConstant(r.importPrecedence());
                    cob.iload(6);
                    cob.if_icmpge(nextRule);

                    cob.loadConstant(r.importPrecedence());
                    cob.iload(8);
                    cob.if_icmplt(nextRule);

                    if (!"#all".equals(r.mode())) {
                        cob.loadConstant(r.mode());
                        cob.aload(4); // mode
                        cob.invokevirtual(ConstantDescs.CD_String, "equals",
                                MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                        cob.ifeq(nextRule);
                    }

                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    emitPatternNode(cob, constantPool, resolvePatternAst(r.patternAst(), r.matchPattern(), r.xpathDefaultNamespace(), stylesheet), cdXPathNode);
                    cob.invokestatic(cdHelper, "matchesPattern",
                            MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                    cob.ifeq(nextRule);

                    cob.aload(4); // mode
                    cob.invokestatic(cdHelper, "pushMode", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "template_" + i, templateType);
                    cob.invokestatic(cdHelper, "popMode", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();

                    cob.labelBinding(nextRule);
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

            // Synthesize nextMatch(Controller, NodeStore, int, String, XmlSerializer)V
            clb.withMethodBody("nextMatch", applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(4); // mode
                cob.invokestatic(cdHelper, "normalizeMode", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(4);

                cob.invokestatic(cdHelper, "getCurrentRuleRank", MethodTypeDesc.of(ConstantDescs.CD_int));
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
                        cob.aload(4); // mode
                        cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                        cob.ifeq(nextRule);
                    }

                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    emitPatternNode(cob, constantPool, resolvePatternAst(r.patternAst(), r.matchPattern(), r.xpathDefaultNamespace(), stylesheet), cdXPathNode);
                    cob.invokestatic(cdHelper, "matchesPattern", MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                    cob.ifeq(nextRule);

                    // Matched!
                    cob.aload(4); // mode
                    cob.invokestatic(cdHelper, "pushMode", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "template_" + i, templateType);
                    cob.invokestatic(cdHelper, "popMode", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();

                    cob.labelBinding(nextRule);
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
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); emitXPathNode(cob, constantPool, wildcardChildrenAst, cdXPathNode); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.return_();
                cob.labelBinding(nonArray);

                Label nonMap = cob.newLabel();
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "isMapItem", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int));
                cob.ifeq(nonMap);
                cob.return_();
                cob.labelBinding(nonMap);

                cob.loadConstant(className);
                cob.aload(4); // mode
                cob.invokestatic(cdHelper, "getModeOnNoMatch", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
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
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); emitXPathNode(cob, constantPool, attributeAst, cdXPathNode); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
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
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); cob.aconst_null(); cob.aload(4); cob.aload(5);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.return_();

                cob.labelBinding(scNotDoc);
                cob.iload(7);
                cob.iconst_1(); // ELEMENT
                cob.if_icmpne(scNotElem);
                cob.aload(2); cob.iload(3); cob.aload(5);
                cob.invokestatic(cdCopyRuntime, "startElementShallowCopy", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.aload(0); cob.aload(1); cob.aload(2); cob.iload(3); emitXPathNode(cob, constantPool, attributeAst, cdXPathNode); cob.aload(4); cob.aload(5);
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
                cob.aload(5); cob.aload(2); cob.iload(3);
                cob.invokeinterface(cdNodeStore, "getRawValue", MethodTypeDesc.of(cdCharSequence, ConstantDescs.CD_int));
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
                cob.aload(5); cob.aload(2); cob.iload(3);
                cob.invokeinterface(cdNodeStore, "getRawValue", MethodTypeDesc.of(cdCharSequence, ConstantDescs.CD_int));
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

            // Primary entry point: transform(Controller, NodeStore, String, String, XmlSerializer)V
            clb.withMethodBody("transform", transformControllerWithModeAndTemplateType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(1); // controller
                cob.invokestatic(cdHelper, "initTransform", MethodTypeDesc.of(cdController, cdController));
                cob.astore(1); // ensure slot 1 has active controller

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
                    cob.aload(4); // initialTemplate in slot 4
                    cob.ifnonnull(hasInitTmpl);
                    cob.aload(2); // store in slot 2
                    cob.invokeinterface(cdNodeStore, "getDocumentNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.istore(8); // initNode in slot 8
                    cob.goto_(doneInitNode);
                    cob.labelBinding(hasInitTmpl);
                    cob.iconst_m1();
                    cob.istore(8);
                    cob.labelBinding(doneInitNode);
                } else {
                    cob.aload(2); // store in slot 2
                    cob.invokeinterface(cdNodeStore, "getDocumentNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.istore(8); // initNode in slot 8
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
                    if (gv.select() != null || gv.selectAst() != null) {
                        cob.aload(1); // controller in slot 1
                        cob.aload(2); // store in slot 2
                        if (gv.contextItemAbsent()) {
                            cob.iconst_m1();
                        } else {
                            cob.iload(8); // contextNode in slot 8
                        }
                        cob.loadConstant(gv.name());
                        emitXPathNode(cob, constantPool, resolveAst(gv.selectAst(), gv.select(), stylesheet), cdXPathNode);
                        if (gv.asType() != null) {
                            cob.loadConstant(gv.asType().toString());
                            cob.invokevirtual(cdController, "bindVariable",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_Object, ConstantDescs.CD_String));
                        } else {
                            cob.invokevirtual(cdController, "bindVariable",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_Object));
                        }
                    } else {
                        boolean allText = gv.body() == null || gv.body().stream().allMatch(BytecodeCompiler::isTrulyStatic);
                        if (allText) {
                            StringBuilder sb = new StringBuilder();
                            for (XsltInstruction child : gv.body()) {
                                serializeStaticContent(child, sb);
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
                            cob.aload(0); // this
                            cob.aload(1); // controller
                            cob.aload(2); // store
                            cob.aload(2); // store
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
                cob.aload(3); // initialMode in slot 3
                cob.ifnonnull(hasMode);
                cob.loadConstant(stylesheet.defaultMode());
                cob.goto_(modeReady);
                cob.labelBinding(hasMode);
                cob.aload(3); // initialMode
                cob.loadConstant("#default");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                Label notDefKeyword = cob.newLabel();
                cob.ifeq(notDefKeyword);
                cob.loadConstant(stylesheet.defaultMode());
                cob.goto_(modeReady);
                cob.labelBinding(notDefKeyword);
                cob.aload(3); // initialMode
                cob.loadConstant("#unnamed");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                Label notUnnKeyword = cob.newLabel();
                cob.ifeq(notUnnKeyword);
                cob.loadConstant("#default");
                cob.goto_(modeReady);
                cob.labelBinding(notUnnKeyword);
                cob.aload(3); // initialMode
                cob.labelBinding(modeReady);
                cob.astore(6); // effective mode in slot 6

                Label modeValidated = cob.newLabel();
                cob.aload(3); // initialMode in slot 3
                cob.ifnull(modeValidated);
                cob.aload(3);
                cob.invokestatic(cdHelper, "normalizeMode", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(7); // normM in slot 7
                cob.aload(7);
                cob.loadConstant("#default");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifne(modeValidated);

                if (stylesheet.defaultMode() != null && !stylesheet.defaultMode().equals("#default")) {
                    cob.aload(7);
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
                    cob.aload(7);
                    cob.loadConstant(normM);
                    cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                    cob.ifeq(nextMode);
                    if (stylesheet.declaredModesRequired() && "private".equals(m.visibility())) {
                        cob.aload(3);
                        cob.invokestatic(cdHelper, "throwInitialModePrivateOrNotFound", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    }
                    cob.goto_(modeValidated);
                    cob.labelBinding(nextMode);
                }
                for (de.lyca.dagny.compiler.xslt.model.TemplateRule tr : stylesheet.templates()) {
                    if (tr.mode() != null && !tr.mode().isEmpty() && !"#default".equals(tr.mode()) && !"#unnamed".equals(tr.mode())) {
                        Label nextTm = cob.newLabel();
                        cob.aload(7);
                        cob.loadConstant(tr.mode());
                        cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                        cob.ifeq(nextTm);
                        cob.goto_(modeValidated);
                        cob.labelBinding(nextTm);
                    }
                }
                cob.aload(3);
                cob.invokestatic(cdHelper, "throwInitialModePrivateOrNotFound", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                cob.labelBinding(modeValidated);

                Label tryDefaultTemplate = cob.newLabel();
                cob.aload(4); // initialTemplate in slot 4
                cob.ifnull(tryDefaultTemplate);

                Label notInitGlobals = cob.newLabel();
                cob.aload(4);
                cob.loadConstant("__dagny_init_globals_only__");
                cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                cob.ifeq(notInitGlobals);
                cob.return_();
                cob.labelBinding(notInitGlobals);

                // Explicit initialTemplate provided
                for (Map.Entry<String, String> entry : namedTemplateMethodMap.entrySet()) {
                    Label nextTmpl = cob.newLabel();
                    cob.aload(4);
                    cob.loadConstant(entry.getKey());
                    cob.invokevirtual(ConstantDescs.CD_String, "equals", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
                    cob.ifeq(nextTmpl);
                    if (stylesheet.isPackage() && "private".equals(namedTemplateVisibilityMap.get(entry.getKey()))) {
                        cob.aload(4);
                        cob.invokestatic(cdHelper, "throwInitialTemplatePrivate", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        cob.return_();
                    } else {
                        cob.aload(0); cob.aload(1); cob.aload(2);
                        cob.aload(2);
                        cob.invokeinterface(cdNodeStore, "getDocumentNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                        cob.aload(5); // serializer in slot 5
                        cob.invokevirtual(thisClass, entry.getValue(), templateType);
                        cob.return_();
                    }
                    cob.labelBinding(nextTmpl);
                }
                // Initial template not found
                cob.aload(4);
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
                        cob.aload(0); cob.aload(1); cob.aload(2); cob.aload(2);
                        cob.invokeinterface(cdNodeStore, "getDocumentNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                        cob.aload(5); // serializer
                        cob.invokevirtual(thisClass, defInitial, templateType);
                        cob.return_();
                    }
                } else {
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.aload(2); // store
                    cob.invokestatic(cdHelper, "getInitialContextNode", MethodTypeDesc.of(ConstantDescs.CD_int, cdNodeStore));
                    cob.aload(6); // effective initial mode in slot 6
                    cob.aload(5); // serializer in slot 5
                    cob.invokevirtual(thisClass, "applyTemplates", applyTemplatesType);
                    cob.return_();
                }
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
                TransformRuntime.registerAttributeContext(className, attr.id(), attr.inScopeNamespaces());
                registerDynamicContextsInInstructions(className, attr.children());
            }
        }
    }

    private void registerDynamicContextsInInstructions(String className, List<XsltInstruction> instructions) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof ElementInstruction elem) {
                TransformRuntime.registerElementContext(className, elem.id(), elem.inScopeNamespaces(), elem.defaultNamespace());
                registerDynamicContextsInInstructions(className, elem.children());
            } else if (inst instanceof AttributeInstruction attr) {
                TransformRuntime.registerAttributeContext(className, attr.id(), attr.inScopeNamespaces());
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

    private static XPathNode resolveAst(XPathNode ast, String expr, Stylesheet stylesheet) {
        if (ast != null) return ast;
        if (expr == null || expr.isEmpty()) return null;
        if (stylesheet != null && stylesheet.namespaces() != null && !stylesheet.namespaces().isEmpty()) {
            return XPathParser.parse(expr, null, stylesheet.namespaces());
        }
        return XPathParser.parse(expr);
    }

    private static XPathNode resolvePatternAst(XPathNode ast, String pattern, String defaultNamespace, Stylesheet stylesheet) {
        if (ast != null) return ast;
        if (pattern == null || pattern.isEmpty()) return null;
        if (stylesheet != null && stylesheet.namespaces() != null && !stylesheet.namespaces().isEmpty()) {
            return XPathParser.parse(pattern, defaultNamespace, stylesheet.namespaces());
        }
        return XPathParser.parse(pattern, defaultNamespace);
    }

    private static void emitPatternNode(CodeBuilder cob, StylesheetConstantPool pool, XPathNode pattern, ClassDesc cdXPathNode) {
        if (pattern == null) {
            cob.aconst_null();
        } else {
            emitLoadConstant(cob, pool.registerPattern(pattern), cdXPathNode);
        }
    }

    private static void emitXPathNode(CodeBuilder cob, StylesheetConstantPool pool, XPathNode ast, ClassDesc cdXPathNode) {
        if (ast == null) {
            cob.aconst_null();
        } else {
            emitLoadConstant(cob, pool.registerXPath(ast), cdXPathNode);
        }
    }

    private static void emitXPathNodeArray(CodeBuilder cob, StylesheetConstantPool pool, XPathNode[] asts, ClassDesc cdXPathNode) {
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

    private static void emitPassParam(CodeBuilder cob, ClassDesc cdNodeStore, ClassDesc cdHelper,
                                      ClassDesc cdXPathNode, StylesheetConstantPool constantPool, Stylesheet stylesheet,
                                      WithParamInstruction wp) {
        if (wp.select() != null || wp.selectAst() != null) {
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.loadConstant(wp.name());
            emitXPathNode(cob, constantPool, resolveAst(wp.selectAst(), wp.select(), stylesheet), cdXPathNode);
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
                cob.invokestatic(cdHelper, "passParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(cdHelper, "passParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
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
            TransformRuntime.registerWithParamBody(id, (store, contextNode) -> evalWithParamBody(store, contextNode, wp.body()));
            cob.aload(2); // store
            cob.iload(3); // contextNode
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

    private static void emitPassTunnelParam(CodeBuilder cob, ClassDesc cdNodeStore, ClassDesc cdHelper,
                                            ClassDesc cdXPathNode, StylesheetConstantPool constantPool, Stylesheet stylesheet,
                                            WithParamInstruction wp) {
        if (wp.select() != null || wp.selectAst() != null) {
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.loadConstant(wp.name());
            emitXPathNode(cob, constantPool, resolveAst(wp.selectAst(), wp.select(), stylesheet), cdXPathNode);
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
                cob.invokestatic(cdHelper, "passTunnelParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(cdHelper, "passTunnelParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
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
            TransformRuntime.registerWithParamBody(id, (store, contextNode) -> evalWithParamBody(store, contextNode, wp.body()));
            cob.aload(2); // store
            cob.iload(3); // contextNode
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
                                  ClassDesc cdController, ClassDesc cdNodeStore, ClassDesc cdXmlSerializer,
                                  ClassDesc cdCharSequence, ClassDesc cdHelper,
                                  ClassDesc cdXPathNode, ClassDesc cdAvt,
                                  StylesheetConstantPool constantPool, Stylesheet stylesheet,
                                  Map<ForEachInstruction, Integer> forEachIndexMap,
                                  Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
                                  Map<IterateInstruction, Integer> iterateIndexMap,
                                  Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
                                  MethodTypeDesc analyzeStringType,
                                  Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
                                  Map<String, String> namedTemplateMethodMap,
                                  String defaultMode) {
        MethodTypeDesc templateType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer);
        MethodTypeDesc applyTemplatesType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer);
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
        MethodTypeDesc mergeType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, cdXmlSerializer
        );
        ClassDesc cdCopyRuntime = ClassDesc.of("de.lyca.dagny.runtime.transform.CopyRuntime");
        ClassDesc cdDocumentRuntime = ClassDesc.of("de.lyca.dagny.runtime.transform.DocumentRuntime");
        ClassDesc cdFormatRuntime = ClassDesc.of("de.lyca.dagny.runtime.format.FormatRuntime");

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
                if (var.select() != null || var.selectAst() != null) {
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant(var.name());
                    emitXPathNode(cob, constantPool, resolveAst(var.selectAst(), var.select(), stylesheet), cdXPathNode);
                    if (var.asType() != null) {
                        cob.loadConstant(var.asType().toString());
                        cob.invokevirtual(cdController, "bindVariable",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_Object, ConstantDescs.CD_String));
                    } else {
                        cob.invokevirtual(cdController, "bindVariable",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_Object));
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
                        cob.aload(1); // controller
                        cob.loadConstant(var.name());
                        cob.loadConstant(sb.toString());
                        if (var.asType() != null) {
                            cob.loadConstant(var.asType().toString());
                            cob.invokevirtual(cdController, "bindVariableLiteral",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        } else {
                            cob.invokevirtual(cdController, "bindVariableLiteral",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        }
                    } else {
                        int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                        cob.aload(4);
                        cob.astore(oldSer);
                        cob.loadConstant(var.asType() != null ? 1 : 0);
                        cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean));
                        cob.astore(4);
                        cob.invokestatic(cdHelper, "enterTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                        emitInstructions(cob, thisClass, var.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                        cob.invokestatic(cdHelper, "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.loadConstant(var.name());
                        cob.aload(4);
                        if (var.asType() != null) {
                            cob.loadConstant(var.asType().toString());
                        } else {
                            cob.aconst_null();
                        }
                        cob.invokestatic(cdHelper, "bindCapturedVariable",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdXmlSerializer, ConstantDescs.CD_String));
                        cob.aload(oldSer);
                        cob.astore(4);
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
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(param.name());
                        cob.aconst_null();
                        if (param.asType() != null) {
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                        }
                    } else
                    if (param.select() != null || param.selectAst() != null) {
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(param.name());
                        emitXPathNode(cob, constantPool, resolveAst(param.selectAst(), param.select(), stylesheet), cdXPathNode);
                        if (param.asType() != null) {
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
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
                            cob.aload(4);
                            cob.astore(oldSer);
                            cob.loadConstant(param.asType() != null ? 1 : 0);
                            cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean));
                            cob.astore(4);
                            emitInstructions(cob, thisClass, param.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                            cob.aload(4);
                            cob.invokestatic(cdHelper, "finishCaptureSerializer", MethodTypeDesc.of(ConstantDescs.CD_String, cdXmlSerializer));
                            int valLocal = cob.allocateLocal(TypeKind.REFERENCE);
                            cob.astore(valLocal);
                            cob.aload(oldSer);
                            cob.astore(4);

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
                    if (param.select() != null || param.selectAst() != null) {
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(param.name());
                        emitXPathNode(cob, constantPool, resolveAst(param.selectAst(), param.select(), stylesheet), cdXPathNode);
                        if (param.asType() != null) {
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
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
                            cob.aload(4);
                            cob.astore(oldSer);
                            cob.loadConstant(param.asType() != null ? 1 : 0);
                            cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean));
                            cob.astore(4);
                            emitInstructions(cob, thisClass, param.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                            cob.aload(4);
                            cob.invokestatic(cdHelper, "finishCaptureSerializer", MethodTypeDesc.of(ConstantDescs.CD_String, cdXmlSerializer));
                            int valLocal = cob.allocateLocal(TypeKind.REFERENCE);
                            cob.astore(valLocal);
                            cob.aload(oldSer);
                            cob.astore(4);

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
                            emitPassParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
                        }
                    }

                    if (!tunnel.isEmpty()) {
                        cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                        for (WithParamInstruction wp : tunnel) {
                            emitPassTunnelParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
                        }
                    }

                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(4); // serializer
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
                TransformRuntime.registerDocumentInstruction(docId, (store, contextNode, serializer) -> BytecodeRuntimeHelper.emitDocument(store, contextNode, docId, serializer));
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(docId);
                cob.aload(4); // serializer
                cob.invokestatic(cdHelper, "emitDocument",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, cdXmlSerializer));
            } else if (inst instanceof MapInstruction mapInst) {
                int mapId = System.identityHashCode(mapInst);
                TransformRuntime.registerMapInstruction(mapId, (store, contextNode) -> Sequence.of(BytecodeRuntimeHelper.evaluateMapInstruction(store, contextNode, mapInst)));
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(mapId);
                cob.aload(4); // serializer
                cob.invokestatic(cdHelper, "emitMap",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, cdXmlSerializer));
            } else if (inst instanceof MapEntryInstruction mapEntry) {
                int entryId = System.identityHashCode(mapEntry);
                TransformRuntime.registerMapEntryInstruction(entryId, (store, contextNode) -> Sequence.of(BytecodeRuntimeHelper.evaluateMapEntryInstruction(store, contextNode, mapEntry)));
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(entryId);
                cob.aload(4); // serializer
                cob.invokestatic(cdHelper, "emitMapEntry",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, cdXmlSerializer));
            } else if (inst instanceof SequenceInstruction seq) {
                if (seq.select() != null || seq.selectAst() != null) {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    emitXPathNode(cob, constantPool, resolveAst(seq.selectAst(), seq.select(), stylesheet), cdXPathNode);
                    cob.aload(4); // serializer
                    cob.invokestatic(cdCopyRuntime, "sequence",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer));
                }
                if (seq.children() != null && !seq.children().isEmpty()) {
                    emitInstructions(cob, thisClass, seq.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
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
                cob.aload(4);
                cob.loadConstant(elem.prefix() != null ? elem.prefix() : "");
                cob.loadConstant(elem.localName());
                cob.loadConstant(elem.uri() != null ? elem.uri() : "");
                cob.invokevirtual(cdXmlSerializer, "startElement",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));

                if (elem.uri() != null && !elem.uri().isEmpty()) {
                    cob.aload(4);
                    cob.loadConstant(elem.prefix() != null ? elem.prefix() : "");
                    cob.loadConstant(elem.uri());
                    cob.invokevirtual(cdXmlSerializer, "namespace",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                } else if (elem.prefix() != null && !elem.prefix().isEmpty() && elem.inScopeNamespaces() != null && elem.inScopeNamespaces().containsKey(elem.prefix())) {
                    cob.aload(4);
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
                                cob.aload(4);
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
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    emitStringArray(cob, elem.useAttributeSets());
                    cob.aload(4); // serializer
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
                        cob.aload(4);
                        cob.loadConstant(attr.getKey());
                        cob.loadConstant(sb.toString());
                        cob.invokevirtual(cdXmlSerializer, "attribute",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    } else {
                        cob.aload(4); // serializer
                        cob.loadConstant(attr.getKey());
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        emitLoadConstant(cob, constantPool.registerAvt(avt), cdAvt);
                        cob.invokestatic(cdHelper, "evaluateAvt",
                                MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, cdAvt));
                        cob.invokevirtual(cdXmlSerializer, "attribute",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    }
                }

                if (elem.defaultCollation() != null) {
                    cob.loadConstant(elem.defaultCollation());
                    cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                emitInstructions(cob, thisClass, elem.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                if (elem.defaultCollation() != null) {
                    cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

                cob.aload(4);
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
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(nsInst.nameAvt());
                String selectExpr = nsInst.select();
                XPathNode selectAst = nsInst.selectAst();
                String staticText = "";
                if (selectExpr == null && selectAst == null && nsInst.children() != null) {
                    for (XsltInstruction child : nsInst.children()) {
                        if (child instanceof ValueOfInstruction voi) {
                            selectExpr = voi.select();
                            selectAst = voi.selectAst();
                            break;
                        } else if (child instanceof LiteralText lt) {
                            staticText += lt.text();
                        } else if (child instanceof TextInstruction ti) {
                            staticText += ti.text();
                        }
                    }
                }
                emitXPathNode(cob, constantPool, resolveAst(selectAst, selectExpr, stylesheet), cdXPathNode);
                cob.loadConstant(staticText);
                cob.aload(4); // serializer
                cob.invokestatic(cdHelper, "emitNamespace",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String, cdXmlSerializer));

            } else if (inst instanceof ResultDocumentInstruction rd) {
                cob.aload(4); // current serializer
                cob.aload(2); // store
                cob.iload(3); // contextNode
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

                cob.invokestatic(cdDocumentRuntime, "pushResultDocument",
                        MethodTypeDesc.of(cdXmlSerializer, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(4); // replace slot 3 with target serializer

                if (rd.children() != null && !rd.children().isEmpty()) {
                    emitInstructions(cob, thisClass, rd.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                }

                // Close result document and restore previous serializer
                cob.aload(4); // target serializer to close
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(rd.hrefAvt() != null ? rd.hrefAvt() : "");
                cob.invokestatic(cdDocumentRuntime, "popResultDocument",
                        MethodTypeDesc.of(cdXmlSerializer, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                cob.astore(4); // restore previous serializer in slot 3

            } else if (inst instanceof AttributeInstruction attr) {
                if (attr.select() == null && attr.children() != null && !attr.children().isEmpty()) {
                    int savedSlot = NEXT_LOCAL_SLOT.get();
                    int recorderSlot = savedSlot + 1;
                    NEXT_LOCAL_SLOT.set(savedSlot + 2);
                    try {
                        // Save real serializer to savedSlot
                        cob.aload(4);
                        cob.astore(savedSlot);

                        // Create RecordingXmlSerializer in slot 3 and recorderSlot
                        ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                        cob.new_(cdRecorder);
                        cob.dup();
                        cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.dup();
                        cob.astore(recorderSlot);
                        cob.astore(4);

                        ClassDesc cdStringValue = ClassDesc.of("de.lyca.dagny.runtime.xdm.StringValue");
                        ClassDesc cdItem = ClassDesc.of("de.lyca.dagny.runtime.xdm.Item");
                        cob.invokestatic(cdHelper, "pushValueOfCaptureFrame", MethodTypeDesc.of(ConstantDescs.CD_void));
                        emitInstructions(cob, thisClass, attr.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                        // Restore real serializer
                        cob.aload(savedSlot);
                        cob.astore(4);

                        // Pass arguments to attributeDynamic
                        cob.aload(4); // serializer
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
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
                    cob.aload(4); // serializer
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                    cob.loadConstant(attr.id());
                    cob.loadConstant(attr.nameAvt());
                    cob.loadConstant(attr.namespaceAvt() != null ? attr.namespaceAvt() : "");

                    String selectVal = attr.select();
                    if ((selectVal != null && !selectVal.isEmpty()) || attr.selectAst() != null) {
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        emitXPathNode(cob, constantPool, resolveAst(attr.selectAst(), selectVal, stylesheet), cdXPathNode);
                        cob.invokestatic(cdHelper, "evaluateString",
                                MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                    } else {
                        cob.loadConstant("");
                    }

                    cob.invokestatic(cdHelper, "attributeDynamic",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                    ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                }

            } else if (inst instanceof ElementInstruction dynElem) {
                cob.aload(4); // serializer
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                cob.loadConstant(dynElem.id());
                cob.loadConstant(dynElem.nameAvt());
                cob.loadConstant(dynElem.namespaceAvt() != null ? dynElem.namespaceAvt() : "");
                cob.invokestatic(cdHelper, "startElementDynamic",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));

                if (dynElem.useAttributeSets() != null && !dynElem.useAttributeSets().isEmpty()) {
                    cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    emitStringArray(cob, dynElem.useAttributeSets());
                    cob.aload(4); // serializer
                    cob.invokestatic(cdHelper, "applyAttributeSets",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String.arrayType(), cdXmlSerializer));
                }

                emitInstructions(cob, thisClass, dynElem.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

                cob.aload(4); // serializer
                cob.invokevirtual(cdXmlSerializer, "endElement", MethodTypeDesc.of(ConstantDescs.CD_void));

            } else if (inst instanceof CopyInstruction copyInst) {
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(copyInst.copyNamespaces() ? 1 : 0);
                cob.aload(4); // serializer
                cob.invokestatic(cdCopyRuntime, "copyStart",
                        MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_boolean, cdXmlSerializer));
                var skipCopyChildrenLabel = cob.newLabel();
                cob.ifeq(skipCopyChildrenLabel);

                if (copyInst.useAttributeSets() != null && !copyInst.useAttributeSets().isEmpty()) {
                    cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    emitStringArray(cob, copyInst.useAttributeSets());
                    cob.aload(4); // serializer
                    cob.invokestatic(cdHelper, "applyAttributeSets",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String.arrayType(), cdXmlSerializer));
                }

                if (copyInst.select() != null) {
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                }
                emitInstructions(cob, thisClass, copyInst.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                if (copyInst.select() != null) {
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(4); // serializer
                cob.invokestatic(cdCopyRuntime, "copyEnd",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));
                cob.labelBinding(skipCopyChildrenLabel);

            } else if (inst instanceof CopyOfInstruction copyOfInst) {
                cob.aload(2); // store
                cob.iload(3); // contextNode
                emitXPathNode(cob, constantPool, resolveAst(copyOfInst.selectAst(), copyOfInst.select(), stylesheet), cdXPathNode);
                cob.loadConstant(copyOfInst.copyNamespaces() ? 1 : 0);
                cob.aload(4); // serializer
                cob.invokestatic(cdCopyRuntime, "copyOf",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_boolean, cdXmlSerializer));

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
                        cob.aload(4);
                        cob.astore(savedSlot);

                        // Create RecordingXmlSerializer in slot 3 and recorderSlot
                        ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                        cob.new_(cdRecorder);
                        cob.dup();
                        cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.dup();
                        cob.astore(recorderSlot);
                        cob.astore(4);

                        cob.invokestatic(cdHelper, "pushValueOfCaptureFrame", MethodTypeDesc.of(ConstantDescs.CD_void));
                        // Emit val.body() into slot 3 (recorder)
                        emitInstructions(cob, thisClass, val.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

                        // Restore real serializer
                        cob.aload(savedSlot);
                        cob.astore(4);

                        cob.loadConstant(val.separator() != null ? val.separator() : (val.select() != null ? " " : ""));
                        cob.aload(recorderSlot);
                        cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
                        cob.invokestatic(cdHelper, "popValueOfCapture", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        int textSlot = NEXT_LOCAL_SLOT.get();
                        NEXT_LOCAL_SLOT.set(textSlot + 1);
                        cob.astore(textSlot);

                        cob.aload(4);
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
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    emitXPathNode(cob, constantPool, resolveAst(val.selectAst(), val.select() != null ? val.select() : ".", stylesheet), cdXPathNode);
                    if (val.disableOutputEscaping()) {
                        cob.iconst_1();
                    } else {
                        cob.iconst_0();
                    }
                    cob.loadConstant(val.separator() != null ? val.separator() : " ");
                    cob.aload(4); // serializer
                    cob.invokestatic(cdHelper, "valueOf",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXPathNode, ConstantDescs.CD_boolean, ConstantDescs.CD_String, cdXmlSerializer));
                    if (val.defaultCollation() != null) {
                        cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                }
                if (val.baseUri() != null) {
                    cob.loadConstant(val.baseUri());
                    cob.invokestatic(cdHelper, "popBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }

            } else if (inst instanceof EvaluateInstruction evalInst) {
                TransformRuntime.registerDynamicEvaluator(evalInst.id(), (store, contextNode, serializer) ->
                        BytecodeRuntimeHelper.evaluateDynamic(store, contextNode, evalInst.id(), serializer));
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(evalInst.id());
                cob.aload(4); // serializer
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
                        emitPassParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
                    }
                }
                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : tunnel) {
                        emitPassTunnelParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
                    }
                }

                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "getCurrentMode", MethodTypeDesc.of(ConstantDescs.CD_String));
                cob.aload(4); // serializer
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
                        emitPassParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
                    }
                }
                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : tunnel) {
                        emitPassTunnelParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
                    }
                }

                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "getCurrentMode", MethodTypeDesc.of(ConstantDescs.CD_String));
                cob.aload(4); // serializer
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
                        emitPassParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
                    }
                }

                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : tunnel) {
                        emitPassTunnelParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
                    }
                }

                if (apply.sorts() != null && !apply.sorts().isEmpty()) {
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    emitXPathNode(cob, constantPool, resolveAst(apply.selectAst(), apply.select(), stylesheet), cdXPathNode);

                    emitXPathNodeArray(cob, constantPool, apply.sorts().stream().map(s -> resolveAst(s.selectAst(), s.select(), stylesheet)).toArray(XPathNode[]::new), cdXPathNode);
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

                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, "applyTemplatesWithSelectAndSort", applyTemplatesSelectAndSortType);
                } else {
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    emitXPathNode(cob, constantPool, resolveAst(apply.selectAst(), apply.select(), stylesheet), cdXPathNode);

                    if ("#current".equals(apply.mode())) {
                        cob.invokestatic(cdHelper, "getCurrentMode", MethodTypeDesc.of(ConstantDescs.CD_String));
                    } else if ("#unnamed".equals(apply.mode())) {
                        cob.loadConstant("#default");
                    } else if (apply.mode() != null && !"#default".equals(apply.mode())) {
                        cob.loadConstant(apply.mode());
                    } else {
                        cob.loadConstant(defaultMode);
                    }

                    cob.aload(4); // serializer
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
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                emitXPathNode(cob, constantPool, resolveAst(fe.selectAst(), fe.select(), stylesheet), cdXPathNode);
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "forEach_" + feIdx, forEachType);

            } else if (inst instanceof ForEachGroupInstruction feg) {
                int fegIdx = forEachGroupIndexMap.get(feg);
                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                emitXPathNode(cob, constantPool, resolveAst(feg.selectAst(), feg.select(), stylesheet), cdXPathNode);
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "forEachGroup_" + fegIdx, forEachType);

            } else if (inst instanceof IfInstruction ifInst) {
                Label endIf = cob.newLabel();
                cob.aload(2); // store
                cob.iload(3); // contextNode
                emitXPathNode(cob, constantPool, resolveAst(ifInst.testAst(), ifInst.test(), stylesheet), cdXPathNode);
                cob.invokestatic(cdHelper, "test",
                        MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                cob.ifeq(endIf);

                emitInstructions(cob, thisClass, ifInst.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

                cob.labelBinding(endIf);

            } else if (inst instanceof ChooseInstruction chooseInst) {
                Label endChoose = cob.newLabel();

                for (ChooseInstruction.WhenClause whenClause : chooseInst.whenClauses()) {
                    Label nextClause = cob.newLabel();
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    emitXPathNode(cob, constantPool, resolveAst(whenClause.testAst(), whenClause.test(), stylesheet), cdXPathNode);
                    cob.invokestatic(cdHelper, "test",
                            MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                    cob.ifeq(nextClause);

                    emitInstructions(cob, thisClass, whenClause.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                    cob.goto_(endChoose);

                    cob.labelBinding(nextClause);
                }

                if (chooseInst.otherwise() != null && !chooseInst.otherwise().isEmpty()) {
                    emitInstructions(cob, thisClass, chooseInst.otherwise(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                }

                cob.labelBinding(endChoose);

            } else if (inst instanceof CommentInstruction commentInst) {
                if (commentInst.select() != null || commentInst.selectAst() != null) {
                    cob.aload(4); // serializer
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant("");
                    emitXPathNode(cob, constantPool, resolveAst(commentInst.selectAst(), commentInst.select(), stylesheet), cdXPathNode);
                    cob.invokestatic(cdHelper, "comment",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                } else if (commentInst.children() != null && !commentInst.children().isEmpty()) {
                    boolean allStatic = commentInst.children().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
                    if (allStatic) {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction c : commentInst.children()) {
                            if (c instanceof LiteralText lt) sb.append(lt.text());
                            else if (c instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        cob.aload(4); // serializer
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(sb.toString());
                        cob.aconst_null();
                        cob.invokestatic(cdHelper, "comment",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                    } else {
                        int savedSlot = NEXT_LOCAL_SLOT.get();
                        int recorderSlot = savedSlot + 1;
                        NEXT_LOCAL_SLOT.set(savedSlot + 2);
                        try {
                            cob.aload(4);
                            cob.astore(savedSlot);

                            ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                            cob.new_(cdRecorder);
                            cob.dup();
                            cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                            cob.dup();
                            cob.astore(recorderSlot);
                            cob.astore(4);

                            cob.invokestatic(cdHelper, "enterTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                            emitInstructions(cob, thisClass, commentInst.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                            cob.invokestatic(cdHelper, "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));

                            cob.aload(savedSlot);
                            cob.astore(4);

                            cob.aload(4);
                            cob.aload(2);
                            cob.iload(3);
                            cob.aload(recorderSlot);
                            cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
                            cob.aconst_null();
                            cob.invokestatic(cdHelper, "comment",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                        } finally {
                            NEXT_LOCAL_SLOT.set(savedSlot);
                        }
                    }
                } else {
                    cob.aload(4);
                    cob.aload(2);
                    cob.iload(3);
                    cob.loadConstant("");
                    cob.aconst_null();
                    cob.invokestatic(cdHelper, "comment",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                }

            } else if (inst instanceof ProcessingInstructionInstruction piInst) {
                if (piInst.select() != null || piInst.selectAst() != null) {
                    cob.aload(4); // serializer
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant(piInst.nameAvt());
                    cob.loadConstant("");
                    emitXPathNode(cob, constantPool, resolveAst(piInst.selectAst(), piInst.select(), stylesheet), cdXPathNode);
                    cob.invokestatic(cdHelper, "processingInstruction",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXPathNode));
                } else if (piInst.children() != null && !piInst.children().isEmpty()) {
                    boolean allStatic = piInst.children().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
                    if (allStatic) {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction c : piInst.children()) {
                            if (c instanceof LiteralText lt) sb.append(lt.text());
                            else if (c instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        cob.aload(4); // serializer
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(piInst.nameAvt());
                        cob.loadConstant(sb.toString());
                        cob.aconst_null();
                        cob.invokestatic(cdHelper, "processingInstruction",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXPathNode));
                    } else {
                        int savedSlot = NEXT_LOCAL_SLOT.get();
                        int recorderSlot = savedSlot + 1;
                        NEXT_LOCAL_SLOT.set(savedSlot + 2);
                        try {
                            cob.aload(4);
                            cob.astore(savedSlot);

                            ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                            cob.new_(cdRecorder);
                            cob.dup();
                            cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                            cob.dup();
                            cob.astore(recorderSlot);
                            cob.astore(4);

                            cob.invokestatic(cdHelper, "enterTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                            emitInstructions(cob, thisClass, piInst.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                            cob.invokestatic(cdHelper, "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));

                            cob.aload(savedSlot);
                            cob.astore(4);

                            cob.aload(4);
                            cob.aload(2);
                            cob.iload(3);
                            cob.loadConstant(piInst.nameAvt());
                            cob.aload(recorderSlot);
                            cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
                            cob.aconst_null();
                            cob.invokestatic(cdHelper, "processingInstruction",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXPathNode));
                        } finally {
                            NEXT_LOCAL_SLOT.set(savedSlot);
                        }
                    }
                } else {
                    cob.aload(4);
                    cob.aload(2);
                    cob.iload(3);
                    cob.loadConstant(piInst.nameAvt());
                    cob.loadConstant("");
                    cob.aconst_null();
                    cob.invokestatic(cdHelper, "processingInstruction",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXPathNode));
                }

            } else if (inst instanceof WherePopulatedInstruction wp) {
                int savedSlot = NEXT_LOCAL_SLOT.get();
                NEXT_LOCAL_SLOT.set(savedSlot + 1);
                try {
                    cob.aload(4);
                    cob.astore(savedSlot);

                    ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");

                    for (XsltInstruction child : wp.children()) {
                        cob.new_(cdRecorder);
                        cob.dup();
                        cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.astore(4);

                        emitInstructions(cob, thisClass, List.of(child), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

                        Label skipLabel = cob.newLabel();
                        cob.aload(4);
                        cob.invokevirtual(cdRecorder, "isPopulated", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                        cob.ifeq(skipLabel);

                        cob.aload(4);
                        cob.aload(savedSlot);
                        cob.invokevirtual(cdRecorder, "replay", MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer));

                        cob.labelBinding(skipLabel);
                    }

                    cob.aload(savedSlot);
                    cob.astore(4);
                } finally {
                    NEXT_LOCAL_SLOT.set(savedSlot);
                }

            } else if (inst instanceof NumberInstruction num) {
                cob.aload(4); // serializer
                cob.aload(2); // store
                cob.iload(3); // contextNode
                emitXPathNode(cob, constantPool, resolveAst(num.valueAst(), num.value(), stylesheet), cdXPathNode);
                emitXPathNode(cob, constantPool, resolveAst(num.selectAst(), num.select(), stylesheet), cdXPathNode);
                cob.loadConstant(num.level() != null ? num.level() : "single");
                emitPatternNode(cob, constantPool, resolvePatternAst(num.countAst(), num.count(), null, stylesheet), cdXPathNode);
                emitPatternNode(cob, constantPool, resolvePatternAst(num.fromAst(), num.from(), null, stylesheet), cdXPathNode);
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
                cob.invokestatic(cdFormatRuntime, "executeNumber",
                        MethodTypeDesc.of(ConstantDescs.CD_void,
                                cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_String,
                                ConstantDescs.CD_Object, ConstantDescs.CD_Object,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_boolean));
            } else if (inst instanceof AssertInstruction assertInst) {
                String staticVal = "";
                String selectVal = assertInst.select();
                XPathNode selectAst = assertInst.selectAst();
                if (assertInst.children() != null) {
                    for (XsltInstruction c : assertInst.children()) {
                        if (c instanceof ValueOfInstruction voi) {
                            selectVal = voi.select();
                            selectAst = voi.selectAst();
                            break;
                        } else if (c instanceof LiteralText lt) {
                            staticVal += lt.text();
                        } else if (c instanceof TextInstruction ti) {
                            staticVal += ti.text();
                        }
                    }
                }
                cob.aload(2); // store
                cob.iload(3); // contextNode
                emitXPathNode(cob, constantPool, resolveAst(assertInst.testAst(), assertInst.test(), stylesheet), cdXPathNode);
                if (assertInst.errorCodeAvt() != null) {
                    cob.loadConstant(assertInst.errorCodeAvt());
                } else {
                    cob.aconst_null();
                }
                cob.loadConstant(staticVal);
                emitXPathNode(cob, constantPool, resolveAst(selectAst, selectVal, stylesheet), cdXPathNode);
                cob.invokestatic(cdHelper, "executeAssert", MethodTypeDesc.of(
                        ConstantDescs.CD_void,
                        cdNodeStore,
                        ConstantDescs.CD_int,
                        cdXPathNode,
                        ConstantDescs.CD_String,
                        ConstantDescs.CD_String,
                        cdXPathNode
                ));

            } else if (inst instanceof ConditionalSequenceInstruction condSeq) {
                int savedSlot = NEXT_LOCAL_SLOT.get();
                int recorderSlot = savedSlot + 1;
                NEXT_LOCAL_SLOT.set(savedSlot + 2);
                try {
                    // Save real serializer to savedSlot
                    cob.aload(4);
                    cob.astore(savedSlot);

                    // Create RecordingXmlSerializer in slot 3
                    ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                    cob.new_(cdRecorder);
                    cob.dup();
                    cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.astore(4);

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
                    emitInstructions(cob, thisClass, regularInsts, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

                    Label emptyLabel = cob.newLabel();
                    Label endLabel = cob.newLabel();

                    // Check recorder.hasContent()
                    cob.aload(4);
                    cob.invokevirtual(cdRecorder, "hasContent", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                    cob.ifeq(emptyLabel);

                    // Non-empty case:
                    if (!hasOnNonEmpty) {
                        cob.aload(4); // recorder
                        cob.aload(savedSlot); // real serializer
                        cob.invokevirtual(cdRecorder, "replay", MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer));
                        cob.aload(savedSlot);
                        cob.astore(4);
                    } else {
                        // restore real serializer to slot 3
                        cob.aload(savedSlot);
                        cob.astore(4);

                        List<XsltInstruction> execList = new ArrayList<>();
                        for (XsltInstruction child : condSeq.instructions()) {
                            if (child instanceof OnNonEmptyInstruction onne) {
                                if (onne.select() != null || onne.selectAst() != null) {
                                    execList.add(new ValueOfInstruction(onne.select(), onne.selectAst(), false));
                                } else {
                                    execList.addAll(onne.children());
                                }
                            } else if (!(child instanceof OnEmptyInstruction)) {
                                execList.add(child);
                            }
                        }
                        emitInstructions(cob, thisClass, execList, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                    }
                    cob.goto_(endLabel);

                    // Empty case:
                    cob.labelBinding(emptyLabel);
                    cob.aload(savedSlot);
                    cob.astore(4);

                    List<XsltInstruction> execList = new ArrayList<>();
                    for (XsltInstruction child : onEmptyInsts) {
                        if (child instanceof OnEmptyInstruction one) {
                            if (one.select() != null || one.selectAst() != null) {
                                execList.add(new ValueOfInstruction(one.select(), one.selectAst(), false));
                            } else {
                                execList.addAll(one.children());
                            }
                        }
                    }
                    emitInstructions(cob, thisClass, execList, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

                    cob.labelBinding(endLabel);
                    cob.aload(savedSlot);
                    cob.astore(4);
                } finally {
                    NEXT_LOCAL_SLOT.set(savedSlot);
                }

            } else if (inst instanceof MessageInstruction msg) {
                cob.invokestatic(cdHelper, "enterMessage", MethodTypeDesc.of(ConstantDescs.CD_void));

                // Evaluate select string
                if (msg.select() != null || msg.selectAst() != null) {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    emitXPathNode(cob, constantPool, resolveAst(msg.selectAst(), msg.select(), stylesheet), cdXPathNode);
                    cob.invokestatic(cdHelper, "evaluateMessage",
                            MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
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
                                cob.aload(2); // store
                                cob.iload(3); // contextNode
                                emitXPathNode(cob, constantPool, resolveAst(val.selectAst(), val.select() != null ? val.select() : ".", stylesheet), cdXPathNode);
                                cob.invokestatic(cdHelper, "evaluateMessage",
                                        MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                                cob.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "append",
                                        MethodTypeDesc.of(ClassDesc.of("java.lang.StringBuilder"), ConstantDescs.CD_String));
                            }
                        }
                        cob.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "toString",
                                MethodTypeDesc.of(ConstantDescs.CD_String));
                    } else {
                        int savedSer = NEXT_LOCAL_SLOT.get();
                        NEXT_LOCAL_SLOT.set(savedSer + 1);
                        cob.aload(4);
                        cob.astore(savedSer);
                        cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer));
                        cob.astore(4);
                        cob.invokestatic(cdHelper, "enterTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                        emitInstructions(cob, thisClass, msg.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                        cob.invokestatic(cdHelper, "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.aload(4);
                        cob.invokestatic(cdHelper, "finishCaptureSerializer", MethodTypeDesc.of(ConstantDescs.CD_String, cdXmlSerializer));
                        int bodyValSlot = NEXT_LOCAL_SLOT.get();
                        NEXT_LOCAL_SLOT.set(bodyValSlot + 1);
                        cob.astore(bodyValSlot);
                        cob.aload(savedSer);
                        cob.astore(4);
                        cob.aload(bodyValSlot);
                    }
                } else {
                    cob.aconst_null();
                }

                cob.invokestatic(cdHelper, "combineMessage",
                        MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));

                // Evaluate terminate AVT
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(msg.terminateAvt() != null ? msg.terminateAvt() : "no");
                cob.invokestatic(cdHelper, "evaluateAvt",
                        MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));

                // Evaluate error-code AVT
                if (msg.errorCodeAvt() != null) {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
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
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                emitXPathNode(cob, constantPool, resolveAst(asi.selectAst(), asi.select(), stylesheet), cdXPathNode);
                cob.loadConstant(asi.regexAvt() != null ? asi.regexAvt() : "");
                cob.loadConstant(asi.flagsAvt() != null ? asi.flagsAvt() : "");
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "analyzeString_" + asiIdx, analyzeStringType);

            } else if (inst instanceof TryCatchInstruction tc) {
                // Save original serializer before try block so it is visible in exception handler frame
                cob.aload(4);
                cob.astore(10);

                cob.aload(1);
                cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));

                cob.trying(tryBlock -> {

                    // Create buffering serializer
                    tryBlock.invokestatic(cdHelper, "createBufferingWriter",
                            MethodTypeDesc.of(ClassDesc.of("java.io.StringWriter")));
                    tryBlock.astore(11);
                    tryBlock.aload(11);
                    tryBlock.invokestatic(cdHelper, "createBufferingSerializer",
                            MethodTypeDesc.of(cdXmlSerializer, ClassDesc.of("java.io.StringWriter")));
                    tryBlock.astore(4); // replace slot 3 with buffer serializer

                    if (tc.select() != null || tc.selectAst() != null) {
                        tryBlock.aload(2); // store
                        tryBlock.iload(3); // contextNode
                        emitXPathNode(tryBlock, constantPool, resolveAst(tc.selectAst(), tc.select(), stylesheet), cdXPathNode);
                        tryBlock.invokestatic(cdHelper, "evaluateString",
                                MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                        tryBlock.astore(12);
                        tryBlock.aload(4);
                        tryBlock.aload(12);
                        tryBlock.iconst_0();
                        tryBlock.invokevirtual(cdXmlSerializer, "characters",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));
                    }

                    if (tc.tryBody() != null && !tc.tryBody().isEmpty()) {
                        emitInstructions(tryBlock, thisClass, tc.tryBody(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                    }

                    // Flush buffer to original serializer
                    tryBlock.aload(10);
                    tryBlock.aload(11);
                    tryBlock.invokestatic(cdHelper, "flushBufferingSerializer",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, ClassDesc.of("java.io.StringWriter")));

                    // Restore original serializer in slot 3
                    tryBlock.aload(10);
                    tryBlock.astore(4);

                    // Pop try scope on normal completion
                    tryBlock.aload(1);
                    tryBlock.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));

                }, catches -> catches.catching(ClassDesc.of("java.lang.Throwable"), catchBlock -> {
                    // Throwable on stack
                    catchBlock.astore(13); // Throwable in slot 13

                    // Restore original serializer in slot 3
                    catchBlock.aload(10);
                    catchBlock.astore(4);

                    // Pop try scope and push catch scope
                    catchBlock.aload(1);
                    catchBlock.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    catchBlock.aload(1);
                    catchBlock.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));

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
                        if (cc.select() != null || cc.selectAst() != null) {
                            catchBlock.aload(2); // store
                            catchBlock.iload(3); // contextNode
                            emitXPathNode(catchBlock, constantPool, resolveAst(cc.selectAst(), cc.select(), stylesheet), cdXPathNode);
                            catchBlock.invokestatic(cdHelper, "evaluateString",
                                    MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                            catchBlock.astore(15);
                            catchBlock.aload(4);
                            catchBlock.aload(15);
                            catchBlock.iconst_0();
                            catchBlock.invokevirtual(cdXmlSerializer, "characters",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));
                        }

                        if (cc.body() != null && !cc.body().isEmpty()) {
                            emitInstructions(catchBlock, thisClass, cc.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                        }

                        catchBlock.aload(1);
                        catchBlock.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                        catchBlock.goto_(endCatchBlock);
                        catchBlock.labelBinding(nextCatch);
                    }

                    // If no catch clause matched, pop scope and rethrow
                    catchBlock.aload(1);
                    catchBlock.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    catchBlock.aload(13);
                    catchBlock.athrow();

                    catchBlock.labelBinding(endCatchBlock);
                }));

            } else if (inst instanceof IterateInstruction iter) {
                int iterIdx = iterateIndexMap.get(iter);
                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                emitXPathNode(cob, constantPool, resolveAst(iter.selectAst(), iter.select(), stylesheet), cdXPathNode);
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "iterate_" + iterIdx, forEachType);

            } else if (inst instanceof NextIterationInstruction nextIter) {
                for (WithParamInstruction wp : nextIter.withParams()) {
                    if (wp.select() != null || wp.selectAst() != null) {
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(wp.name());
                        emitXPathNode(cob, constantPool, resolveAst(wp.selectAst(), wp.select(), stylesheet), cdXPathNode);
                        cob.invokestatic(cdHelper, "setNextIterateParam",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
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
                if (brk.select() != null || brk.selectAst() != null) {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    emitXPathNode(cob, constantPool, resolveAst(brk.selectAst(), brk.select(), stylesheet), cdXPathNode);
                    cob.aload(4); // serializer
                    cob.invokestatic(cdCopyRuntime, "sequence",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer));
                }
                if (brk.body() != null && !brk.body().isEmpty()) {
                    emitInstructions(cob, thisClass, brk.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                }
                cob.invokestatic(cdHelper, "triggerIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.return_();

            } else if (inst instanceof ForkInstruction fork) {
                if (fork.children() != null && !fork.children().isEmpty()) {
                    emitInstructions(cob, thisClass, fork.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                }

            } else if (inst instanceof FallbackInstruction fb) {
                emitInstructions(cob, thisClass, fb.instructions(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);

            } else if (inst instanceof SourceDocumentInstruction sdi) {
                Integer sdiIdx = sourceDocumentIndexMap.get(sdi);
                if (sdiIdx != null) {
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, "sourceDocument_" + sdiIdx, templateType);
                } else if (sdi.fallbacks() != null && !sdi.fallbacks().isEmpty()) {
                    emitInstructions(cob, thisClass, sdi.fallbacks(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode);
                }
            } else if (inst instanceof MergeInstruction mi) {
                int miIdx = currentMergeIndexMap.get().get(mi);
                int mergeId = System.identityHashCode(mi);
                TransformRuntime.registerMergeInstruction(mergeId, (store, contextNode) -> MergePreparer.prepareMerge(store, contextNode, mi));
                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(mergeId);
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "merge_" + miIdx, mergeType);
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


    private static void emitKindMethod(CodeBuilder cob, byte kind, RuleBook ruleBook, ClassDesc thisClass,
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
        cob.invokeinterface(cdNodeStore, "getFingerprint", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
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
        cob.invokeinterface(cdNodeStore, "getFingerprint", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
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
                                                 Label lblWildcards, ClassDesc thisClass, MethodTypeDesc templateType,
                                                 MethodTypeDesc applyTemplatesType,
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

    private static Sequence evalWithParamBody(NodeStore store, int contextNode, List<XsltInstruction> body) {
        if (body != null) {
            List<Item> items = new ArrayList<>();
            TransformRuntime.enterTemporaryOutputState();
            try {
                BytecodeRuntimeHelper.evaluateFunctionInstructions(store, contextNode, body, items);
            } finally {
                TransformRuntime.exitTemporaryOutputState();
            }
            return Sequence.of(items.toArray(Item[]::new));
        }
        return Sequence.empty();
    }

}
