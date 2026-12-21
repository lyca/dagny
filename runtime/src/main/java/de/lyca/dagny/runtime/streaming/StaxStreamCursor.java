// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.streaming;

import com.ctc.wstx.exc.WstxLazyException;
import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.NodeItem;
import org.codehaus.stax2.XMLInputFactory2;
import org.codehaus.stax2.XMLStreamReader2;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.URI;
import java.util.AbstractList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Lightweight StAX-based cursor that wraps an {@link XMLStreamReader}
 * and tracks element nesting depth, ancestor context, and in-scope namespaces
 * for streamable evaluation.
 */
public class StaxStreamCursor implements AutoCloseable {

    @FunctionalInterface
    public interface AccumulatorHook {
        void onEvent(int eventType, int depth, XMLStreamReader reader);
    }

    /**
     * Snapshot metadata of an ancestor element in the stream spine.
     */
    public static class AncestorElement {
        private static final int MAX_RETAINED_TEXT_CAPACITY = 4096;

        private String prefix;
        private String uri;
        private String localName;
        private List<AttributeData> attributes;
        private Map<String, String> namespaces;
        private StringBuilder textBuffer;

        public AncestorElement(String prefix, String uri, String localName, List<AttributeData> attributes, Map<String, String> namespaces) {
            this(prefix, uri, localName, attributes, namespaces, null);
        }

        public AncestorElement(String prefix, String uri, String localName, List<AttributeData> attributes, Map<String, String> namespaces, StringBuilder textBuffer) {
            this.prefix = prefix;
            this.uri = uri;
            this.localName = localName;
            this.attributes = attributes != null ? attributes : List.of();
            this.namespaces = namespaces != null ? namespaces : Map.of();
            this.textBuffer = textBuffer;
        }

        void reset(String prefix, String uri, String localName, List<AttributeData> attributes, Map<String, String> namespaces) {
            this.prefix = prefix;
            this.uri = uri;
            this.localName = localName;
            this.attributes = attributes != null ? attributes : List.of();
            this.namespaces = namespaces != null ? namespaces : Map.of();
            if (this.textBuffer != null) {
                if (this.textBuffer.capacity() > MAX_RETAINED_TEXT_CAPACITY) {
                    this.textBuffer = null;
                } else {
                    this.textBuffer.setLength(0);
                }
            }
        }

        void clearRefs() {
            this.prefix = null;
            this.uri = null;
            this.localName = null;
            this.attributes = List.of();
            this.namespaces = Map.of();
            if (this.textBuffer != null) {
                if (this.textBuffer.capacity() > MAX_RETAINED_TEXT_CAPACITY) {
                    this.textBuffer = null;
                } else {
                    this.textBuffer.setLength(0);
                }
            }
        }

        void appendText(char[] chars, int start, int length) {
            if (length <= 0) {
                return;
            }
            if (textBuffer == null) {
                textBuffer = new StringBuilder(Math.max(16, length));
            }
            textBuffer.append(chars, start, length);
        }

        public String prefix() { return prefix; }
        public String uri() { return uri; }
        public String localName() { return localName; }
        public List<AttributeData> attributes() { return attributes; }
        public Map<String, String> namespaces() { return namespaces; }
        public StringBuilder textBuffer() {
            if (textBuffer == null) {
                textBuffer = new StringBuilder();
            }
            return textBuffer;
        }
        public String textContent() { return textBuffer != null ? textBuffer.toString() : ""; }

        public record AttributeData(String prefix, String uri, String localName, String value) {}
    }

    record PrologEvent(int type, String target, String text) {}

    private static final int INITIAL_STACK_CAPACITY = 32;

    private XMLStreamReader reader;
    private AutoCloseable closeableResource;
    private final String baseUri;
    private final XmlSecurityPolicy securityPolicy;
    private int depth;
    private long eventSeq;
    private WhitespaceFilter whitespaceFilter;
    private boolean[] xmlSpacePreserveStack = new boolean[INITIAL_STACK_CAPACITY];
    private boolean[] stripSpaceStack = new boolean[INITIAL_STACK_CAPACITY];
    private final List<AccumulatorHook> preDescentHooks = new ArrayList<>();
    private final List<AccumulatorHook> postDescentHooks = new ArrayList<>();
    private final List<AccumulatorHook> leafHooks = new ArrayList<>();
    private boolean trackAncestorText;
    private AncestorElement[] ancestorPool = new AncestorElement[INITIAL_STACK_CAPACITY];
    private int ancestorDepth;
    private final List<AncestorElement> ancestorStackView = new AbstractList<>() {
        @Override
        public AncestorElement get(int index) {
            if (index < 0 || index >= ancestorDepth) {
                throw new IndexOutOfBoundsException(index);
            }
            return ancestorPool[index];
        }

        @Override
        public int size() {
            return ancestorDepth;
        }
    };
    private DtdMetadata dtdMetadata;
    private boolean dtdScanned;
    private boolean deferredStartElement;
    private final ArrayDeque<PrologEvent> deferredProlog = new ArrayDeque<>();

    public StaxStreamCursor(XMLStreamReader reader) {
        this(reader, null, null);
    }

    public StaxStreamCursor(XMLStreamReader reader, AutoCloseable closeableResource) {
        this(reader, closeableResource, null);
    }

    public StaxStreamCursor(XMLStreamReader reader, AutoCloseable closeableResource, String baseUri) {
        this(reader, closeableResource, baseUri, XmlSecurityPolicy.DEFAULT);
    }

    public StaxStreamCursor(XMLStreamReader reader, AutoCloseable closeableResource, String baseUri, XmlSecurityPolicy securityPolicy) {
        this.reader = Objects.requireNonNull(reader, "reader must not be null");
        this.closeableResource = closeableResource;
        this.baseUri = baseUri;
        this.securityPolicy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
        this.depth = 0;
        if (reader.getEventType() == XMLStreamConstants.START_ELEMENT) {
            this.depth = 1;
            recordCurrentElement();
        }
    }

    XMLStreamReader reader() {
        return reader;
    }

    List<AncestorElement> ancestorStack() {
        return ancestorStackView;
    }

    int ancestorDepth() {
        return ancestorDepth;
    }

    long eventSeq() {
        return eventSeq;
    }

    DtdMetadata dtdMetadata() {
        return dtdMetadata;
    }

    boolean deferredStartElement() {
        return deferredStartElement;
    }

    ArrayDeque<PrologEvent> deferredProlog() {
        return deferredProlog;
    }

    public WhitespaceFilter getWhitespaceFilter() {
        return whitespaceFilter;
    }

    public void setWhitespaceFilter(WhitespaceFilter filter) {
        this.whitespaceFilter = filter;
        if (filter != null && ancestorDepth > 0) {
            int top = ancestorDepth - 1;
            boolean preserve = xmlSpacePreserveStack[top];
            AncestorElement a = ancestorPool[top];
            boolean strip = !preserve && filter.shouldStrip(a.uri() != null ? a.uri() : "", a.localName());
            stripSpaceStack[top] = strip;
        }
    }

    public void reset() throws XMLStreamException {
        if (baseUri != null && baseUri.startsWith("file:")) {
            try {
                if (closeableResource != null) {
                    closeableResource.close();
                }
            } catch (Exception ignored) {}
            try {
                File file = new File(new URI(baseUri));
                InputStream in = new BufferedInputStream(new FileInputStream(file));
                this.closeableResource = in;
                XMLInputFactory2 factory = StreamingSourceRuntime.createInputFactory(securityPolicy);
                this.reader = (XMLStreamReader2) factory.createXMLStreamReader(baseUri, in);
                this.depth = 0;
                this.eventSeq++;
                for (int i = 0; i < ancestorDepth; i++) {
                    ancestorPool[i].clearRefs();
                }
                this.ancestorDepth = 0;
                this.dtdMetadata = null;
                this.dtdScanned = false;
                this.deferredStartElement = false;
                this.deferredProlog.clear();
                if (reader.getEventType() == XMLStreamConstants.START_ELEMENT) {
                    this.depth = 1;
                    recordCurrentElement();
                }
            } catch (Exception e) {
                throw new XMLStreamException("Failed to reset stream cursor", e);
            }
        }
    }

    public void addPreDescentHook(AccumulatorHook hook) {
        preDescentHooks.add(Objects.requireNonNull(hook));
    }

    public void addPostDescentHook(AccumulatorHook hook) {
        addPostDescentHook(hook, true);
    }

    void addPostDescentHook(AccumulatorHook hook, boolean requiresText) {
        postDescentHooks.add(Objects.requireNonNull(hook));
        if (requiresText) {
            trackAncestorText = true;
        }
    }

    public void addLeafHook(AccumulatorHook hook) {
        leafHooks.add(Objects.requireNonNull(hook));
    }

    public java.util.concurrent.atomic.AtomicLong registerPreDescentCounter(String targetLocalName) {
        java.util.concurrent.atomic.AtomicLong counter = new java.util.concurrent.atomic.AtomicLong();
        addPreDescentHook((event, d, r) -> {
            if (event == XMLStreamConstants.START_ELEMENT &&
                    (targetLocalName == null || targetLocalName.equals(r.getLocalName()))) {
                counter.incrementAndGet();
            }
        });
        return counter;
    }

    public java.util.concurrent.atomic.AtomicLong registerPostDescentCounter(String targetLocalName) {
        java.util.concurrent.atomic.AtomicLong counter = new java.util.concurrent.atomic.AtomicLong();
        addPostDescentHook((event, d, r) -> {
            if (event == XMLStreamConstants.END_ELEMENT &&
                    (targetLocalName == null || targetLocalName.equals(r.getLocalName()))) {
                counter.incrementAndGet();
            }
        });
        return counter;
    }

    public java.util.concurrent.atomic.AtomicReference<NodeItem[]> registerNodeAccumulator(String targetLocalName) {
        java.util.concurrent.atomic.AtomicReference<NodeItem[]> ref = new java.util.concurrent.atomic.AtomicReference<>(new NodeItem[0]);
        addPreDescentHook((event, d, r) -> {
            if (event == XMLStreamConstants.START_ELEMENT &&
                    (targetLocalName == null || targetLocalName.equals(r.getLocalName()))) {
                try {
                    NodeItem item = materializeSubtree();
                    NodeItem[] curr = ref.get();
                    NodeItem[] next = java.util.Arrays.copyOf(curr, curr.length + 1);
                    next[curr.length] = item;
                    ref.set(next);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
        });
        return ref;
    }

    public java.util.concurrent.atomic.AtomicReference<NodeItem[]> registerPreDescentNodeAccumulator(java.util.function.BiFunction<NodeItem[], XMLStreamReader, NodeItem[]> updater) {
        java.util.concurrent.atomic.AtomicReference<NodeItem[]> accumulator = new java.util.concurrent.atomic.AtomicReference<>(new NodeItem[0]);
        addPreDescentHook((event, d, r) -> {
            if (event == XMLStreamConstants.START_ELEMENT) {
                accumulator.updateAndGet(curr -> updater.apply(curr, r));
            }
        });
        return accumulator;
    }

    public java.util.concurrent.atomic.AtomicReference<NodeItem[]> registerPostDescentNodeAccumulator(java.util.function.BiFunction<NodeItem[], XMLStreamReader, NodeItem[]> updater) {
        java.util.concurrent.atomic.AtomicReference<NodeItem[]> accumulator = new java.util.concurrent.atomic.AtomicReference<>(new NodeItem[0]);
        addPostDescentHook((event, d, r) -> {
            if (event == XMLStreamConstants.END_ELEMENT) {
                accumulator.updateAndGet(curr -> updater.apply(curr, r));
            }
        });
        return accumulator;
    }

    public XMLStreamReader getReader() {
        return reader;
    }

    public XMLStreamReader2 getReader2() {
        return reader instanceof XMLStreamReader2 r2 ? r2 : null;
    }

    public int depth() {
        return depth;
    }

    public String getBaseUri() {
        return baseUri;
    }

    public String baseUri() {
        return baseUri;
    }

    public int getEventType() {
        return reader.getEventType();
    }

    public boolean hasNext() throws XMLStreamException {
        return deferredStartElement || reader.hasNext();
    }

    public DtdMetadata getDtdMetadata() {
        if (!dtdScanned && reader.getEventType() == XMLStreamConstants.START_DOCUMENT) {
            ensureDtdScanned();
        }
        return dtdMetadata;
    }

    private void ensureDtdScanned() {
        dtdScanned = true;
        try {
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.ENTITY_REFERENCE && !securityPolicy.allowsAnyExternalDtd()) {
                    throw new XMLStreamException("Entity reference '" + reader.getLocalName()
                            + "' is disallowed when external DTD access is disabled");
                } else if (event == XMLStreamConstants.DTD) {
                    DtdMetadata parsed = DtdMetadata.fromWoodstoxDtd(reader, baseUri);
                    this.dtdMetadata = parsed != null ? parsed : new DtdMetadata();
                    break;
                } else if (event == XMLStreamConstants.START_ELEMENT) {
                    this.deferredStartElement = true;
                    break;
                } else if (event == XMLStreamConstants.COMMENT) {
                    deferredProlog.add(new PrologEvent(event, null, reader.getText()));
                } else if (event == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                    deferredProlog.add(new PrologEvent(event, reader.getPITarget(), reader.getPIData()));
                } else if (event == XMLStreamConstants.END_DOCUMENT) {
                    break;
                }
            }
        } catch (WstxLazyException e) {
            XMLStreamException xse = e.getCause() instanceof XMLStreamException ex ? ex : new XMLStreamException(e.getMessage(), e);
            throw new RuntimeException("Failed to inspect DTD in stream cursor", xse);
        } catch (XMLStreamException e) {
            throw new RuntimeException("Failed to inspect DTD in stream cursor", e);
        }
    }

    public int next() throws XMLStreamException {
        if (deferredStartElement) {
            deferredStartElement = false;
            eventSeq++;
            depth++;
            recordCurrentElement();
            for (int i = 0, n = preDescentHooks.size(); i < n; i++) {
                preDescentHooks.get(i).onEvent(XMLStreamConstants.START_ELEMENT, depth, reader);
            }
            return XMLStreamConstants.START_ELEMENT;
        }
        try {
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.ENTITY_REFERENCE && !securityPolicy.allowsAnyExternalDtd()) {
                    throw new XMLStreamException("Entity reference '" + reader.getLocalName()
                            + "' is disallowed when external DTD access is disabled");
                } else if (event == XMLStreamConstants.START_ELEMENT) {
                    eventSeq++;
                    depth++;
                    recordCurrentElement();
                    for (int i = 0, n = preDescentHooks.size(); i < n; i++) {
                        preDescentHooks.get(i).onEvent(event, depth, reader);
                    }
                    return event;
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    eventSeq++;
                    for (int i = 0, n = postDescentHooks.size(); i < n; i++) {
                        postDescentHooks.get(i).onEvent(event, depth, reader);
                    }
                    removeCurrentElement();
                    depth--;
                    return event;
                } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.SPACE) {
                    boolean shouldStrip = ancestorDepth > 0 ? stripSpaceStack[ancestorDepth - 1] : true;
                    if (shouldStrip && isAllWhitespace(reader.getTextCharacters(), reader.getTextStart(), reader.getTextLength())) {
                        continue;
                    }
                    eventSeq++;
                    if (trackAncestorText && ancestorDepth > 0) {
                        ancestorPool[ancestorDepth - 1].appendText(
                                reader.getTextCharacters(), reader.getTextStart(), reader.getTextLength());
                    }
                    for (int i = 0, n = leafHooks.size(); i < n; i++) {
                        leafHooks.get(i).onEvent(event, depth, reader);
                    }
                    return event;
                } else if (event == XMLStreamConstants.CDATA
                        || event == XMLStreamConstants.COMMENT || event == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                    eventSeq++;
                    if (event == XMLStreamConstants.CDATA && trackAncestorText && ancestorDepth > 0) {
                        ancestorPool[ancestorDepth - 1].appendText(
                                reader.getTextCharacters(), reader.getTextStart(), reader.getTextLength());
                    }
                    for (int i = 0, n = leafHooks.size(); i < n; i++) {
                        leafHooks.get(i).onEvent(event, depth, reader);
                    }
                    return event;
                } else if (event == XMLStreamConstants.DTD) {
                    eventSeq++;
                    DtdMetadata parsed = DtdMetadata.fromWoodstoxDtd(reader, baseUri);
                    this.dtdMetadata = parsed != null ? parsed : new DtdMetadata();
                    this.dtdScanned = true;
                    return event;
                }
                eventSeq++;
                return event;
            }
            eventSeq++;
            return XMLStreamConstants.END_DOCUMENT;
        } catch (WstxLazyException e) {
            throw e.getCause() instanceof XMLStreamException xse ? xse : new XMLStreamException(e.getMessage(), e);
        }
    }

    private static boolean isAllWhitespace(char[] chars, int start, int length) {
        for (int i = start; i < start + length; i++) {
            char c = chars[i];
            if (c != ' ' && c != '\t' && c != '\r' && c != '\n') {
                return false;
            }
        }
        return true;
    }

    private void ensureStackCapacity(int needed) {
        if (needed <= ancestorPool.length) {
            return;
        }
        int newCap = Math.max(needed, ancestorPool.length << 1);
        ancestorPool = Arrays.copyOf(ancestorPool, newCap);
        xmlSpacePreserveStack = Arrays.copyOf(xmlSpacePreserveStack, newCap);
        stripSpaceStack = Arrays.copyOf(stripSpaceStack, newCap);
    }

    private AncestorElement.AttributeData readAttribute(int index) {
        String rawPrefix = reader.getAttributePrefix(index);
        String rawUri = reader.getAttributeNamespace(index);
        return new AncestorElement.AttributeData(
                rawPrefix == null ? "" : rawPrefix,
                rawUri == null ? "" : rawUri,
                reader.getAttributeLocalName(index),
                reader.getAttributeValue(index));
    }

    private static boolean updateXmlSpace(AncestorElement.AttributeData ad, boolean preserve) {
        if ("xml".equals(ad.prefix()) && "space".equals(ad.localName())) {
            if ("preserve".equals(ad.value())) {
                return true;
            } else if ("default".equals(ad.value())) {
                return false;
            }
        }
        return preserve;
    }

    private void recordCurrentElement() {
        int nsCount = reader.getNamespaceCount();
        Map<String, String> ns;
        if (nsCount == 0) {
            ns = Map.of();
        } else {
            ns = new LinkedHashMap<>(nsCount * 2);
            for (int i = 0; i < nsCount; i++) {
                String p = reader.getNamespacePrefix(i);
                String u = reader.getNamespaceURI(i);
                ns.put(p != null ? p : "", u != null ? u : "");
            }
        }

        int attrCount = reader.getAttributeCount();
        boolean preserve = ancestorDepth > 0 && xmlSpacePreserveStack[ancestorDepth - 1];
        List<AncestorElement.AttributeData> attrs;
        if (attrCount == 0) {
            attrs = List.of();
        } else if (attrCount == 1) {
            AncestorElement.AttributeData a0 = readAttribute(0);
            preserve = updateXmlSpace(a0, preserve);
            attrs = List.of(a0);
        } else if (attrCount == 2) {
            AncestorElement.AttributeData a0 = readAttribute(0);
            preserve = updateXmlSpace(a0, preserve);
            AncestorElement.AttributeData a1 = readAttribute(1);
            preserve = updateXmlSpace(a1, preserve);
            attrs = List.of(a0, a1);
        } else {
            AncestorElement.AttributeData[] arr = new AncestorElement.AttributeData[attrCount];
            for (int i = 0; i < attrCount; i++) {
                AncestorElement.AttributeData ad = readAttribute(i);
                preserve = updateXmlSpace(ad, preserve);
                arr[i] = ad;
            }
            attrs = List.of(arr);
        }

        ensureStackCapacity(ancestorDepth + 1);
        xmlSpacePreserveStack[ancestorDepth] = preserve;

        String rawPrefix = reader.getPrefix();
        String rawUri = reader.getNamespaceURI();
        String p = rawPrefix == null ? "" : rawPrefix;
        String u = rawUri == null ? "" : rawUri;
        String l = reader.getLocalName();

        AncestorElement slot = ancestorPool[ancestorDepth];
        if (slot == null) {
            slot = new AncestorElement(p, u, l, attrs, ns, null);
            ancestorPool[ancestorDepth] = slot;
        } else {
            slot.reset(p, u, l, attrs, ns);
        }

        boolean strip = !preserve && whitespaceFilter != null && whitespaceFilter.shouldStrip(u, l);
        stripSpaceStack[ancestorDepth] = strip;
        ancestorDepth++;
    }

    private void removeCurrentElement() {
        if (ancestorDepth > 0) {
            ancestorDepth--;
            ancestorPool[ancestorDepth].clearRefs();
        }
    }

    /**
     * Returns all in-scope namespaces currently active at this cursor position.
     */
    public Map<String, String> getInScopeNamespaces() {
        Map<String, String> result = new LinkedHashMap<>();
        result.put("xml", "http://www.w3.org/XML/1998/namespace");
        for (int i = 0; i < ancestorDepth; i++) {
            Map<String, String> map = ancestorPool[i].namespaces();
            if (!map.isEmpty()) {
                result.putAll(map);
            }
        }
        return result;
    }

    /**
     * Returns the full stack of ancestor elements recorded down to the current element.
     */
    public List<AncestorElement> getAncestorStack() {
        return ancestorStackView;
    }

    /**
     * Returns the stack of strict ancestor elements above the current element.
     */
    public List<AncestorElement> getAncestorElements() {
        if (depth <= 1 || ancestorDepth <= 1) {
            return List.of();
        }
        int count = Math.min(depth - 1, ancestorDepth - 1);
        if (count <= 0) {
            return List.of();
        }
        return Arrays.asList(Arrays.copyOf(ancestorPool, count));
    }

    /**
     * Returns the current element's metadata from the element stack, or null if none.
     */
    public AncestorElement getCurrentAncestorElement() {
        if (ancestorDepth > 0) {
            return ancestorPool[ancestorDepth - 1];
        }
        return null;
    }

    /**
     * Reads all text event content of the current element immediately,
     * advancing until the matching END_ELEMENT at the target depth.
     * Posture transitions to GROUNDED.
     */
    public String readElementText() throws XMLStreamException {
        int targetDepth = depth;
        StringBuilder sb = new StringBuilder();
        while (reader.hasNext()) {
            int event = next();
            if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                sb.append(reader.getText());
            } else if (event == XMLStreamConstants.END_DOCUMENT || (targetDepth > 0 && event == XMLStreamConstants.END_ELEMENT && depth < targetDepth)) {
                break;
            }
        }
        return sb.toString();
    }

    /**
     * Materializes the current element subtree into a memory-backed FlatNodeStore,
     * advancing the cursor until the matching END_ELEMENT.
     * Posture transitions to GROUNDED.
     */
    public NodeItem materializeSubtree() throws XMLStreamException {
        return StreamMaterializer.materializeSubtree(this);
    }

    /**
     * Materializes the current element subtree along with its ancestor spine (ancestors and their
     * attributes / namespaces) into a FlatNodeStore slice, advancing the cursor until the matching END_ELEMENT.
     * Posture transitions to GROUNDED.
     */
    public NodeItem materializeSnapshotSubtree() throws XMLStreamException {
        return StreamMaterializer.materializeSnapshotSubtree(this);
    }

    /**
     * Materializes a snapshot of a non-element streamed node (attribute, text, comment, PI, or document).
     */
    public NodeItem materializeSnapshotNode(StreamedNodeItem sni) throws XMLStreamException {
        return StreamMaterializer.materializeSnapshotNode(this, sni);
    }

    /**
     * Materializes the entire streaming document into a memory-backed FlatNodeStore.
     */
    public NodeItem materializeDocument() throws XMLStreamException {
        return StreamMaterializer.materializeDocument(this);
    }

    /**
     * Streams the current element subtree directly into the given {@link XmlSerializer}
     * without intermediate heap materialization (O(1) memory), advancing until the matching END_ELEMENT.
     */
    public void streamSubtreeToSerializer(XmlSerializer serializer, boolean copyNamespaces) throws XMLStreamException {
        StreamMaterializer.streamSubtreeToSerializer(this, serializer, copyNamespaces);
    }

    /**
     * Streams the entire document directly into the given {@link XmlSerializer}.
     */
    public void streamDocumentToSerializer(XmlSerializer serializer, boolean copyNamespaces) throws XMLStreamException {
        StreamMaterializer.streamDocumentToSerializer(this, serializer, copyNamespaces);
    }

    /**
     * Reads all attributes of the current START_ELEMENT into a map (GROUNDED).
     */
    public Map<String, String> getAttributes() {
        if (reader.getEventType() != XMLStreamConstants.START_ELEMENT) {
            return Map.of();
        }
        Map<String, String> attrs = new LinkedHashMap<>();
        for (int i = 0; i < reader.getAttributeCount(); i++) {
            attrs.put(reader.getAttributeLocalName(i), reader.getAttributeValue(i));
        }
        return attrs;
    }

    /**
     * Reads a specific attribute value of the current START_ELEMENT (GROUNDED).
     */
    public String getAttributeValue(String localName, String namespaceUri) {
        if (reader.getEventType() != XMLStreamConstants.START_ELEMENT) {
            return null;
        }
        return reader.getAttributeValue(namespaceUri, localName);
    }

    /**
     * Skips the current element and all its descendant events until the matching END_ELEMENT
     * has been consumed, leaving the cursor immediately after the END_ELEMENT.
     */
    public void skipSubtree() throws XMLStreamException {
        if (reader.getEventType() != XMLStreamConstants.START_ELEMENT) {
            return;
        }
        int targetDepth = depth;
        while (reader.hasNext()) {
            int event = next();
            if (event == XMLStreamConstants.END_ELEMENT && depth < targetDepth) {
                break;
            }
        }
    }

    /**
     * Skips events until the cursor has exited the element at targetDepth (i.e. {@code depth < targetDepth}).
     */
    public void skipSubtree(int targetDepth) throws XMLStreamException {
        while (reader.hasNext() && depth >= targetDepth) {
            next();
        }
    }

    @Override
    public void close() throws XMLStreamException {
        try {
            reader.close();
        } finally {
            if (closeableResource != null) {
                try {
                    closeableResource.close();
                } catch (XMLStreamException e) {
                    throw e;
                } catch (Exception e) {
                    throw new XMLStreamException("Failed to close stream resource", e);
                }
            }
        }
    }
}
