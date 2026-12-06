// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.RecordingXmlSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.SequenceTypeParser;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Helper class handling dynamic XSLT instructions (dynamic attributes, comments,
 * processing instructions, assertions, maps) to keep TransformRuntime modular and concise.
 */
public final class TransformInstructionHelper {

    private TransformInstructionHelper() {}

    static void attributeDynamic(XmlSerializer serializer, NodeStore store, int contextNode,
                                 String className, int attrId, Object nameAvt,
                                 Object namespaceAvt, String value) {
        String name = TransformRuntime.evaluateAvt(store, contextNode, nameAvt).trim();
        String uri = namespaceAvt != null ? TransformRuntime.evaluateAvt(store, contextNode, namespaceAvt).trim() : null;
        attributeDynamicResolved(serializer, store, contextNode, className, attrId, name, uri, value);
    }

    static void attributeDynamicResolved(XmlSerializer serializer, NodeStore store, int contextNode,
                                         String className, int attrId, String rawName,
                                         String rawNamespaceUri, String value) {
        String name = rawName != null ? rawName.trim() : "";
        if (!TransformRuntime.isValidQName(name)) {
            throw new XsltDynamicError("XTDE0850", "The evaluated name of xsl:attribute is not a valid QName: '" + name + "'");
        }
        if ("xmlns".equals(name) || (name.startsWith("xmlns:") && (rawNamespaceUri == null || rawNamespaceUri.trim().isEmpty()))) {
            throw new XsltDynamicError("XTDE0855", "Attribute name cannot be 'xmlns' or start with 'xmlns:'");
        }

        String prefix = "";
        String local = name;
        int colon = name.indexOf(":");
        if (colon > 0) {
            prefix = name.substring(0, colon);
            local = name.substring(colon + 1);
        }

        Map<String, String> inScopeNs = null;
        Controller ctrl = TransformRuntime.getController();
        if (ctrl != null && ctrl.getExecutable() != null) {
            inScopeNs = ctrl.getExecutable().getAttributeContext(attrId);
        }
        if (inScopeNs == null) inScopeNs = Map.of();

        String uri = null;
        if (rawNamespaceUri != null) {
            uri = rawNamespaceUri.trim();
            if ("http://www.w3.org/2000/xmlns/".equals(uri)) {
                throw new XsltDynamicError("XTDE0865", "Attribute namespace URI cannot be 'http://www.w3.org/2000/xmlns/'");
            }
            if ("xml".equals(prefix) && !"http://www.w3.org/XML/1998/namespace".equals(uri)) {
                throw new XsltDynamicError("XTDE0850", "Prefix 'xml' must be bound to XML namespace");
            }
            if ("http://www.w3.org/XML/1998/namespace".equals(uri) && prefix.isEmpty()) {
                prefix = "xml";
            }
            if ("xmlns".equals(prefix)) {
                prefix = "";
            }
            if (uri.isEmpty() && !prefix.isEmpty()) {
                prefix = "";
            }
            if (!uri.isEmpty() && prefix.isEmpty()) {
                for (var e : inScopeNs.entrySet()) {
                    if (uri.equals(e.getValue()) && !e.getKey().isEmpty() && !"xmlns".equals(e.getKey())) {
                        prefix = e.getKey();
                        break;
                    }
                }
                if (prefix.isEmpty()) {
                    prefix = "ns" + Math.abs(uri.hashCode() % 1000);
                }
            }
        } else {
            if (!prefix.isEmpty()) {
                if ("xml".equals(prefix)) {
                    uri = "http://www.w3.org/XML/1998/namespace";
                } else {
                    uri = inScopeNs.get(prefix);
                    if (uri == null) {
                        throw new XsltDynamicError("XTDE0860", "Undeclared prefix in xsl:attribute name: " + prefix);
                    }
                }
            }
        }

        if (serializer instanceof CaptureSerializer cs && !cs.isInsideTag()) {
            if (cs.isInsideElement()) {
                throw new XsltDynamicError("XTDE0410", "Cannot write attribute outside of start tag or after child nodes have been written");
            }
            if (!cs.hasAsType()) {
                cs.validateCanWriteAttributeOrNamespace("attribute");
            }
            NamePool pool = store != null ? store.getNamePool() : NamePool.getDefault();
            int code = pool.allocate(prefix, uri != null ? uri : "", local);
            FlatNodeStore attrStore = FlatNodeStore.singleRootNode(pool, NodeKind.ATTRIBUTE, code, value);
            cs.recordItem(NodeItem.of(attrStore, 0));
            return;
        }

        if (TransformRuntime.isTemplateReturningSequence() && !(serializer instanceof CaptureSerializer) && !(serializer instanceof de.lyca.dagny.runtime.serializer.RecordingXmlSerializer)) {
            try {
                NamePool pool = store != null ? store.getNamePool() : NamePool.getDefault();
                int code = pool.allocate(prefix, uri != null ? uri : "", local);
                FlatNodeStore attrStore = FlatNodeStore.singleRootNode(pool, NodeKind.ATTRIBUTE, code, value);
                TransformRuntime.recordTemplateItem(NodeItem.of(attrStore, 0));
                return;
            } catch (Exception ignored) {
            }
        }

        if (serializer != null && (!TransformRuntime.isTemplateReturningSequence() || serializer instanceof CaptureSerializer || serializer instanceof de.lyca.dagny.runtime.serializer.RecordingXmlSerializer)) {
            if (uri != null && !uri.isEmpty() && !prefix.isEmpty()) {
                String existingUri = serializer.getInScopeUri(prefix);
                if (existingUri != null && !existingUri.equals(uri)) {
                    prefix = serializer.generateInventedPrefix(prefix);
                }
                serializer.namespace(prefix, uri);
            }
            serializer.attribute(prefix.isEmpty() ? local : prefix + ":" + local, value != null ? value : "");
        }
    }

    static void comment(XmlSerializer serializer, NodeStore store, int contextNode,
                        String staticText, Object selectAst) {
        String text;
        if (selectAst != null) {
            text = TransformRuntime.evaluateString(store, contextNode, selectAst);
        } else {
            text = staticText != null ? staticText : "";
        }

        if (text.contains("--")) {
            while (text.contains("--")) {
                text = text.replace("--", "- -");
            }
        }
        if (text.endsWith("-")) {
            text = text + " ";
        }

        try {
            NamePool pool = store != null ? store.getNamePool() : NamePool.getDefault();
            FlatNodeStore commentStore = FlatNodeStore.singleRootNode(pool, NodeKind.COMMENT, NamePool.NULL_NAME, text);
            TransformRuntime.recordTemplateItem(NodeItem.of(commentStore, 0));
        } catch (Exception ignored) {
        }

        if (serializer != null && (!TransformRuntime.isTemplateReturningSequence() || serializer instanceof CaptureSerializer || serializer instanceof de.lyca.dagny.runtime.serializer.RecordingXmlSerializer)) {
            serializer.comment(text);
        }
    }

    static void processingInstruction(XmlSerializer serializer, NodeStore store, int contextNode,
                                      Object nameAvt, String staticData, Object selectAst) {
        String target = TransformRuntime.evaluateAvt(store, contextNode, nameAvt).trim();
        processingInstructionResolved(serializer, store, contextNode, target, staticData, selectAst);
    }

    static void processingInstructionResolved(XmlSerializer serializer, NodeStore store, int contextNode,
                                              String rawTarget, String staticData, Object selectAst) {
        String target = rawTarget != null ? rawTarget.trim() : "";
        if (!TransformRuntime.isValidNCName(target) || "xml".equalsIgnoreCase(target)) {
            throw new XsltDynamicError("XTDE0890", "Invalid processing instruction target: '" + target + "'");
        }

        String data;
        if (selectAst != null) {
            data = TransformRuntime.evaluateString(store, contextNode, selectAst);
        } else {
            data = staticData != null ? staticData : "";
        }

        while (data.contains("?>")) {
            data = data.replace("?>", "? >");
        }

        if (!data.isEmpty() && Character.isWhitespace(data.charAt(0))) {
            data = data.stripLeading();
        }

        if (serializer != null && (!TransformRuntime.isTemplateReturningSequence() || serializer instanceof CaptureSerializer || serializer instanceof de.lyca.dagny.runtime.serializer.RecordingXmlSerializer)) {
            serializer.processingInstruction(target, data);
        }
    }

    static void executeAssert(NodeStore store, int contextNode, Object testAst,
                              Object errorCodeAvt, String staticMsg, Object selectAst) {
        if (!TransformRuntime.getController().assertionsEnabled()) {
            return;
        }
        boolean passed = TransformRuntime.test(store, contextNode, testAst);
        if (!passed) {
            String code = "XTMM9001";
            if (errorCodeAvt != null) {
                String evalCode = TransformRuntime.evaluateAvt(store, contextNode, errorCodeAvt);
                if (!evalCode.isBlank()) {
                    code = evalCode;
                }
            }
            String message = "Assertion failed";
            if (selectAst != null) {
                try {
                    message = TransformRuntime.evaluateString(store, contextNode, selectAst);
                } catch (Exception ignored) {
                    message = "Assertion failed";
                }
            } else if (staticMsg != null && !staticMsg.isBlank()) {
                message = staticMsg;
            }
            throw new XsltDynamicError(code, message);
        }
    }

    public static void validateRequiredGlobalParam(Controller ctrl, String name) {
        validateRequiredGlobalParam(ctrl, name, "3.0");
    }

    public static void validateRequiredGlobalParam(Controller ctrl, String name, String version) {
        if (ctrl == null) return;
        Sequence s = ctrl.globalFrame().getVariable(name);
        if (s == null) {
            String errCode = "XTDE0700";
            if (version != null && ("1.0".equals(version) || "2.0".equals(version))) {
                errCode = "XTDE0050";
            }
            throw new XsltDynamicError(errCode, "No value was supplied for required global parameter: " + name);
        }
    }

    public static void applyAttributeSets(List<? extends AttributeSetDefinition> allSets, NodeStore store, int contextNode, String[] setNames, XmlSerializer serializer, Controller ctrl) {
        if (setNames == null || setNames.length == 0 || allSets == null || allSets.isEmpty()) return;
        for (String setName : setNames) {
            if (setName != null && !setName.isBlank()) {
                applyAttributeSetRecursive(allSets, setName.trim(), store, contextNode, serializer, ctrl, new HashSet<>());
            }
        }
    }

    private static boolean attributeSetNameMatches(String defName, String requestedName) {
        if (defName == null || requestedName == null) return false;
        if (defName.equals(requestedName)) return true;
        if (defName.startsWith("##pkg_") != requestedName.startsWith("##pkg_")) return false;
        String defLocal = defName.contains("}") ? defName.substring(defName.indexOf('}') + 1) : (defName.contains(":") ? defName.substring(defName.indexOf(':') + 1) : defName);
        String reqLocal = requestedName.contains("}") ? requestedName.substring(requestedName.indexOf('}') + 1) : (requestedName.contains(":") ? requestedName.substring(requestedName.indexOf(':') + 1) : requestedName);
        return defLocal.equals(reqLocal);
    }

    private static void applyAttributeSetRecursive(List<? extends AttributeSetDefinition> allSets, String setName, NodeStore store, int contextNode, XmlSerializer serializer, Controller ctrl, Set<String> activeSets) {
        List<AttributeSetDefinition> matching = new ArrayList<>();
        for (AttributeSetDefinition def : allSets) {
            if (attributeSetNameMatches(def.name(), setName)) {
                matching.add(def);
            }
        }
        if (matching.isEmpty()) return;
        matching.sort(Comparator.comparingInt(AttributeSetDefinition::importPrecedence));
        String activeKey = matching.get(0).name();
        if (!activeSets.add(activeKey)) {
            throw new XsltDynamicError("XTDE0640", "Circular reference in xsl:attribute-set: " + setName);
        }
        try {
            for (AttributeSetDefinition def : matching) {
                if ("abstract".equals(def.visibility())) {
                    throw new XsltDynamicError("XTDE3052", "Cannot evaluate abstract attribute-set: " + setName);
                }
                if (def.useAttributeSets() != null) {
                    for (String used : def.useAttributeSets()) {
                        applyAttributeSetRecursive(allSets, used, store, contextNode, serializer, ctrl, activeSets);
                    }
                }
                def.apply(store, contextNode, serializer, ctrl);
            }
        } finally {
            activeSets.remove(activeKey);
        }
    }

    static void startElementDynamic(XmlSerializer serializer, NodeStore store, int contextNode,
                                    String className, int elementId, Object nameAvt, Object namespaceAvt) {
        String name = TransformRuntime.evaluateAvt(store, contextNode, nameAvt).trim();
        if (!TransformRuntime.isValidQName(name)) {
            throw new XsltDynamicError("XTDE0820", "The evaluated name of xsl:element is not a valid QName: '" + name + "'");
        }
        if (name.startsWith("xmlns:")) {
            throw new XsltDynamicError("XTDE0830", "The name of xsl:element cannot start with 'xmlns:'");
        }

        String prefix = "";
        String local = name;
        int colon = name.indexOf(":");
        if (colon > 0) {
            prefix = name.substring(0, colon);
            local = name.substring(colon + 1);
        }

        TransformRuntime.DynamicElementContext ctx = null;
        Controller ctrl = TransformRuntime.getController();
        if (ctrl != null && ctrl.getExecutable() != null) {
            ctx = ctrl.getExecutable().getElementContext(elementId);
        }
        Map<String, String> inScopeNs = ctx != null ? ctx.inScopeNamespaces() : null;
        if (inScopeNs == null) inScopeNs = Map.of();
        String defaultNs = ctx != null ? ctx.defaultNamespace() : null;

        String uri = null;
        if (namespaceAvt != null) {
            uri = TransformRuntime.evaluateAvt(store, contextNode, namespaceAvt).trim();
            if ("http://www.w3.org/2000/xmlns/".equals(uri)) {
                throw new XsltDynamicError("XTDE0835", "Namespace URI cannot be 'http://www.w3.org/2000/xmlns/'");
            }
            if ("xml".equals(prefix) && !"http://www.w3.org/XML/1998/namespace".equals(uri)) {
                throw new XsltDynamicError("XTDE0830", "Prefix 'xml' must be bound to XML namespace URI");
            }
            if ("http://www.w3.org/XML/1998/namespace".equals(uri) && prefix.isEmpty()) {
                prefix = "xml";
            }
        } else {
            if (!prefix.isEmpty()) {
                uri = inScopeNs.get(prefix);
                if (uri == null) {
                    throw new XsltDynamicError("XTDE0830", "Undeclared prefix in xsl:element name: " + prefix);
                }
            } else {
                uri = defaultNs != null ? defaultNs : inScopeNs.get("");
            }
        }

        if (serializer != null && (!TransformRuntime.isTemplateReturningSequence() || serializer instanceof CaptureSerializer)) {
            serializer.startElement(prefix, local, uri);
        }
    }

    static CharSequence getTextRawValue(NodeStore store, int contextNode) {
        if (store != null && contextNode >= 0) {
            return store.getRawValue(contextNode);
        }
        if (TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item item = TransformRuntime.getSyntheticItem(contextNode);
            if (item != null) return item.stringValue();
        }
        Controller ctrl = TransformRuntime.getController();
        if (ctrl != null && ctrl.hasStreamContext()) {
            de.lyca.dagny.runtime.streaming.StreamedNodeItem sni = ctrl.streamContext().currentNode();
            if (sni != null) return sni.stringValue();
        }
        return "";
    }

    static void checkContextItemPresent(Controller controller, int contextNode) {
        if (contextNode < 0) {
            if (controller == null || controller.streamContext() == null || controller.streamContext().currentNode() == null) {
                TransformRuntime.throwAbsentContextItem();
            }
        }
    }

    static int getFingerprint(NodeStore store, int contextNode) {
        if (store != null && contextNode >= 0) {
            Controller ctrl = TransformRuntime.getController();
            NamePool targetPool = ctrl != null ? ctrl.namePool() : null;
            if (targetPool == null || targetPool == store.getNamePool()) {
                return store.getFingerprint(contextNode);
            }
            int code = store.getNameCode(contextNode);
            if (code == NamePool.NULL_NAME) {
                return -1;
            }
            String local = store.getLocalName(contextNode);
            String uri = store.getUri(contextNode);
            return targetPool.getFingerprint(uri, local);
        }
        Controller ctrl = TransformRuntime.getController();
        if (ctrl != null && ctrl.hasStreamContext()) {
            de.lyca.dagny.runtime.streaming.StreamedNodeItem sni = ctrl.streamContext().currentNode();
            if (sni != null) {
                return ctrl.namePool().getFingerprint(sni.uri(), sni.localName());
            }
        }
        return -1;
    }

    static byte getNodeKind(NodeStore store, int contextNode) {
        if (contextNode < 0 || TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item item = TransformRuntime.getSyntheticItem(contextNode);
            if (item instanceof NodeItem ni) {
                return ni.nodeStore().getNodeKind(ni.nodeId());
            }
            if (item instanceof de.lyca.dagny.runtime.xdm.XdmNode xn) {
                return xn.nodeKind();
            }
            Controller ctrl = TransformRuntime.getController();
            if (ctrl != null && ctrl.hasStreamContext()) {
                de.lyca.dagny.runtime.streaming.StreamedNodeItem sni = ctrl.streamContext().currentNode();
                if (sni != null) {
                    return sni.nodeKind();
                }
            }
            return -1;
        }
        if (store == null) return -1;
        return store.getNodeKind(contextNode);
    }

    public static void resetStreamCursorIfStreaming() {
        Controller ctrl = TransformRuntime.getController();
        if (ctrl != null && ctrl.hasStreamContext()) {
            de.lyca.dagny.runtime.streaming.StreamContext sc = ctrl.streamContext();
            if (sc != null && sc.cursor() != null && sc.depth() <= 1) {
                try {
                    sc.cursor().reset();
                    sc.updateCurrentNode();
                } catch (Exception e) {
                    throw new RuntimeException("Failed to reset stream cursor for fork", e);
                }
            }
        }
    }

    public static NodeStore resolveStreamedMapStore(Controller ctrl, NodeStore store, int contextNode) {
        if (de.lyca.dagny.runtime.streaming.StreamingTemplateDispatcher.isStreaming(ctrl, store, contextNode)) {
            de.lyca.dagny.runtime.streaming.StreamContext sc = ctrl.streamContext();
            de.lyca.dagny.runtime.streaming.StreamedNodeItem sni = sc != null ? sc.currentNode() : null;
            if (sni != null && sni.nodeKind() == NodeKind.ELEMENT
                    && sc.cursor() != null
                    && sc.cursor().getEventType() == javax.xml.stream.XMLStreamConstants.START_ELEMENT) {
                try {
                    NodeItem mat = sc.cursor().materializeSubtree();
                    sc.updateCurrentNode();
                    return mat != null ? mat.nodeStore() : store;
                } catch (Exception e) {
                    throw new RuntimeException("Failed to materialize streamed element for xsl:map", e);
                }
            }
        }
        return store;
    }

    public static int resolveStreamedMapContextNode(NodeStore newStore, NodeStore oldStore, int oldContextNode) {
        if (newStore != null && newStore != oldStore) {
            int docNode = newStore.getDocumentNode();
            if (docNode >= 0) {
                int firstChild = newStore.getFirstChild(docNode);
                if (firstChild >= 0) {
                    return firstChild;
                }
            }
            return 0;
        }
        return oldContextNode;
    }

    public static NodeItem resolveStreamedForkItem(Controller ctrl, NodeStore store, int contextNode) {
        if (de.lyca.dagny.runtime.streaming.StreamingTemplateDispatcher.isStreaming(ctrl, store, contextNode)) {
            de.lyca.dagny.runtime.streaming.StreamContext sc = ctrl.streamContext();
            de.lyca.dagny.runtime.streaming.StreamedNodeItem sni = sc != null ? sc.currentNode() : null;
            if (sni != null && sni.nodeKind() == NodeKind.ELEMENT
                    && sc.depth() > 1
                    && sc.cursor() != null
                    && sc.cursor().getEventType() == javax.xml.stream.XMLStreamConstants.START_ELEMENT) {
                try {
                    NodeItem mat = sc.cursor().materializeSnapshotSubtree();
                    sc.updateCurrentNode();
                    return mat;
                } catch (Exception e) {
                    throw new RuntimeException("Failed to materialize streamed element for xsl:fork", e);
                }
            }
        }
        return null;
    }

    static XmlSerializer createBufferingSerializer(StringWriter sw, Controller ctrl) {
        XmlSerializer primary = ctrl != null ? ctrl.serializer() : null;
        OutputProperties p = primary != null && primary.getProperties() != null
                ? primary.getProperties()
                : OutputProperties.DEFAULT;
        OutputProperties sanitized = p.withOmitXmlDeclarationForCapture();
        return new XmlSerializer(sw, sanitized);
    }

    static void flushBufferingSerializer(XmlSerializer target, StringWriter sw) {
        if (target != null && sw != null) {
            target.characters(sw.toString(), true);
        }
    }

    static void throwAbstractFunctionError(String name) {
        throw new XsltDynamicError("XTDE3052", "Cannot invoke abstract function: " + name);
    }

    public static void validateContextItem(Controller ctrl, NodeStore store, int contextNode, String asTypeStr, String use) {
        Item contextItem = null;
        if (ctrl != null && ctrl.isFocusReset()) {
            contextItem = null;
        } else if (TransientNodeRegistry.isSyntheticId(contextNode) && ctrl != null) {
            contextItem = ctrl.getSyntheticItem(contextNode);
        } else if (contextNode >= 0 && store != null) {
            contextItem = NodeItem.of(store, contextNode);
        } else if (contextNode == NodeStore.NULL_NODE && ctrl != null && ctrl.currentIterationItem() != null) {
            contextItem = ctrl.currentIterationItem();
        }
        if (contextItem == null) {
            if ("required".equals(use)) {
                throw new XsltDynamicError("XTTE3090", "Context item is absent for template requiring context item");
            }
            return;
        }
        if (asTypeStr != null && !asTypeStr.isEmpty()) {
            Sequence seq = Sequence.of(contextItem);
            try {
                SequenceType st = SequenceTypeParser.parse(asTypeStr);
                if (!st.matches(seq)) {
                    throw new XsltDynamicError("XTTE0590", "Context item does not match required type " + asTypeStr + ": " + contextItem);
                }
            } catch (XsltDynamicError e) {
                throw e;
            } catch (Exception e) {
                throw new XsltDynamicError("XTTE0590", "Context item does not match required type " + asTypeStr + ": " + contextItem, e);
            }
        }
    }

    static void emitCapturedDocument(XmlSerializer captureSerializer, XmlSerializer targetSerializer) {
        if (captureSerializer instanceof CaptureSerializer cs) {
            NodeItem docNode = cs.constructComplexContentDocument();
            if (targetSerializer instanceof CaptureSerializer targetCs) {
                targetCs.recordItem(docNode);
            } else if (targetSerializer instanceof RecordingXmlSerializer targetRec) {
                targetRec.recordItem(docNode);
            } else {
                CopyRuntime.serializeNodeSubtree(docNode.nodeStore(), docNode.nodeId(), targetSerializer);
                targetSerializer.resetAtomicState();
            }
        }
    }

    static void throwAbstractTemplateError(String name) {
        throw new XsltDynamicError("XTDE3052", "Cannot call abstract template: " + name);
    }

    static void throwInitialModePrivateOrNotFound(String name) {
        throw new XsltDynamicError("XTDE0045", "Initial mode '" + name + "' is not declared public or does not exist");
    }

    static void throwInitialTemplateNotFound(String name) {
        throw new XsltDynamicError("XTDE0040", "Initial template not found: " + name);
    }

    static void throwInitialTemplatePrivate(String name) {
        throw new XsltDynamicError("XTDE0040", "Initial template must be public: " + name);
    }

    static void throwAbsentContextItem() {
        throw new XsltDynamicError("XPDY0002", "Context item is absent");
    }

    static void raiseUnsupportedInstruction(String name) {
        throw new XsltDynamicError("XTDE1450", "Unsupported XSLT instruction: " + name);
    }

    static Sequence executeFunction(Controller ctrl, NodeStore store, int contextNode, String name, List<Sequence> args) {
        int arity = args != null ? args.size() : 0;
        FunctionDefinition func = TransformRuntime.getFunction(name, arity);
        if (func == null && name.contains(":")) {
            func = TransformRuntime.getFunction(name.substring(name.indexOf(':') + 1), arity);
        }
        if (func == null) {
            throw new IllegalArgumentException("Function not found: " + name + "#" + arity);
        }
        if ("abstract".equals(func.visibility())) {
            throw new XsltDynamicError("XTDE3052", "Cannot invoke abstract function: " + name + "#" + arity);
        }
        Controller eff = ctrl != null ? ctrl : Controller.current();
        if (eff != null) eff.pushCurrentItemBarrier();
        try {
            return func.invoke(store, contextNode, args, ctrl);
        } finally {
            if (eff != null) eff.popPinnedCurrent();
        }
    }

    static void initStylesheetModes(String className, String[] modeNames, String[] onNoMatches, String[] onMultipleMatches, boolean backwardsCompatible, String[] typeds, String[] useAccumulators) {
    }

    static void initStylesheetModes(String className, String[] modeNames, String[] onNoMatches, String[] onMultipleMatches, boolean backwardsCompatible) {
    }

    static void checkModeTyped(String className, String mode) {
        if (mode == null) return;
        Controller ctrl = TransformRuntime.getController();
        TransformRuntime.ModeConfig cfg = (ctrl != null && ctrl.getExecutable() != null) ? ctrl.getExecutable().modeConfig() : null;
        if (cfg != null && cfg.typedModes() != null && cfg.typedModes().contains(mode)) {
            throw new XsltTypeError("XTTE3100", "Mode '" + mode + "' requires typed nodes (typed='yes|strict|lax'), but untyped nodes were found");
        }
    }

    static void initInitialDocumentAccumulators(Controller ctrl, NodeStore store, String className, String initialMode, String initialTemplate) {
        if (ctrl == null || store == null) return;
        if (initialTemplate != null && !initialTemplate.isEmpty() && !"__dagny_init_globals_only__".equals(initialTemplate)) {
            java.util.Set<String> all = new java.util.HashSet<>();
            for (AccumulatorDefinition ad : ctrl.currentAccumulators()) {
                all.add(ad.name());
                all.add(ad.qnameKey());
            }
            ctrl.setApplicableAccumulators(store, all);
            return;
        }
        TransformRuntime.ModeConfig cfg = (ctrl.getExecutable() != null) ? ctrl.getExecutable().modeConfig() : null;
        if (cfg != null && cfg.modeAccumulators() != null) {
            String norm = initialMode != null && !initialMode.isEmpty() ? initialMode : "#default";
            java.util.Set<String> accs = cfg.modeAccumulators().get(norm);
            if (accs == null) {
                accs = java.util.Set.of();
            }
            if (accs.contains("#all")) {
                java.util.Set<String> all = new java.util.HashSet<>();
                for (AccumulatorDefinition ad : ctrl.currentAccumulators()) {
                    all.add(ad.name());
                    all.add(ad.qnameKey());
                }
                ctrl.setApplicableAccumulators(store, all);
            } else {
                ctrl.setApplicableAccumulators(store, accs);
            }
        }
    }

    public static void registerTemplatePackages(String className, java.util.Map<Integer, Object> templatePackages) {
    }

    public static void registerFunctionPackages(String className, java.util.Map<Integer, Object> functionPackages) {
    }

    public static void pushTemplatePackage(String className, int templateIndex, Controller ctrl) {
        Controller c = ctrl != null ? ctrl : TransformRuntime.getController();
        if (c != null) {
            Object pkg = c.getExecutable() != null ? c.getExecutable().getTemplatePackage(templateIndex) : null;
            c.pushPackageStylesheet(pkg);
        }
    }

    public static void pushFunctionPackage(String className, int functionIndex, Controller ctrl) {
        Controller c = ctrl != null ? ctrl : TransformRuntime.getController();
        if (c != null) {
            Object pkg = c.getExecutable() != null ? c.getExecutable().getFunctionPackage(functionIndex) : null;
            c.pushPackageStylesheet(pkg);
        }
    }

    public static void popTemplatePackage(Controller ctrl) {
        Controller c = ctrl != null ? ctrl : TransformRuntime.getController();
        if (c != null) {
            c.popPackageStylesheet();
        }
    }

    public static void addMapEntry(MapItem.Builder builder, Sequence keySeq, Sequence valSeq) {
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
        builder.put(ik, valSeq != null ? valSeq : Sequence.empty());
    }

    public static void mergeMap(MapItem.Builder builder, MapItem map) {
        if (map == null) return;
        for (var e : map.getEntries().entrySet()) {
            if (builder.containsKey(e.getKey())) {
                throw new XsltDynamicError("XTDE3365", "Duplicate key in xsl:map: " + e.getKey().item());
            }
            builder.put(e.getKey(), e.getValue());
        }
    }

    public static void mergeSequence(MapItem.Builder builder, Sequence seq) {
        if (seq == null || seq.isEmpty()) return;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof MapItem m) {
                mergeMap(builder, m);
            } else {
                throw new XsltTypeError("XTTE3375", "Item in xsl:map sequence constructor is not a map: " + item);
            }
        }
    }

    public static MapItem createMapEntry(Sequence keySeq, Sequence valSeq) {
        MapItem.Builder builder = MapItem.builder();
        addMapEntry(builder, keySeq, valSeq);
        return builder.build();
    }

    public static Sequence captureSequence(XmlSerializer serializer) {
        if (serializer instanceof CaptureSerializer cs) {
            if (cs.hasCapturedSequence()) {
                return cs.getCapturedSequence();
            }
            return cs.toMergedSequence();
        }
        return Sequence.empty();
    }

    public static void captureAndMergeMapItems(MapItem.Builder builder, XmlSerializer serializer) {
        Sequence seq = captureSequence(serializer);
        mergeSequence(builder, seq);
    }

    public static void throwInvalidMapText(String text) {
        throw new XsltTypeError("XTTE3375", "Text in xsl:map sequence constructor is not allowed: " + text);
    }

    public static void emitMapItem(XmlSerializer serializer, MapItem map) {
        if (map == null) return;
        Controller ctrl = TransformRuntime.getController();
        if (ctrl != null) {
            ctrl.recordTemplateItems(Sequence.of(map));
        }
        if (serializer != null) {
            if (serializer instanceof de.lyca.dagny.runtime.serializer.RecordingXmlSerializer rxs) {
                rxs.recordItem(map);
            } else if (serializer instanceof CaptureSerializer cs) {
                cs.recordItem(map);
            } else {
                serializer.writeTypedItemIfSpecial(map);
            }
        }
    }
}
