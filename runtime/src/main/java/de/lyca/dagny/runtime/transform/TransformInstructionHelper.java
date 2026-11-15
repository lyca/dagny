package de.lyca.dagny.runtime.transform;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.SequenceTypeParser;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import java.io.StringWriter;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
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
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Comparator;


/**
 * Helper class handling dynamic XSLT instructions (dynamic attributes, comments,
 * processing instructions, assertions) to keep TransformRuntime modular and concise.
 */
public final class TransformInstructionHelper {

    private TransformInstructionHelper() {}

    static void attributeDynamic(XmlSerializer serializer, NodeStore store, int contextNode,
                                 String className, int attrId, Object nameAvt,
                                 Object namespaceAvt, String value) {
        String name = TransformRuntime.evaluateAvt(store, contextNode, nameAvt).trim();
        if (!TransformRuntime.isValidQName(name)) {
            throw new XsltDynamicError("XTDE0850", "The evaluated name of xsl:attribute is not a valid QName: '" + name + "'");
        }
        if ("xmlns".equals(name) || name.startsWith("xmlns:")) {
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
        if (namespaceAvt != null) {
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
                NamePool pool = store != null ? store.getNamePool() : NamePool.getDefault();
                FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
                int aid = b.addRootAttribute(prefix, uri != null ? uri : "", local, value);
                FlatNodeStore attrStore = b.build();
                cs.recordItem(NodeItem.of(attrStore, aid));
                return;
            } catch (Exception ignored) {
            }
        }

        if (TransformRuntime.isTemplateReturningSequence() && !(serializer instanceof CaptureSerializer) && !(serializer instanceof de.lyca.dagny.runtime.serializer.RecordingXmlSerializer)) {
            try {
                NamePool pool = store != null ? store.getNamePool() : NamePool.getDefault();
                FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
                int aid = b.addRootAttribute(prefix, uri != null ? uri : "", local, value);
                FlatNodeStore attrStore = b.build();
                TransformRuntime.recordTemplateItem(NodeItem.of(attrStore, aid));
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
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
            int cid = b.addRootComment(text);
            FlatNodeStore commentStore = b.build();
            TransformRuntime.recordTemplateItem(NodeItem.of(commentStore, cid));
        } catch (Exception ignored) {
        }

        if (serializer != null && (!TransformRuntime.isTemplateReturningSequence() || serializer instanceof CaptureSerializer || serializer instanceof de.lyca.dagny.runtime.serializer.RecordingXmlSerializer)) {
            serializer.comment(text);
        }
    }

    static void processingInstruction(XmlSerializer serializer, NodeStore store, int contextNode,
                                      Object nameAvt, String staticData, Object selectAst) {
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

    static Sequence parseXmlNodesFromLiteral(Controller ctrl, String text, String asTypeStr) {
        if (text == null || asTypeStr == null || (!asTypeStr.contains("element") && !asTypeStr.contains("node") && !asTypeStr.contains("comment") && !asTypeStr.contains("processing-instruction"))) {
            return null;
        }
        try {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) return null;
            String xml = "<_root_>" + trimmed + "</_root_>";
            NamePool pool = (ctrl != null && ctrl.initialDocument() != null && ctrl.initialDocument().getNamePool() != null)
                    ? ctrl.initialDocument().getNamePool()
                    : NamePool.getDefault();
            NodeStore ns = new XmlTreeLoader(pool).load(new StringReader(xml));
            int root = ns.getDocumentNode();
            int syntheticElem = ns.getFirstChild(root);
            List<NodeItem> items = new ArrayList<>();
            for (int child = ns.getFirstChild(syntheticElem); child != NodeStore.NULL_NODE; child = ns.getNextSibling(child)) {
                byte kind = ns.getNodeKind(child);
                if (asTypeStr.contains("element") && kind == NodeKind.ELEMENT) {
                    items.add(NodeItem.of(CopyRuntime.createRootlessElementStore(ctrl, ns, child), 0));
                } else if (asTypeStr.contains("comment") && kind == NodeKind.COMMENT) {
                    items.add(NodeItem.of(ns, child));
                } else if (asTypeStr.contains("processing-instruction") && kind == NodeKind.PROCESSING_INSTRUCTION) {
                    items.add(NodeItem.of(ns, child));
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
        NamePool pool = (ctrl != null && ctrl.initialDocument() != null && ctrl.initialDocument().getNamePool() != null)
                ? ctrl.initialDocument().getNamePool()
                : NamePool.getDefault();
        Sequence parsed = parseXmlNodesFromLiteral(ctrl, text, asTypeStr);
        if (parsed != null) {
            return parsed;
        }
        if (text != null && text.trim().startsWith("<") && text.trim().endsWith(">")) {
            try {
                String trimmed = text.trim();
                NodeStore ns = DocumentRuntime.loadXmlFragment(ctrl, trimmed);
                if (asTypeStr == null || asTypeStr.contains("document") || asTypeStr.contains("node") || asTypeStr.contains("item")) {
                    return Sequence.of(NodeItem.of(ns, ns.getDocumentNode()));
                } else if (asTypeStr.contains("element")) {
                    int root = ns.getDocumentNode();
                    int child = ns.getFirstChild(root);
                    List<Item> elements = new ArrayList<>();
                    while (child != NodeStore.NULL_NODE) {
                        if (ns.getNodeKind(child) == NodeKind.ELEMENT) {
                            elements.add(NodeItem.of(ns, child));
                        }
                        child = ns.getNextSibling(child);
                    }
                    return !elements.isEmpty()
                            ? Sequence.of(elements.toArray(Item[]::new))
                            : Sequence.of(NodeItem.of(ns, root));
                } else {
                    String strVal = ns.getStringValue(ns.getDocumentNode());
                    return de.lyca.dagny.runtime.xdm.StringValue.of(strVal);
                }
            } catch (Exception ignored) {
            }
        }
        if (asTypeStr != null && asTypeStr.contains("text()")) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
            int tid = b.addRootText(text != null ? text : "");
            return Sequence.of(NodeItem.of(b.build(), tid));
        }
        if (asTypeStr != null && asTypeStr.contains("comment()")) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
            int cid = b.addRootComment(text != null ? text : "");
            return Sequence.of(NodeItem.of(b.build(), cid));
        }
        if (asTypeStr != null && asTypeStr.contains("attribute()")) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
            int aid = b.addRootAttribute("", "", "attr", text != null ? text : "");
            return Sequence.of(NodeItem.of(b.build(), aid));
        }
        if (asTypeStr == null && text != null) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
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
    public static void captureTemplateSequence(Controller controller, XmlSerializer captureSerializer) {
        Controller ctrl = controller != null ? controller : TransformRuntime.getController();
        if (ctrl != null && !ctrl.templateFrameStack().isEmpty()) {
            TemplateFrame frame = ctrl.templateFrameStack().peek();
            if (frame != null && captureSerializer instanceof de.lyca.dagny.runtime.serializer.CaptureSerializer cs) {
                Sequence seq = cs.getCapturedSequence();
                if (seq != null && !seq.isEmpty()) {
                    if (frame.outputItems() != null) {
                        frame.outputItems().clear();
                        SequenceIterator it = seq.iterate();
                        while (it.hasNext()) {
                            frame.outputItems().add(it.next());
                        }
                    }
                }
            }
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
                applyAttributeSetRecursive(allSets, setName.trim(), store, contextNode, serializer, ctrl);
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

    private static void applyAttributeSetRecursive(List<? extends AttributeSetDefinition> allSets, String setName, NodeStore store, int contextNode, XmlSerializer serializer, Controller ctrl) {
        List<AttributeSetDefinition> matching = new ArrayList<>();
        for (AttributeSetDefinition def : allSets) {
            if (attributeSetNameMatches(def.name(), setName)) {
                matching.add(def);
            }
        }
        matching.sort(Comparator.comparingInt(AttributeSetDefinition::importPrecedence));
        for (AttributeSetDefinition def : matching) {
            if ("abstract".equals(def.visibility())) {
                throw new XsltDynamicError("XTDE3052", "Cannot evaluate abstract attribute-set: " + setName);
            }
            if (def.useAttributeSets() != null) {
                for (String used : def.useAttributeSets()) {
                    applyAttributeSetRecursive(allSets, used, store, contextNode, serializer, ctrl);
                }
            }
            def.apply(store, contextNode, serializer, ctrl);
        }
    }
    static String bindErrorVariables(Throwable t, Controller ctrl) {
        String msg = t != null ? t.getMessage() : "";
        if (msg == null) msg = "";
        String desc = msg;
        Sequence errVal = Sequence.empty();
        Sequence errMod = Sequence.empty();
        Sequence errLine = Sequence.empty();
        Sequence errCol = Sequence.empty();

        de.lyca.dagny.runtime.error.StructuredQName sqn;
        if (t instanceof de.lyca.dagny.runtime.error.XsltException xe) {
            sqn = xe.code() != null ? xe.code() : de.lyca.dagny.runtime.error.StructuredQName.fromErrorCode(xe.errorCode());
            if (xe.errorObject() != null && !xe.errorObject().isEmpty()) errVal = xe.errorObject();
            if (xe.location() != null && xe.location().isKnown()) {
                if (xe.location().moduleUri() != null && !xe.location().moduleUri().isEmpty()) {
                    errMod = Sequence.of(de.lyca.dagny.runtime.xdm.StringValue.of(xe.location().moduleUri()));
                }
                if (xe.location().line() >= 0) errLine = Sequence.of(de.lyca.dagny.runtime.xdm.IntegerValue.of(xe.location().line()));
                if (xe.location().column() >= 0) errCol = Sequence.of(de.lyca.dagny.runtime.xdm.IntegerValue.of(xe.location().column()));
            }
            desc = t.getMessage();
            String rawCode = sqn != null ? sqn.localName() : null;
            if (desc != null && rawCode != null) {
                if (desc.startsWith("[" + rawCode + "] ")) {
                    desc = desc.substring(rawCode.length() + 3).trim();
                } else if (desc.startsWith(rawCode + ": ")) {
                    desc = desc.substring(rawCode.length() + 2).trim();
                } else if (desc.contains("[" + rawCode + "] ")) {
                    int idx = desc.indexOf("[" + rawCode + "] ");
                    desc = desc.substring(idx + rawCode.length() + 3).trim();
                }
            }
        } else if (t instanceof de.lyca.dagny.runtime.error.XPathException xpe) {
            sqn = de.lyca.dagny.runtime.error.StructuredQName.fromErrorCode(xpe.errorCode());
            desc = t.getMessage();
            String rawCode = sqn != null ? sqn.localName() : null;
            if (desc != null && rawCode != null) {
                if (desc.startsWith("[" + rawCode + "] ")) {
                    desc = desc.substring(rawCode.length() + 3).trim();
                } else if (desc.startsWith(rawCode + ": ")) {
                    desc = desc.substring(rawCode.length() + 2).trim();
                } else if (desc.contains("[" + rawCode + "] ")) {
                    int idx = desc.indexOf("[" + rawCode + "] ");
                    desc = desc.substring(idx + rawCode.length() + 3).trim();
                }
            }
        } else {
            String candidateCode = null;
            int colonIdx = msg.indexOf(":");
            if (colonIdx > 0) {
                String c = msg.substring(0, colonIdx).trim();
                if (!c.contains(" ") && c.length() < 50) {
                    candidateCode = c;
                    desc = msg.substring(colonIdx + 1).trim();
                }
            }
            sqn = candidateCode != null ? de.lyca.dagny.runtime.error.StructuredQName.fromErrorCode(candidateCode) : de.lyca.dagny.runtime.error.StructuredQName.fromErrorCode("FOER0000");
        }

        if (errMod.isEmpty() || errLine.isEmpty()) {
            Throwable cur = t;
            while (cur != null) {
                for (StackTraceElement ste : cur.getStackTrace()) {
                                        String fn = ste.getFileName();
                    int ln = ste.getLineNumber();
                    if (fn != null && (fn.endsWith(".xsl") || fn.endsWith(".xslt") || fn.endsWith(".xml"))) {
                        if (errMod.isEmpty()) {
                            errMod = Sequence.of(de.lyca.dagny.runtime.xdm.StringValue.of(fn));
                        }
                        if (errLine.isEmpty() && ln > 0) {
                            errLine = Sequence.of(de.lyca.dagny.runtime.xdm.IntegerValue.of(ln));
                        }
                        if (!errLine.isEmpty()) break;
                    }
                }
                if (!errMod.isEmpty() && !errLine.isEmpty()) break;
                cur = cur.getCause();
            }
        }
        if (errLine.isEmpty() && ctrl != null && ctrl.currentLocation() != null && ctrl.currentLocation().line() > 0) {
            errLine = Sequence.of(de.lyca.dagny.runtime.xdm.IntegerValue.of(ctrl.currentLocation().line()));
            if (errCol.isEmpty() && ctrl.currentLocation().column() >= 0) {
                errCol = Sequence.of(de.lyca.dagny.runtime.xdm.IntegerValue.of(ctrl.currentLocation().column()));
            }
            if (errMod.isEmpty() && ctrl.currentLocation().moduleUri() != null && !ctrl.currentLocation().moduleUri().isEmpty()) {
                errMod = Sequence.of(de.lyca.dagny.runtime.xdm.StringValue.of(ctrl.currentLocation().moduleUri()));
            }
        }
        if (errMod.isEmpty() && ctrl != null && ctrl.activeCompiledStylesheet() != null) {
            String base = ctrl.activeCompiledStylesheet().baseUri();
            if (base != null && !base.isEmpty()) {
                errMod = Sequence.of(de.lyca.dagny.runtime.xdm.StringValue.of(base));
            }
        }

        de.lyca.dagny.runtime.xdm.QNameValue qname = sqn.toQNameValue();
        Sequence qnameSeq = Sequence.of(qname);
        Sequence descSeq = Sequence.of(de.lyca.dagny.runtime.xdm.StringValue.of(desc != null ? desc : ""));
        for (String pfx : new String[]{"err:", "Q{http://www.w3.org/2005/xqt-errors}", ""}) {
            ctrl.bindVariable(pfx + "code", qnameSeq);
            ctrl.bindVariable(pfx + "description", descSeq);
            ctrl.bindVariable(pfx + "value", errVal);
            ctrl.bindVariable(pfx + "module", errMod);
            ctrl.bindVariable(pfx + "line-number", errLine);
            ctrl.bindVariable(pfx + "column-number", errCol);
            ctrl.bindVariable(pfx + "additional", Sequence.empty());
        }
        return qname.toEQName();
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
        if (contextNode >= 1_000_000_000) {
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
        if (contextNode < 0 || contextNode >= 1_000_000_000) {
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

    static XmlSerializer createBufferingSerializer(StringWriter sw, Controller ctrl) {
        XmlSerializer primary = ctrl != null ? ctrl.serializer() : null;
        OutputProperties p = primary != null && primary.getProperties() != null
                ? primary.getProperties()
                : OutputProperties.DEFAULT;
        OutputProperties sanitized = new OutputProperties(
                p.method(), p.byteOrderMark(), p.cdataSectionElements(), p.doctypePublic(), p.doctypeSystem(),
                p.encoding(), p.indent(), p.mediaType(), true, "omit", p.version(),
                p.characterMaps(), p.escapeUriAttributes(), p.isMethodExplicit(), p.includeContentType()
        );
        return new XmlSerializer(sw, sanitized);
    }

    static void flushBufferingSerializer(XmlSerializer target, StringWriter sw) {
        if (target != null && sw != null) {
            target.characters(sw.toString(), true);
        }
    }

    static boolean matchesErrorCode(String errorCode, String errorsPattern) {
        if (errorsPattern == null || errorsPattern.isEmpty() || "*".equals(errorsPattern.trim())) return true;
        String errUri = "";
        String errLocal = errorCode != null ? errorCode : "";
        if (errorCode != null) {
            if (errorCode.startsWith("Q{") && errorCode.contains("}")) {
                int closeIdx = errorCode.indexOf('}');
                errUri = errorCode.substring(2, closeIdx);
                errLocal = errorCode.substring(closeIdx + 1);
            } else if (errorCode.contains(":")) {
                int colonIdx = errorCode.indexOf(':');
                String pfx = errorCode.substring(0, colonIdx);
                errLocal = errorCode.substring(colonIdx + 1);
                errUri = "err".equals(pfx) ? "http://www.w3.org/2005/xqt-errors" : "";
            }
        }

        for (String pat : errorsPattern.split("\s+")) {
            if ("*".equals(pat)) return true;
            if (pat.startsWith("*:") && pat.substring(2).equals(errLocal)) return true;
            if (pat.startsWith("Q{") && pat.contains("}")) {
                int closeIdx = pat.indexOf('}');
                String patUri = pat.substring(2, closeIdx);
                String patLocal = pat.substring(closeIdx + 1);
                if (patUri.equals(errUri) && ("*".equals(patLocal) || patLocal.equals(errLocal))) {
                    return true;
                }
            } else if (pat.contains(":")) {
                int colonIdx = pat.indexOf(':');
                String patPfx = pat.substring(0, colonIdx);
                String patLocal = pat.substring(colonIdx + 1);
                String patUri = "err".equals(patPfx) ? "http://www.w3.org/2005/xqt-errors" : "";
                if (patUri.equals(errUri) && ("*".equals(patLocal) || patLocal.equals(errLocal))) {
                    return true;
                }
            } else {
                if (errUri.isEmpty() && pat.equals(errLocal)) {
                    return true;
                }
            }
        }
        return false;
    }


    static void throwAbstractFunctionError(String name) {
        throw new XsltDynamicError("XTDE3052", "Cannot invoke abstract function: " + name);
    }

    public static void validateContextItem(Controller ctrl, NodeStore store, int contextNode, String asTypeStr, String use) {
        Item contextItem = null;
        if (ctrl != null && ctrl.isFocusReset()) {
            contextItem = null;
        } else if (contextNode >= 1_000_000_000 && ctrl != null) {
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

    static void passCapturedParam(Controller ctrl, String name, XmlSerializer capturedSerializer, String asTypeStr) {
        try {
            Sequence val = Sequence.empty();
            if (capturedSerializer instanceof CaptureSerializer cs) {
                if (cs.hasCapturedSequence()) {
                    val = cs.getCapturedSequence();
                } else if (asTypeStr != null && !asTypeStr.isBlank()) {
                    val = cs.toMergedSequence();
                } else {
                    val = Sequence.of(cs.constructComplexContentDocument());
                }
            } else if (capturedSerializer != null) {
                val = StringValue.of(capturedSerializer.toString());
            }
            if (asTypeStr != null) {
                val = TypeValidator.validateAndCoerce(name, val, asTypeStr, "XTTE0590");
            }
            ctrl.pendingParamsStack().peek().put(name, val);
        } finally {
            TransformRuntime.exitTemporaryOutputState();
        }
    }

    static void passCapturedTunnelParam(Controller ctrl, String name, XmlSerializer capturedSerializer, String asTypeStr) {
        try {
            Sequence val = Sequence.empty();
            if (capturedSerializer instanceof CaptureSerializer cs) {
                if (cs.hasCapturedSequence()) {
                    val = cs.getCapturedSequence();
                } else if (asTypeStr != null && !asTypeStr.isBlank()) {
                    val = cs.toMergedSequence();
                } else {
                    val = Sequence.of(cs.constructComplexContentDocument());
                }
            } else if (capturedSerializer != null) {
                val = StringValue.of(capturedSerializer.toString());
            }
            if (asTypeStr != null) {
                val = TypeValidator.validateAndCoerce(name, val, asTypeStr, "XTTE0590");
            }
            ctrl.tunnelStack().peek().put(name, val);
        } finally {
            TransformRuntime.exitTemporaryOutputState();
        }
    }

    static void bindCapturedParam(Controller ctrl, String name, XmlSerializer capturedSerializer, String asTypeStr) {
        Sequence val = ctrl.currentFrame().getParam(name);
        boolean supplied = val != null;
        if (!supplied) {
            if (capturedSerializer instanceof CaptureSerializer cs) {
                if (cs.getCapturedSequence() != null) {
                    val = cs.getCapturedSequence();
                } else if (asTypeStr != null && !asTypeStr.isBlank()) {
                    val = cs.toMergedSequence();
                } else {
                    val = Sequence.of(cs.constructComplexContentDocument());
                }
            } else if (capturedSerializer != null) {
                val = createLiteralValue(ctrl, capturedSerializer.toString(), asTypeStr);
            } else {
                val = Sequence.empty();
            }
        }
        if (asTypeStr != null) {
            String errCode = (!supplied && (capturedSerializer == null || (capturedSerializer instanceof CaptureSerializer cs && cs.getCapturedItems().isEmpty()))) ? "XTDE0700" : "XTTE0590";
            val = TypeValidator.validateAndCoerce(name, val, asTypeStr, errCode);
        }
        ctrl.currentFrame().setVariable(name, val);
    }

    static void bindCapturedTunnelParam(Controller ctrl, String name, XmlSerializer capturedSerializer, String asTypeStr) {
        Sequence val = ctrl.tunnelStack().peek().get(name);
        boolean supplied = val != null;
        if (!supplied) {
            if (capturedSerializer instanceof CaptureSerializer cs) {
                if (cs.getCapturedSequence() != null) {
                    val = cs.getCapturedSequence();
                } else if (asTypeStr != null && !asTypeStr.isBlank()) {
                    val = cs.toMergedSequence();
                } else {
                    val = Sequence.of(cs.constructComplexContentDocument());
                }
            } else if (capturedSerializer != null) {
                val = createLiteralValue(ctrl, capturedSerializer.toString(), asTypeStr);
            } else {
                val = Sequence.empty();
            }
        }
        if (asTypeStr != null) {
            String errCode = (!supplied && (capturedSerializer == null || (capturedSerializer instanceof CaptureSerializer cs && cs.getCapturedItems().isEmpty()))) ? "XTDE0700" : "XTTE0590";
            val = TypeValidator.validateAndCoerce(name, val, asTypeStr, errCode);
        }
        ctrl.currentFrame().setVariable(name, val);
    }

    static void bindCapturedVariable(Controller ctrl, String name, XmlSerializer capturedSerializer, String asTypeStr) {
        try {
            if (ctrl != null && ctrl.currentFrame() == ctrl.globalFrame() && ctrl.globalFrame().getVariable(name) != null) {
                return;
            }
            Sequence val = Sequence.empty();
            if (capturedSerializer instanceof CaptureSerializer cs) {
                if (cs.getCapturedSequence() != null) {
                    val = cs.getCapturedSequence();
                } else if (asTypeStr != null && !asTypeStr.isBlank()) {
                    val = cs.toMergedSequence();
                } else {
                    val = Sequence.of(cs.constructComplexContentDocument());
                }
            } else if (capturedSerializer != null) {
                String text = capturedSerializer.toString();
                val = TransformInstructionHelper.createLiteralValue(ctrl, text, asTypeStr);
            }
            if (asTypeStr != null) {
                val = TypeValidator.validateAndCoerce(name, val, asTypeStr);
            }
            ctrl.bindVariable(name, val);
            ctrl.globalFrame().setVariable(name, val);
        } finally {
            TransformRuntime.exitTemporaryOutputState();
            TransformRuntime.finishEvaluatingVariable(name);
        }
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
        // No-op: modes are encapsulated in Executable
    }

    static void initStylesheetModes(String className, String[] modeNames, String[] onNoMatches, String[] onMultipleMatches, boolean backwardsCompatible) {
        // No-op: modes are encapsulated in Executable
    }

    static void checkModeTyped(String className, String mode) {
        if (mode == null) return;
        Controller ctrl = TransformRuntime.getController();
        TransformRuntime.ModeConfig cfg = (ctrl != null && ctrl.getExecutable() != null) ? ctrl.getExecutable().modeConfig() : null;
        if (cfg != null && cfg.typedModes() != null && cfg.typedModes().contains(mode)) {
            throw new de.lyca.dagny.runtime.error.XsltTypeError("XTTE3100", "Mode '" + mode + "' requires typed nodes (typed='yes|strict|lax'), but untyped nodes were found");
        }
    }

    static void initInitialDocumentAccumulators(Controller ctrl, NodeStore store, String className, String initialMode, String initialTemplate) {
        if (ctrl == null || store == null) return;
        if (initialTemplate != null && !initialTemplate.isEmpty()) {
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
        // No-op: template packages are encapsulated in Executable
    }

    public static void registerFunctionPackages(String className, java.util.Map<Integer, Object> functionPackages) {
        // No-op: function packages are encapsulated in Executable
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

    public static void bindParam(NodeStore store, int contextNode, String name, Object defaultSelectAst, String asTypeStr) {
        Controller ctrl = TransformRuntime.getController();
        Sequence val = ctrl.currentFrame().getParam(name);
        boolean supplied = val != null;
        if (!supplied) {
            val = defaultSelectAst != null ? ctrl.evalSequence(store, contextNode, defaultSelectAst) : Sequence.empty();
        }
        if (asTypeStr != null) {
            String errCode = (!supplied && defaultSelectAst == null) ? "XTDE0700" : "XTTE0590";
            val = TransformRuntime.validateAndCoerce(name, val, asTypeStr, errCode);
        }
        ctrl.currentFrame().setVariable(name, val);
    }

    public static void bindParamLiteral(String name, String text, String asTypeStr) {
        Controller ctrl = TransformRuntime.getController();
        Sequence val = ctrl.currentFrame().getParam(name);
        boolean supplied = val != null;
        if (!supplied) {
            Sequence captured = ctrl.lastCapturedSequence();
            ctrl.setLastCapturedSequence(null);
            val = captured != null ? captured : createLiteralValue(ctrl, text, asTypeStr);
        }
        if (asTypeStr != null) {
            String errCode = (!supplied && (text == null || text.isEmpty())) ? "XTDE0700" : "XTTE0590";
            val = TransformRuntime.validateAndCoerce(name, val, asTypeStr, errCode);
        }
        ctrl.currentFrame().setVariable(name, val);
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
            } else if ("json".equalsIgnoreCase(serializer.getProperties().method()) ||
                       "adaptive".equalsIgnoreCase(serializer.getProperties().method())) {
                serializer.characters(CopyRuntime.serializeJson(map, serializer.getProperties().allowDuplicateNames()), false);
            } else {
                throw new XsltDynamicError("XTDE0450", "Cannot output a map item in an element or document sequence constructor");
            }
        }
    }

}
