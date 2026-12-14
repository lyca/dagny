// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.CopyRuntime;
import de.lyca.dagny.runtime.transform.DocumentRuntime;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.io.StringWriter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * CaptureSerializer records immediate sequence constructor items and constructs
 * complex content trees or raw item sequences conforming to W3C XSLT 3.0 §§5.7.1 &amp; 5.7.2.
 */
public final class CaptureSerializer extends XmlSerializer {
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
    private final CaptureReplayBuffer replayBuffer;
    private DtdMetadata capturedDtdMetadata = null;
    private Map<String, String> topLevelNsScope = null;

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
    private final Deque<Boolean> inheritNamespacesStack = new ArrayDeque<>();
    private final Deque<Map<String, String>> pendingNonInheritedNsStack = new ArrayDeque<>();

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
        this(sw, hasAsType, properties, parentSerializer, false);
    }

    public CaptureSerializer(StringWriter sw, boolean hasAsType, OutputProperties properties, XmlSerializer parentSerializer, boolean replayMode) {
        super(sw != null ? sw : NOOP_APPENDABLE, sanitizeCaptureProperties(properties));
        this.sw = sw;
        this.hasAsType = hasAsType;
        this.parentSerializer = parentSerializer;
        this.replayBuffer = replayMode ? new CaptureReplayBuffer() : null;
        setTemporaryOutputState(true);
    }

    public boolean isReplayMode() {
        return replayBuffer != null;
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
        return (properties != null ? properties : OutputProperties.DEFAULT).withOmitXmlDeclarationForCapture();
    }

    @Override
    public void startDocument() {
        recordContentMutation();
        if (replayBuffer != null) {
            if (!hasDocumentRoot && elementDepth == 0) {
                hasDocumentRoot = true;
                hasWrittenTopLevelChild = true;
                topLevelLastWasAtomic = false;
                replayBuffer.addStartDocument();
            }
            return;
        }
        if (elemBuilder == null && elementDepth == 0) {
            elemBuilder = FlatNodeStore.builder(resolveNamePool());
            String curBase = DocumentRuntime.currentBaseUri(Controller.current());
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
        if (replayBuffer != null) {
            if (baseUri != null && !baseUri.isEmpty()) {
                replayBuffer.addSetBaseUri(baseUri);
            }
            return;
        }
        if (elemBuilder != null && baseUri != null && !baseUri.isEmpty()) {
            elemBuilder.setBaseUri(baseUri);
        }
    }

    @Override
    public void propagateUnparsedEntities(DtdMetadata dtd) {
        if (dtd != null) {
            DtdMetadata copy = dtd.copyEntitiesOnly();
            if (copy != null) {
                this.capturedDtdMetadata = copy;
            }
        }
    }

    @Override
    public void endDocument() {
        if (replayBuffer != null) {
            if (hasDocumentRoot && elementDepth == 0) {
                hasDocumentRoot = false;
                replayBuffer.addEndDocument();
            }
            return;
        }
        if (hasDocumentRoot && elementDepth == 0 && elemBuilder != null) {
            elemBuilder.endDocument();
            if (capturedDtdMetadata != null) {
                elemBuilder.setDtdMetadata(capturedDtdMetadata.copyEntitiesOnly());
            }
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
        if (topLevelNsScope != null && topLevelNsScope.containsKey("")) {
            return !topLevelNsScope.get("").isEmpty();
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
        if (topLevelNsScope != null && topLevelNsScope.containsKey(p)) {
            return topLevelNsScope.get(p);
        }
        return parentSerializer != null ? parentSerializer.getInScopeUri(p) : null;
    }

    @Override
    public void validateCanWriteAttributeOrNamespace(String kind) {
        if (isClosed()) {
            throw new DynamicError("XTDE1490", "Primary result document is already closed");
        }
        if (elementDepth > 0) {
            if (!insideTag) {
                throw new DynamicError("XTDE0410", "Cannot write " + kind + " outside of start tag or after child nodes have been written");
            }
            return;
        }
        if (hasDocumentRoot) {
            throw new DynamicError("XTDE0420", "Cannot write " + kind + " when no element is open");
        }
        if (hasAsType) {
            return;
        }
        if (parentSerializer != null) {
            parentSerializer.validateCanWriteAttributeOrNamespace(kind);
            if (hasWrittenTopLevelChild) {
                throw new DynamicError("XTDE0410", "Cannot write " + kind + " outside of start tag or after child nodes have been written");
            }
            return;
        }
        throw new DynamicError("XTDE0420", "Cannot write " + kind + " when no element is open");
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

    @Override
    public void setCurrentElementInheritNamespaces(boolean inherit) {
        if (!inheritNamespacesStack.isEmpty()) {
            inheritNamespacesStack.pop();
            inheritNamespacesStack.push(inherit);
        }
        if (replayBuffer != null) {
            replayBuffer.addSetInheritNamespaces(inherit);
        }
    }

    @Override
    public boolean isCurrentElementInheritNamespaces() {
        return inheritNamespacesStack.isEmpty() || Boolean.TRUE.equals(inheritNamespacesStack.peek());
    }

    private void flushPendingNonInheritedNamespaces() {
        if (!insideTag || pendingNonInheritedNsStack.isEmpty()) {
            return;
        }
        Map<String, String> nonInherited = pendingNonInheritedNsStack.peek();
        if (nonInherited.isEmpty()) {
            return;
        }
        pendingNonInheritedNsStack.pop();
        pendingNonInheritedNsStack.push(Map.of());
        Map<String, String> curScope = nsScopeStack.peek();
        for (Map.Entry<String, String> entry : nonInherited.entrySet()) {
            String p = entry.getKey();
            if (curScope != null && curScope.containsKey(p)) {
                continue;
            }
            if (curScope != null) {
                curScope.put(p, "");
            }
            if (replayBuffer != null) {
                replayBuffer.addNamespace(p, "");
            } else if (elemBuilder != null && !elemIdStack.isEmpty()) {
                elemBuilder.addNamespaceDeclaration(elemIdStack.peek(), p, "");
            }
        }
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
                    if (replayBuffer != null) {
                        replayBuffer.addItem(item);
                        return;
                    }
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
                    if (replayBuffer != null) {
                        recordContentMutation();
                        replayBuffer.addItem(item);
                        return;
                    }
                    namespace(ComplexContentProcessor.namespacePrefix(ni), ni.stringValue());
                    return;
                }
                recordContentMutation();
                if (!lastWasAtomicStack.isEmpty()) {
                    lastWasAtomicStack.pop();
                    lastWasAtomicStack.push(false);
                }
                if (kind != NodeKind.TEXT || !ni.stringValue().isEmpty()) {
                    flushPendingNonInheritedNamespaces();
                    insideTag = false;
                }
                if (replayBuffer != null) {
                    replayBuffer.addItem(item);
                } else {
                    CopyRuntime.copyNodeToBuilder(ni.nodeStore(), ni.nodeId(), elemBuilder);
                }
            } else {
                recordContentMutation();
                boolean lastWasAtomic = !lastWasAtomicStack.isEmpty() && lastWasAtomicStack.peek();
                String val = item.stringValue();
                if (lastWasAtomic || (val != null && !val.isEmpty())) {
                    flushPendingNonInheritedNamespaces();
                    insideTag = false;
                }
                if (replayBuffer != null) {
                    replayBuffer.addItem(item);
                } else {
                    if (lastWasAtomic) {
                        elemBuilder.addText(" ");
                    }
                    elemBuilder.addText(val);
                }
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
            if (replayBuffer != null) {
                replayBuffer.addItem(item);
            } else {
                capturedItems.add(item);
            }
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
        return ComplexContentProcessor.toMergedSequence(capturedItems);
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
                flushPendingNonInheritedNamespaces();
                insideTag = false;
            }
            if (replayBuffer != null) {
                replayBuffer.addCharacters(text, disableOutputEscaping);
            } else {
                elemBuilder.addText(text);
            }
        } else {
            topLevelLastWasAtomic = false;
            if (text.length() > 0) {
                hasWrittenTopLevelChild = true;
            }
            if (replayBuffer != null) {
                replayBuffer.addCharacters(text, disableOutputEscaping);
            } else {
                FlatNodeStore s = FlatNodeStore.singleRootNode(resolveNamePool(), NodeKind.TEXT, NamePool.NULL_NAME, text);
                capturedItems.add(NodeItem.of(s, 0));
            }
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
                flushPendingNonInheritedNamespaces();
                insideTag = false;
            }
            if (replayBuffer != null) {
                replayBuffer.addAtomicValue(val);
            } else {
                if (lastWasAtomic) {
                    elemBuilder.addText(" ");
                }
                elemBuilder.addText(val);
            }
            if (!lastWasAtomicStack.isEmpty()) {
                lastWasAtomicStack.pop();
                lastWasAtomicStack.push(true);
            }
        } else {
            if (!val.isEmpty() || topLevelLastWasAtomic) {
                hasWrittenTopLevelChild = true;
            }
            topLevelLastWasAtomic = true;
            if (replayBuffer != null) {
                replayBuffer.addAtomicValue(val);
            } else {
                capturedItems.add(StringValue.of(val));
            }
        }
    }

    @Override
    public void startElement(String prefix, String localName, String uri) {
        recordContentMutation();
        if (elementDepth > 0 && insideTag) {
            flushPendingNonInheritedNamespaces();
        }
        boolean parentInherit = isCurrentElementInheritNamespaces();
        Map<String, String> nonInherited = Map.of();
        if (!parentInherit && !nsScopeStack.isEmpty()) {
            Map<String, String> active = new HashMap<>();
            for (Map<String, String> scope : nsScopeStack) {
                for (Map.Entry<String, String> e : scope.entrySet()) {
                    if (!"xml".equals(e.getKey())) {
                        active.putIfAbsent(e.getKey(), e.getValue());
                    }
                }
            }
            active.values().removeIf(String::isEmpty);
            if (!active.isEmpty()) {
                nonInherited = active;
            }
        }
        boolean isRoot = (elementDepth == 0 && !hasDocumentRoot);
        if (isRoot) {
            hasWrittenTopLevelChild = true;
            topLevelLastWasAtomic = false;
        }
        insideTag = true;
        elemPrefixStack.push(prefix != null ? prefix : "");
        elemLocalStack.push(localName != null ? localName : "");
        elemUriStack.push(uri != null ? uri : "");
        Map<String, String> currentScope = new HashMap<>();
        if (prefix != null && uri != null && !uri.isEmpty()) {
            currentScope.put(prefix, uri);
        }
        nsScopeStack.push(currentScope);
        inheritNamespacesStack.push(Boolean.TRUE);
        pendingNonInheritedNsStack.push(nonInherited);
        elementDepth++;
        lastWasAtomicStack.push(false);
        if (replayBuffer != null) {
            if ((prefix == null || prefix.isEmpty()) && (uri == null || uri.isEmpty()) && hasActiveDefaultNamespace()) {
                currentScope.put("", "");
            }
            replayBuffer.addStartElement(prefix, localName, uri);
            return;
        }
        if (isRoot || elemBuilder == null) {
            elemBuilder = FlatNodeStore.builder(resolveNamePool());
            String curBase = DocumentRuntime.currentBaseUri(Controller.current());
            if (curBase != null) {
                elemBuilder.setBaseUri(curBase);
            }
        }
        int code = elemBuilder.getNamePool().allocate(prefix != null ? prefix : "", uri != null ? uri : "", localName != null ? localName : "");
        int elemId = isRoot ? elemBuilder.startRootElement(code) : elemBuilder.startElement(code);
        elemIdStack.push(elemId);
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
        flushPendingNonInheritedNamespaces();
        insideTag = false;
        if (!nsScopeStack.isEmpty()) {
            nsScopeStack.pop();
        }
        if (!inheritNamespacesStack.isEmpty()) {
            inheritNamespacesStack.pop();
        }
        if (!pendingNonInheritedNsStack.isEmpty()) {
            pendingNonInheritedNsStack.pop();
        }
        if (!elemPrefixStack.isEmpty()) elemPrefixStack.pop();
        if (!elemLocalStack.isEmpty()) elemLocalStack.pop();
        if (!elemUriStack.isEmpty()) elemUriStack.pop();
        if (!lastWasAtomicStack.isEmpty()) {
            lastWasAtomicStack.pop();
        }
        if (replayBuffer != null) {
            if (elementDepth > 0) {
                elementDepth--;
            }
            replayBuffer.addEndElement(prefix, localName);
            return;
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
        if (replayBuffer != null) {
            replayBuffer.addResetAtomic();
        }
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
        if (replayBuffer != null) {
            replayBuffer.addAttribute(name, val);
            return;
        }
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
        if (replayBuffer != null) {
            if (elementDepth == 0) {
                if (topLevelNsScope == null) {
                    topLevelNsScope = new HashMap<>();
                }
                topLevelNsScope.put(p, u);
            }
            replayBuffer.addNamespace(p, u);
            return;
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
        if (replayBuffer != null) {
            if (elementDepth > 0 || hasDocumentRoot) {
                flushPendingNonInheritedNamespaces();
                insideTag = false;
            } else {
                hasWrittenTopLevelChild = true;
                topLevelLastWasAtomic = false;
            }
            replayBuffer.addComment(t);
            return;
        }
        if (elementDepth > 0 || hasDocumentRoot) {
            flushPendingNonInheritedNamespaces();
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
        if (replayBuffer != null) {
            if (elementDepth > 0 || hasDocumentRoot) {
                flushPendingNonInheritedNamespaces();
                insideTag = false;
            } else {
                hasWrittenTopLevelChild = true;
                topLevelLastWasAtomic = false;
            }
            replayBuffer.addProcessingInstruction(tgt, d);
            return;
        }
        if (elementDepth > 0 || hasDocumentRoot) {
            flushPendingNonInheritedNamespaces();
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
        return ComplexContentProcessor.constructComplexContentDocument(capturedItems, capturedDtdMetadata);
    }

    public void emitComplexContent(XmlSerializer target) {
        ComplexContentProcessor.emitComplexContent(capturedItems, target);
    }

    public void replayTo(XmlSerializer target) {
        if (replayBuffer != null) {
            replayBuffer.replayTo(target, capturedDtdMetadata);
        }
    }

    /**
     * Executes the 11 ordered steps of W3C XSLT 3.0 §5.7.1 (Constructing Complex Content).
     */
    public static List<Item> processComplexContentItems(List<Item> rawItems, boolean isDocument) {
        return ComplexContentProcessor.processComplexContentItems(rawItems, isDocument);
    }

    public static NodeItem createSyntheticTextNode(String text) {
        return ComplexContentProcessor.createSyntheticTextNode(text);
    }

    @Override
    public String toString() {
        if (sw != null && sw.getBuffer().length() > 0) {
            return sw.toString();
        }
        if ((replayBuffer != null && !replayBuffer.isEmpty()) || !capturedItems.isEmpty()) {
            StringWriter tempSw = new StringWriter();
            XmlSerializer tempSer = new XmlSerializer(tempSw, getProperties());
            if (replayBuffer != null) {
                replayTo(tempSer);
            } else {
                emitComplexContent(tempSer);
            }
            return tempSw.toString();
        }
        return "";
    }

    private static NamePool resolveNamePool() {
        return ComplexContentProcessor.resolveNamePool();
    }
}
