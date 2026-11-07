package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.PatternMatcher;
import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.codegen.MergePreparer;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.format.FormatRuntime;
import de.lyca.dagny.runtime.grouping.GroupingRuntime;
import de.lyca.dagny.runtime.grouping.AnalyzeStringSegment;
import de.lyca.dagny.runtime.grouping.GroupExecutionState;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.RecordingXmlSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.*;
import de.lyca.dagny.runtime.transform.IterateRuntime.IterateExecutionState;
import de.lyca.dagny.runtime.transform.Controller.MergeGroup;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.SequenceTypeParser;
import de.lyca.dagny.runtime.xdm.*;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class AstInstructionEvaluator {

    private static final Map<String, SequenceType> SEQUENCE_TYPE_CACHE = new ConcurrentHashMap<>();
    private static final ThreadLocal<Map<FunctionCacheKey, Sequence>> FUNCTION_CACHE =
            ThreadLocal.withInitial(HashMap::new);

    public record FunctionCacheKey(String name, int arity, List<List<Item>> args) {}

    public static Map<FunctionCacheKey, Sequence> getFunctionCache() {
        return FUNCTION_CACHE.get();
    }

    public static Stylesheet getCurrentStylesheet() {
        Controller ctrl = Controller.current();
        if (ctrl == null) {
            ctrl = TransformRuntime.getController();
        }
        if (ctrl != null) {
            if (ctrl.getExecutable() != null && ctrl.getExecutable().stylesheet() instanceof Stylesheet ss) {
                return ss;
            }
            Object att = ctrl.getAttachment("stylesheet");
            if (att instanceof Stylesheet ss) {
                return ss;
            }
        }
        return null;
    }

    public static Map<String, Sequence> currentVariables() {
        return TransformRuntime.getController().currentVariables();
    }

    public static Sequence evalSequence(NodeStore store, int contextNode, XPathNode ast) {
        if (ast == null) return Sequence.empty();
        return XPathEvaluator.eval(ast, TransformRuntime.getController(), store, contextNode, Collections.emptyMap());
    }

    private AstInstructionEvaluator() {}

    public static boolean hasFunction(String name, int arity) {
        if (TransformRuntime.getController().activeFunctions().containsKey(name + "#" + arity)) return true;
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close != -1) {
                return TransformRuntime.getController().activeFunctions().containsKey(name.substring(close + 1) + "#" + arity);
            }
        } else if (name.contains(":")) {
            return TransformRuntime.getController().activeFunctions().containsKey(name.substring(name.indexOf(':') + 1) + "#" + arity);
        }
        return false;
    }

    public static FunctionDefinition getFunction(String name, int arity) {
        FunctionDefinition f = (FunctionDefinition) TransformRuntime.getController().activeFunctions().get(name + "#" + arity);
        if (f != null) return f;
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close != -1) {
                return (FunctionDefinition) TransformRuntime.getController().activeFunctions().get(name.substring(close + 1) + "#" + arity);
            }
        } else if (name.contains(":")) {
            return (FunctionDefinition) TransformRuntime.getController().activeFunctions().get(name.substring(name.indexOf(':') + 1) + "#" + arity);
        }
        return null;
    }

    

    public static FunctionDefinition getFunctionByQName(String uri, String local, int arity) {
        if (uri != null && !uri.isEmpty()) {
            FunctionDefinition f = (FunctionDefinition) TransformRuntime.getController().activeFunctions().get("Q{" + uri + "}" + local + "#" + arity);
            if (f != null) {
                return f;
            }
        } else {
            FunctionDefinition f = (FunctionDefinition) TransformRuntime.getController().activeFunctions().get("Q{}" + local + "#" + arity);
            if (f != null) {
                return f;
            }
        }
        FunctionDefinition f = (FunctionDefinition) TransformRuntime.getController().activeFunctions().get(local + "#" + arity);
        if (f != null) {
            String fUri = f.namespaceUri() != null ? f.namespaceUri() : "";
            String targetUri = uri != null ? uri : "";
            if (!fUri.equals(targetUri)) {
                return null;
            }
            if ("abstract".equals(f.visibility())) return null;
            return f;
        }
        return null;
    }


    public static void throwAbstractTemplateError(String name) {
        throw new XsltDynamicError("XTDE3052", "Cannot invoke abstract template: " + name);
    }

    public static NodeItem createSyntheticTextNode(String text) {
        if (text == null || text.isEmpty()) return null;
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder();
        builder.startDocument();
        int id = builder.addText(text);
        builder.endDocument();
        NodeStore ns = builder.build();
        return NodeItem.of(ns, id);
    }

    public static Sequence executeFunction(NodeStore store, int contextNode, String name, List<Sequence> args) {
        return TransformRuntime.executeFunction(store, contextNode, name, args);
    }

    public static MapItem evaluateMapEntryInstruction(NodeStore store, int contextNode, MapEntryInstruction entry) {
        MapItem.Builder builder = MapItem.builder();
        collectMapEntries(store, contextNode, List.of(entry), builder);
        return builder.build();
    }

    public static MapItem evaluateMapInstruction(NodeStore store, int contextNode, MapInstruction mapInst) {
        MapItem.Builder builder = MapItem.builder();
        if (mapInst.children() != null) {
            collectMapEntries(store, contextNode, mapInst.children(), builder);
        }
        return builder.build();
    }

    private static void collectMapEntries(
            NodeStore store,
            int contextNode,
            List<XsltInstruction> instructions,
            MapItem.Builder builder
    ) {
        if (instructions == null) return;
        for (XsltInstruction child : instructions) {
            if (child instanceof MapEntryInstruction entry) {
                XPathNode keyAst = entry.keyAst();
                Sequence keySeq = keyAst != null
                        ? XPathEvaluator.eval(keyAst, store, contextNode, Collections.emptyMap())
                        : Sequence.empty();
                if (keySeq == null || keySeq.isEmpty()) {
                    throw new XsltTypeError("XPTY0004", "Map key cannot be empty in xsl:map-entry");
                }
                if (keySeq.size() > 1) {
                    throw new XsltTypeError("XPTY0004", "Map key cannot contain multiple items in xsl:map-entry");
                }
                if (keySeq.head() instanceof FunctionItem) {
                    throw new XsltTypeError("XPTY0004", "Map key cannot be a function item in xsl:map-entry");
                }
                Sequence atomKey = XdmCoercion.atomize(keySeq);
                if (atomKey.size() != 1) {
                    throw new XsltTypeError("XPTY0004", "Map key must atomize to a single atomic value in xsl:map-entry");
                }
                Item keyItem = atomKey.head();
                if (!(keyItem instanceof AtomicItem) || keyItem instanceof FunctionItem) {
                    throw new XsltTypeError("XPTY0004", "Map key cannot be a function or non-atomic item in xsl:map-entry");
                }
                MapItem.ItemKey ik = new MapItem.ItemKey(keyItem);
                if (builder.containsKey(ik)) {
                    throw new XsltDynamicError("XTDE3365", "Duplicate key in xsl:map: " + keyItem);
                }
                Sequence valSeq;
                XPathNode valAst = entry.selectAst();
                if (valAst != null) {
                    valSeq = XPathEvaluator.eval(valAst, store, contextNode, Collections.emptyMap());
                } else if (entry.children() != null && !entry.children().isEmpty()) {
                    List<Item> valItems = new ArrayList<>();
                    evaluateFunctionInstructions(store, contextNode, entry.children(), valItems);
                    valSeq = Sequence.of(valItems.toArray(Item[]::new));
                } else {
                    valSeq = Sequence.empty();
                }
                builder.put(ik, valSeq);
            } else if (child instanceof ForEachInstruction fe) {
                XPathNode feSelectAst = fe.selectAst();
                ForEachExecutionState state = TransformRuntime.prepareForEach(store, contextNode, feSelectAst);
                while (state.advance()) {
                    TransformRuntime.pushIteration(state.position(), state.size(), state.currentItem());
                    TransformRuntime.pushScope();
                    try {
                        collectMapEntries(state.currentStore(), state.currentNodeId(), fe.body(), builder);
                    } finally {
                        TransformRuntime.popScope();
                        TransformRuntime.popIteration();
                    }
                }
            } else if (child instanceof IfInstruction ifInst) {
                XPathNode testAst = ifInst.testAst();
                if (evalEffectiveBooleanValue(store, contextNode, testAst)) {
                    collectMapEntries(store, contextNode, ifInst.body(), builder);
                }
            } else if (child instanceof ChooseInstruction choose) {
                boolean matched = false;
                for (ChooseInstruction.WhenClause wc : choose.whenClauses()) {
                    XPathNode testAst = wc.testAst();
                    if (evalEffectiveBooleanValue(store, contextNode, testAst)) {
                        collectMapEntries(store, contextNode, wc.body(), builder);
                        matched = true;
                        break;
                    }
                }
                if (!matched && choose.otherwise() != null && !choose.otherwise().isEmpty()) {
                    collectMapEntries(store, contextNode, choose.otherwise(), builder);
                }
            } else if (child instanceof MapInstruction nestedMap) {
                MapItem nested = evaluateMapInstruction(store, contextNode, nestedMap);
                for (var e : nested.getEntries().entrySet()) {
                    if (builder.containsKey(e.getKey())) {
                        throw new XsltDynamicError("XTDE3365", "Duplicate key in xsl:map: " + e.getKey().item());
                    }
                    builder.put(e.getKey(), e.getValue());
                }
            } else if (child instanceof SequenceInstruction seq) {
                XPathNode seqSelectAst = seq.selectAst();
                Sequence s = seqSelectAst != null
                        ? XPathEvaluator.eval(seqSelectAst, store, contextNode, Collections.emptyMap())
                        : Sequence.empty();
                SequenceIterator it = s.iterate();
                while (it.hasNext()) {
                    Item item = it.next();
                    if (item instanceof MapItem m) {
                        for (var e : m.getEntries().entrySet()) {
                            if (builder.containsKey(e.getKey())) {
                                throw new XsltDynamicError("XTDE3365", "Duplicate key in xsl:map: " + e.getKey().item());
                            }
                            builder.put(e.getKey(), e.getValue());
                        }
                    } else {
                        throw new XsltTypeError("XTTE3375", "Item in xsl:map sequence constructor is not a map: " + item);
                    }
                }
            } else if (child instanceof VariableInstruction var) {
                XPathNode selAst = var.selectAst();
                bindVariable(store, contextNode, var.name(), selAst, var.asType() != null ? var.asType().toString() : null);
            } else if (child instanceof LiteralText lt) {
                if (!lt.text().isBlank()) {
                    throw new XsltTypeError("XTTE3375", "Text in xsl:map sequence constructor is not allowed: " + lt.text());
                }
            } else {
                throw new XsltTypeError("XTTE3375", "Instruction in xsl:map sequence constructor is not a map: " + child);
            }
        }
    }

    public static void evaluateFunctionInstructions(
            NodeStore store,
            int contextNode,
            List<XsltInstruction> instructions,
            List<Item> resultItems
    ) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof ParamInstruction param) {
                if (param.tunnel()) {
                    if (param.selectAst() != null) {
                        TransformRuntime.bindTunnelParam(store, contextNode, param.name(), param.selectAst(), param.asType() != null ? param.asType().toString() : null);
                    } else if (param.body() != null && !param.body().isEmpty()) {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction child : param.body()) {
                            if (child instanceof LiteralText lt) sb.append(lt.text());
                            else if (child instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        TransformRuntime.bindTunnelParamLiteral(param.name(), sb.toString(), param.asType() != null ? param.asType().toString() : null);
                    } else {
                        TransformRuntime.bindTunnelParam(store, contextNode, param.name(), null, param.asType() != null ? param.asType().toString() : null);
                    }
                } else {
                    if (param.selectAst() != null) {
                        TransformRuntime.bindParam(store, contextNode, param.name(), param.selectAst(), param.asType() != null ? param.asType().toString() : null);
                    } else if (param.body() != null && !param.body().isEmpty()) {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction child : param.body()) {
                            if (child instanceof LiteralText lt) sb.append(lt.text());
                            else if (child instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        TransformRuntime.bindParamLiteral(param.name(), sb.toString(), param.asType() != null ? param.asType().toString() : null);
                    } else {
                        TransformRuntime.bindParam(store, contextNode, param.name(), null, param.asType() != null ? param.asType().toString() : null);
                    }
                }
            } else if (inst instanceof CallTemplateInstruction call) {
                de.lyca.dagny.compiler.xslt.model.Stylesheet ss = getCurrentStylesheet();
                de.lyca.dagny.compiler.xslt.model.TemplateRule target = null;
                if (ss != null) {
                    for (de.lyca.dagny.compiler.xslt.model.TemplateRule tr : ss.templates()) {
                        if (call.name().equals(tr.name())) {
                            if (target == null || tr.importPrecedence() > target.importPrecedence()) {
                                target = tr;
                            }
                        }
                    }
                }
                if (target != null) {
                    List<WithParamInstruction> nonTunnel = call.withParams() != null
                            ? call.withParams().stream().filter(wp -> !wp.tunnel()).toList()
                            : List.of();
                    List<WithParamInstruction> tunnel = call.withParams() != null
                            ? call.withParams().stream().filter(WithParamInstruction::tunnel).toList()
                            : List.of();

                    if (!nonTunnel.isEmpty()) {
                        TransformRuntime.pushPendingParams();
                        for (WithParamInstruction wp : nonTunnel) {
                            if (wp.selectAst() != null) {
                                TransformRuntime.passParam(store, contextNode, wp.name(), wp.selectAst(), wp.asType() != null ? wp.asType().toString() : null);
                            } else {
                                List<Item> pItems = new ArrayList<>();
                                evaluateFunctionInstructions(store, contextNode, wp.body(), pItems);
                                TransformRuntime.passParamValue(wp.name(), Sequence.of(pItems.toArray(Item[]::new)), wp.asType() != null ? wp.asType().toString() : null);
                            }
                        }
                    }

                    if (!tunnel.isEmpty()) {
                        TransformRuntime.pushTunnelParams();
                        for (WithParamInstruction wp : tunnel) {
                            if (wp.selectAst() != null) {
                                TransformRuntime.passTunnelParam(store, contextNode, wp.name(), wp.selectAst(), wp.asType() != null ? wp.asType().toString() : null);
                            } else {
                                List<Item> pItems = new ArrayList<>();
                                evaluateFunctionInstructions(store, contextNode, wp.body(), pItems);
                                TransformRuntime.passTunnelParamValue(wp.name(), Sequence.of(pItems.toArray(Item[]::new)), wp.asType() != null ? wp.asType().toString() : null);
                            }
                        }
                    }

                    if ("abstract".equals(target.visibility()) || ("hidden".equals(target.visibility()) && (target.body() == null || target.body().stream().allMatch(c_ -> c_ instanceof ParamInstruction)))) {
                        throwAbstractTemplateError(target.name());
                    }
                    TransformRuntime.enterTemplate(target.importPrecedence(), 0, 0, target.asType() != null ? target.asType().toString() : null);
                    if (target.contextItemAs() != null || "required".equals(target.contextItemUse())) {
                        TransformInstructionHelper.validateContextItem(TransformRuntime.getController(), store, contextNode, target.contextItemAs(), target.contextItemUse() != null ? target.contextItemUse() : "required");
                    }
                    try {
                        evaluateFunctionInstructions(store, contextNode, target.body(), resultItems);
                    } finally {
                        TransformRuntime.exitTemplate();
                        if (!tunnel.isEmpty()) {
                            TransformRuntime.popTunnelParams();
                        }
                        if (!nonTunnel.isEmpty()) {
                            TransformRuntime.popPendingParams();
                        }
                    }
                }
            } else if (inst instanceof ApplyTemplatesInstruction apply) {
                de.lyca.dagny.compiler.xslt.model.Stylesheet ss = getCurrentStylesheet();
                int[] nodes;
                if (apply.selectAst() != null) {
                    nodes = TransformRuntime.selectNodes(store, contextNode, apply.selectAst());
                } else {
                    List<Integer> chList = new ArrayList<>();
                    int ch = store != null ? store.getFirstChild(contextNode) : -1;
                    while (ch != -1) {
                        chList.add(ch);
                        ch = store.getNextSibling(ch);
                    }
                    nodes = chList.stream().mapToInt(Integer::intValue).toArray();
                }

                String targetMode;
                if ("#current".equals(apply.mode())) {
                    targetMode = TransformRuntime.getCurrentMode();
                } else if ("#unnamed".equals(apply.mode())) {
                    targetMode = "#default";
                } else if (apply.mode() != null && !"#default".equals(apply.mode())) {
                    targetMode = apply.mode();
                } else {
                    targetMode = ss != null && ss.defaultMode() != null ? ss.defaultMode() : "#default";
                }

                TransformRuntime.pushMode(targetMode);

                List<WithParamInstruction> nonTunnel = apply.withParams() != null
                        ? apply.withParams().stream().filter(wp -> !wp.tunnel()).toList()
                        : List.of();
                List<WithParamInstruction> tunnel = apply.withParams() != null
                        ? apply.withParams().stream().filter(WithParamInstruction::tunnel).toList()
                        : List.of();

                if (!nonTunnel.isEmpty()) {
                    TransformRuntime.pushPendingParams();
                    for (WithParamInstruction wp : nonTunnel) {
                        if (wp.selectAst() != null) {
                            TransformRuntime.passParam(store, contextNode, wp.name(), wp.selectAst(), wp.asType() != null ? wp.asType().toString() : null);
                        } else {
                            List<Item> pItems = new ArrayList<>();
                            evaluateFunctionInstructions(store, contextNode, wp.body(), pItems);
                            TransformRuntime.passParamValue(wp.name(), Sequence.of(pItems.toArray(Item[]::new)), wp.asType() != null ? wp.asType().toString() : null);
                        }
                    }
                }

                if (!tunnel.isEmpty()) {
                    TransformRuntime.pushTunnelParams();
                    for (WithParamInstruction wp : tunnel) {
                        if (wp.selectAst() != null) {
                            TransformRuntime.passTunnelParam(store, contextNode, wp.name(), wp.selectAst(), wp.asType() != null ? wp.asType().toString() : null);
                        } else {
                            List<Item> pItems = new ArrayList<>();
                            evaluateFunctionInstructions(store, contextNode, wp.body(), pItems);
                            TransformRuntime.passTunnelParamValue(wp.name(), Sequence.of(pItems.toArray(Item[]::new)), wp.asType() != null ? wp.asType().toString() : null);
                        }
                    }
                }

                try {
                    for (int node : nodes) {
                        evaluateFunctionApplyNode(store, node, targetMode, ss, resultItems);
                    }
                } finally {
                    TransformRuntime.popMode();
                    if (!tunnel.isEmpty()) {
                        TransformRuntime.popTunnelParams();
                    }
                    if (!nonTunnel.isEmpty()) {
                        TransformRuntime.popPendingParams();
                    }
                }
            } else if (inst instanceof CopyInstruction copyInst) {
                int targetNode = contextNode;
                NodeStore targetStore = store;
                XPathNode copySelectAst = copyInst.selectAst();
                if (copySelectAst != null) {
                    Sequence targetSeq = evalSequence(store, contextNode, copySelectAst);
                    if (targetSeq.isEmpty()) {
                        continue;
                    }
                    Item head = targetSeq.head();
                    if (head instanceof NodeItem ni) {
                        targetNode = ni.nodeId();
                        targetStore = ni.nodeStore();
                    } else {
                        resultItems.add(head);
                        continue;
                    }
                }
                byte kind = targetStore != null && targetNode >= 0 ? targetStore.getNodeKind(targetNode) : -1;
                if (kind == NodeKind.DOCUMENT) {
                    NodeItem docItem = constructDocumentFromInstruction(targetStore, targetNode, new DocumentInstruction(null, null, copyInst.children()));
                    if (docItem != null) {
                        resultItems.add(docItem);
                    }
                } else if (kind == NodeKind.ATTRIBUTE) {
                    FlatNodeStoreBuilder b = FlatNodeStore.builder();
                    b.startDocument();
                    int aCode = targetStore.getNameCode(targetNode);
                    String aPrefix = targetStore.getNamePool().getPrefix(aCode);
                    String aLocal = targetStore.getNamePool().getLocalName(aCode);
                    String aUri = targetStore.getNamePool().getUri(aCode);
                    int aid = b.addRootAttribute(aPrefix, aUri != null ? aUri : "", aLocal, targetStore.getRawValue(targetNode).toString());
                    b.endDocument();
                    FlatNodeStore attrStore = b.build();
                    resultItems.add(NodeItem.of(attrStore, aid));
                } else if (kind == NodeKind.TEXT) {
                    NodeItem txt = createSyntheticTextNode(targetStore.getRawValue(targetNode).toString());
                    if (txt != null) resultItems.add(txt);
                } else if (kind == NodeKind.COMMENT) {
                    FlatNodeStoreBuilder b = FlatNodeStore.builder();
                    b.startDocument();
                    int cid = b.addComment(targetStore.getRawValue(targetNode).toString());
                    b.endDocument();
                    FlatNodeStore cStore = b.build();
                    resultItems.add(NodeItem.of(cStore, cid));
                } else if (kind == NodeKind.PROCESSING_INSTRUCTION) {
                    FlatNodeStoreBuilder b = FlatNodeStore.builder();
                    b.startDocument();
                    int piCode = targetStore.getNameCode(targetNode);
                    String piTarget = targetStore.getNamePool().getLocalName(piCode);
                    int piId = b.addProcessingInstruction(piTarget, targetStore.getRawValue(targetNode).toString());
                    b.endDocument();
                    FlatNodeStore piStore = b.build();
                    resultItems.add(NodeItem.of(piStore, piId));
                } else if (kind == NodeKind.NAMESPACE) {
                    FlatNodeStoreBuilder b = FlatNodeStore.builder();
                    b.startDocument();
                    int nsCode = targetStore.getNameCode(targetNode);
                    String nsPrefix = targetStore.getNamePool().getLocalName(nsCode);
                    int nsId = b.addRootNamespace(nsPrefix, targetStore.getRawValue(targetNode).toString());
                    b.endDocument();
                    FlatNodeStore nsStore = b.build();
                    resultItems.add(NodeItem.of(nsStore, nsId));
                } else {
                    NodeItem elemItem = constructElementFromInstruction(targetStore, targetNode, copyInst);
                    if (elemItem != null) {
                        resultItems.add(elemItem);
                    } else if (copyInst.children() != null) {
                        evaluateFunctionInstructions(targetStore, targetNode, copyInst.children(), resultItems);
                    }
                }
            } else if (inst instanceof CopyOfInstruction copy) {
                XPathNode copySelectAst = copy.selectAst();
                if (copySelectAst != null) {
                    Sequence val = evalSequence(store, contextNode, copySelectAst);
                    SequenceIterator it = val.iterate();
                    while (it.hasNext()) {
                        Item item = it.next();
                        if (item instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
                            resultItems.add(de.lyca.dagny.runtime.fn.NodePathFunctions.copyStreamedNode(sni));
                        } else {
                            resultItems.add(item);
                        }
                    }
                }
            } else if (inst instanceof SequenceInstruction seq) {
                XPathNode seqSelectAst = seq.selectAst();
                if (seqSelectAst != null) {
                    Sequence val = evalSequence(store, contextNode, seqSelectAst);
                    for (int i = 0; i < val.size(); i++) {
                        resultItems.add(val.itemAt(i));
                    }
                } else if (seq.children() != null) {
                    evaluateFunctionInstructions(store, contextNode, seq.children(), resultItems);
                }
            } else if (inst instanceof DocumentInstruction docInst) {
                NodeItem docItem = constructDocumentFromInstruction(store, contextNode, docInst);
                if (docItem != null) {
                    resultItems.add(docItem);
                } else if (docInst.children() != null && !docInst.children().isEmpty()) {
                    evaluateFunctionInstructions(store, contextNode, docInst.children(), resultItems);
                }
            } else if (inst instanceof MapInstruction mapInst) {
                resultItems.add(evaluateMapInstruction(store, contextNode, mapInst));
            } else if (inst instanceof AnalyzeStringInstruction asi) {
                XPathNode asiSelectAst = asi.selectAst();
                executeAnalyzeString(store, contextNode, asiSelectAst, asi.regexAvt(), asi.flagsAvt(),
                        asi.matchingSubstring(), asi.nonMatchingSubstring(), null, resultItems);
            } else if (inst instanceof MapEntryInstruction mapEntry) {
                resultItems.add(evaluateMapEntryInstruction(store, contextNode, mapEntry));
            } else if (inst instanceof ValueOfInstruction valOf) {
                if (valOf.backwardsCompatible() != null) {
                    TransformRuntime.pushBackwardsCompatible(valOf.backwardsCompatible());
                }
                String str;
                try {
                XPathNode valOfSelectAst = valOf.selectAst();
                if (valOfSelectAst != null) {
                    Sequence seq = evalSequence(store, contextNode, valOfSelectAst);
                    if (seq == null || seq.isEmpty()) {
                        str = "";
                    } else {
                        List<Item> merged = new ArrayList<>();
                        StringBuilder pendingText = null;
                        SequenceIterator it = seq.iterate();
                        while (it.hasNext()) {
                            Item itm = it.next();
                            if (itm instanceof de.lyca.dagny.runtime.xdm.XdmNode xn && xn.nodeKind() == NodeKind.TEXT) {
                                String s = xn.stringValue();
                                if (!s.isEmpty()) {
                                    if (pendingText == null) pendingText = new StringBuilder(s);
                                    else pendingText.append(s);
                                }
                            } else {
                                if (pendingText != null) {
                                    merged.add(StringValue.of(pendingText.toString()));
                                    pendingText = null;
                                }
                                merged.add(itm);
                            }
                        }
                        if (pendingText != null) merged.add(StringValue.of(pendingText.toString()));
                        if (merged.isEmpty()) {
                            str = "";
                        } else {
                            Sequence.Builder mb = Sequence.builder();
                            for (Item item : merged) mb.add(item);
                            Sequence result = XdmCoercion.atomize(mb.build());
                            if (result.size() == 1) {
                                str = result.head().stringValue();
                            } else {
                                String sep = valOf.separator() != null ? (valOf.separator().contains("{") ? TransformRuntime.evaluateAvt(store, contextNode, valOf.separator()) : valOf.separator()) : " ";
                                StringBuilder sb = new StringBuilder();
                                SequenceIterator iter = result.iterate();
                                boolean first = true;
                                while (iter.hasNext()) {
                                    if (!first) sb.append(sep);
                                    sb.append(iter.next().stringValue());
                                    first = false;
                                }
                                str = sb.toString();
                            }
                        }
                    }
                } else if (valOf.body() != null) {
                    List<Item> bodyItems = new ArrayList<>();
                    evaluateFunctionInstructions(store, contextNode, valOf.body(), bodyItems);
                    StringBuilder sb = new StringBuilder();
                    for (Item item : bodyItems) {
                        sb.append(item.stringValue());
                    }
                    str = sb.toString();
                } else {
                    str = "";
                }
                NodeItem txt = createSyntheticTextNode(str);
                if (txt != null) {
                    resultItems.add(txt);
                } else {
                    resultItems.add(StringValue.of(""));
                }
                } finally {
                    if (valOf.backwardsCompatible() != null) {
                        TransformRuntime.popBackwardsCompatible();
                    }
                }
            } else if (inst instanceof AttributeInstruction attr) {
                String aname = TransformRuntime.evaluateAvt(store, contextNode, attr.nameTemplate() != null ? attr.nameTemplate() : attr.nameAvt());
                String sep = attr.separator() != null ? TransformRuntime.evaluateAvt(store, contextNode, attr.separatorTemplate() != null ? attr.separatorTemplate() : attr.separator()) : " ";
                String aval = "";
                XPathNode attrSelectAst = attr.selectAst();
                if (attrSelectAst != null) {
                    aval = TransformRuntime.evaluateString(store, contextNode, attrSelectAst, sep);
                } else if (attr.children() != null) {
                    StringBuilder sb = new StringBuilder();
                    List<Item> temp = new ArrayList<>();
                    evaluateFunctionInstructions(store, contextNode, attr.children(), temp);
                    boolean first = true;
                    for (Item itm : temp) {
                        if (itm instanceof de.lyca.dagny.runtime.xdm.FunctionItem) {
                            throw new de.lyca.dagny.runtime.error.XsltTypeError("FOTY0013", "Cannot atomize a function item in attribute: " + itm);
                        }
                        if (!first && sep != null) sb.append(sep);
                        first = false;
                        sb.append(itm.stringValue());
                    }
                    aval = sb.toString();
                }
                FlatNodeStoreBuilder b = FlatNodeStore.builder();
                b.startDocument();
                b.startElement("", "_root_", "_root_");
                int attrId;
                if (aname != null && aname.contains(":")) {
                    String prefix = aname.substring(0, aname.indexOf(':'));
                    String local = aname.substring(aname.indexOf(':') + 1);
                    attrId = b.addAttribute(prefix, "", local, aval);
                } else {
                    attrId = b.addAttribute("", "", aname != null ? aname : "", aval);
                }
                b.endElement();
                b.endDocument();
                FlatNodeStore ans = b.build();
                resultItems.add(NodeItem.of(ans, attrId));
            } else if (inst instanceof TextInstruction ti) {
                NodeItem txt = createSyntheticTextNode(ti.text());
                if (txt != null) {
                    resultItems.add(txt);
                }
            } else if (inst instanceof LiteralText lt) {
                NodeItem txt = createSyntheticTextNode(lt.text());
                if (txt != null) {
                    resultItems.add(txt);
                }
            } else if (inst instanceof VariableInstruction var) {
                if (var.selectAst() != null) {
                    bindVariable(store, contextNode, var.name(), var.selectAst(), var.asType() != null ? var.asType().toString() : null);
                } else if (var.body() != null && !var.body().isEmpty()) {
                    List<Item> vItems = new ArrayList<>();
                    evaluateFunctionInstructions(store, contextNode, var.body(), vItems);
                    bindVariableValue(var.name(), Sequence.of(vItems.toArray(Item[]::new)), var.asType() != null ? var.asType().toString() : null);
                } else {
                    bindVariableLiteral(var.name(), "", var.asType() != null ? var.asType().toString() : null);
                }
            } else if (inst instanceof IfInstruction ifInst) {
                XPathNode testAst = ifInst.testAst();
                if (evalEffectiveBooleanValue(store, contextNode, testAst)) {
                    evaluateFunctionInstructions(store, contextNode, ifInst.body(), resultItems);
                }
            } else if (inst instanceof ChooseInstruction choose) {
                boolean matched = false;
                for (ChooseInstruction.WhenClause wc : choose.whenClauses()) {
                    XPathNode testAst = wc.testAst();
                    if (evalEffectiveBooleanValue(store, contextNode, testAst)) {
                        evaluateFunctionInstructions(store, contextNode, wc.body(), resultItems);
                        matched = true;
                        break;
                    }
                }
                if (!matched && choose.otherwise() != null && !choose.otherwise().isEmpty()) {
                    evaluateFunctionInstructions(store, contextNode, choose.otherwise(), resultItems);
                }
            } else if (inst instanceof ForEachInstruction fe) {
                XPathNode feSelectAst = fe.selectAst();
                if (fe.sorts() != null && !fe.sorts().isEmpty()) {
                    int[] nodes = TransformRuntime.selectNodes(store, contextNode, feSelectAst);
                    nodes = sortNodes(store, contextNode, nodes,
                            fe.sorts().stream().map(SortInstruction::selectAst).toArray(XPathNode[]::new),
                            fe.sorts().stream().map(SortInstruction::order).toArray(String[]::new),
                            fe.sorts().stream().map(SortInstruction::dataType).toArray(String[]::new),
                            fe.sorts().stream().map(SortInstruction::lang).toArray(String[]::new),
                            fe.sorts().stream().map(SortInstruction::caseOrder).toArray(String[]::new),
                            fe.sorts().stream().map(SortInstruction::collation).toArray(String[]::new),
                            fe.defaultCollation());
                    for (int j = 0; j < nodes.length; j++) {
                        TransformRuntime.pushIteration(j + 1, nodes.length);
                        TransformRuntime.pushScope();
                        TransformRuntime.enterTemplateRuleAbsent();
                        try {
                            evaluateFunctionInstructions(store, nodes[j], fe.body(), resultItems);
                        } finally {
                            TransformRuntime.exitTemplateRuleAbsent();
                            TransformRuntime.popScope();
                            TransformRuntime.popIteration();
                        }
                    }
                } else {
                    ForEachExecutionState state = TransformRuntime.prepareForEach(store, contextNode, feSelectAst);
                    while (state.advance()) {
                        TransformRuntime.pushIteration(state.position(), state.size(), state.currentItem());
                        TransformRuntime.pushScope();
                        TransformRuntime.enterTemplateRuleAbsent();
                        try {
                            evaluateFunctionInstructions(state.currentStore(), state.currentNodeId(), fe.body(), resultItems);
                        } finally {
                            TransformRuntime.exitTemplateRuleAbsent();
                            TransformRuntime.popScope();
                            TransformRuntime.popIteration();
                        }
                    }
                }
            } else if (inst instanceof MergeInstruction mi) {
                MergeExecutionState state = MergePreparer.prepareMerge(store, contextNode, mi);
                for (int g = 0; g < state.groupCount(); g++) {
                    state.enterGroup(g);
                    try {
                        evaluateFunctionInstructions(state.getGroupInitialStore(g), state.getGroupInitialNode(g), mi.actionChildren(), resultItems);
                    } finally {
                        state.exitGroup();
                    }
                }
            } else if (inst instanceof ForEachGroupInstruction feg) {
                XPathNode fegSelectAst = feg.selectAst();
                XPathNode groupByAst = feg.groupByAst();
                XPathNode groupAdjacentAst = feg.groupAdjacentAst();
                XPathNode groupStartingWithAst = feg.groupStartingWithAst();
                XPathNode groupEndingWithAst = feg.groupEndingWithAst();
                GroupExecutionState state = prepareForEachGroup(
                        store, contextNode, fegSelectAst, groupByAst, groupAdjacentAst,
                        groupStartingWithAst, groupEndingWithAst,
                        feg.collation(), feg.defaultCollation(), feg.composite(),
                        feg.sorts() != null ? feg.sorts().stream().map(SortInstruction::selectAst).toArray(XPathNode[]::new) : null,
                        feg.sorts() != null ? feg.sorts().stream().map(SortInstruction::order).toArray(String[]::new) : null,
                        feg.sorts() != null ? feg.sorts().stream().map(SortInstruction::dataType).toArray(String[]::new) : null
                );
                for (int g = 0; g < state.groupCount(); g++) {
                    state.enterGroup(g, feg.bindGroup(), feg.bindGroupingKey());
                    TransformRuntime.enterTemplateRuleAbsent();
                    try {
                        evaluateFunctionInstructions(store, state.getGroupInitialNode(g), feg.body(), resultItems);
                    } finally {
                        TransformRuntime.exitTemplateRuleAbsent();
                        state.exitGroup();
                    }
                }
            } else if (inst instanceof IterateInstruction iter) {
                TransformRuntime.pushIterateScope();
                try {
                    for (ParamInstruction p : iter.params()) {
                        if (p.selectAst() != null) {
                            TransformRuntime.bindIterateParam(store, contextNode, p.name(), p.selectAst());
                        } else if (p.body() != null && !p.body().isEmpty()) {
                            List<Item> pItems = new ArrayList<>();
                            evaluateFunctionInstructions(store, contextNode, p.body(), pItems);
                            Sequence pSeq = Sequence.of(pItems.toArray(Item[]::new));
                            @SuppressWarnings("unchecked")
                            Map<String, Sequence> scope = (Map<String, Sequence>) TransformRuntime.getController().iterateStack().peek();
                            if (scope != null) {
                                scope.put(p.name(), pSeq);
                            }
                        } else {
                            TransformRuntime.bindIterateParamLiteral(p.name(), "");
                        }
                    }
                    Controller ctrl = TransformRuntime.getController();
                    XPathNode iterSelectAst = iter.selectAst();
                    IterateExecutionState state = TransformRuntime.prepareIterate(ctrl, store, contextNode, iterSelectAst);
                    try {
                        boolean broken = false;
                        while (state.advance(ctrl)) {
                            TransformRuntime.pushIteration(state.position(), state.size());
                            TransformRuntime.enterIterateBody();
                            try {
                                evaluateFunctionInstructions(store, state.currentContextNode(), iter.body(), resultItems);
                            } finally {
                                TransformRuntime.exitIterateBody();
                                TransformRuntime.popIteration();
                            }
                            if (TransformRuntime.isIterateBreak()) {
                                broken = true;
                                TransformRuntime.clearIterateBreak();
                                break;
                            }
                            TransformRuntime.advanceIterateParams();
                        }
                        if (!broken && iter.onCompletion() != null) {
                            TransformRuntime.enterIterateBody();
                            try {
                                XPathNode compSelectAst = iter.onCompletion().selectAst();
                                if (compSelectAst != null) {
                                    Sequence s = evalSequence(store, contextNode, compSelectAst);
                                    SequenceIterator sit = s.iterate();
                                    while (sit.hasNext()) {
                                        resultItems.add(sit.next());
                                    }
                                }
                                if (iter.onCompletion().body() != null && !iter.onCompletion().body().isEmpty()) {
                                    evaluateFunctionInstructions(store, contextNode, iter.onCompletion().body(), resultItems);
                                }
                            } finally {
                                TransformRuntime.exitIterateBody();
                            }
                        }
                    } finally {
                        state.close(ctrl);
                    }
                } finally {
                    TransformRuntime.popIterateScope();
                }
            } else if (inst instanceof NextIterationInstruction nextIter) {
                for (WithParamInstruction wp : nextIter.withParams()) {
                    String asTypeStr = wp.asType() != null ? wp.asType().toString() : null;
                    if (wp.selectAst() != null) {
                        TransformRuntime.setNextIterateParam(store, contextNode, wp.name(), wp.selectAst(), asTypeStr);
                    } else if (wp.body() != null && !wp.body().isEmpty()) {
                        List<Item> wpItems = new ArrayList<>();
                        evaluateFunctionInstructions(store, contextNode, wp.body(), wpItems);
                        Sequence wpSeq = Sequence.of(wpItems.toArray(Item[]::new));
                        if (asTypeStr != null) {
                            wpSeq = TypeValidator.validateAndCoerce(wp.name(), wpSeq, asTypeStr, "XTTE0590");
                        }
                        @SuppressWarnings("unchecked")
                        Map<String, Sequence> scope = (Map<String, Sequence>) TransformRuntime.getController().iterateStack().peek();
                        if (scope != null) {
                            scope.put(wp.name(), wpSeq);
                        }
                    }
                }
            } else if (inst instanceof VariableInstruction var) {
                if (var.selectAst() != null) {
                    bindVariable(store, contextNode, var.name(), var.selectAst(), var.asType() != null ? var.asType().toString() : null);
                } else if (var.body() != null && !var.body().isEmpty()) {
                    List<Item> vItems = new ArrayList<>();
                    evaluateFunctionInstructions(store, contextNode, var.body(), vItems);
                    Sequence vSeq = Sequence.of(vItems.toArray(Item[]::new));
                    if (var.asType() != null) {
                        vSeq = TypeValidator.validateAndCoerce(var.name(), vSeq, var.asType().toString());
                    }
                    TransformRuntime.getController().bindVariable(var.name(), vSeq);
                } else {
                    bindVariableLiteral(var.name(), "", var.asType() != null ? var.asType().toString() : null);
                }
            } else if (inst instanceof BreakInstruction brk) {
                XPathNode brkSelectAst = brk.selectAst();
                if (brkSelectAst != null) {
                    Sequence s = evalSequence(store, contextNode, brkSelectAst);
                    SequenceIterator sit = s.iterate();
                    while (sit.hasNext()) {
                        resultItems.add(sit.next());
                    }
                }
                if (brk.body() != null && !brk.body().isEmpty()) {
                    evaluateFunctionInstructions(store, contextNode, brk.body(), resultItems);
                }
                TransformRuntime.triggerIterateBreak();
            } else if (inst instanceof LiteralResultElement lre) {
                NodeItem elemItem = constructElementFromInstruction(store, contextNode, lre);
                if (elemItem != null) {
                    resultItems.add(elemItem);
                } else {
                    evaluateFunctionInstructions(store, contextNode, lre.children(), resultItems);
                }
            } else if (inst instanceof ElementInstruction elem) {
                NodeItem elemItem = constructElementFromInstruction(store, contextNode, elem);
                if (elemItem != null) {
                    resultItems.add(elemItem);
                } else {
                    evaluateFunctionInstructions(store, contextNode, elem.children(), resultItems);
                }
            } else if (inst instanceof ForkInstruction fork) {
                evaluateFunctionInstructions(store, contextNode, fork.children(), resultItems);
            } else if (inst instanceof TryCatchInstruction tc) {
                boolean rollbackOutput = tc.rollbackOutput() == null
                        || (!"no".equalsIgnoreCase(tc.rollbackOutput())
                        && !"false".equalsIgnoreCase(tc.rollbackOutput())
                        && !"0".equals(tc.rollbackOutput()));

                Controller ctrl = TransformRuntime.getController();
                XmlSerializer origSer = ctrl != null ? ctrl.serializer() : null;
                if (ctrl != null) {
                    ctrl.enterTryScope(origSer, rollbackOutput);
                }
                int resultItemsSnapshot = resultItems.size();

                try {
                    if (tc.select() != null || tc.selectAst() != null) {
                        XPathNode selectAst = tc.selectAst() != null ? tc.selectAst() : XPathParser.parse(tc.select());
                        Sequence s = evalSequence(store, contextNode, selectAst);
                        SequenceIterator it = s.iterate();
                        while (it.hasNext()) {
                            resultItems.add(it.next());
                        }
                    }
                    if (tc.tryBody() != null && !tc.tryBody().isEmpty()) {
                        evaluateFunctionInstructions(store, contextNode, tc.tryBody(), resultItems);
                    }
                    if (ctrl != null) {
                        ctrl.commitTryScope();
                    }
                } catch (Throwable t) {
                    if (ctrl != null) {
                        ctrl.rollbackTryScope(t);
                    }
                    if (rollbackOutput) {
                        while (resultItems.size() > resultItemsSnapshot) {
                            resultItems.remove(resultItems.size() - 1);
                        }
                    }
                    String errCode = TransformRuntime.bindErrorVariables(t);
                    boolean handled = false;
                    for (TryCatchInstruction.CatchClause cc : tc.catchClauses()) {
                        if (TransformRuntime.matchesErrorCode(errCode, cc.errors())) {
                            handled = true;
                            if (cc.select() != null || cc.selectAst() != null) {
                                XPathNode cSelectAst = cc.selectAst() != null ? cc.selectAst() : XPathParser.parse(cc.select());
                                Sequence s = evalSequence(store, contextNode, cSelectAst);
                                SequenceIterator it = s.iterate();
                                while (it.hasNext()) {
                                    resultItems.add(it.next());
                                }
                            }
                            if (cc.body() != null && !cc.body().isEmpty()) {
                                evaluateFunctionInstructions(store, contextNode, cc.body(), resultItems);
                            }
                            if (ctrl != null) {
                                ctrl.popScope();
                            }
                            break;
                        }
                    }
                    if (!handled) {
                        if (ctrl != null) {
                            ctrl.popScope();
                        }
                        if (t instanceof RuntimeException re) throw re;
                        if (t instanceof Error err) throw err;
                        throw new RuntimeException(t);
                    }
                }
            } else if (inst instanceof NumberInstruction num) {
                java.io.StringWriter sw = new java.io.StringWriter();
                XmlSerializer xs = new XmlSerializer(sw);
                XPathNode valAst = num.valueAst();
                XPathNode numSelectAst = num.selectAst();
                executeNumber(xs, store, contextNode, valAst, numSelectAst,
                        num.level() != null ? num.level() : "single",
                        num.countAst(), num.fromAst(),
                        num.formatTemplate() != null ? (Object) num.formatTemplate() : (num.formatAvt() != null ? num.formatAvt() : "1"),
                        num.langTemplate() != null ? (Object) num.langTemplate() : num.langAvt(),
                        num.letterValueTemplate() != null ? (Object) num.letterValueTemplate() : num.letterValueAvt(),
                        num.ordinalTemplate() != null ? (Object) num.ordinalTemplate() : num.ordinalAvt(),
                        num.startAtTemplate() != null ? (Object) num.startAtTemplate() : num.startAtAvt(),
                        num.groupingSeparatorTemplate() != null ? (Object) num.groupingSeparatorTemplate() : num.groupingSeparatorAvt(),
                        num.groupingSizeTemplate() != null ? (Object) num.groupingSizeTemplate() : num.groupingSizeAvt(),
                        num.backwardsCompatible());
                resultItems.add(StringValue.of(sw.toString()));
            } else if (inst instanceof NextMatchInstruction) {
                if (TransformRuntime.getCurrentRuleRank() < 0 || TransformRuntime.getCurrentPrecedence() < 0) {
                    TransformRuntime.raiseNoCurrentTemplateRuleError();
                }
                CompiledStylesheet ss = TransformRuntime.getController().activeCompiledStylesheet();
                if (ss != null) {
                    RecordingXmlSerializer rec = new RecordingXmlSerializer();
                    ss.nextMatch(store, contextNode, TransformRuntime.getCurrentMode(), rec);
                    resultItems.add(StringValue.of(rec.recordedText()));
                }
            } else if (inst instanceof ApplyImportsInstruction) {
                if (TransformRuntime.getCurrentPrecedence() < 0) {
                    TransformRuntime.raiseNoCurrentTemplateRuleError();
                }
                CompiledStylesheet ss = TransformRuntime.getController().activeCompiledStylesheet();
                if (ss != null) {
                    RecordingXmlSerializer rec = new RecordingXmlSerializer();
                    ss.applyImports(store, contextNode, TransformRuntime.getCurrentMode(), rec);
                    resultItems.add(StringValue.of(rec.recordedText()));
                }
            } else if (inst instanceof EvaluateInstruction evalInst) {
                Sequence res = evaluateDynamicSequence(store, contextNode, evalInst);
                if (res != null && !res.isEmpty()) {
                    SequenceIterator it = res.iterate();
                    while (it.hasNext()) {
                        resultItems.add(it.next());
                    }
                }
            }
        }
    }

    private static boolean modeMatches(String ruleMode, String targetMode) {
        if ("#all".equals(ruleMode)) {
            return true;
        }
        String effectiveRuleMode = (ruleMode == null || ruleMode.isEmpty() || "#default".equals(ruleMode) || "#unnamed".equals(ruleMode)) ? "#default" : ruleMode;
        String effectiveTargetMode = (targetMode == null || targetMode.isEmpty() || "#default".equals(targetMode) || "#unnamed".equals(targetMode)) ? "#default" : targetMode;
        return effectiveRuleMode.equals(effectiveTargetMode);
    }

    private static void evaluateFunctionApplyNode(
            NodeStore store,
            int node,
            String targetMode,
            de.lyca.dagny.compiler.xslt.model.Stylesheet ss,
            List<Item> resultItems
    ) {
        if (node >= 1_000_000_000) {
            Item itm = TransformRuntime.getSyntheticItem(node);
            if (itm instanceof NodeItem ni) {
                store = ni.nodeStore();
                node = ni.nodeId();
            }
        }
        TemplateRule target = null;
        if (ss != null) {
            for (TemplateRule tr : ss.templates()) {
                if (!modeMatches(tr.mode(), targetMode)) {
                    continue;
                }
                if (tr.patternAst() != null && TransformRuntime.matchesPattern(store, node, tr.patternAst())) {
                    if (target == null || tr.importPrecedence() > target.importPrecedence() ||
                            (tr.importPrecedence() == target.importPrecedence() && tr.priority() > target.priority())) {
                        target = tr;
                    }
                }
            }
        }

        if (target != null) {
            TransformRuntime.enterTemplate(target.importPrecedence(), 0, 0, target.asType() != null ? target.asType().toString() : null);
            try {
                evaluateFunctionInstructions(store, node, target.body(), resultItems);
            } finally {
                TransformRuntime.exitTemplate();
            }
        } else {
            String onNoMatch = "text-only-copy";
            if (ss != null && ss.modes() != null) {
                for (de.lyca.dagny.compiler.xslt.model.ModeDeclaration md : ss.modes()) {
                    if (modeMatches(md.name(), targetMode)) {
                        if (md.onNoMatch() != null) {
                            onNoMatch = md.onNoMatch();
                        }
                        break;
                    }
                }
            }

            if ("shallow-copy".equals(onNoMatch)) {
                if (node >= 1_000_000_000) {
                    Item itm = TransformRuntime.getSyntheticItem(node);
                    if (itm != null) {
                        resultItems.add(itm);
                    }
                } else if (store != null) {
                    byte kind = store.getNodeKind(node);
                    if (kind == NodeKind.DOCUMENT) {
                        int ch = store.getFirstChild(node);
                        while (ch != -1) {
                            evaluateFunctionApplyNode(store, ch, targetMode, ss, resultItems);
                            ch = store.getNextSibling(ch);
                        }
                    } else if (kind == NodeKind.ELEMENT) {
                        java.io.StringWriter sw = new java.io.StringWriter();
                        XmlSerializer s = new XmlSerializer(sw);
                        String pfx = store.getPrefix(node);
                        String loc = store.getLocalName(node);
                        s.startElement(pfx != null ? pfx : "", loc);
                        int attr = store.getFirstAttribute(node);
                        while (attr != -1) {
                            s.attribute(store.getLocalName(attr), store.getStringValue(attr));
                            attr = store.getNextAttribute(attr);
                        }
                        List<Item> chItems = new ArrayList<>();
                        int ch = store.getFirstChild(node);
                        while (ch != -1) {
                            evaluateFunctionApplyNode(store, ch, targetMode, ss, chItems);
                            ch = store.getNextSibling(ch);
                        }
                        for (Item it : chItems) {
                            if (it instanceof NodeItem ni) {
                                CopyRuntime.serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), s);
                            } else {
                                s.characters(it.stringValue(), false);
                            }
                        }
                        s.endElement();
                        NodeStore ns;
                        try {
                            ns = DocumentRuntime.loadXmlFragment(TransformRuntime.getController(), sw.toString());
                        } catch (Exception e) {
                            throw new XsltDynamicError("XTDE0000", "Failed to construct XML fragment: " + e.getMessage(), e);
                        }
                        int elem = ns.getFirstChild(ns.getDocumentNode());
                        while (elem != -1 && ns.getNodeKind(elem) != NodeKind.ELEMENT) {
                            elem = ns.getNextSibling(elem);
                        }
                        resultItems.add(NodeItem.of(ns, elem != -1 ? elem : ns.getDocumentNode()));
                    } else {
                        resultItems.add(NodeItem.of(store, node));
                    }
                }
            } else {
                if (node >= 1_000_000_000) {
                    Item itm = TransformRuntime.getSyntheticItem(node);
                    if (itm != null) {
                        resultItems.add(itm);
                    }
                } else if (store != null) {
                    byte kind = store.getNodeKind(node);
                    if (kind == NodeKind.DOCUMENT || kind == NodeKind.ELEMENT) {
                        int ch = store.getFirstChild(node);
                        while (ch != -1) {
                            evaluateFunctionApplyNode(store, ch, targetMode, ss, resultItems);
                            ch = store.getNextSibling(ch);
                        }
                    } else if (kind == 3 /* TEXT */ || kind == 2 /* ATTRIBUTE */) {
                        resultItems.add(NodeItem.of(store, node));
                    }
                }
            }
        }
    }

        private static void serializeInstructionToXml(NodeStore store, int contextNode, XsltInstruction inst, XmlSerializer s) {
        if (inst instanceof LiteralResultElement lre) {
            s.startElement(lre.prefix(), lre.localName(), lre.uri());
            if (lre.uri() != null && !lre.uri().isEmpty()) {
                s.namespace(lre.prefix(), lre.uri());
            }
            else if (lre.prefix() != null && !lre.prefix().isEmpty() && lre.inScopeNamespaces() != null && lre.inScopeNamespaces().containsKey(lre.prefix())) {
                s.namespace(lre.prefix(), lre.inScopeNamespaces().get(lre.prefix()));
            }
            if (lre.inScopeNamespaces() != null && lre.attributes() != null) {
                for (String attrKey : lre.attributes().keySet()) {
                    int colon = attrKey.indexOf(':');
                    if (colon > 0) {
                        String p = attrKey.substring(0, colon);
                        if (!"xml".equals(p) && !"xmlns".equals(p) && lre.inScopeNamespaces().containsKey(p)) {
                            s.namespace(p, lre.inScopeNamespaces().get(p));
                        }
                    }
                }
            }
            if (lre.backwardsCompatible() != null) {
                TransformRuntime.pushBackwardsCompatible(lre.backwardsCompatible());
            }
            try {
                Stylesheet ssLre = getCurrentStylesheet();
                if (lre.useAttributeSets() != null && !lre.useAttributeSets().isEmpty() && ssLre != null) {
                    TransformInstructionHelper.applyAttributeSets(
                            ssLre.attributeSets(),
                            store,
                            contextNode,
                            lre.useAttributeSets().toArray(String[]::new),
                            s,
                            Controller.current()
                    );
                }
                if (lre.attributes() != null) {
                    for (Map.Entry<String, AttributeValueTemplate> attr : lre.attributes().entrySet()) {
                        String val = TransformRuntime.evaluateAvt(store, contextNode, attr.getValue().toPattern());
                        s.attribute(attr.getKey(), val);
                    }
                }
                if (lre.children() != null) {
                    for (XsltInstruction child : lre.children()) {
                        serializeInstructionToXml(store, contextNode, child, s);
                    }
                }
            } finally {
                if (lre.backwardsCompatible() != null) {
                    TransformRuntime.popBackwardsCompatible();
                }
            }
            s.endElement(lre.prefix(), lre.localName());
        } else if (inst instanceof ElementInstruction elem) {
            String qname = TransformRuntime.evaluateAvt(store, contextNode, elem.nameTemplate() != null ? elem.nameTemplate() : elem.nameAvt());
            String nsUri = elem.namespaceAvt() != null ? TransformRuntime.evaluateAvt(store, contextNode, elem.namespaceTemplate() != null ? elem.namespaceTemplate() : elem.namespaceAvt()) : "";
            int colon = qname.indexOf(":");
            String prefix = colon > 0 ? qname.substring(0, colon) : "";
            String local = colon > 0 ? qname.substring(colon + 1) : qname;
            if (nsUri.isEmpty() && !prefix.isEmpty()) {
                if (elem.inScopeNamespaces() != null && elem.inScopeNamespaces().containsKey(prefix)) {
                    nsUri = elem.inScopeNamespaces().get(prefix);
                } else if (getCurrentStylesheet() != null && getCurrentStylesheet().namespaces() != null && getCurrentStylesheet().namespaces().containsKey(prefix)) {
                    nsUri = getCurrentStylesheet().namespaces().get(prefix);
                }
            }
            s.startElement(prefix, local, nsUri);
            if (!nsUri.isEmpty()) {
                s.namespace(prefix, nsUri);
            }
            if (elem.inScopeNamespaces() != null) {
                for (Map.Entry<String, String> nse : elem.inScopeNamespaces().entrySet()) {
                    if (!"xml".equals(nse.getKey()) && !"xmlns".equals(nse.getKey()) && !nse.getKey().equals(prefix)) {
                        s.namespace(nse.getKey(), nse.getValue());
                    }
                }
            }
            Stylesheet ssElem = getCurrentStylesheet();
            if (elem.useAttributeSets() != null && !elem.useAttributeSets().isEmpty() && ssElem != null) {
                TransformInstructionHelper.applyAttributeSets(
                        ssElem.attributeSets(),
                        store,
                        contextNode,
                        elem.useAttributeSets().toArray(String[]::new),
                        s,
                        Controller.current()
                );
            }
            if (elem.children() != null) {
                for (XsltInstruction child : elem.children()) {
                    serializeInstructionToXml(store, contextNode, child, s);
                }
            }
            s.endElement(prefix, local);
        } else if (inst instanceof AttributeInstruction attr) {
            String aname = TransformRuntime.evaluateAvt(store, contextNode, attr.nameTemplate() != null ? attr.nameTemplate() : attr.nameAvt());
            String sep = attr.separator() != null ? TransformRuntime.evaluateAvt(store, contextNode, attr.separatorTemplate() != null ? attr.separatorTemplate() : attr.separator()) : " ";
            String aval = "";
            if (attr.selectAst() != null) {
                aval = TransformRuntime.evaluateString(store, contextNode, attr.selectAst(), sep);
            } else if (attr.children() != null) {
                StringBuilder sb = new StringBuilder();
                List<Item> temp = new ArrayList<>();
                evaluateFunctionInstructions(store, contextNode, attr.children(), temp);
                boolean first = true;
                for (Item itm : temp) {
                    if (itm instanceof de.lyca.dagny.runtime.xdm.FunctionItem) {
                        throw new de.lyca.dagny.runtime.error.XsltTypeError("FOTY0013", "Cannot atomize a function item in attribute: " + itm);
                    }
                    if (!first && sep != null) sb.append(sep);
                    first = false;
                    sb.append(itm.stringValue());
                }
                aval = sb.toString();
            }
            s.attribute(aname, aval);
        } else if (inst instanceof ValueOfInstruction voi) {
            Sequence val;
            if (voi.selectAst() != null) {
                val = XPathEvaluator.eval(voi.selectAst(), store, contextNode, Collections.emptyMap());
            } else {
                val = Sequence.empty();
            }
            if (!val.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                SequenceIterator it = val.iterate();
                boolean first = true;
                while (it.hasNext()) {
                    if (!first) sb.append(' ');
                    sb.append(it.next().stringValue());
                    first = false;
                }
                s.characters(sb.toString(), false);
            }
        } else if (inst instanceof TextInstruction ti) {
            s.characters(ti.text(), false);
        } else if (inst instanceof LiteralText lt) {
            s.characters(lt.text(), false);
        } else if (inst instanceof ForkInstruction fork) {
            if (fork.children() != null) {
                for (XsltInstruction child : fork.children()) {
                    serializeInstructionToXml(store, contextNode, child, s);
                }
            }
        } else if (inst instanceof CopyInstruction copyInst) {
            int targetNode = contextNode;
            NodeStore targetStore = store;
            XPathNode copySelectAst = copyInst.selectAst();
            if (copySelectAst != null) {
                Sequence targetSeq = evalSequence(store, contextNode, copySelectAst);
                if (targetSeq.isEmpty()) {
                    return;
                }
                Item head = targetSeq.head();
                if (head instanceof NodeItem ni) {
                    targetNode = ni.nodeId();
                    targetStore = ni.nodeStore();
                } else {
                    s.characters(head.stringValue(), false);
                    return;
                }
            }
            boolean copyChildren = CopyRuntime.copyStart(targetStore, targetNode, copyInst.copyNamespaces(), s);
            if (copyChildren) {
                if (copyInst.children() != null) {
                    for (XsltInstruction child : copyInst.children()) {
                        serializeInstructionToXml(targetStore, targetNode, child, s);
                    }
                }
                CopyRuntime.copyEnd(targetStore, targetNode, s);
            }
        } else if (inst instanceof SequenceInstruction seq) {
            Sequence val;
            if (seq.selectAst() != null) {
                val = XPathEvaluator.eval(seq.selectAst(), store, contextNode, Collections.emptyMap());
            } else {
                val = Sequence.empty();
            }
            SequenceIterator it = val.iterate();
            while (it.hasNext()) {
                Item item = it.next();
                if (item instanceof NodeItem ni) {
                    CopyRuntime.serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), s);
                } else {
                    s.characters(item.stringValue(), false);
                }
            }
        } else {
            List<Item> temp = new ArrayList<>();
            evaluateFunctionInstructions(store, contextNode, List.of(inst), temp);
            for (Item it : temp) {
                if (it instanceof NodeItem ni) {
                    CopyRuntime.serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), s);
                } else {
                    s.characters(it.stringValue(), false);
                }
            }
        }
    }

    



    private static NodeItem constructDocumentFromInstruction(NodeStore store, int contextNode, DocumentInstruction inst) {
        try {
            java.io.StringWriter sw = new java.io.StringWriter();
            XmlSerializer s = new XmlSerializer(sw);
            if (inst.children() != null) {
                for (XsltInstruction child : inst.children()) {
                    serializeInstructionToXml(store, contextNode, child, s);
                }
            }
            NodeStore ns = DocumentRuntime.loadXmlFragment(TransformRuntime.getController(), sw.toString());
            return NodeItem.of(ns, ns.getDocumentNode());
        } catch (de.lyca.dagny.runtime.error.XsltDynamicError | de.lyca.dagny.runtime.error.XsltTypeError | de.lyca.dagny.runtime.error.XsltStaticError e) {
            throw e;
        } catch (Exception e) {
            return null;
        }
    }

    private static NodeItem constructElementFromInstruction(NodeStore store, int contextNode, XsltInstruction inst) {
        try {
            java.io.StringWriter sw = new java.io.StringWriter();
            XmlSerializer s = new XmlSerializer(sw);
            serializeInstructionToXml(store, contextNode, inst, s);
            NodeStore ns = DocumentRuntime.loadXmlFragment(TransformRuntime.getController(), sw.toString());
            int elem = ns.getFirstChild(ns.getDocumentNode());
            while (elem != -1 && ns.getNodeKind(elem) != NodeKind.ELEMENT) {
                elem = ns.getNextSibling(elem);
            }
            return NodeItem.of(ns, elem != -1 ? elem : ns.getDocumentNode());
        } catch (de.lyca.dagny.runtime.error.XsltDynamicError | de.lyca.dagny.runtime.error.XsltTypeError | de.lyca.dagny.runtime.error.XsltStaticError e) {
            throw e;
        } catch (Exception e) {
            return null;
        }
    }

    public static Sequence evaluateDynamicSequence(NodeStore store, int contextNode, EvaluateInstruction inst) {
        if (inst == null) {
            return null;
        }
        Controller ctrl = TransformRuntime.getController();
        if (ctrl != null && !ctrl.dynamicEvaluationEnabled()) {
            throw new XsltDynamicError("XTDE3175", "Dynamic evaluation of XPath expressions via xsl:evaluate is disabled");
        }

        Map<String, Sequence> targetVars = new HashMap<>();
        if (inst.withParams() != null && !inst.withParams().isEmpty()) {
            for (WithParamInstruction wp : inst.withParams()) {
                Sequence val = Sequence.empty();
                XPathNode wpAst = wp.selectAst();
                if (wpAst != null) {
                    val = XPathEvaluator.eval(wpAst, store, contextNode, Collections.emptyMap());
                } else if (wp.body() != null && !wp.body().isEmpty()) {
                    boolean allText = wp.body().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
                    if (allText) {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction child : wp.body()) {
                            if (child instanceof LiteralText lt) sb.append(lt.text());
                            else if (child instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        val = StringValue.of(sb.toString());
                    } else {
                        List<Item> pItems = new ArrayList<>();
                        evaluateFunctionInstructions(store, contextNode, wp.body(), pItems);
                        val = Sequence.of(pItems.toArray(Item[]::new));
                    }
                }
                if (wp.asType() != null) {
                    val = TypeValidator.validateAndCoerceFunctionParam("with-param " + wp.name(), val, wp.asType());
                }
                targetVars.put(wp.name(), val);
                if (wp.name().startsWith("Q{")) {
                    int close = wp.name().indexOf('}');
                    if (close > 0) {
                        targetVars.put(wp.name().substring(close + 1), val);
                    }
                } else {
                    int colon = wp.name().indexOf(':');
                    if (colon > 0) {
                        targetVars.put(wp.name().substring(colon + 1), val);
                    }
                }
            }
        }
        if (inst.withParamsAst() != null) {
            Sequence wpSeq = XPathEvaluator.eval(inst.withParamsAst(), store, contextNode, Collections.emptyMap());
            if (!wpSeq.isEmpty()) {
                Item head = wpSeq.head();
                if (head instanceof MapItem mapItem) {
                    for (Map.Entry<Item, Sequence> entry : mapItem.asMap().entrySet()) {
                        Item key = entry.getKey();
                        if (!(key instanceof QNameValue qn)) {
                            throw new XsltTypeError("XTTE3165", "Keys in with-params map must be xs:QName, found: " + key.toString());
                        }
                        String paramName = qn.localName();
                        if (qn.prefix() != null && !qn.prefix().isEmpty()) {
                            paramName = qn.prefix() + ":" + paramName;
                        }
                        if (qn.namespaceUri() != null && !qn.namespaceUri().isEmpty()) {
                            targetVars.put("Q{" + qn.namespaceUri() + "}" + qn.localName(), entry.getValue());
                        }
                        targetVars.put(paramName, entry.getValue());
                        targetVars.put(qn.localName(), entry.getValue());
                    }
                } else {
                    throw new XsltTypeError("XTTE3165", "with-params must evaluate to a map");
                }
            }
        }

        Item targetContextItem = null;
        boolean isFocusAbsent = false;
        if (inst.contextItemAst() != null) {
            Sequence ciSeq = XPathEvaluator.eval(inst.contextItemAst(), store, contextNode, Collections.emptyMap());
            if (ciSeq.isEmpty()) {
                isFocusAbsent = true;
            } else if (ciSeq.size() > 1) {
                throw new XsltTypeError("XTTE3210", "context-item expression evaluated to sequence of length > 1: " + ciSeq.size());
            } else {
                targetContextItem = ciSeq.head();
            }
        } else {
            isFocusAbsent = true;
        }

        Map<String, String> dynamicNamespaces = new HashMap<>(inst.staticNamespaces());
        if (inst.namespaceContextAst() != null) {
            Sequence ncSeq = XPathEvaluator.eval(inst.namespaceContextAst(), store, contextNode, Collections.emptyMap());
            if (ncSeq.size() != 1 || !(ncSeq.head() instanceof NodeItem ni && ni.nodeStore().getNodeKind(ni.nodeId()) == NodeKind.ELEMENT)) {
                throw new XsltTypeError("XTTE3170", "namespace-context must evaluate to a single element node");
            }
            NodeItem elemNode = (NodeItem) ncSeq.head();
            Map<String, String> inScope = elemNode.nodeStore().getInScopeNamespaces(elemNode.nodeId());
            dynamicNamespaces.putAll(inScope);
        }

        String baseUri = inst.baseUriAvt() != null ? TransformRuntime.evaluateAvt(store, contextNode, inst.baseUriAvt()) : null;
        boolean isSchemaAware = false;
        if (inst.schemaAwareAvt() != null) {
            String saVal = TransformRuntime.evaluateAvt(store, contextNode, inst.schemaAwareAvt()).trim();
            if ("yes".equals(saVal) || "true".equals(saVal) || "1".equals(saVal)) {
                isSchemaAware = true;
            } else if ("no".equals(saVal) || "false".equals(saVal) || "0".equals(saVal)) {
                isSchemaAware = false;
            } else {
                throw new XsltDynamicError("XTDE0030", "Invalid effective value for schema-aware attribute on xsl:evaluate: " + saVal);
            }
        }

        String dynamicQuery = null;
        if (inst.xpathAst() != null) {
            Sequence qSeq = XPathEvaluator.eval(inst.xpathAst(), store, contextNode, Collections.emptyMap());
            if (!qSeq.isEmpty()) {
                dynamicQuery = qSeq.head().stringValue();
            }
        } else if (inst.xpath() != null) {
            dynamicQuery = inst.xpath();
        }

        if (dynamicQuery == null) {
            return null;
        }

        XPathNode dynamicAst;
        try {
            String defaultElemNs = inst.xpathDefaultNamespace();
            if (inst.namespaceContextAst() != null && dynamicNamespaces.containsKey("")) {
                defaultElemNs = dynamicNamespaces.get("");
            }
            dynamicAst = XPathParser.parse(dynamicQuery, defaultElemNs, dynamicNamespaces);
        } catch (Exception e) {
            throw new XsltDynamicError("XTDE3160", "Syntax error in dynamic XPath expression [" + dynamicQuery + "]: " + e.getMessage(), e);
        }

        int targetNodeId = (targetContextItem instanceof NodeItem ni) ? ni.nodeId() : NodeStore.NULL_NODE;
        NodeStore targetStore = (targetContextItem instanceof NodeItem ni) ? ni.nodeStore() : store;

        XPathEvaluator.DynamicContext dynCtx = new XPathEvaluator.DynamicContext(
                targetStore,
                targetNodeId,
                1, 1,
                targetVars,
                targetContextItem,
                targetNodeId,
                targetContextItem,
                false,
                isFocusAbsent,
                true,
                baseUri,
                isSchemaAware,
                inst.defaultCollation()
        );

        boolean prevDyn = ctrl != null && ctrl.dynamicEvaluation();
        if (ctrl != null) {
            ctrl.setDynamicEvaluation(true);
        }
        Sequence result;
        try {
            result = XPathEvaluator.eval(dynamicAst, dynCtx);
        } finally {
            if (ctrl != null) {
                ctrl.setDynamicEvaluation(prevDyn);
            }
        }

        if (inst.asType() != null) {
            result = TypeValidator.validateAndCoerceFunctionReturn("xsl:evaluate as", result, inst.asType());
        }
        return result;
    }

    public static void evaluateDynamic(NodeStore store, int contextNode, EvaluateInstruction inst, XmlSerializer serializer) {
        Sequence result = evaluateDynamicSequence(store, contextNode, inst);
        if (result == null) {
            return;
        }

        if (serializer instanceof CaptureSerializer cs && cs.getElementDepth() == 0) {
            cs.setCapturedSequence(result);
        }

        TransformRuntime.recordTemplateItems(result);

        if (result != null && !result.isEmpty()) {
            SequenceIterator it = result.iterate();
            boolean first = true;
            while (it.hasNext()) {
                Item item = it.next();
                if (item instanceof NodeItem ni) {
                    CopyRuntime.serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), serializer);
                } else if (item instanceof de.lyca.dagny.runtime.xdm.FunctionItem) {
                    // Function items cannot be serialized as characters
                } else {
                    if (!first && result.size() > 1) {
                        serializer.characters(" ", false);
                    }
                    serializer.characters(item.stringValue(), false);
                }
                first = false;
            }
        }
    }

    public static String evaluateAvt(NodeStore store, int contextNode, String avtPattern) {
        if (avtPattern == null || !avtPattern.contains("{")) {
            return avtPattern != null ? avtPattern : "";
        }
        if (avtPattern.startsWith("{@") && avtPattern.endsWith("}") && avtPattern.indexOf('{', 1) == -1 && !avtPattern.contains("$")) {
            String attrName = avtPattern.substring(2, avtPattern.length() - 1);
            for (int a = store.getFirstAttribute(contextNode); a != -1; a = store.getNextAttribute(a)) {
                int code = store.getNameCode(a);
                if (code != -1 && store.getNamePool().getLocalName(code).equals(attrName)) {
                    return store.getRawValue(a).toString();
                }
            }
            return "";
        }
        return evaluateAvt(store, contextNode, AttributeValueTemplate.parse(avtPattern));
    }

    public static String evaluateAvt(NodeStore store, int contextNode, AttributeValueTemplate avt) {
        if (avt == null || avt.parts().isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (var part : avt.parts()) {
            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                sb.append(lit.text());
            } else if (part instanceof AttributeValueTemplate.ExpressionPart exp) {
                if (exp.ast() == null) {
                    continue;
                }
                Controller ctrl = Controller.current();
                int curPos = ctrl != null ? ctrl.currentPosition() : 0;
                int curSz = ctrl != null ? ctrl.currentSize() : 0;
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(ctrl, store, contextNode, curPos > 0 ? curPos : 1, curSz > 0 ? curSz : 1, Collections.emptyMap());
                Sequence res = XPathEvaluator.eval(exp.ast(), ctx);
                if (!res.isEmpty()) {
                    List<Item> merged = new ArrayList<>(res.size());
                    StringBuilder pendingText = null;
                    var rawIt = res.iterate();
                    while (rawIt.hasNext()) {
                        Item itm = rawIt.next();
                        if (itm instanceof XdmNode xn && xn.nodeKind() == NodeKind.TEXT) {
                            String s = xn.stringValue();
                            if (s != null && !s.isEmpty()) {
                                if (pendingText == null) pendingText = new StringBuilder(s);
                                else pendingText.append(s);
                            }
                        } else {
                            if (pendingText != null) {
                                merged.add(StringValue.of(pendingText.toString()));
                                pendingText = null;
                            }
                            merged.add(itm);
                        }
                    }
                    if (pendingText != null) {
                        merged.add(StringValue.of(pendingText.toString()));
                    }
                    res = Sequence.of(merged.toArray(Item[]::new));
                }
                res = XdmCoercion.atomize(res);
                if (ctrl != null && ctrl.isBackwardsCompatible()) {
                    if (!res.isEmpty()) {
                        sb.append(res.head().stringValue());
                    }
                } else {
                    var it = res.iterate();
                    boolean first = true;
                    while (it.hasNext()) {
                        if (!first) sb.append(' ');
                        sb.append(it.next().stringValue());
                        first = false;
                    }
                }
            }
        }
        return sb.toString();
    }

    public static String evaluateAvtObject(NodeStore store, int contextNode, Object avt) {
        if (avt instanceof AttributeValueTemplate avtObj) {
            return evaluateAvt(store, contextNode, avtObj);
        } else if (avt instanceof String s) {
            return evaluateAvt(store, contextNode, s);
        }
        return avt != null ? avt.toString() : "";
    }

    public static String evaluateAvtItem(Item item, Object avt) {
        return evaluateAvtItem(Controller.current(), item, avt);
    }

    public static String evaluateAvtItem(Controller controller, Item item, Object avt) {
        if (avt == null) return "";
        if (avt instanceof String s && !s.contains("{")) return s;
        if (item instanceof NodeItem ni) {
            return evaluateAvtObject(ni.nodeStore(), ni.nodeId(), avt);
        }
        if (item instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni && avt instanceof String s) {
            if (s.startsWith("{@") && s.endsWith("}")) {
                String attrName = s.substring(2, s.length() - 1);
                String val = sni.getAttributeValue(attrName);
                return val != null ? val : "";
            }
        }
        AttributeValueTemplate avtObj = (avt instanceof AttributeValueTemplate a) ? a : AttributeValueTemplate.parse(avt.toString());
        if (avtObj == null || avtObj.parts().isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (var part : avtObj.parts()) {
            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                sb.append(lit.text());
            } else if (part instanceof AttributeValueTemplate.ExpressionPart exp) {
                if (exp.ast() == null) {
                    continue;
                }
                Controller ctrl = controller != null ? controller : Controller.current();
                int curPos = ctrl != null ? ctrl.currentPosition() : 0;
                int curSz = ctrl != null ? ctrl.currentSize() : 0;
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(ctrl, item, curPos > 0 ? curPos : 1, curSz > 0 ? curSz : 1, Collections.emptyMap());
                Sequence res = XPathEvaluator.eval(exp.ast(), ctx);
                if (!res.isEmpty()) {
                    List<Item> merged = new ArrayList<>(res.size());
                    StringBuilder pendingText = null;
                    var rawIt = res.iterate();
                    while (rawIt.hasNext()) {
                        Item itm = rawIt.next();
                        if (itm instanceof XdmNode xn && xn.nodeKind() == NodeKind.TEXT) {
                            String s = xn.stringValue();
                            if (s != null && !s.isEmpty()) {
                                if (pendingText == null) pendingText = new StringBuilder(s);
                                else pendingText.append(s);
                            }
                        } else {
                            if (pendingText != null) {
                                merged.add(StringValue.of(pendingText.toString()));
                                pendingText = null;
                            }
                            merged.add(itm);
                        }
                    }
                    if (pendingText != null) {
                        merged.add(StringValue.of(pendingText.toString()));
                    }
                    res = Sequence.of(merged.toArray(Item[]::new));
                }
                res = XdmCoercion.atomize(res);
                if (ctrl != null && ctrl.isBackwardsCompatible()) {
                    if (!res.isEmpty()) {
                        sb.append(res.head().stringValue());
                    }
                } else {
                    var it = res.iterate();
                    boolean first = true;
                    while (it.hasNext()) {
                        if (!first) sb.append(' ');
                        sb.append(it.next().stringValue());
                        first = false;
                    }
                }
            }
        }
        return sb.toString();
    }

    private static String evalAvtOpt(NodeStore store, int contextNode, String avtPattern) {
        if (avtPattern == null) return null;
        return evaluateAvt(store, contextNode, avtPattern);
    }

    public static Map<String, String> resolveMergedCharMaps(Map<String, String> baseMaps, String useCharacterMaps, de.lyca.dagny.compiler.xslt.model.Stylesheet stylesheet) {
        if (useCharacterMaps == null || useCharacterMaps.isBlank() || stylesheet == null) {
            return baseMaps;
        }
        Map<String, String> extra = stylesheet.resolveCharacterMaps(Arrays.asList(useCharacterMaps.trim().split("\s+")));
        if (extra == null || extra.isEmpty()) {
            return baseMaps;
        }
        Map<String, String> merged = new HashMap<>(baseMaps != null ? baseMaps : Map.of());
        merged.putAll(extra);
        return merged;
    }


    public static void bindVariable(NodeStore store, int contextNode, String name, XPathNode ast, String asTypeStr) {
        Controller ctrl = TransformRuntime.getController();
        boolean isGlobal = ctrl.currentFrame() == ctrl.globalFrame();
        if (isGlobal && ctrl.globalFrame().getVariable(name) != null) {
            return;
        }
        if (isGlobal) {
            TransformRuntime.startEvaluatingVariable(name);
            TransformRuntime.enterTemplateRuleAbsent();
        }
        Sequence val;
        try {
            val = (ast != null)
                    ? evalSequence(store, contextNode, ast)
                    : (asTypeStr != null ? Sequence.empty() : StringValue.EMPTY);
            val = TypeValidator.validateAndCoerce(name, val, asTypeStr, "XTTE0570");
        } catch (XsltDynamicError e) {
            ctrl.bindVariable(name, new TransformRuntime.ErrorSequence(name, e));
            return;
        } finally {
            if (isGlobal) {
                TransformRuntime.exitTemplateRuleAbsent();
                TransformRuntime.finishEvaluatingVariable(name);
            }
        }
        ctrl.bindVariable(name, val);
    }

    public static void bindVariableValue(String name, Sequence val, String asTypeStr) {
        if (asTypeStr != null) {
            val = TypeValidator.validateAndCoerce(name, val, asTypeStr, "XTTE0570");
        }
        TransformRuntime.getController().bindVariable(name, val);
    }

    public static void bindVariableLiteral(String name, String text, String asTypeStr) {
        Sequence val = text != null ? StringValue.of(text) : StringValue.EMPTY;
        if (asTypeStr != null) {
            val = TypeValidator.validateAndCoerce(name, val, asTypeStr, "XTTE0570");
        }
        TransformRuntime.getController().bindVariable(name, val);
    }

    public static boolean evalEffectiveBooleanValue(NodeStore store, int contextNode, XPathNode ast) {
        if (ast == null) return false;
        return XdmCoercion.effectiveBooleanValue(evalSequence(store, contextNode, ast));
    }

    public static int[] sortNodes(NodeStore store, int contextNode, int[] nodes,
                                  XPathNode[] selectAsts, String[] orders, String[] dataTypes,
                                  String[] langs, String[] caseOrders, String[] collations,
                                  String defaultCollation) {
        return TransformRuntime.sortNodes(store, contextNode, nodes, selectAsts, orders, dataTypes, langs, caseOrders, collations, defaultCollation);
    }

    public static GroupExecutionState prepareForEachGroup(NodeStore store, int contextNode, XPathNode selectAst,
                                                         XPathNode groupByAst, XPathNode groupAdjacentAst,
                                                         XPathNode groupStartingWithAst, XPathNode groupEndingWithAst,
                                                         String collationUri, String defaultCollation,
                                                         boolean composite,
                                                         XPathNode[] sortSelectAsts, String[] sortOrders, String[] sortDataTypes) {
        return GroupingRuntime.prepareForEachGroup(TransformRuntime.getController(), store, contextNode, selectAst, groupByAst, groupAdjacentAst, groupStartingWithAst, groupEndingWithAst, collationUri, defaultCollation, composite, sortSelectAsts, sortOrders, sortDataTypes);
    }

    public static void executeNumber(XmlSerializer serializer, NodeStore store, int contextNode,
                                     XPathNode valueAst, XPathNode selectAst, String level,
                                     XPathNode countAst, XPathNode fromAst,
                                     Object formatAvt, Object langAvt, Object letterValueAvt,
                                     Object ordinalAvt, Object startAtAvt,
                                     Object groupingSeparatorAvt, Object groupingSizeAvt,
                                     boolean backwardsCompatible) {
        FormatRuntime.executeNumber(serializer, store, contextNode, valueAst, selectAst, level,
                countAst, fromAst, formatAvt, langAvt, letterValueAvt, ordinalAvt, startAtAvt,
                groupingSeparatorAvt, groupingSizeAvt, backwardsCompatible);
    }

    public static void executeNumber(XmlSerializer serializer, NodeStore store, int contextNode,
                                     XPathNode valueAst, XPathNode selectAst, String level,
                                     XPathNode countAst, XPathNode fromAst,
                                     String formatAvt, String langAvt, String letterValueAvt,
                                     String ordinalAvt, String startAtAvt,
                                     String groupingSeparatorAvt, String groupingSizeAvt,
                                     boolean backwardsCompatible) {
        executeNumber(serializer, store, contextNode, valueAst, selectAst, level,
                countAst, fromAst, (Object) formatAvt, (Object) langAvt, (Object) letterValueAvt,
                (Object) ordinalAvt, (Object) startAtAvt, (Object) groupingSeparatorAvt,
                (Object) groupingSizeAvt, backwardsCompatible);
    }

    public static void executeAnalyzeString(
            NodeStore store,
            int contextNode,
            XPathNode selectAst,
            String regexAvt,
            String flagsAvt,
            List<XsltInstruction> matching,
            List<XsltInstruction> nonMatching,
            XmlSerializer serializer,
            List<Item> resultItems
    ) {
        List<AnalyzeStringSegment> segments = GroupingRuntime.prepareAnalyzeStringSegments(TransformRuntime.getController(), store, contextNode, selectAst, regexAvt, flagsAvt);
        int totalSegments = segments.size();
        for (int i = 0; i < totalSegments; i++) {
            AnalyzeStringSegment seg = segments.get(i);
            TransformRuntime.pushIteration(i + 1, totalSegments);
            TransformRuntime.pushScope();
            TransformRuntime.pushRegexGroups(seg.groups());
            try {
                List<XsltInstruction> branch = seg.isMatch() ? matching : nonMatching;
                if (branch != null && !branch.isEmpty()) {
                    if (resultItems != null) {
                        evaluateFunctionInstructions(store, seg.synthId(), branch, resultItems);
                    }
                }
            } finally {
                TransformRuntime.popRegexGroups();
                TransformRuntime.popScope();
                TransformRuntime.popIteration();
            }
        }
    }

}
