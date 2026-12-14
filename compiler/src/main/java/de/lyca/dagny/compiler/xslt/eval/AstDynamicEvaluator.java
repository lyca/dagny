// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xslt.model.EvaluateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.CopyRuntime;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.transform.TransientNodeRegistry;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Evaluates {@code xsl:evaluate} dynamic XPath instructions.
 */
public final class AstDynamicEvaluator {

    private AstDynamicEvaluator() {}

    public static Sequence evaluateDynamicSequence(NodeStore store, int contextNode, EvaluateInstruction inst) {
        if (inst == null) {
            return null;
        }
        Controller ctrl = TransformRuntime.getController();
        if (ctrl != null && !ctrl.dynamicEvaluationEnabled()) {
            throw new DynamicError("XTDE3175", "Dynamic evaluation of XPath expressions via xsl:evaluate is disabled");
        }

        Map<String, Sequence> targetVars = new HashMap<>();
        if (inst.withParams() != null && !inst.withParams().isEmpty()) {
            for (WithParamInstruction wp : inst.withParams()) {
                Sequence val = Sequence.empty();
                XPathNode wpAst = wp.selectAst();
                if (wpAst != null) {
                    val = XPathEvaluator.eval(wpAst, store, contextNode, Collections.emptyMap());
                } else if (wp.body() != null && !wp.body().isEmpty()) {
                    boolean allText = wp.asType() == null && wp.body().stream().allMatch(c -> c instanceof LiteralText || (c instanceof TextInstruction ti && (ti.avt() == null || !ti.avt().hasExpressions())));
                    if (allText) {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction child : wp.body()) {
                            if (child instanceof LiteralText lt) sb.append(lt.text());
                            else if (child instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        val = StringValue.of(sb.toString());
                    } else {
                        CompiledStylesheet compiled = ctrl != null ? ctrl.activeCompiledStylesheet() : null;
                        if (compiled == null) {
                            compiled = TransformRuntime.getActiveStylesheet();
                        }
                        int bodyIdx = compiled != null ? compiled.compiledBodyIndex(wp) : -1;
                        if (bodyIdx >= 0) {
                            val = compiled.invokeCompiledBody(bodyIdx, ctrl, store, contextNode);
                        }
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
                            throw new TypeError("XTTE3165", "Keys in with-params map must be xs:QName, found: " + key.toString());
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
                    throw new TypeError("XTTE3165", "with-params must evaluate to a map");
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
                throw new TypeError("XTTE3210", "context-item expression evaluated to sequence of length > 1: " + ciSeq.size());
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
                throw new TypeError("XTTE3170", "namespace-context must evaluate to a single element node");
            }
            NodeItem elemNode = (NodeItem) ncSeq.head();
            Map<String, String> inScope = elemNode.nodeStore().getInScopeNamespaces(elemNode.nodeId());
            dynamicNamespaces.putAll(inScope);
        }

        Object baseUriTarget = inst.baseUriTemplate() != null ? inst.baseUriTemplate() : inst.baseUriAvt();
        String baseUri = baseUriTarget != null ? evaluateEvaluateAvt(ctrl, store, contextNode, baseUriTarget) : null;
        boolean isSchemaAware = false;
        Object schemaAwareTarget = inst.schemaAwareTemplate() != null ? inst.schemaAwareTemplate() : inst.schemaAwareAvt();
        if (schemaAwareTarget != null) {
            String saVal = evaluateEvaluateAvt(ctrl, store, contextNode, schemaAwareTarget).trim();
            if ("yes".equals(saVal) || "true".equals(saVal) || "1".equals(saVal)) {
                isSchemaAware = true;
            } else if ("no".equals(saVal) || "false".equals(saVal) || "0".equals(saVal)) {
                isSchemaAware = false;
            } else {
                throw new DynamicError("XTDE0030", "Invalid effective value for schema-aware attribute on xsl:evaluate: " + saVal);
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
            throw new DynamicError("XTDE3160", "Syntax error in dynamic XPath expression [" + dynamicQuery + "]: " + e.getMessage(), e);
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
        ).withInScopeNamespaces(dynamicNamespaces);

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

    private static String evaluateEvaluateAvt(Controller ctrl, NodeStore store, int contextNode, Object avt) {
        if (avt == null) return "";
        if (avt instanceof String s && !s.contains("{")) return s;
        if (ctrl != null && TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item item = ctrl.getSyntheticItem(contextNode);
            if (item != null) return AstAvtEvaluator.evaluateAvtItem(ctrl, item, avt);
        }
        if (ctrl != null && contextNode == NodeStore.NULL_NODE && ctrl.currentIterationItem() != null) {
            return AstAvtEvaluator.evaluateAvtItem(ctrl, ctrl.currentIterationItem(), avt);
        }
        if (ctrl != null && (store == null || contextNode < 0) && ctrl.hasStreamContext()) {
            Item sni = ctrl.currentStreamedNode();
            if (sni != null) return AstAvtEvaluator.evaluateAvtItem(ctrl, sni, avt);
        }
        return AstAvtEvaluator.evaluateAvtObject(store, contextNode, avt);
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
                } else if (item instanceof FunctionItem) {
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
}
