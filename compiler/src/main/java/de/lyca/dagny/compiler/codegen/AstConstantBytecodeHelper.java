// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.analyzer.ConstantFolder;
import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.InlineFunctionExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.transform.CompiledBodyRef;

import java.lang.classfile.CodeBuilder;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DynamicConstantDesc;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Shared AST resolution, constant-pool condy emission, streamability classification,
 * and instruction-body collection helpers for {@link BytecodeCompiler}.
 */
final class AstConstantBytecodeHelper {

    private AstConstantBytecodeHelper() {}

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
            return seq.items().stream().anyMatch(AstConstantBytecodeHelper::isStreamableExpr);
        }
        return false;
    }

    static boolean isTrulyStatic(XsltInstruction inst) {
        if (inst instanceof LiteralText) {
            return true;
        }
        if (inst instanceof TextInstruction ti) {
            return ti.avt() == null || !ti.avt().hasExpressions();
        }
        return false;
    }

    record FlowInstructionCollections(
            List<ForEachInstruction> forEachList,
            Map<ForEachInstruction, Integer> forEachIndexMap,
            List<ForEachGroupInstruction> forEachGroupList,
            Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            List<IterateInstruction> iterateList,
            Map<IterateInstruction, Integer> iterateIndexMap,
            List<AnalyzeStringInstruction> analyzeStringList,
            Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            List<SourceDocumentInstruction> sourceDocumentList,
            Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            List<MergeInstruction> mergeList
    ) {}

    private static final class FlowCollector implements Consumer<List<XsltInstruction>> {
        List<ForEachInstruction> forEachList;
        List<ForEachGroupInstruction> forEachGroupList;
        List<IterateInstruction> iterateList;
        List<AnalyzeStringInstruction> analyzeStringList;
        List<SourceDocumentInstruction> sourceDocumentList;
        List<MergeInstruction> mergeList;

        @Override
        public void accept(List<XsltInstruction> instructions) {
            if (instructions == null || instructions.isEmpty()) {
                return;
            }
            for (int i = 0, n = instructions.size(); i < n; i++) {
                XsltInstruction inst = instructions.get(i);
                switch (inst) {
                    case ForEachInstruction fe -> {
                        if (forEachList == null) forEachList = new ArrayList<>();
                        forEachList.add(fe);
                    }
                    case ForEachGroupInstruction feg -> {
                        if (forEachGroupList == null) forEachGroupList = new ArrayList<>();
                        forEachGroupList.add(feg);
                    }
                    case IterateInstruction iter -> {
                        if (iterateList == null) iterateList = new ArrayList<>();
                        iterateList.add(iter);
                    }
                    case AnalyzeStringInstruction asi -> {
                        if (analyzeStringList == null) analyzeStringList = new ArrayList<>();
                        analyzeStringList.add(asi);
                    }
                    case SourceDocumentInstruction sdi -> {
                        if (sourceDocumentList == null) sourceDocumentList = new ArrayList<>();
                        sourceDocumentList.add(sdi);
                    }
                    case MergeInstruction mi -> {
                        if (mergeList == null) mergeList = new ArrayList<>();
                        mergeList.add(mi);
                    }
                    default -> {}
                }
                DynamicContextRegistrar.visitChildren(inst, this);
            }
        }
    }

    static FlowInstructionCollections collectFlowInstructions(List<List<XsltInstruction>> bodies) {
        FlowCollector c = new FlowCollector();
        for (int i = 0, n = bodies.size(); i < n; i++) {
            c.accept(bodies.get(i));
        }
        List<ForEachInstruction> fe = c.forEachList != null ? c.forEachList : List.of();
        List<ForEachGroupInstruction> feg = c.forEachGroupList != null ? c.forEachGroupList : List.of();
        List<IterateInstruction> iter = c.iterateList != null ? c.iterateList : List.of();
        List<AnalyzeStringInstruction> asi = c.analyzeStringList != null ? c.analyzeStringList : List.of();
        List<SourceDocumentInstruction> sdi = c.sourceDocumentList != null ? c.sourceDocumentList : List.of();
        List<MergeInstruction> mi = c.mergeList != null ? c.mergeList : List.of();
        return new FlowInstructionCollections(
                fe, indexMap(fe),
                feg, indexMap(feg),
                iter, indexMap(iter),
                asi, indexMap(asi),
                sdi, indexMap(sdi),
                mi
        );
    }

    static <T extends XsltInstruction> List<T> collectAll(List<List<XsltInstruction>> bodies, Class<T> type) {
        List<T> result = new ArrayList<>();
        Consumer<List<XsltInstruction>> visitor = new Consumer<>() {
            @Override
            public void accept(List<XsltInstruction> instructions) {
                if (instructions == null || instructions.isEmpty()) return;
                for (int i = 0, n = instructions.size(); i < n; i++) {
                    XsltInstruction inst = instructions.get(i);
                    if (type.isInstance(inst)) {
                        result.add(type.cast(inst));
                    }
                    DynamicContextRegistrar.visitChildren(inst, this);
                }
            }
        };
        for (int i = 0, n = bodies.size(); i < n; i++) {
            visitor.accept(bodies.get(i));
        }
        return result;
    }

    static <T> Map<T, Integer> indexMap(List<T> items) {
        if (items.isEmpty()) {
            return Map.of();
        }
        Map<T, Integer> map = new IdentityHashMap<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            map.put(items.get(i), i);
        }
        return map;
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

    static void emitNullableStringArray(CodeBuilder cob, List<String> list) {
        cob.loadConstant(list.size());
        cob.anewarray(ConstantDescs.CD_String);
        for (int i = 0; i < list.size(); i++) {
            cob.dup();
            cob.loadConstant(i);
            String val = list.get(i);
            if (val != null) {
                cob.loadConstant(val);
            } else {
                cob.aconst_null();
            }
            cob.aastore();
        }
    }

    static void emitLoadConstant(CodeBuilder cob, int index, ClassDesc targetType) {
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

    static XPathNode resolveAst(XPathNode ast, String expr, String defaultNamespace, Map<String, String> localNamespaces, Stylesheet stylesheet) {
        XPathNode node = ast;
        if (node == null && expr != null && !expr.isEmpty()) {
            Map<String, String> ns = GlobalVariableDependencySorter.mergeNamespaces(
                    stylesheet != null ? stylesheet.namespaces() : Map.of(), localNamespaces);
            node = !ns.isEmpty() ? XPathParser.parse(expr, defaultNamespace, ns) : XPathParser.parse(expr, defaultNamespace);
        }
        if (node != null) {
            return ConstantFolder.foldExpression(node, stylesheet != null && stylesheet.isBackwardsCompatible());
        }
        return null;
    }

    static XPathNode resolvePatternAst(XPathNode ast, String pattern, String defaultNamespace, Map<String, String> localNamespaces, Stylesheet stylesheet) {
        XPathNode node = ast;
        if (node == null && pattern != null && !pattern.isEmpty()) {
            Map<String, String> ns = GlobalVariableDependencySorter.mergeNamespaces(
                    stylesheet != null ? stylesheet.namespaces() : Map.of(), localNamespaces);
            node = !ns.isEmpty() ? XPathParser.parse(pattern, defaultNamespace, ns) : XPathParser.parse(pattern, defaultNamespace);
        }
        if (node != null) {
            return ConstantFolder.foldExpression(node, stylesheet != null && stylesheet.isBackwardsCompatible());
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

    static void emitSortSelectArray(CodeBuilder cob, StylesheetConstantPool pool, List<SortInstruction> sorts, Stylesheet stylesheet, ClassDesc cdXPathNode) {
        if (sorts == null) {
            cob.aconst_null();
            return;
        }
        cob.loadConstant(sorts.size());
        cob.anewarray(ConstantDescs.CD_Object);
        for (int i = 0; i < sorts.size(); i++) {
            SortInstruction s = sorts.get(i);
            cob.dup();
            cob.loadConstant(i);
            if (s.body() != null && !s.body().isEmpty()) {
                int bodyIdx = pool.sortBodyIndex(s);
                if (bodyIdx < 0) {
                    throw new IllegalStateException("Missing compiled sort body index for xsl:sort");
                }
                emitLoadConstant(cob, pool.registerObject(new CompiledBodyRef(bodyIdx)), ConstantDescs.CD_Object);
            } else {
                XPathNode selectAst = resolveAst(s.selectAst(), s.select(), s.xpathDefaultNamespace(), s.inScopeNamespaces(), stylesheet);
                AuxExprPatternBytecodeCompiler.emitCompiledXPathRef(cob, pool, s, 0, selectAst, cdXPathNode);
            }
            cob.aastore();
        }
    }
}
