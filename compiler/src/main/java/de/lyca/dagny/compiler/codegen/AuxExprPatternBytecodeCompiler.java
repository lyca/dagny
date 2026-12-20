// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AccumulatorRule;
import de.lyca.dagny.compiler.xslt.model.ApplyTemplatesInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeKeyDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeSourceDefinition;
import de.lyca.dagny.compiler.xslt.model.NumberInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.transform.CompiledBodyIndexTable;
import de.lyca.dagny.runtime.transform.CompiledPatternRef;
import de.lyca.dagny.runtime.transform.CompiledXPathRef;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Compiles auxiliary XPath expressions and XSLT patterns (such as {@code xsl:sort/@select},
 * {@code xsl:for-each-group}, {@code xsl:number}, {@code xsl:key}, {@code xsl:accumulator},
 * {@code xsl:attribute-set}, and {@code xsl:merge}) directly into JVM bytecode methods on
 * {@code CompiledStylesheet}, emitting {@link CompiledXPathRef} and {@link CompiledPatternRef}
 * descriptors instead of bare AST constants wherever bytecode compilation applies.
 */
final class AuxExprPatternBytecodeCompiler {

    private static final ClassDesc CD_COMPILED_BODY_INDEX_TABLE =
            ClassDesc.of("de.lyca.dagny.runtime.transform.CompiledBodyIndexTable");
    private static final ClassDesc CD_PATTERN_HELPER =
            ClassDesc.of("de.lyca.dagny.runtime.transform.PatternRuntimeHelper");
    private static final MethodTypeDesc MTD_INVOKE_COMPILED_XPATH = MethodTypeDesc.of(
            MethodDescriptors.CD_SEQUENCE,
            ConstantDescs.CD_int,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE,
            ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_COMPILED_PATTERN = MethodTypeDesc.of(
            ConstantDescs.CD_boolean,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE,
            ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_INVOKE_COMPILED_PATTERN = MethodTypeDesc.of(
            ConstantDescs.CD_boolean,
            ConstantDescs.CD_int,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE,
            ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_COMPILED_AVT = MethodTypeDesc.of(
            ConstantDescs.CD_String,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE,
            ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_INVOKE_COMPILED_AVT = MethodTypeDesc.of(
            ConstantDescs.CD_String,
            ConstantDescs.CD_int,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE,
            ConstantDescs.CD_int);

    private AuxExprPatternBytecodeCompiler() {}

    record AvtEntry(AttributeValueTemplate template, String rawFallback, SourceLocation location) {}

    record AuxCollection(
            List<XPathNode> xpathExprs,
            List<SourceLocation> xpathLocations,
            List<XPathNode> patternExprs,
            List<SourceLocation> patternLocations,
            List<AvtEntry> avtEntries,
            IdentityHashMap<Object, int[]> xpathIndices,
            IdentityHashMap<Object, int[]> patternSlots,
            IdentityHashMap<Object, Integer> runtimePatternIndices,
            IdentityHashMap<Object, int[]> avtIndices
    ) {
        int xpathIndex(Object key, int slot) {
            if (key == null || slot < 0) return -1;
            int[] arr = xpathIndices.get(key);
            return (arr != null && slot < arr.length) ? arr[slot] : -1;
        }

        int patternIndex(Object key, int slot) {
            if (key == null || slot < 0) return -1;
            int[] arr = patternSlots.get(key);
            return (arr != null && slot < arr.length) ? arr[slot] : -1;
        }
    }

    static AuxCollection collect(Stylesheet stylesheet, List<List<XsltInstruction>> allInstructionBodies) {
        List<XPathNode> xpathExprs = new ArrayList<>();
        List<SourceLocation> xpathLocations = new ArrayList<>();
        List<XPathNode> patternExprs = new ArrayList<>();
        List<SourceLocation> patternLocations = new ArrayList<>();
        List<AvtEntry> avtEntries = new ArrayList<>();
        IdentityHashMap<Object, int[]> xpathIndices = new IdentityHashMap<>(4);
        IdentityHashMap<Object, int[]> patternSlots = new IdentityHashMap<>(4);
        IdentityHashMap<Object, Integer> runtimePatternIndices = new IdentityHashMap<>(4);
        IdentityHashMap<Object, int[]> avtIndices = new IdentityHashMap<>(4);

        if (stylesheet == null) {
            return new AuxCollection(xpathExprs, xpathLocations, patternExprs, patternLocations, avtEntries,
                    xpathIndices, patternSlots, runtimePatternIndices, avtIndices);
        }

        if (allInstructionBodies != null && !allInstructionBodies.isEmpty()) {
            InstructionAuxCollector collector = new InstructionAuxCollector(
                    stylesheet, xpathExprs, xpathLocations, patternExprs, patternLocations,
                    xpathIndices, patternSlots, runtimePatternIndices);
            for (int i = 0, n = allInstructionBodies.size(); i < n; i++) {
                collector.accept(allInstructionBodies.get(i));
            }
        }

        collectAttributeSets(stylesheet, xpathExprs, xpathLocations, xpathIndices, avtEntries, avtIndices);

        collectKeysAndAccumulators(stylesheet, xpathExprs, xpathLocations, patternExprs, patternLocations, xpathIndices, patternSlots, runtimePatternIndices);
        for (Stylesheet pkg : AuxBodyBytecodeCompiler.collectUsedPackageStylesheets(stylesheet)) {
            collectAttributeSets(pkg, xpathExprs, xpathLocations, xpathIndices, avtEntries, avtIndices);
            collectKeysAndAccumulators(pkg, xpathExprs, xpathLocations, patternExprs, patternLocations, xpathIndices, patternSlots, runtimePatternIndices);
        }

        return new AuxCollection(xpathExprs, xpathLocations, patternExprs, patternLocations, avtEntries,
                xpathIndices, patternSlots, runtimePatternIndices, avtIndices);
    }

    private static void collectAttributeSets(
            Stylesheet ss,
            List<XPathNode> xpathExprs,
            List<SourceLocation> xpathLocations,
            IdentityHashMap<Object, int[]> xpathIndices,
            List<AvtEntry> avtEntries,
            IdentityHashMap<Object, int[]> avtIndices
    ) {
        if (ss.attributeSets() == null) return;
        for (AttributeSetDefinition asd : ss.attributeSets()) {
            if (asd.attributes() == null) continue;
            for (AttributeInstruction attr : asd.attributes()) {
                SourceLocation attrLoc = ss.sourceLocationOf(attr);
                registerXPath(attr.selectAst(), attr, 0, 1, attrLoc, xpathExprs, xpathLocations, xpathIndices);
                registerDynamicAvt(attr.nameTemplate(), attr.nameAvt(), attr, 0, 3, attrLoc, avtEntries, avtIndices);
                registerDynamicAvt(attr.namespaceTemplate(), attr.namespaceAvt(), attr, 1, 3, attrLoc, avtEntries, avtIndices);
                registerDynamicAvt(attr.separatorTemplate(), attr.separator(), attr, 2, 3, attrLoc, avtEntries, avtIndices);
            }
        }
    }

    private static void collectKeysAndAccumulators(
            Stylesheet ss,
            List<XPathNode> xpathExprs,
            List<SourceLocation> xpathLocations,
            List<XPathNode> patternExprs,
            List<SourceLocation> patternLocations,
            IdentityHashMap<Object, int[]> xpathIndices,
            IdentityHashMap<Object, int[]> patternSlots,
            IdentityHashMap<Object, Integer> runtimePatternIndices
    ) {
        if (ss.keys() != null) {
            for (KeyDefinition kd : ss.keys()) {
                SourceLocation kdLoc = ss.sourceLocationOf(kd);
                XPathNode matchAst = AstConstantBytecodeHelper.resolvePatternAst(kd.matchAst(), kd.match(), null, Map.of(), ss);
                registerPattern(matchAst, kd, 0, 1, true, kdLoc, patternExprs, patternLocations, patternSlots, runtimePatternIndices);
                if (kd.body() == null || kd.body().isEmpty()) {
                    XPathNode useAst = AstConstantBytecodeHelper.resolveAst(kd.useAst(), kd.use(), null, Map.of(), ss);
                    registerXPath(useAst, kd, 0, 1, kdLoc, xpathExprs, xpathLocations, xpathIndices);
                }
            }
        }
        if (ss.accumulators() != null) {
            for (AccumulatorDefinition acc : ss.accumulators()) {
                SourceLocation accLoc = ss.sourceLocationOf(acc);
                registerXPath(acc.initialValueAst(), acc, 0, 1, accLoc, xpathExprs, xpathLocations, xpathIndices);
                if (acc.rules() != null) {
                    for (AccumulatorRule rule : acc.rules()) {
                        SourceLocation ruleLoc = ss.sourceLocationOf(rule);
                        if (ruleLoc == null) ruleLoc = accLoc;
                        registerPattern(rule.matchAst(), rule, 0, 1, true, ruleLoc, patternExprs, patternLocations, patternSlots, runtimePatternIndices);
                        registerXPath(rule.selectAst(), rule, 0, 1, ruleLoc, xpathExprs, xpathLocations, xpathIndices);
                    }
                }
            }
        }
    }

    private static final class InstructionAuxCollector implements Consumer<List<XsltInstruction>> {
        private final Stylesheet stylesheet;
        private final List<XPathNode> xpathExprs;
        private final List<SourceLocation> xpathLocations;
        private final List<XPathNode> patternExprs;
        private final List<SourceLocation> patternLocations;
        private final IdentityHashMap<Object, int[]> xpathIndices;
        private final IdentityHashMap<Object, int[]> patternSlots;
        private final IdentityHashMap<Object, Integer> runtimePatternIndices;

        InstructionAuxCollector(
                Stylesheet stylesheet,
                List<XPathNode> xpathExprs,
                List<SourceLocation> xpathLocations,
                List<XPathNode> patternExprs,
                List<SourceLocation> patternLocations,
                IdentityHashMap<Object, int[]> xpathIndices,
                IdentityHashMap<Object, int[]> patternSlots,
                IdentityHashMap<Object, Integer> runtimePatternIndices) {
            this.stylesheet = stylesheet;
            this.xpathExprs = xpathExprs;
            this.xpathLocations = xpathLocations;
            this.patternExprs = patternExprs;
            this.patternLocations = patternLocations;
            this.xpathIndices = xpathIndices;
            this.patternSlots = patternSlots;
            this.runtimePatternIndices = runtimePatternIndices;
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
                        if (s.body() == null || s.body().isEmpty()) {
                            XPathNode selectAst = AstConstantBytecodeHelper.resolveAst(
                                    s.selectAst(), s.select(), s.xpathDefaultNamespace(), s.inScopeNamespaces(), stylesheet);
                            registerXPath(selectAst, s, 0, 1, stylesheet.sourceLocationOf(s), xpathExprs, xpathLocations, xpathIndices);
                        }
                    }
                }
                if (inst instanceof ForEachGroupInstruction feg) {
                    SourceLocation fegLoc = stylesheet.sourceLocationOf(feg);
                    registerXPath(AstConstantBytecodeHelper.resolveAst(feg.groupByAst(), feg.groupBy(), null, Map.of(), stylesheet),
                            feg, 0, 2, fegLoc, xpathExprs, xpathLocations, xpathIndices);
                    registerXPath(AstConstantBytecodeHelper.resolveAst(feg.groupAdjacentAst(), feg.groupAdjacent(), null, Map.of(), stylesheet),
                            feg, 1, 2, fegLoc, xpathExprs, xpathLocations, xpathIndices);
                    registerPattern(AstConstantBytecodeHelper.resolvePatternAst(feg.groupStartingWithAst(), feg.groupStartingWith(), null, Map.of(), stylesheet),
                            feg, 0, 2, false, fegLoc, patternExprs, patternLocations, patternSlots, runtimePatternIndices);
                    registerPattern(AstConstantBytecodeHelper.resolvePatternAst(feg.groupEndingWithAst(), feg.groupEndingWith(), null, Map.of(), stylesheet),
                            feg, 1, 2, false, fegLoc, patternExprs, patternLocations, patternSlots, runtimePatternIndices);
                } else if (inst instanceof NumberInstruction num) {
                    SourceLocation numLoc = stylesheet.sourceLocationOf(num);
                    registerPattern(AstConstantBytecodeHelper.resolvePatternAst(num.countAst(), num.count(), null, Map.of(), stylesheet),
                            num, 0, 2, false, numLoc, patternExprs, patternLocations, patternSlots, runtimePatternIndices);
                    registerPattern(AstConstantBytecodeHelper.resolvePatternAst(num.fromAst(), num.from(), null, Map.of(), stylesheet),
                            num, 1, 2, false, numLoc, patternExprs, patternLocations, patternSlots, runtimePatternIndices);
                } else if (inst instanceof MergeInstruction mi && mi.sources() != null) {
                    SourceLocation miLoc = stylesheet.sourceLocationOf(mi);
                    for (MergeSourceDefinition src : mi.sources()) {
                        SourceLocation srcLoc = stylesheet.sourceLocationOf(src);
                        if (srcLoc == null) srcLoc = miLoc;
                        registerXPath(src.forEachItemAst(), src, 0, 3, srcLoc, xpathExprs, xpathLocations, xpathIndices);
                        registerXPath(src.forEachSourceAst(), src, 1, 3, srcLoc, xpathExprs, xpathLocations, xpathIndices);
                        registerXPath(src.selectAst(), src, 2, 3, srcLoc, xpathExprs, xpathLocations, xpathIndices);
                        if (src.mergeKeys() != null) {
                            for (MergeKeyDefinition mk : src.mergeKeys()) {
                                SourceLocation mkLoc = stylesheet.sourceLocationOf(mk);
                                if (mkLoc == null) mkLoc = srcLoc;
                                registerXPath(mk.selectAst(), mk, 0, 1, mkLoc, xpathExprs, xpathLocations, xpathIndices);
                            }
                        }
                    }
                }
                DynamicContextRegistrar.visitChildren(inst, this);
            }
        }
    }

    private static void registerXPath(
            XPathNode expr,
            Object key,
            int slot,
            int slotCount,
            SourceLocation loc,
            List<XPathNode> xpathExprs,
            List<SourceLocation> xpathLocations,
            IdentityHashMap<Object, int[]> xpathIndices
    ) {
        if (expr == null || key == null) return;
        int[] slots = xpathIndices.computeIfAbsent(key, _ -> newSlots(slotCount));
        if (slots[slot] >= 0) return;
        int idx = xpathExprs.size();
        xpathExprs.add(expr);
        xpathLocations.add(loc);
        slots[slot] = idx;
    }

    private static void registerPattern(
            XPathNode pattern,
            Object key,
            int slot,
            int slotCount,
            boolean exposeInRuntimeTable,
            SourceLocation loc,
            List<XPathNode> patternExprs,
            List<SourceLocation> patternLocations,
            IdentityHashMap<Object, int[]> patternSlots,
            IdentityHashMap<Object, Integer> runtimePatternIndices
    ) {
        if (pattern == null || key == null) return;
        if (!PatternBytecodeCompiler.canEmitDirectPatternMatch(pattern, true)) return;
        int[] slots = patternSlots.computeIfAbsent(key, _ -> newSlots(slotCount));
        if (slots[slot] >= 0) return;
        int idx = patternExprs.size();
        patternExprs.add(pattern);
        patternLocations.add(loc);
        slots[slot] = idx;
        if (exposeInRuntimeTable) {
            runtimePatternIndices.put(key, idx);
        }
    }

    private static void registerDynamicAvt(
            AttributeValueTemplate tpl,
            String rawFallback,
            Object key,
            int slot,
            int slotCount,
            SourceLocation loc,
            List<AvtEntry> avtEntries,
            IdentityHashMap<Object, int[]> avtIndices
    ) {
        if (key == null) return;
        boolean dynamic = tpl != null
                ? tpl.hasExpressions()
                : (rawFallback != null && (rawFallback.contains("{") || rawFallback.contains("}")));
        if (!dynamic) return;
        int[] slots = avtIndices.computeIfAbsent(key, _ -> newSlots(slotCount));
        if (slots[slot] >= 0) return;
        int idx = avtEntries.size();
        avtEntries.add(new AvtEntry(tpl, rawFallback, loc));
        slots[slot] = idx;
    }

    private static int[] newSlots(int count) {
        int[] arr = new int[count];
        Arrays.fill(arr, -1);
        return arr;
    }

    static void emitCompiledXPathRef(
            CodeBuilder cob, StylesheetConstantPool pool, Object key, int slot, XPathNode fallbackAst, ClassDesc cdXPathNode
    ) {
        if (fallbackAst == null) {
            cob.aconst_null();
            return;
        }
        int idx = pool != null ? pool.compiledXPathIndex(key, slot) : -1;
        if (idx >= 0) {
            String[] attr = XPathFastPathCompiler.extractSimpleAttributeSpec(fallbackAst);
            CompiledXPathRef ref = attr != null
                    ? new CompiledXPathRef(idx, fallbackAst, attr[0], attr[1], pool.resolveFingerprint(attr[0], attr[1]))
                    : new CompiledXPathRef(idx, fallbackAst);
            AstConstantBytecodeHelper.emitLoadConstant(cob, pool.registerObject(ref), ConstantDescs.CD_Object);
        } else {
            AstConstantBytecodeHelper.emitXPathNode(cob, pool, fallbackAst, cdXPathNode);
        }
    }

    static void emitCompiledPatternRef(
            CodeBuilder cob, StylesheetConstantPool pool, Object key, int slot, XPathNode fallbackPattern, ClassDesc cdXPathNode
    ) {
        if (fallbackPattern == null) {
            cob.aconst_null();
            return;
        }
        int idx = pool != null ? pool.compiledPatternIndex(key, slot) : -1;
        if (idx >= 0) {
            AstConstantBytecodeHelper.emitLoadConstant(cob, pool.registerObject(new CompiledPatternRef(idx, fallbackPattern)), ConstantDescs.CD_Object);
        } else {
            AstConstantBytecodeHelper.emitPatternNode(cob, pool, fallbackPattern, cdXPathNode);
        }
    }

    static void emitAuxExprAndPatternMethods(
            ClassBuilder clb,
            ClassDesc thisClass,
            StylesheetConstantPool constantPool,
            CompiledBodyIndexTable unifiedIndexTable,
            AuxCollection collection
    ) {
        List<XPathNode> xpathExprs = collection.xpathExprs();
        for (int i = 0; i < xpathExprs.size(); i++) {
            final int idx = i;
            final XPathNode expr = xpathExprs.get(i);
            clb.withMethodBody("compiledXPath_" + i, MethodDescriptors.MTD_XPATH_CHUNK, ClassFile.ACC_PRIVATE, cob -> {
                constantPool.locationTable().enterMethod("compiledXPath_" + idx);
                constantPool.locationTable().emitLocation(cob, collection.xpathLocations().get(idx));
                cob.aload(1);
                cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "ensureController",
                        MethodTypeDesc.of(MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_CONTROLLER));
                cob.astore(1);
                XPathBytecodeCompiler.emitXPathEvaluation(cob, expr, constantPool, 1, 2, 3);
                constantPool.locationTable().exitMethod();
                cob.areturn();
            });
        }

        PartitionedSwitchEmitter.emit(
                clb,
                thisClass,
                "invokeCompiledXPath",
                MTD_INVOKE_COMPILED_XPATH,
                xpathExprs.size(),
                (cob, i) -> {
                    cob.aload(0);
                    cob.aload(2);
                    cob.aload(3);
                    cob.iload(4);
                    cob.invokevirtual(thisClass, "compiledXPath_" + i, MethodDescriptors.MTD_XPATH_CHUNK);
                    cob.areturn();
                },
                cob -> {
                    cob.invokestatic(MethodDescriptors.CD_SEQUENCE, "empty", MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE), true);
                    cob.areturn();
                });

        clb.withMethodBody("compiledXPathIndex", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_int), ClassFile.ACC_PUBLIC, cob -> {
            if (collection.xpathIndices().isEmpty()) {
                cob.iconst_m1();
                cob.ireturn();
                return;
            }
            int lookupIdx = constantPool.registerObject(unifiedIndexTable);
            BytecodeCompiler.emitLoadConstant(cob, lookupIdx, CD_COMPILED_BODY_INDEX_TABLE);
            cob.aload(1);
            cob.iload(2);
            cob.invokevirtual(CD_COMPILED_BODY_INDEX_TABLE, "xpathIndexOf", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_int));
            cob.ireturn();
        });

        List<XPathNode> patternExprs = collection.patternExprs();
        for (int i = 0; i < patternExprs.size(); i++) {
            final int idx = i;
            final XPathNode pattern = patternExprs.get(i);
            clb.withMethodBody("compiledPattern_" + i, MTD_COMPILED_PATTERN, ClassFile.ACC_PRIVATE, cob -> {
                constantPool.locationTable().enterMethod("compiledPattern_" + idx);
                constantPool.locationTable().emitLocation(cob, collection.patternLocations().get(idx));
                cob.aload(1);
                cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "ensureController",
                        MethodTypeDesc.of(MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_CONTROLLER));
                cob.astore(1);
                Label failLabel = cob.newLabel();
                cob.aload(1);
                cob.aload(2);
                cob.iload(3);
                cob.invokestatic(CD_PATTERN_HELPER, "hasMatchTarget",
                        MethodTypeDesc.of(ConstantDescs.CD_boolean, MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int));
                cob.ifeq(failLabel);
                boolean emitted = PatternBytecodeCompiler.tryEmitDirectPatternMatch(
                        cob, pattern, (byte) -1, false, failLabel, MethodDescriptors.CD_NODE_STORE, constantPool);
                if (!emitted) {
                    throw new IllegalStateException("Expected direct pattern match compilation for pattern: " + pattern);
                }
                cob.iconst_1();
                cob.ireturn();
                cob.labelBinding(failLabel);
                cob.iconst_0();
                constantPool.locationTable().exitMethod();
                cob.ireturn();
            });
        }

        PartitionedSwitchEmitter.emit(
                clb,
                thisClass,
                "invokeCompiledPattern",
                MTD_INVOKE_COMPILED_PATTERN,
                patternExprs.size(),
                (cob, i) -> {
                    cob.aload(0);
                    cob.aload(2);
                    cob.aload(3);
                    cob.iload(4);
                    cob.invokevirtual(thisClass, "compiledPattern_" + i, MTD_COMPILED_PATTERN);
                    cob.ireturn();
                },
                cob -> {
                    cob.iconst_0();
                    cob.ireturn();
                });

        clb.withMethodBody("compiledPatternIndex", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_Object), ClassFile.ACC_PUBLIC, cob -> {
            if (collection.runtimePatternIndices().isEmpty()) {
                cob.iconst_m1();
                cob.ireturn();
                return;
            }
            int lookupIdx = constantPool.registerObject(unifiedIndexTable);
            BytecodeCompiler.emitLoadConstant(cob, lookupIdx, CD_COMPILED_BODY_INDEX_TABLE);
            cob.aload(1);
            cob.invokevirtual(CD_COMPILED_BODY_INDEX_TABLE, "patternIndexOf", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_Object));
            cob.ireturn();
        });

        List<AvtEntry> avtEntries = collection.avtEntries();
        for (int i = 0; i < avtEntries.size(); i++) {
            final int idx = i;
            final AvtEntry entry = avtEntries.get(i);
            clb.withMethodBody("compiledAvt_" + i, MTD_COMPILED_AVT, ClassFile.ACC_PRIVATE, cob -> {
                constantPool.locationTable().enterMethod("compiledAvt_" + idx);
                constantPool.locationTable().emitLocation(cob, entry.location());
                cob.aload(1);
                cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "ensureController",
                        MethodTypeDesc.of(MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_CONTROLLER));
                cob.astore(1);
                AvtBytecodeCompiler.emitAvtEvaluation(cob, entry.template(), entry.rawFallback(), constantPool, 1, 2, 3);
                constantPool.locationTable().exitMethod();
                cob.areturn();
            });
        }

        PartitionedSwitchEmitter.emit(
                clb,
                thisClass,
                "invokeCompiledAvt",
                MTD_INVOKE_COMPILED_AVT,
                avtEntries.size(),
                (cob, i) -> {
                    cob.aload(0);
                    cob.aload(2);
                    cob.aload(3);
                    cob.iload(4);
                    cob.invokevirtual(thisClass, "compiledAvt_" + i, MTD_COMPILED_AVT);
                    cob.areturn();
                },
                cob -> {
                    cob.loadConstant("");
                    cob.areturn();
                });

        clb.withMethodBody("compiledAvtIndex", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_int), ClassFile.ACC_PUBLIC, cob -> {
            if (collection.avtIndices().isEmpty()) {
                cob.iconst_m1();
                cob.ireturn();
                return;
            }
            int lookupIdx = constantPool.registerObject(unifiedIndexTable);
            BytecodeCompiler.emitLoadConstant(cob, lookupIdx, CD_COMPILED_BODY_INDEX_TABLE);
            cob.aload(1);
            cob.iload(2);
            cob.invokevirtual(CD_COMPILED_BODY_INDEX_TABLE, "avtIndexOf", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_int));
            cob.ireturn();
        });
    }
}
