// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AccumulatorRule;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ApplyTemplatesInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.EvaluateInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeKeyDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeSourceDefinition;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.transform.CompiledBodyIndexTable;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Compiles auxiliary instruction constructor bodies ({@code <xsl:sort>}, {@code <xsl:key>},
 * {@code <xsl:accumulator-rule>}, {@code <xsl:merge-key>}, {@code <xsl:attribute-set>/<xsl:attribute>},
 * and {@code <xsl:evaluate>/<xsl:with-param>}) into {@code Sequence}-returning JVM bytecode methods
 * on the generated {@code CompiledStylesheet} class.
 */
final class AuxBodyBytecodeCompiler {

    private static final ClassDesc CD_COMPILED_BODY_INDEX_TABLE =
            ClassDesc.of("de.lyca.dagny.runtime.transform.CompiledBodyIndexTable");
    private static final MethodTypeDesc MTD_COMPILED_BODY = MethodTypeDesc.of(
            MethodDescriptors.CD_SEQUENCE,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE,
            ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_INVOKE_COMPILED_BODY = MethodTypeDesc.of(
            MethodDescriptors.CD_SEQUENCE,
            ConstantDescs.CD_int,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE,
            ConstantDescs.CD_int);

    private AuxBodyBytecodeCompiler() {}

    record AuxBodyCollection(
            List<List<XsltInstruction>> bodies,
            IdentityHashMap<SortInstruction, Integer> sortIndices,
            IdentityHashMap<KeyDefinition, Integer> keyIndices,
            IdentityHashMap<AccumulatorRule, Integer> accRuleIndices,
            IdentityHashMap<Object, Integer> allKeyed
    ) {
        int sortBodyIndex(SortInstruction sort) {
            return sort != null ? sortIndices.getOrDefault(sort, -1) : -1;
        }

        int keyBodyIndex(KeyDefinition key) {
            return key != null ? keyIndices.getOrDefault(key, -1) : -1;
        }
    }

    static AuxBodyCollection collect(Stylesheet stylesheet) {
        List<List<XsltInstruction>> bodies = new ArrayList<>();
        IdentityHashMap<SortInstruction, Integer> sortIndices = new IdentityHashMap<>(4);
        IdentityHashMap<KeyDefinition, Integer> keyIndices = new IdentityHashMap<>(4);
        IdentityHashMap<AccumulatorRule, Integer> accRuleIndices = new IdentityHashMap<>(4);
        IdentityHashMap<Object, Integer> allKeyed = new IdentityHashMap<>(4);

        if (stylesheet == null) {
            return new AuxBodyCollection(bodies, sortIndices, keyIndices, accRuleIndices, allKeyed);
        }

        AuxBodyCollector collector = new AuxBodyCollector(bodies, sortIndices, allKeyed);

        if (stylesheet.templates() != null) {
            for (TemplateRule tr : stylesheet.templates()) {
                collector.accept(tr.body());
            }
        }
        if (stylesheet.globalVariables() != null) {
            for (VariableInstruction gv : stylesheet.globalVariables()) {
                collector.accept(gv.body());
            }
        }
        if (stylesheet.functions() != null) {
            for (FunctionDefinition fn : stylesheet.functions()) {
                collector.accept(fn.body());
            }
        }
        if (stylesheet.keys() != null) {
            for (KeyDefinition kd : stylesheet.keys()) {
                if (kd.body() != null && !kd.body().isEmpty() && !keyIndices.containsKey(kd)) {
                    int idx = bodies.size();
                    bodies.add(kd.body());
                    keyIndices.put(kd, idx);
                    allKeyed.put(kd, idx);
                    collector.accept(kd.body());
                }
            }
        }
        if (stylesheet.accumulators() != null) {
            for (AccumulatorDefinition acc : stylesheet.accumulators()) {
                if (acc.rules() != null) {
                    for (AccumulatorRule rule : acc.rules()) {
                        if (rule.body() != null && !rule.body().isEmpty() && !accRuleIndices.containsKey(rule)) {
                            int idx = bodies.size();
                            bodies.add(rule.body());
                            accRuleIndices.put(rule, idx);
                            allKeyed.put(rule, idx);
                            collector.accept(rule.body());
                        }
                    }
                }
            }
        }
        if (stylesheet.attributeSets() != null) {
            for (AttributeSetDefinition asd : stylesheet.attributeSets()) {
                if (asd.attributes() != null) {
                    for (AttributeInstruction attr : asd.attributes()) {
                        if (attr.selectAst() == null && attr.children() != null && !attr.children().isEmpty() && !allKeyed.containsKey(attr)) {
                            int idx = bodies.size();
                            bodies.add(attr.children());
                            allKeyed.put(attr, idx);
                        }
                        collector.accept(attr.children());
                    }
                }
            }
        }
        for (Stylesheet pkg : collectUsedPackageStylesheets(stylesheet)) {
            collectKeysAndAccumulators(pkg, bodies, collector, keyIndices, accRuleIndices, allKeyed);
        }

        return new AuxBodyCollection(bodies, sortIndices, keyIndices, accRuleIndices, allKeyed);
    }

    static List<Stylesheet> collectUsedPackageStylesheets(Stylesheet stylesheet) {
        if (stylesheet == null) return List.of();
        IdentityHashMap<Stylesheet, Boolean> seen = null;
        List<Stylesheet> pkgs = null;
        if (stylesheet.templates() != null) {
            for (TemplateRule tr : stylesheet.templates()) {
                if (tr.declaringStylesheet() instanceof Stylesheet pkg) {
                    if (seen == null) {
                        seen = new IdentityHashMap<>(4);
                        pkgs = new ArrayList<>(4);
                    }
                    if (seen.put(pkg, Boolean.TRUE) == null) {
                        pkgs.add(pkg);
                    }
                }
            }
        }
        if (stylesheet.functions() != null) {
            for (FunctionDefinition fn : stylesheet.functions()) {
                if (fn.declaringStylesheet() instanceof Stylesheet pkg) {
                    if (seen == null) {
                        seen = new IdentityHashMap<>(4);
                        pkgs = new ArrayList<>(4);
                    }
                    if (seen.put(pkg, Boolean.TRUE) == null) {
                        pkgs.add(pkg);
                    }
                }
            }
        }
        return pkgs != null ? pkgs : List.of();
    }

    private static void collectKeysAndAccumulators(
            Stylesheet ss,
            List<List<XsltInstruction>> bodies,
            AuxBodyCollector collector,
            IdentityHashMap<KeyDefinition, Integer> keyIndices,
            IdentityHashMap<AccumulatorRule, Integer> accRuleIndices,
            IdentityHashMap<Object, Integer> allKeyed) {
        if (ss.keys() != null) {
            for (KeyDefinition kd : ss.keys()) {
                if (kd.body() != null && !kd.body().isEmpty() && !keyIndices.containsKey(kd)) {
                    int idx = bodies.size();
                    bodies.add(kd.body());
                    keyIndices.put(kd, idx);
                    allKeyed.put(kd, idx);
                    collector.accept(kd.body());
                }
            }
        }
        if (ss.accumulators() != null) {
            for (AccumulatorDefinition acc : ss.accumulators()) {
                if (acc.rules() != null) {
                    for (AccumulatorRule rule : acc.rules()) {
                        if (rule.body() != null && !rule.body().isEmpty() && !accRuleIndices.containsKey(rule)) {
                            int idx = bodies.size();
                            bodies.add(rule.body());
                            accRuleIndices.put(rule, idx);
                            allKeyed.put(rule, idx);
                            collector.accept(rule.body());
                        }
                    }
                }
            }
        }
    }

    private static final class AuxBodyCollector implements Consumer<List<XsltInstruction>> {
        private final List<List<XsltInstruction>> bodies;
        private final IdentityHashMap<SortInstruction, Integer> sortIndices;
        private final IdentityHashMap<Object, Integer> allKeyed;

        AuxBodyCollector(
                List<List<XsltInstruction>> bodies,
                IdentityHashMap<SortInstruction, Integer> sortIndices,
                IdentityHashMap<Object, Integer> allKeyed) {
            this.bodies = bodies;
            this.sortIndices = sortIndices;
            this.allKeyed = allKeyed;
        }

        @Override
        public void accept(List<XsltInstruction> instructions) {
            if (instructions == null || instructions.isEmpty()) return;
            for (int i = 0, n = instructions.size(); i < n; i++) {
                XsltInstruction inst = instructions.get(i);
                List<SortInstruction> sorts = switch (inst) {
                    case ApplyTemplatesInstruction ati -> ati.sorts();
                    case ForEachInstruction fe -> fe.sorts();
                    case ForEachGroupInstruction feg -> feg.sorts();
                    default -> null;
                };
                if (sorts != null && !sorts.isEmpty()) {
                    for (SortInstruction s : sorts) {
                        if (s.body() != null && !s.body().isEmpty() && !sortIndices.containsKey(s)) {
                            int idx = bodies.size();
                            bodies.add(s.body());
                            sortIndices.put(s, idx);
                            allKeyed.put(s, idx);
                        }
                    }
                }
                if (inst instanceof MergeInstruction mi && mi.sources() != null) {
                    for (MergeSourceDefinition src : mi.sources()) {
                        if (src.mergeKeys() != null) {
                            for (MergeKeyDefinition mk : src.mergeKeys()) {
                                if (mk.selectAst() == null && mk.children() != null && !mk.children().isEmpty() && !allKeyed.containsKey(mk)) {
                                    int idx = bodies.size();
                                    bodies.add(mk.children());
                                    allKeyed.put(mk, idx);
                                }
                            }
                        }
                    }
                } else if (inst instanceof EvaluateInstruction evalInst && evalInst.withParams() != null) {
                    for (WithParamInstruction wp : evalInst.withParams()) {
                        if (wp.selectAst() == null && wp.body() != null && !wp.body().isEmpty() && !allKeyed.containsKey(wp)) {
                            int idx = bodies.size();
                            bodies.add(wp.body());
                            allKeyed.put(wp, idx);
                        }
                    }
                }
                DynamicContextRegistrar.visitChildren(inst, this);
            }
        }
    }

    static void emitAuxBodyMethods(
            ClassBuilder clb,
            ClassDesc thisClass,
            ClassDesc cdCharSequence,
            ClassDesc cdHelper,
            ClassDesc cdXPathNode,
            ClassDesc cdAvt,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            AuxBodyCollection auxBodies,
            CompiledBodyIndexTable unifiedIndexTable,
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
        List<List<XsltInstruction>> bodies = auxBodies.bodies();
        for (int i = 0; i < bodies.size(); i++) {
            final int idx = i;
            final List<XsltInstruction> body = bodies.get(i);

            clb.withMethodBody("compiledBodyRaw_" + idx, MethodDescriptors.MTD_TEMPLATE, ClassFile.ACC_PRIVATE, cob -> {
                constantPool.locationTable().enterMethod("compiledBodyRaw_" + idx);
                InstructionBytecodeCompiler.emitInstructions(
                        cob, thisClass, body,
                        MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_NODE_STORE,
                        MethodDescriptors.CD_XML_SERIALIZER, cdCharSequence, cdHelper,
                        cdXPathNode, cdAvt, constantPool, stylesheet,
                        forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                        analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap,
                        namedTemplateMethodMap, stylesheet.defaultMode(), ctx, chunkManager
                );
                constantPool.locationTable().exitMethod();
                cob.return_();
            });

            clb.withMethodBody("compiledBody_" + idx, MTD_COMPILED_BODY, ClassFile.ACC_PRIVATE, cob ->
                    emitCompiledBodyWrapper(cob, thisClass, idx));
        }

        // Synthesize invokeCompiledBody(int, Controller, NodeStore, int)Sequence
        PartitionedSwitchEmitter.emit(
                clb,
                thisClass,
                "invokeCompiledBody",
                MTD_INVOKE_COMPILED_BODY,
                bodies.size(),
                (cob, i) -> {
                    cob.aload(0); // this
                    cob.aload(2); // controller
                    cob.aload(3); // store
                    cob.iload(4); // contextNode
                    cob.invokevirtual(thisClass, "compiledBody_" + i, MTD_COMPILED_BODY);
                    cob.areturn();
                },
                cob -> {
                    cob.invokestatic(MethodDescriptors.CD_SEQUENCE, "empty", MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE), true);
                    cob.areturn();
                });

        // Synthesize compiledBodyIndex(Object)int
        clb.withMethodBody("compiledBodyIndex", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_Object), ClassFile.ACC_PUBLIC, cob -> {
            if (bodies.isEmpty()) {
                cob.iconst_m1();
                cob.ireturn();
                return;
            }
            int lookupIdx = constantPool.registerObject(unifiedIndexTable);
            BytecodeCompiler.emitLoadConstant(cob, lookupIdx, CD_COMPILED_BODY_INDEX_TABLE);
            cob.aload(1);
            cob.invokevirtual(CD_COMPILED_BODY_INDEX_TABLE, "indexOf", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_Object));
            cob.ireturn();
        });
    }

    private static void emitCompiledBodyWrapper(CodeBuilder cob, ClassDesc thisClass, int idx) {
        cob.aload(1);
        cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "ensureController",
                MethodTypeDesc.of(MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_CONTROLLER));
        cob.astore(1);

        cob.aload(1);
        cob.invokevirtual(MethodDescriptors.CD_CONTROLLER, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));

        int csSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.aload(1);
        cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "createFunctionSequenceCollector",
                MethodTypeDesc.of(MethodDescriptors.CD_CAPTURE_SERIALIZER, MethodDescriptors.CD_CONTROLLER));
        cob.astore(csSlot);

        cob.trying(bodyTry -> {
            bodyTry.aload(0);
            bodyTry.aload(1);
            bodyTry.aload(2);
            bodyTry.iload(3);
            bodyTry.aload(csSlot);
            bodyTry.invokevirtual(thisClass, "compiledBodyRaw_" + idx, MethodDescriptors.MTD_TEMPLATE);
        }, bodyCatches -> bodyCatches.catchingAll(bodyCatch -> {
            int bodyExSlot = bodyCatch.allocateLocal(TypeKind.REFERENCE);
            bodyCatch.astore(bodyExSlot);
            bodyCatch.aload(1);
            bodyCatch.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "abortFunctionSequenceCollector",
                    MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER));
            bodyCatch.aload(1);
            bodyCatch.invokevirtual(MethodDescriptors.CD_CONTROLLER, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
            bodyCatch.aload(bodyExSlot);
            bodyCatch.athrow();
        }));

        int resSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.aload(1);
        cob.aload(csSlot);
        cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "finishFunctionSequenceCollector",
                MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE, MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_XML_SERIALIZER));
        cob.astore(resSlot);

        cob.aload(1);
        cob.invokevirtual(MethodDescriptors.CD_CONTROLLER, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));

        cob.aload(resSlot);
        cob.areturn();
    }
}
