package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.NodeItem;

import java.util.Map;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;


/**
 * Helper class handling dynamic XSLT instructions (dynamic attributes, comments,
 * processing instructions, assertions) to keep TransformRuntime modular and concise.
 */
final class TransformInstructionHelper {

    private TransformInstructionHelper() {}

    static void attributeDynamic(XmlSerializer serializer, NodeStore store, int contextNode,
                                 String className, int attrId, String nameAvt,
                                 String namespaceAvt, String value) {
        String name = TransformRuntime.evaluateAvt(store, contextNode, nameAvt).trim();
        if (!TransformRuntime.isValidQName(name)) {
            throw new XsltDynamicError("XTDE0850", "The evaluated name of xsl:attribute is not a valid QName: '" + name + "'");
        }
        if ("xmlns".equals(name) || name.startsWith("xmlns:")) {
            throw new XsltDynamicError("XTDE0850", "Attribute name cannot be 'xmlns' or start with 'xmlns:'");
        }

        String prefix = "";
        String local = name;
        int colon = name.indexOf(":");
        if (colon > 0) {
            prefix = name.substring(0, colon);
            local = name.substring(colon + 1);
        }

        Map<Integer, Map<String, String>> classCtxs = TransformRuntime.ATTRIBUTE_CONTEXTS.get(className);
        Map<String, String> inScopeNs = classCtxs != null ? classCtxs.get(attrId) : null;
        if (inScopeNs == null) inScopeNs = Map.of();

        String uri = null;
        if (namespaceAvt != null && !namespaceAvt.isEmpty()) {
            uri = TransformRuntime.evaluateAvt(store, contextNode, namespaceAvt).trim();
            if ("http://www.w3.org/2000/xmlns/".equals(uri)) {
                throw new XsltDynamicError("XTDE0865", "Attribute namespace URI cannot be 'http://www.w3.org/2000/xmlns/'");
            }
            if ("xml".equals(prefix) && !"http://www.w3.org/XML/1998/namespace".equals(uri)) {
                throw new XsltDynamicError("XTDE0850", "Prefix 'xml' must be bound to XML namespace");
            }
            if ("http://www.w3.org/XML/1998/namespace".equals(uri) && prefix.isEmpty()) {
                prefix = "xml";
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
                throw new XsltDynamicError("XTDE0420", "Cannot create attribute node as child of a document node");
            }
            try {
                FlatNodeStoreBuilder b = new FlatNodeStoreBuilder();
                int aid = b.addRootAttribute(prefix, uri != null ? uri : "", local, value);
                FlatNodeStore attrStore = b.build();
                cs.recordItem(NodeItem.of(attrStore, aid));
                return;
            } catch (Exception ignored) {
            }
        }

        if (serializer != null && !TransformRuntime.isTemplateReturningSequence()) {
            if (uri != null && !uri.isEmpty() && !prefix.isEmpty()) {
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
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder();
            int cid = b.addComment(text);
            b.endDocument();
            FlatNodeStore commentStore = b.build();
            TransformRuntime.recordTemplateItem(NodeItem.of(commentStore, cid));
        } catch (Exception ignored) {
        }

        if (serializer != null && !TransformRuntime.isTemplateReturningSequence()) {
            serializer.comment(text);
        }
    }

    static void processingInstruction(XmlSerializer serializer, NodeStore store, int contextNode,
                                      String nameAvt, String staticData, Object selectAst) {
        String target = TransformRuntime.evaluateAvt(store, contextNode, nameAvt).trim();
        if (!TransformRuntime.isValidNCName(target) || "xml".equalsIgnoreCase(target)) {
            throw new XsltDynamicError("XTDE0890", "Invalid processing instruction target: '" + target + "'");
        }

        String data;
        if (selectAst != null) {
            data = TransformRuntime.evaluateString(store, contextNode, selectAst);
        } else {
            data = staticData != null ? staticData : "";
        }

        if (data.contains("?>")) {
            throw new XsltDynamicError("XTDE0890", "Processing instruction content cannot contain '?>'");
        }

        if (!data.isEmpty() && Character.isWhitespace(data.charAt(0))) {
            data = data.stripLeading();
        }

        if (serializer != null && !TransformRuntime.isTemplateReturningSequence()) {
            serializer.processingInstruction(target, data);
        }
    }

    static void executeAssert(NodeStore store, int contextNode, Object testAst,
                              String errorCodeAvt, String staticMsg, Object selectAst) {
        if (!TransformRuntime.getController().assertionsEnabled()) {
            return;
        }
        boolean passed = TransformRuntime.test(store, contextNode, testAst);
        if (!passed) {
            String code = "XTMM9001";
            if (errorCodeAvt != null && !errorCodeAvt.isBlank()) {
                code = TransformRuntime.evaluateAvt(store, contextNode, errorCodeAvt);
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

    static Sequence parseXmlNodesFromLiteral(Controller ctrl, String text, String asTypeStr) {
        if (text == null || asTypeStr == null || (!asTypeStr.contains("element") && !asTypeStr.contains("node"))) {
            return null;
        }
        try {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) return null;
            String xml = "<_root_>" + trimmed + "</_root_>";
            NodeStore ns = new XmlTreeLoader().load(new StringReader(xml));
            int root = ns.getDocumentNode();
            int syntheticElem = ns.getFirstChild(root);
            List<NodeItem> items = new ArrayList<>();
            for (int child = ns.getFirstChild(syntheticElem); child != NodeStore.NULL_NODE; child = ns.getNextSibling(child)) {
                byte kind = ns.getNodeKind(child);
                if (asTypeStr.contains("element") && kind == NodeKind.ELEMENT) {
                    items.add(NodeItem.of(CopyRuntime.createRootlessElementStore(ctrl, ns, child), 0));
                } else if (asTypeStr.contains("node")) {
                    items.add(NodeItem.of(ns, child));
                }
            }
            return Sequence.of(items.toArray(Item[]::new));
        } catch (Exception ignored) {
            return null;
        }
    }

    static Sequence createLiteralValue(Controller ctrl, String text, String asTypeStr) {
        if (text == null && asTypeStr != null && (asTypeStr.endsWith("*") || asTypeStr.endsWith("?"))) {
            return Sequence.empty();
        }
        Sequence parsed = parseXmlNodesFromLiteral(ctrl, text, asTypeStr);
        if (parsed != null) {
            return parsed;
        }
        if (text != null && (asTypeStr == null || asTypeStr.contains("node") || asTypeStr.contains("element")) && text.trim().startsWith("<")) {
            try {
                String trimmed = text.trim();
                NodeStore ns = DocumentRuntime.loadXmlFragment(ctrl, trimmed);
                if (asTypeStr != null && asTypeStr.contains("element")) {
                    int elem = ns.getFirstChild(ns.getDocumentNode());
                    while (elem != -1 && ns.getNodeKind(elem) != NodeKind.ELEMENT) {
                        elem = ns.getNextSibling(elem);
                    }
                    return elem != -1
                            ? Sequence.of(NodeItem.of(CopyRuntime.createRootlessElementStore(ctrl, ns, elem), 0))
                            : Sequence.of(NodeItem.of(ns, ns.getDocumentNode()));
                } else {
                    return Sequence.of(NodeItem.of(ns, ns.getDocumentNode()));
                }
            } catch (Exception ignored) {
            }
        }
        if (asTypeStr == null && text != null) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder();
            String bu = DocumentRuntime.currentBaseUri(ctrl);
            if (bu != null) {
                b.setBaseUri(bu);
            }
            b.startDocument();
            if (!text.isEmpty()) {
                b.addText(text);
            }
            b.endDocument();
            return Sequence.of(NodeItem.of(b.build(), 0));
        }
        return (text == null || text.isEmpty()) && asTypeStr != null && (asTypeStr.endsWith("*") || asTypeStr.endsWith("?"))
                ? Sequence.empty()
                : de.lyca.dagny.runtime.xdm.StringValue.of(text != null ? text : "");
    }
}
