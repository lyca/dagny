package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.CopyRuntime;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.io.StringWriter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * CaptureSerializer records immediate sequence constructor items and constructs
 * complex content trees or raw item sequences conforming to W3C XSLT 3.0 §§5.7.1 &amp; 5.7.2.
 */
public class CaptureSerializer extends XmlSerializer {
    private final StringWriter sw;
    private static final Appendable NOOP_APPENDABLE = new Appendable() {
        @Override public Appendable append(CharSequence csq) { return this; }
        @Override public Appendable append(CharSequence csq, int start, int end) { return this; }
        @Override public Appendable append(char c) { return this; }
    };
    private final boolean hasAsType;
    private final XmlSerializer parentSerializer;
    private Sequence capturedSequence = null;
    private final List<Item> capturedItems = new ArrayList<>();

    private int elementDepth = 0;
    private boolean hasDocumentRoot = false;
    private boolean hasWrittenTopLevelChild = false;
    private boolean topLevelLastWasAtomic = false;
    private FlatNodeStoreBuilder elemBuilder = null;
    private final Deque<Integer> elemIdStack = new ArrayDeque<>();
    private final Deque<Map<String, String>> nsScopeStack = new ArrayDeque<>();
    private final Deque<String> elemPrefixStack = new ArrayDeque<>();
    private final Deque<String> elemLocalStack = new ArrayDeque<>();
    private final Deque<String> elemUriStack = new ArrayDeque<>();
    private final Deque<Boolean> lastWasAtomicStack = new ArrayDeque<>();

    public CaptureSerializer(boolean hasAsType) {
        this((StringWriter) null, hasAsType, resolveDefaultOutputProperties(), null);
    }

    public CaptureSerializer(StringWriter sw, boolean hasAsType) {
        this(sw, hasAsType, resolveDefaultOutputProperties(), null);
    }

    public CaptureSerializer(StringWriter sw, boolean hasAsType, OutputProperties properties) {
        this(sw, hasAsType, properties, null);
    }

    public CaptureSerializer(StringWriter sw, boolean hasAsType, OutputProperties properties, XmlSerializer parentSerializer) {
        super(sw != null ? sw : NOOP_APPENDABLE, sanitizeCaptureProperties(properties));
        this.sw = sw;
        this.hasAsType = hasAsType;
        this.parentSerializer = parentSerializer;
        setTemporaryOutputState(true);
    }

    public CaptureSerializer(StringWriter sw) {
        this(sw, false);
    }

    private static OutputProperties resolveDefaultOutputProperties() {
        Controller ctrl = Controller.current();
        if (ctrl != null) {
            XmlSerializer primary = ctrl.serializer();
            if (primary != null && primary.getProperties() != null) {
                return primary.getProperties();
            }
            return ctrl.resolveOutputProperties(null, null, null);
        }
        return OutputProperties.DEFAULT;
    }

    private static OutputProperties sanitizeCaptureProperties(OutputProperties properties) {
        OutputProperties p = properties != null ? properties : OutputProperties.DEFAULT;
        return new OutputProperties(
                p.method(),
                p.byteOrderMark(),
                p.cdataSectionElements(),
                p.doctypePublic(),
                p.doctypeSystem(),
                p.encoding(),
                p.indent(),
                p.mediaType(),
                true, // Suppress XML declaration header for temporary captured trees
                "omit",
                p.version(),
                p.characterMaps(),
                p.escapeUriAttributes(),
                p.isMethodExplicit(),
                p.includeContentType(),
                p.htmlVersion(),
                p.allowDuplicateNames()
        );
    }

    @Override
    public void startDocument() {
        recordContentMutation();
        if (elemBuilder == null && elementDepth == 0) {
            elemBuilder = FlatNodeStore.builder(resolveNamePool());
            String curBase = de.lyca.dagny.runtime.transform.DocumentRuntime.currentBaseUri(de.lyca.dagny.runtime.transform.Controller.current());
            if (curBase != null) {
                elemBuilder.setBaseUri(curBase);
            }
            elemBuilder.startDocument();
            hasDocumentRoot = true;
            hasWrittenTopLevelChild = true;
            topLevelLastWasAtomic = false;
        }
    }

    @Override
    public void setBaseUri(String baseUri) {
        if (elemBuilder != null && baseUri != null && !baseUri.isEmpty()) {
            elemBuilder.setBaseUri(baseUri);
        }
    }

    @Override
    public void endDocument() {
        if (hasDocumentRoot && elementDepth == 0 && elemBuilder != null) {
            elemBuilder.endDocument();
            FlatNodeStore store = elemBuilder.build();
            capturedItems.add(NodeItem.of(store, store.getDocumentNode()));
            elemBuilder = null;
            hasDocumentRoot = false;
        }
    }

    @Override
    public boolean hasActiveDefaultNamespace() {
        for (Map<String, String> scope : nsScopeStack) {
            if (scope.containsKey("")) {
                return !scope.get("").isEmpty();
            }
        }
        return parentSerializer != null && parentSerializer.hasActiveDefaultNamespace();
    }

    @Override
    public String getInScopeUri(String prefix) {
        String p = prefix != null ? prefix : "";
        for (Map<String, String> scope : nsScopeStack) {
            if (scope.containsKey(p)) {
                return scope.get(p);
            }
        }
        return parentSerializer != null ? parentSerializer.getInScopeUri(p) : null;
    }

    @Override
    public void validateCanWriteAttributeOrNamespace(String kind) {
        if (isClosed()) {
            throw new XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        if (elementDepth > 0) {
            if (!insideTag) {
                throw new XsltDynamicError("XTDE0410", "Cannot write " + kind + " outside of start tag or after child nodes have been written");
            }
            return;
        }
        if (hasDocumentRoot) {
            throw new XsltDynamicError("XTDE0420", "Cannot write " + kind + " when no element is open");
        }
        if (hasAsType) {
            return;
        }
        if (parentSerializer != null) {
            parentSerializer.validateCanWriteAttributeOrNamespace(kind);
            if (hasWrittenTopLevelChild) {
                throw new XsltDynamicError("XTDE0410", "Cannot write " + kind + " outside of start tag or after child nodes have been written");
            }
            return;
        }
        throw new XsltDynamicError("XTDE0420", "Cannot write " + kind + " when no element is open");
    }

    @Override
    public boolean hasAsType() {
        return hasAsType;
    }

    @Override
    public int getElementDepth() {
        return elementDepth;
    }

    @Override
    public boolean isInsideTag() {
        return insideTag;
    }

    @Override
    public boolean isInsideElement() {
        return elementDepth > 0;
    }

    public List<Item> getCapturedItems() {
        return capturedItems;
    }

    @Override
    public void item(Item item) {
        recordItem(item);
    }

    public void recordItem(Item item) {
        if (item == null) return;
        if (elementDepth > 0 || hasDocumentRoot) {
            if (item instanceof NodeItem ni) {
                byte kind = ni.nodeKind();
                if (kind == NodeKind.ATTRIBUTE) {
                    validateCanWriteAttributeOrNamespace("attribute");
                    recordContentMutation();
                    String aPrefix = ni.prefix() != null ? ni.prefix() : "";
                    String aLocal = ni.localName() != null ? ni.localName() : "";
                    String aUri = ni.uri() != null ? ni.uri() : "";
                    if (!aUri.isEmpty() && !"xml".equals(aPrefix)) {
                        if (aPrefix.isEmpty()) {
                            aPrefix = generateInventedPrefix("ns");
                        } else {
                            String existingUri = getInScopeUri(aPrefix);
                            if (existingUri != null && !existingUri.equals(aUri)) {
                                aPrefix = generateInventedPrefix(aPrefix);
                            }
                        }
                        namespace(aPrefix, aUri);
                    }
                    int code = elemBuilder.getNamePool().allocate(aPrefix, aUri, aLocal);
                    elemBuilder.addAttribute(code, ni.stringValue());
                    return;
                }
                if (kind == NodeKind.NAMESPACE) {
                    validateCanWriteAttributeOrNamespace("namespace declaration");
                    namespace(namespacePrefix(ni), ni.stringValue());
                    return;
                }
                recordContentMutation();
                if (!lastWasAtomicStack.isEmpty()) {
                    lastWasAtomicStack.pop();
                    lastWasAtomicStack.push(false);
                }
                if (kind != NodeKind.TEXT || !ni.stringValue().isEmpty()) {
                    insideTag = false;
                }
                CopyRuntime.copyNodeToBuilder(ni.nodeStore(), ni.nodeId(), elemBuilder);
            } else {
                recordContentMutation();
                boolean lastWasAtomic = !lastWasAtomicStack.isEmpty() && lastWasAtomicStack.peek();
                String val = item.stringValue();
                if (lastWasAtomic || (val != null && !val.isEmpty())) {
                    insideTag = false;
                }
                if (lastWasAtomic) {
                    elemBuilder.addText(" ");
                }
                elemBuilder.addText(val);
                if (!lastWasAtomicStack.isEmpty()) {
                    lastWasAtomicStack.pop();
                    lastWasAtomicStack.push(true);
                }
            }
        } else {
            recordContentMutation();
            if (item instanceof NodeItem ni) {
                topLevelLastWasAtomic = false;
                byte kind = ni.nodeKind();
                if (kind == NodeKind.DOCUMENT) {
                    if (ni.nodeStore().getFirstChild(ni.nodeId()) != NodeStore.NULL_NODE) {
                        hasWrittenTopLevelChild = true;
                    }
                } else if (kind != NodeKind.ATTRIBUTE && kind != NodeKind.NAMESPACE) {
                    if (kind != NodeKind.TEXT || !ni.stringValue().isEmpty()) {
                        hasWrittenTopLevelChild = true;
                    }
                }
            } else if (item instanceof AtomicItem || (item instanceof StringValue && !(item instanceof NodeItem))) {
                String val = item.stringValue();
                if ((val != null && !val.isEmpty()) || topLevelLastWasAtomic) {
                    hasWrittenTopLevelChild = true;
                }
                topLevelLastWasAtomic = true;
            } else {
                topLevelLastWasAtomic = false;
                hasWrittenTopLevelChild = true;
            }
            capturedItems.add(item);
        }
    }

    public void recordSequence(Sequence seq) {
        if (seq != null && !seq.isEmpty()) {
            SequenceIterator it = seq.iterate();
            while (it.hasNext()) {
                recordItem(it.next());
            }
        }
    }

    public boolean hasCapturedSequence() {
        return capturedSequence != null;
    }

    public void setCapturedSequence(Sequence seq) {
        this.capturedSequence = seq;
    }

    public Sequence getCapturedSequence() {
        if (capturedSequence != null) {
            return capturedSequence;
        }
        if (hasAsType) {
            return toRawSequence();
        }
        return Sequence.of(constructComplexContentDocument());
    }

    public Sequence toRawSequence() {
        return Sequence.of(capturedItems.toArray(Item[]::new));
    }

    public Sequence toMergedSequence() {
        if (capturedItems.isEmpty()) {
            return Sequence.empty();
        }
        List<Item> merged = new ArrayList<>(capturedItems.size());
        StringBuilder pendingText = null;
        for (Item itm : capturedItems) {
            if (itm instanceof NodeItem ni && ni.nodeKind() == NodeKind.TEXT) {
                CharSequence val = ni.nodeStore().getRawValue(ni.nodeId());
                if (val != null && val.length() > 0) {
                    if (pendingText == null) pendingText = new StringBuilder();
                    pendingText.append(val);
                }
            } else {
                if (pendingText != null && pendingText.length() > 0) {
                    merged.add(createSyntheticTextNode(pendingText.toString()));
                    pendingText = null;
                }
                merged.add(itm);
            }
        }
        if (pendingText != null && pendingText.length() > 0) {
            merged.add(createSyntheticTextNode(pendingText.toString()));
        }
        return Sequence.of(merged.toArray(Item[]::new));
    }

    @Override
    public void characters(CharSequence text, boolean disableOutputEscaping) {
        if (text == null) return;
        if (!text.toString().isBlank()) {
            recordContentMutation();
        }
        if (elementDepth > 0 || hasDocumentRoot) {
            if (!lastWasAtomicStack.isEmpty()) {
                lastWasAtomicStack.pop();
                lastWasAtomicStack.push(false);
            }
            if (text.length() > 0) {
                insideTag = false;
            }
            elemBuilder.addText(text);
        } else {
            topLevelLastWasAtomic = false;
            if (text.length() > 0) {
                hasWrittenTopLevelChild = true;
            }
            FlatNodeStore s = FlatNodeStore.singleRootNode(resolveNamePool(), NodeKind.TEXT, NamePool.NULL_NAME, text);
            capturedItems.add(NodeItem.of(s, 0));
        }
    }

    @Override
    public void characters(CharSequence text) {
        characters(text, false);
    }

    @Override
    public void atomicValue(String val) {
        if (val == null) return;
        if (!val.isBlank()) {
            recordContentMutation();
        }
        if (elementDepth > 0 || hasDocumentRoot) {
            boolean lastWasAtomic = !lastWasAtomicStack.isEmpty() && lastWasAtomicStack.peek();
            if (lastWasAtomic || !val.isEmpty()) {
                insideTag = false;
            }
            if (lastWasAtomic) {
                elemBuilder.addText(" ");
            }
            elemBuilder.addText(val);
            if (!lastWasAtomicStack.isEmpty()) {
                lastWasAtomicStack.pop();
                lastWasAtomicStack.push(true);
            }
        } else {
            if (!val.isEmpty() || topLevelLastWasAtomic) {
                hasWrittenTopLevelChild = true;
            }
            topLevelLastWasAtomic = true;
            capturedItems.add(StringValue.of(val));
        }
    }

    @Override
    public void startElement(String prefix, String localName, String uri) {
        recordContentMutation();
        boolean isRoot = (elementDepth == 0 && !hasDocumentRoot);
        if (isRoot) {
            hasWrittenTopLevelChild = true;
            topLevelLastWasAtomic = false;
        }
        if (isRoot || elemBuilder == null) {
            elemBuilder = FlatNodeStore.builder(resolveNamePool());
            String curBase = de.lyca.dagny.runtime.transform.DocumentRuntime.currentBaseUri(de.lyca.dagny.runtime.transform.Controller.current());
            if (curBase != null) {
                elemBuilder.setBaseUri(curBase);
            }
        }
        insideTag = true;
        elemPrefixStack.push(prefix != null ? prefix : "");
        elemLocalStack.push(localName != null ? localName : "");
        elemUriStack.push(uri != null ? uri : "");
        int code = elemBuilder.getNamePool().allocate(prefix != null ? prefix : "", uri != null ? uri : "", localName != null ? localName : "");
        Map<String, String> currentScope = new java.util.HashMap<>();
        if (prefix != null && uri != null && !uri.isEmpty()) {
            currentScope.put(prefix, uri);
        }
        nsScopeStack.push(currentScope);
        int elemId = isRoot ? elemBuilder.startRootElement(code) : elemBuilder.startElement(code);
        elemIdStack.push(elemId);
        elementDepth++;
        lastWasAtomicStack.push(false);
        if ((prefix == null || prefix.isEmpty()) && (uri == null || uri.isEmpty()) && hasActiveDefaultNamespace()) {
            namespace("", "");
        }
    }

    @Override
    public void startElement(String prefix, String localName) {
        startElement(prefix, localName, "");
    }

    @Override
    public void endElement(String prefix, String localName) {
        insideTag = false;
        if (!nsScopeStack.isEmpty()) {
            nsScopeStack.pop();
        }
        if (!elemPrefixStack.isEmpty()) elemPrefixStack.pop();
        if (!elemLocalStack.isEmpty()) elemLocalStack.pop();
        if (!elemUriStack.isEmpty()) elemUriStack.pop();
        if (!lastWasAtomicStack.isEmpty()) {
            lastWasAtomicStack.pop();
        }
        if (elementDepth > 0) {
            elemBuilder.endElement();
            elemIdStack.pop();
            elementDepth--;
            if (elementDepth == 0 && !hasDocumentRoot) {
                FlatNodeStore store = elemBuilder.build();
                int rootElem = 0;
                capturedItems.add(NodeItem.of(store, rootElem));
                elemBuilder = null;
            }
        }
    }

    @Override
    public void endElement() {
        endElement("", "");
    }

    @Override
    public void resetAtomicState() {
        if (!lastWasAtomicStack.isEmpty()) {
            lastWasAtomicStack.pop();
            lastWasAtomicStack.push(false);
        }
        topLevelLastWasAtomic = false;
    }

    private String resolveNamespaceUri(String prefix) {
        if ("xml".equals(prefix)) {
            return "http://www.w3.org/XML/1998/namespace";
        }
        if (prefix == null || prefix.isEmpty()) {
            return "";
        }
        for (Map<String, String> scope : nsScopeStack) {
            String u = scope.get(prefix);
            if (u != null) return u;
        }
        if (parentSerializer != null) {
            String u = parentSerializer.getInScopeUri(prefix);
            if (u != null) return u;
        }
        Controller ctrl = Controller.current();
        if (ctrl != null && ctrl.stylesheetNamespaces() != null) {
            String u = ctrl.stylesheetNamespaces().get(prefix);
            if (u != null) return u;
        }
        return "";
    }

    @Override
    public void attribute(String name, String value) {
        validateCanWriteAttributeOrNamespace("attribute");
        recordContentMutation();
        String val = value != null ? value : "";
        int colon = name.indexOf(':');
        String prefix = colon > 0 ? name.substring(0, colon) : "";
        String local = colon > 0 ? name.substring(colon + 1) : name;
        String uri = resolveNamespaceUri(prefix);

        if (elementDepth > 0) {
            int code = elemBuilder.getNamePool().allocate(prefix, uri, local);
            elemBuilder.addAttribute(code, val);
        } else {
            NamePool pool = resolveNamePool();
            int code = pool.allocate(prefix, uri, local);
            FlatNodeStore attrStore = FlatNodeStore.singleRootNode(pool, NodeKind.ATTRIBUTE, code, val);
            capturedItems.add(NodeItem.of(attrStore, 0));
        }
    }

    @Override
    public void namespace(String prefix, String uri) {
        validateCanWriteAttributeOrNamespace("namespace declaration");
        recordContentMutation();
        String p = prefix != null ? prefix : "";
        String u = uri != null ? uri : "";
        if (!nsScopeStack.isEmpty()) {
            nsScopeStack.peek().put(p, u);
        }
        if (elementDepth > 0) {
            if (!elemIdStack.isEmpty()) {
                String curPrefix = elemPrefixStack.peek();
                String curUri = elemUriStack.peek();
                String curLocal = elemLocalStack.peek();
                if (p.equals(curPrefix) && !curUri.isEmpty() && !u.equals(curUri)) {
                    String newPrefix = generateInventedPrefix(p);
                    elemPrefixStack.pop();
                    elemPrefixStack.push(newPrefix);
                    int newCode = elemBuilder.getNamePool().allocate(newPrefix, curUri, curLocal);
                    elemBuilder.setElementNameCode(elemIdStack.peek(), newCode);
                    elemBuilder.addNamespaceDeclaration(elemIdStack.peek(), newPrefix, curUri);
                }
                elemBuilder.addNamespaceDeclaration(elemIdStack.peek(), p, u);
            }
        } else {
            NamePool pool = resolveNamePool();
            int code = pool.allocate("", "", p);
            FlatNodeStore nsStore = FlatNodeStore.singleRootNode(pool, NodeKind.NAMESPACE, code, u);
            capturedItems.add(NodeItem.of(nsStore, 0));
        }
    }

    @Override
    public void comment(CharSequence text) {
        recordContentMutation();
        CharSequence t = text != null ? text : "";
        if (elementDepth > 0 || hasDocumentRoot) {
            insideTag = false;
            elemBuilder.addComment(t);
        } else {
            hasWrittenTopLevelChild = true;
            topLevelLastWasAtomic = false;
            FlatNodeStore commentStore = FlatNodeStore.singleRootNode(resolveNamePool(), NodeKind.COMMENT, NamePool.NULL_NAME, t);
            capturedItems.add(NodeItem.of(commentStore, 0));
        }
    }

    @Override
    public void processingInstruction(String target, CharSequence data) {
        recordContentMutation();
        String tgt = target != null ? target : "";
        CharSequence d = data != null ? data : "";
        if (elementDepth > 0 || hasDocumentRoot) {
            insideTag = false;
            elemBuilder.addProcessingInstruction(tgt, d);
        } else {
            hasWrittenTopLevelChild = true;
            topLevelLastWasAtomic = false;
            NamePool pool = resolveNamePool();
            int code = pool.allocate(tgt);
            FlatNodeStore piStore = FlatNodeStore.singleRootNode(pool, NodeKind.PROCESSING_INSTRUCTION, code, d);
            capturedItems.add(NodeItem.of(piStore, 0));
        }
    }

    public NodeItem constructComplexContentDocument() {
        List<Item> processed = processComplexContentItems(capturedItems, true);
        FlatNodeStoreBuilder b = FlatNodeStore.builder(resolveNamePool());
        String curBase = de.lyca.dagny.runtime.transform.DocumentRuntime.currentBaseUri(de.lyca.dagny.runtime.transform.Controller.current());
        if (curBase != null) {
            b.setBaseUri(curBase);
        }
        b.startDocument();
        for (Item itm : processed) {
            if (itm instanceof NodeItem ni) {
                CopyRuntime.copyNodeToBuilder(ni.nodeStore(), ni.nodeId(), b);
            } else {
                b.addText(itm.stringValue());
            }
        }
        b.endDocument();
        FlatNodeStore store = b.build();
        return NodeItem.of(store, store.getDocumentNode());
    }

    public void emitComplexContent(XmlSerializer target) {
        List<Item> processed = processComplexContentItems(capturedItems, false);
        for (Item itm : processed) {
            if (itm instanceof NodeItem ni) {
                byte kind = ni.nodeKind();
                switch (kind) {
                    case NodeKind.ATTRIBUTE -> {
                        String aPrefix = ni.prefix();
                        String aLocal = ni.localName();
                        String aUri = ni.uri();
                        if (aUri != null && !aUri.isEmpty() && !"xml".equals(aPrefix)) {
                            if (aPrefix == null || aPrefix.isEmpty()) {
                                aPrefix = target.generateInventedPrefix("ns");
                            } else {
                                String existingUri = target.getInScopeUri(aPrefix);
                                if (existingUri != null && !existingUri.equals(aUri)) {
                                    aPrefix = target.generateInventedPrefix(aPrefix);
                                }
                            }
                            target.namespace(aPrefix, aUri);
                        }
                        String aName = (aPrefix != null && !aPrefix.isEmpty()) ? aPrefix + ":" + aLocal : aLocal;
                        target.attribute(aName, ni.stringValue());
                    }
                    case NodeKind.NAMESPACE -> target.namespace(namespacePrefix(ni), ni.stringValue());
                    case NodeKind.TEXT -> target.characters(ni.stringValue(), false);
                    case NodeKind.COMMENT -> target.comment(ni.stringValue());
                    case NodeKind.PROCESSING_INSTRUCTION -> target.processingInstruction(ni.localName(), ni.stringValue());
                    default -> CopyRuntime.serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), target);
                }
            } else {
                target.characters(itm.stringValue(), false);
            }
        }
    }

    private static String namespacePrefix(NodeItem ni) {
        String local = ni.localName();
        if (local != null && !local.isEmpty()) {
            return local;
        }
        String prefix = ni.prefix();
        return prefix != null ? prefix : "";
    }

    /**
     * Executes the 11 ordered steps of W3C XSLT 3.0 §5.7.1 (Constructing Complex Content).
     */
    public static List<Item> processComplexContentItems(List<Item> rawItems, boolean isDocument) {
        if (rawItems == null || rawItems.isEmpty()) {
            return Collections.emptyList();
        }

        // Step 2: Recursively flatten arrays
        List<Item> step2Items = new ArrayList<>(rawItems.size());
        for (Item itm : rawItems) {
            if (itm instanceof ArrayItem arr) {
                flattenArray(arr, step2Items);
            } else {
                step2Items.add(itm);
            }
        }

        // Step 3 & 4: Convert atomic values to strings and merge consecutive atomics with " "
        // (stored directly as String objects to avoid intermediate single-node FlatNodeStore allocations)
        List<Object> step4Objects = new ArrayList<>(step2Items.size());
        StringBuilder atomicRun = null;

        for (Item itm : step2Items) {
            if (itm instanceof AtomicItem ai) {
                if (atomicRun == null) {
                    atomicRun = new StringBuilder();
                } else {
                    atomicRun.append(' ');
                }
                atomicRun.append(ai.stringValue());
            } else if (itm instanceof StringValue sv && !(itm instanceof NodeItem)) {
                if (atomicRun == null) {
                    atomicRun = new StringBuilder();
                } else {
                    atomicRun.append(' ');
                }
                atomicRun.append(sv.stringValue());
            } else {
                if (atomicRun != null) {
                    step4Objects.add(atomicRun.toString());
                    atomicRun = null;
                }
                step4Objects.add(itm);
            }
        }
        if (atomicRun != null) {
            step4Objects.add(atomicRun.toString());
        }

        // Step 5, 6 & 7: Expand document nodes, drop zero-length text, and merge adjacent text nodes
        List<Item> step7Items = new ArrayList<>(step4Objects.size());
        StringBuilder pendingText = null;

        for (Object obj : step4Objects) {
            if (obj instanceof String s) {
                if (!s.isEmpty()) {
                    if (pendingText == null) pendingText = new StringBuilder();
                    pendingText.append(s);
                }
            } else if (obj instanceof NodeItem ni) {
                byte kind = ni.nodeKind();
                if (kind == NodeKind.DOCUMENT) {
                    NodeStore store = ni.nodeStore();
                    for (int c = store.getFirstChild(ni.nodeId()); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
                        if (store.getNodeKind(c) == NodeKind.TEXT) {
                            CharSequence val = store.getRawValue(c);
                            if (val != null && val.length() > 0) {
                                if (pendingText == null) pendingText = new StringBuilder();
                                pendingText.append(val);
                            }
                        } else {
                            if (pendingText != null && pendingText.length() > 0) {
                                step7Items.add(createSyntheticTextNode(pendingText.toString()));
                                pendingText.setLength(0);
                            }
                            step7Items.add(NodeItem.of(store, c));
                        }
                    }
                } else if (kind == NodeKind.TEXT) {
                    CharSequence val = ni.nodeStore().getRawValue(ni.nodeId());
                    if (val != null && val.length() > 0) {
                        if (pendingText == null) pendingText = new StringBuilder();
                        pendingText.append(val);
                    }
                } else {
                    if (pendingText != null && pendingText.length() > 0) {
                        step7Items.add(createSyntheticTextNode(pendingText.toString()));
                        pendingText.setLength(0);
                    }
                    step7Items.add(ni);
                }
            } else {
                if (pendingText != null && pendingText.length() > 0) {
                    step7Items.add(createSyntheticTextNode(pendingText.toString()));
                    pendingText.setLength(0);
                }
                step7Items.add((Item) obj);
            }
        }
        if (pendingText != null && pendingText.length() > 0) {
            step7Items.add(createSyntheticTextNode(pendingText.toString()));
        }

        // Step 8: Error checks (XTDE0410, XTDE0420, XTDE0450)
        boolean seenChild = false;
        for (Item itm : step7Items) {
            if (itm instanceof NodeItem ni) {
                byte kind = ni.nodeKind();
                if (kind == NodeKind.ATTRIBUTE || kind == NodeKind.NAMESPACE) {
                    if (isDocument) {
                        throw new XsltDynamicError("XTDE0420", "Cannot create attribute or namespace node as child of a document node");
                    }
                    if (seenChild) {
                        throw new XsltDynamicError("XTDE0410", "Cannot add attribute or namespace node after children have been written");
                    }
                } else {
                    seenChild = true;
                }
            } else if (itm instanceof FunctionItem || itm instanceof MapItem) {
                throw new XsltDynamicError("XTDE0450", "Cannot copy a function or map item into complex content");
            } else {
                seenChild = true;
            }
        }

        // Step 9 & 10: Deduplicate namespaces and attributes
        List<Item> nonAttrNs = new ArrayList<>();
        Map<String, Item> attributesByQName = new LinkedHashMap<>();
        Map<String, Item> namespacesByPrefix = new LinkedHashMap<>();
        for (Item itm : step7Items) {
            if (itm instanceof NodeItem ni) {
                if (ni.nodeKind() == NodeKind.ATTRIBUTE) {
                    attributesByQName.put(ni.qName(), itm);
                } else if (ni.nodeKind() == NodeKind.NAMESPACE) {
                    namespacesByPrefix.put(namespacePrefix(ni), itm);
                } else {
                    nonAttrNs.add(itm);
                }
            } else {
                nonAttrNs.add(itm);
            }
        }

        List<Item> result = new ArrayList<>(namespacesByPrefix.size() + attributesByQName.size() + nonAttrNs.size());
        result.addAll(namespacesByPrefix.values());
        result.addAll(attributesByQName.values());
        result.addAll(nonAttrNs);
        return result;
    }

    private static void flattenArray(ArrayItem arr, List<Item> target) {
        for (int i = 0; i < arr.size(); i++) {
            Sequence member = arr.get(i);
            if (member != null) {
                SequenceIterator it = member.iterate();
                while (it.hasNext()) {
                    Item m = it.next();
                    if (m instanceof ArrayItem nested) {
                        flattenArray(nested, target);
                    } else {
                        target.add(m);
                    }
                }
            }
        }
    }

    public static NodeItem createSyntheticTextNode(String text) {
        FlatNodeStore s = FlatNodeStore.singleRootNode(resolveNamePool(), NodeKind.TEXT, NamePool.NULL_NAME, text);
        return NodeItem.of(s, 0);
    }

    @Override
    public String toString() {
        if (sw != null && sw.getBuffer().length() > 0) {
            return sw.toString();
        }
        if (!capturedItems.isEmpty()) {
            StringWriter tempSw = new StringWriter();
            XmlSerializer tempSer = new XmlSerializer(tempSw, getProperties());
            emitComplexContent(tempSer);
            return tempSw.toString();
        }
        return "";
    }

    private static NamePool resolveNamePool() {
        Controller ctrl = Controller.current();
        return ctrl != null ? ctrl.namePool() : NamePool.getDefault();
    }
}
