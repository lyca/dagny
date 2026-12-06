// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.streaming;

import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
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
    private FlatNodeStoreBuilder createBuilder() {
        de.lyca.dagny.runtime.transform.Controller ctrl = de.lyca.dagny.runtime.transform.Controller.current();
        NamePool pool = ctrl != null ? ctrl.namePool() : null;
        FlatNodeStoreBuilder builder = pool != null ? FlatNodeStore.builder(pool) : FlatNodeStore.builder();
        if (baseUri != null) {
            builder.setBaseUri(baseUri);
            builder.setDocumentUri(baseUri);
        }
        return builder;
    }


    @FunctionalInterface
    public interface AccumulatorHook {
        void onEvent(int eventType, int depth, XMLStreamReader reader);
    }

    /**
     * Snapshot metadata of an ancestor element in the stream spine.
     */
    public static class AncestorElement {
        private final String prefix;
        private final String uri;
        private final String localName;
        private final List<AttributeData> attributes;
        private final Map<String, String> namespaces;
        private final StringBuilder textBuffer;

        public AncestorElement(String prefix, String uri, String localName, List<AttributeData> attributes, Map<String, String> namespaces) {
            this(prefix, uri, localName, attributes, namespaces, new StringBuilder());
        }

        public AncestorElement(String prefix, String uri, String localName, List<AttributeData> attributes, Map<String, String> namespaces, StringBuilder textBuffer) {
            this.prefix = prefix;
            this.uri = uri;
            this.localName = localName;
            this.attributes = attributes;
            this.namespaces = namespaces;
            this.textBuffer = textBuffer != null ? textBuffer : new StringBuilder();
        }

        public String prefix() { return prefix; }
        public String uri() { return uri; }
        public String localName() { return localName; }
        public List<AttributeData> attributes() { return attributes; }
        public Map<String, String> namespaces() { return namespaces; }
        public StringBuilder textBuffer() { return textBuffer; }
        public String textContent() { return textBuffer.toString(); }

        public record AttributeData(String prefix, String uri, String localName, String value) {}
    }

    private XMLStreamReader reader;
    private AutoCloseable closeableResource;
    private final String baseUri;
    private int depth;
    private WhitespaceFilter whitespaceFilter;
    private final List<Boolean> xmlSpacePreserveStack = new ArrayList<>();
    private final List<Boolean> stripSpaceStack = new ArrayList<>();
    private final List<AccumulatorHook> preDescentHooks = new ArrayList<>();
    private final List<AccumulatorHook> postDescentHooks = new ArrayList<>();
    private final List<AccumulatorHook> leafHooks = new ArrayList<>();
    private final List<AncestorElement> ancestorStack = new ArrayList<>();
    private final List<Map<String, String>> namespaceStack = new ArrayList<>();
    private DtdMetadata dtdMetadata;
    private boolean dtdScanned;
    private boolean deferredStartElement;
    private final ArrayDeque<PrologEvent> deferredProlog = new ArrayDeque<>();
    private record PrologEvent(int type, String target, String text) {}

    public StaxStreamCursor(XMLStreamReader reader) {
        this(reader, null, null);
    }

    public StaxStreamCursor(XMLStreamReader reader, AutoCloseable closeableResource) {
        this(reader, closeableResource, null);
    }

    public StaxStreamCursor(XMLStreamReader reader, AutoCloseable closeableResource, String baseUri) {
        this.reader = Objects.requireNonNull(reader, "reader must not be null");
        this.closeableResource = closeableResource;
        this.baseUri = baseUri;
        this.depth = 0;
        if (reader.getEventType() == XMLStreamConstants.START_ELEMENT) {
            this.depth = 1;
            recordCurrentElement();
        }
    }

    public WhitespaceFilter getWhitespaceFilter() {
        return whitespaceFilter;
    }

    public void setWhitespaceFilter(WhitespaceFilter filter) {
        this.whitespaceFilter = filter;
        if (filter != null && !stripSpaceStack.isEmpty() && !ancestorStack.isEmpty()) {
            boolean preserve = !xmlSpacePreserveStack.isEmpty() && xmlSpacePreserveStack.get(xmlSpacePreserveStack.size() - 1);
            AncestorElement a = ancestorStack.get(ancestorStack.size() - 1);
            boolean strip = !preserve && filter.shouldStrip(a.uri() != null ? a.uri() : "", a.localName());
            stripSpaceStack.set(stripSpaceStack.size() - 1, strip);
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
                XMLInputFactory2 factory = StreamingSourceRuntime.createInputFactory();
                this.reader = (XMLStreamReader2) factory.createXMLStreamReader(baseUri, in);
                this.depth = 0;
                this.ancestorStack.clear();
                this.namespaceStack.clear();
                this.xmlSpacePreserveStack.clear();
                this.stripSpaceStack.clear();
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
        postDescentHooks.add(Objects.requireNonNull(hook));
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
                if (event == XMLStreamConstants.DTD) {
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
        } catch (XMLStreamException e) {
            throw new RuntimeException("Failed to inspect DTD in stream cursor", e);
        }
    }

    public int next() throws XMLStreamException {
        if (deferredStartElement) {
            deferredStartElement = false;
            depth++;
            recordCurrentElement();
            for (AccumulatorHook hook : preDescentHooks) {
                hook.onEvent(XMLStreamConstants.START_ELEMENT, depth, reader);
            }
            return XMLStreamConstants.START_ELEMENT;
        }
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                depth++;
                recordCurrentElement();
                for (AccumulatorHook hook : preDescentHooks) {
                    hook.onEvent(event, depth, reader);
                }
                return event;
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                for (AccumulatorHook hook : postDescentHooks) {
                    hook.onEvent(event, depth, reader);
                }
                removeCurrentElement();
                depth--;
                return event;
            } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.SPACE) {
                boolean shouldStrip = !stripSpaceStack.isEmpty() ? stripSpaceStack.get(stripSpaceStack.size() - 1) : ancestorStack.isEmpty();
                if (shouldStrip && isAllWhitespace(reader.getTextCharacters(), reader.getTextStart(), reader.getTextLength())) {
                    continue;
                }
                if (!ancestorStack.isEmpty()) {
                    ancestorStack.get(ancestorStack.size() - 1).textBuffer().append(reader.getText());
                }
                for (AccumulatorHook hook : leafHooks) {
                    hook.onEvent(event, depth, reader);
                }
                return event;
            } else if (event == XMLStreamConstants.CDATA ||
                       event == XMLStreamConstants.COMMENT || event == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                if (event == XMLStreamConstants.CDATA && !ancestorStack.isEmpty()) {
                    ancestorStack.get(ancestorStack.size() - 1).textBuffer().append(reader.getText());
                }
                for (AccumulatorHook hook : leafHooks) {
                    hook.onEvent(event, depth, reader);
                }
                return event;
            } else if (event == XMLStreamConstants.DTD) {
                DtdMetadata parsed = DtdMetadata.fromWoodstoxDtd(reader, baseUri);
                this.dtdMetadata = parsed != null ? parsed : new DtdMetadata();
                this.dtdScanned = true;
                return event;
            }
            return event;
        }
        return XMLStreamConstants.END_DOCUMENT;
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

    private void recordCurrentElement() {
        int nsCount = reader.getNamespaceCount();
        Map<String, String> ns = nsCount > 0 ? new LinkedHashMap<>(nsCount) : Collections.emptyMap();
        for (int i = 0; i < nsCount; i++) {
            String p = reader.getNamespacePrefix(i);
            String u = reader.getNamespaceURI(i);
            ns.put(p != null ? p : "", u != null ? u : "");
        }
        namespaceStack.add(ns);

        int attrCount = reader.getAttributeCount();
        List<AncestorElement.AttributeData> attrs = attrCount > 0 ? new ArrayList<>(attrCount) : Collections.emptyList();
        boolean preserve = !xmlSpacePreserveStack.isEmpty() && xmlSpacePreserveStack.get(xmlSpacePreserveStack.size() - 1);
        for (int i = 0; i < attrCount; i++) {
            String aPrefix = reader.getAttributePrefix(i) == null ? "" : reader.getAttributePrefix(i);
            String aLocal = reader.getAttributeLocalName(i);
            String aUri = reader.getAttributeNamespace(i) == null ? "" : reader.getAttributeNamespace(i);
            String aVal = reader.getAttributeValue(i);
            attrs.add(new AncestorElement.AttributeData(aPrefix, aUri, aLocal, aVal));
            if ("xml".equals(aPrefix) && "space".equals(aLocal)) {
                if ("preserve".equals(aVal)) {
                    preserve = true;
                } else if ("default".equals(aVal)) {
                    preserve = false;
                }
            }
        }
        xmlSpacePreserveStack.add(preserve);

        String p = reader.getPrefix() == null ? "" : reader.getPrefix();
        String u = reader.getNamespaceURI() == null ? "" : reader.getNamespaceURI();
        String l = reader.getLocalName();
        ancestorStack.add(new AncestorElement(p, u, l, attrs, ns));

        boolean strip = !preserve && whitespaceFilter != null && whitespaceFilter.shouldStrip(u != null ? u : "", l);
        stripSpaceStack.add(strip);
    }

    private void removeCurrentElement() {
        if (!ancestorStack.isEmpty()) {
            ancestorStack.remove(ancestorStack.size() - 1);
        }
        if (!namespaceStack.isEmpty()) {
            namespaceStack.remove(namespaceStack.size() - 1);
        }
        if (!xmlSpacePreserveStack.isEmpty()) {
            xmlSpacePreserveStack.remove(xmlSpacePreserveStack.size() - 1);
        }
        if (!stripSpaceStack.isEmpty()) {
            stripSpaceStack.remove(stripSpaceStack.size() - 1);
        }
    }

    /**
     * Returns all in-scope namespaces currently active at this cursor position.
     */
    public Map<String, String> getInScopeNamespaces() {
        Map<String, String> result = new LinkedHashMap<>();
        result.put("xml", "http://www.w3.org/XML/1998/namespace");
        for (Map<String, String> map : namespaceStack) {
            result.putAll(map);
        }
        return result;
    }

    /**
     * Returns the full stack of ancestor elements recorded down to the current element.
     */
    public List<AncestorElement> getAncestorStack() {
        return Collections.unmodifiableList(ancestorStack);
    }

    /**
     * Returns the stack of strict ancestor elements above the current element.
     */
    public List<AncestorElement> getAncestorElements() {
        if (depth <= 1 || ancestorStack.size() <= 1) {
            return Collections.emptyList();
        }
        int count = Math.min(depth - 1, ancestorStack.size() - 1);
        if (count <= 0) return Collections.emptyList();
        return new ArrayList<>(ancestorStack.subList(0, count));
    }

    /**
     * Returns the current element's metadata from the element stack, or null if none.
     */
    public AncestorElement getCurrentAncestorElement() {
        if (!ancestorStack.isEmpty()) {
            return ancestorStack.get(ancestorStack.size() - 1);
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
        if (reader.getEventType() != XMLStreamConstants.START_ELEMENT) {
            throw new IllegalStateException("Cursor must be at START_ELEMENT to materialize subtree");
        }
        int targetDepth = depth;
        FlatNodeStoreBuilder builder = createBuilder();
        builder.startDocument();
        DtdMetadata[] matDtd = { dtdMetadata != null ? dtdMetadata.copyEntitiesOnly() : null };
        int rootElemId = copyCurrentElementAndSubtree(builder, targetDepth, matDtd);
        builder.endDocument();
        if (matDtd[0] != null) {
            builder.setDtdMetadata(matDtd[0]);
        }
        FlatNodeStore store = builder.build();
        return NodeItem.of(store, rootElemId);
    }

    /**
     * Materializes the current element subtree along with its ancestor spine (ancestors and their
     * attributes / namespaces) into a FlatNodeStore slice, advancing the cursor until the matching END_ELEMENT.
     * Posture transitions to GROUNDED.
     */
    public NodeItem materializeSnapshotSubtree() throws XMLStreamException {
        if (reader.getEventType() != XMLStreamConstants.START_ELEMENT) {
            throw new IllegalStateException("Cursor must be at START_ELEMENT to materialize snapshot subtree");
        }
        int targetDepth = depth;
        FlatNodeStoreBuilder builder = createBuilder();
        builder.startDocument();

        // 1. Ancestor spine
        List<AncestorElement> ancestors = getAncestorElements();
        for (AncestorElement a : ancestors) {
            int aid = builder.startElement(a.prefix(), a.uri(), a.localName());
            for (Map.Entry<String, String> nsEntry : a.namespaces().entrySet()) {
                builder.addNamespaceDeclaration(aid, nsEntry.getKey(), nsEntry.getValue());
            }
            for (AncestorElement.AttributeData ad : a.attributes()) {
                builder.addAttribute(ad.prefix(), ad.uri(), ad.localName(), ad.value());
            }
        }

        // 2. Target element and full subtree
        DtdMetadata[] matDtd = { dtdMetadata != null ? dtdMetadata.copyEntitiesOnly() : null };
        int targetNodeId = copyCurrentElementAndSubtree(builder, targetDepth, matDtd);

        // 3. Close ancestor spine
        for (int i = 0; i < ancestors.size(); i++) {
            builder.endElement();
        }
        builder.endDocument();

        if (matDtd[0] != null) {
            builder.setDtdMetadata(matDtd[0]);
        }
        FlatNodeStore store = builder.build();
        return NodeItem.of(store, targetNodeId);
    }

    /**
     * Materializes a snapshot of a non-element streamed node (attribute, text, comment, PI, or document).
     */
    public NodeItem materializeSnapshotNode(StreamedNodeItem sni) throws XMLStreamException {
        if (sni.nodeKind() == NodeKind.DOCUMENT) {
            return materializeDocument();
        }
        if (sni.nodeKind() == NodeKind.ELEMENT) {
            if (reader.getEventType() == XMLStreamConstants.START_ELEMENT && depth == sni.depth()) {
                return materializeSnapshotSubtree();
            }
            FlatNodeStoreBuilder builder = createBuilder();
            builder.startDocument();
            List<AncestorElement> ancestors = ancestorStack;
            int targetIdx = Math.min(sni.depth() - 1, ancestors.size() - 1);
            int targetNodeId = -1;
            for (int i = 0; i <= targetIdx && i < ancestors.size(); i++) {
                AncestorElement a = ancestors.get(i);
                int aid = builder.startElement(a.prefix(), a.uri(), a.localName());
                if (i == targetIdx) {
                    targetNodeId = aid;
                }
                for (Map.Entry<String, String> nsEntry : a.namespaces().entrySet()) {
                    builder.addNamespaceDeclaration(aid, nsEntry.getKey(), nsEntry.getValue());
                }
                for (AncestorElement.AttributeData ad : a.attributes()) {
                    builder.addAttribute(ad.prefix(), ad.uri(), ad.localName(), ad.value());
                }
            }
            for (int i = 0; i <= targetIdx && i < ancestors.size(); i++) {
                builder.endElement();
            }
            builder.endDocument();
            if (dtdMetadata != null) {
                builder.setDtdMetadata(dtdMetadata.copyEntitiesOnly());
            }
            FlatNodeStore store = builder.build();
            return NodeItem.of(store, targetNodeId != -1 ? targetNodeId : store.getDocumentNode());
        }
        FlatNodeStoreBuilder builder = createBuilder();
        builder.startDocument();

        int targetDepth = sni.depth() > 0 ? sni.depth() : ancestorStack.size();
        int count = Math.min(targetDepth, ancestorStack.size());
        List<AncestorElement> ancestors = count > 0 ? new ArrayList<>(ancestorStack.subList(0, count)) : Collections.emptyList();

        for (AncestorElement a : ancestors) {
            int aid = builder.startElement(a.prefix(), a.uri(), a.localName());
            for (Map.Entry<String, String> nsEntry : a.namespaces().entrySet()) {
                builder.addNamespaceDeclaration(aid, nsEntry.getKey(), nsEntry.getValue());
            }
            for (AncestorElement.AttributeData ad : a.attributes()) {
                builder.addAttribute(ad.prefix(), ad.uri(), ad.localName(), ad.value());
            }
        }

        int targetNodeId;
        switch (sni.nodeKind()) {
            case NodeKind.ATTRIBUTE -> {
                targetNodeId = builder.addAttribute(sni.prefix(), sni.uri(), sni.localName(), sni.stringValue());
            }
            case NodeKind.TEXT -> {
                targetNodeId = builder.addText(sni.stringValue());
            }
            case NodeKind.COMMENT -> {
                targetNodeId = builder.addComment(sni.stringValue());
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                targetNodeId = builder.addProcessingInstruction(sni.localName(), sni.stringValue());
            }
            default -> throw new IllegalArgumentException("Unsupported streamed node kind for snapshot: " + sni.nodeKind());
        }

        for (int i = 0; i < ancestors.size(); i++) {
            builder.endElement();
        }
        builder.endDocument();
        if (dtdMetadata != null) {
            builder.setDtdMetadata(dtdMetadata.copyEntitiesOnly());
        }
        FlatNodeStore store = builder.build();
        return NodeItem.of(store, targetNodeId);
    }

    /**
     * Materializes the entire streaming document into a memory-backed FlatNodeStore.
     */
    public NodeItem materializeDocument() throws XMLStreamException {
        FlatNodeStoreBuilder builder = createBuilder();
        builder.startDocument();
        while (!deferredProlog.isEmpty()) {
            PrologEvent pe = deferredProlog.poll();
            if (pe.type() == XMLStreamConstants.COMMENT) {
                builder.addComment(pe.text());
            } else if (pe.type() == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                builder.addProcessingInstruction(pe.target(), pe.text());
            }
        }
        DtdMetadata[] matDtd = { dtdMetadata };
        if (!deferredStartElement && reader.getEventType() == XMLStreamConstants.START_ELEMENT) {
            copyCurrentElementAndSubtree(builder, depth, matDtd);
        }
        while (deferredStartElement || reader.hasNext()) {
            int event = next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                copyCurrentElementAndSubtree(builder, depth, matDtd);
            } else if (event == XMLStreamConstants.COMMENT) {
                builder.addComment(reader.getText());
            } else if (event == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                builder.addProcessingInstruction(reader.getPITarget(), reader.getPIData());
            } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                builder.addText(reader.getText());
            } else if (event == XMLStreamConstants.END_DOCUMENT) {
                break;
            }
        }
        builder.endDocument();
        DtdMetadata finalDtd = matDtd[0] != null ? matDtd[0] : dtdMetadata;
        if (finalDtd != null) {
            builder.setDtdMetadata(finalDtd);
        }
        FlatNodeStore store = builder.build();
        return NodeItem.of(store, store.getDocumentNode());
    }

    private int copyCurrentElementAndSubtree(FlatNodeStoreBuilder builder, int targetDepth, DtdMetadata[] matDtd) throws XMLStreamException {
        String rootPrefix = reader.getPrefix() == null ? "" : reader.getPrefix();
        String rootUri = reader.getNamespaceURI() == null ? "" : reader.getNamespaceURI();
        String rootLocalName = reader.getLocalName();
        int rootElemId = builder.startElement(rootPrefix, rootUri, rootLocalName);

        Map<String, String> inScope = getInScopeNamespaces();
        for (Map.Entry<String, String> entry : inScope.entrySet()) {
            String p = entry.getKey();
            String u = entry.getValue();
            if (!"xml".equals(p)) {
                builder.addNamespaceDeclaration(rootElemId, p, u);
            }
        }

        for (int i = 0; i < reader.getAttributeCount(); i++) {
            String aPrefix = reader.getAttributePrefix(i) == null ? "" : reader.getAttributePrefix(i);
            String aLocal = reader.getAttributeLocalName(i);
            String aUri = reader.getAttributeNamespace(i) == null ? "" : reader.getAttributeNamespace(i);
            String aVal = reader.getAttributeValue(i);
            int attrId = builder.addAttribute(aPrefix, aUri, aLocal, aVal);
            if (matDtd != null) {
                matDtd[0] = DtdMetadata.recordAttrType(matDtd[0], attrId, reader.getAttributeType(i));
            }
        }

        while (reader.hasNext()) {
            int event = next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                String prefix = reader.getPrefix() == null ? "" : reader.getPrefix();
                String uri = reader.getNamespaceURI() == null ? "" : reader.getNamespaceURI();
                String localName = reader.getLocalName();
                int elemId = builder.startElement(prefix, uri, localName);

                int nsCount = reader.getNamespaceCount();
                for (int i = 0; i < nsCount; i++) {
                    String p = reader.getNamespacePrefix(i);
                    String u = reader.getNamespaceURI(i);
                    builder.addNamespaceDeclaration(elemId, p != null ? p : "", u != null ? u : "");
                }

                for (int i = 0; i < reader.getAttributeCount(); i++) {
                    String aPrefix = reader.getAttributePrefix(i) == null ? "" : reader.getAttributePrefix(i);
                    String aLocal = reader.getAttributeLocalName(i);
                    String aUri = reader.getAttributeNamespace(i) == null ? "" : reader.getAttributeNamespace(i);
                    String aVal = reader.getAttributeValue(i);
                    int attrId = builder.addAttribute(aPrefix, aUri, aLocal, aVal);
                    if (matDtd != null) {
                        matDtd[0] = DtdMetadata.recordAttrType(matDtd[0], attrId, reader.getAttributeType(i));
                    }
                }
            } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                builder.addText(reader.getText());
            } else if (event == XMLStreamConstants.COMMENT) {
                builder.addComment(reader.getText());
            } else if (event == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                builder.addProcessingInstruction(reader.getPITarget(), reader.getPIData());
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                builder.endElement();
                if (depth < targetDepth) {
                    break;
                }
            }
        }
        return rootElemId;
    }

    /**
     * Streams the current element subtree directly into the given {@link XmlSerializer}
     * without intermediate heap materialization (O(1) memory), advancing until the matching END_ELEMENT.
     */
    public void streamSubtreeToSerializer(XmlSerializer serializer, boolean copyNamespaces) throws XMLStreamException {
        if (reader.getEventType() != XMLStreamConstants.START_ELEMENT) {
            throw new IllegalStateException("Cursor must be at START_ELEMENT to stream subtree");
        }
        int targetDepth = depth;

        String prefix = reader.getPrefix() == null ? "" : reader.getPrefix();
        String uri = reader.getNamespaceURI() == null ? "" : reader.getNamespaceURI();
        String local = reader.getLocalName();
        serializer.startElement(prefix, local, uri);

        if (copyNamespaces) {
            Map<String, String> inScope = getInScopeNamespaces();
            for (Map.Entry<String, String> entry : inScope.entrySet()) {
                String p = entry.getKey();
                if (!"xml".equals(p)) {
                    serializer.namespace(p, entry.getValue());
                }
            }
        } else {
            if (prefix.isEmpty()) {
                if (uri != null && !uri.isEmpty()) {
                    serializer.namespace("", uri);
                }
            } else if (!"xml".equals(prefix)) {
                serializer.namespace(prefix, uri != null ? uri : "");
            }
        }

        int attrCount = reader.getAttributeCount();
        for (int i = 0; i < attrCount; i++) {
            String ap = reader.getAttributePrefix(i) == null ? "" : reader.getAttributePrefix(i);
            String al = reader.getAttributeLocalName(i);
            String au = reader.getAttributeNamespace(i) == null ? "" : reader.getAttributeNamespace(i);
            String aVal = reader.getAttributeValue(i);
            String qName = ap.isEmpty() ? al : ap + ":" + al;
            if (!copyNamespaces && !ap.isEmpty() && !"xml".equals(ap) && au != null && !au.isEmpty()) {
                serializer.namespace(ap, au);
            }
            serializer.attribute(qName, aVal);
        }

        while (reader.hasNext()) {
            int event = next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                String cp = reader.getPrefix() == null ? "" : reader.getPrefix();
                String cu = reader.getNamespaceURI() == null ? "" : reader.getNamespaceURI();
                String cl = reader.getLocalName();
                serializer.startElement(cp, cl, cu);

                int nsCount = reader.getNamespaceCount();
                for (int i = 0; i < nsCount; i++) {
                    String p = reader.getNamespacePrefix(i);
                    String u = reader.getNamespaceURI(i);
                    if (!"xml".equals(p)) {
                        serializer.namespace(p != null ? p : "", u != null ? u : "");
                    }
                }

                int cAttrCount = reader.getAttributeCount();
                for (int i = 0; i < cAttrCount; i++) {
                    String ap = reader.getAttributePrefix(i) == null ? "" : reader.getAttributePrefix(i);
                    String al = reader.getAttributeLocalName(i);
                    String au = reader.getAttributeNamespace(i) == null ? "" : reader.getAttributeNamespace(i);
                    String aVal = reader.getAttributeValue(i);
                    String qName = ap.isEmpty() ? al : ap + ":" + al;
                    if (!copyNamespaces && !ap.isEmpty() && !"xml".equals(ap) && au != null && !au.isEmpty()) {
                        serializer.namespace(ap, au);
                    }
                    serializer.attribute(qName, aVal);
                }
            } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                serializer.characters(reader.getText(), false);
            } else if (event == XMLStreamConstants.COMMENT) {
                serializer.comment(reader.getText());
            } else if (event == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                serializer.processingInstruction(reader.getPITarget(), reader.getPIData());
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                String ep = reader.getPrefix() == null ? "" : reader.getPrefix();
                String el = reader.getLocalName();
                serializer.endElement(ep, el);
                if (depth < targetDepth) {
                    break;
                }
            }
        }
    }

    /**
     * Streams the entire document directly into the given {@link XmlSerializer}.
     */
    public void streamDocumentToSerializer(XmlSerializer serializer, boolean copyNamespaces) throws XMLStreamException {
        while (!deferredProlog.isEmpty()) {
            PrologEvent pe = deferredProlog.poll();
            if (pe.type() == XMLStreamConstants.COMMENT) {
                serializer.comment(pe.text());
            } else if (pe.type() == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                serializer.processingInstruction(pe.target(), pe.text());
            }
        }
        if (!deferredStartElement && reader.getEventType() == XMLStreamConstants.START_ELEMENT) {
            streamSubtreeToSerializer(serializer, copyNamespaces);
        }
        while (deferredStartElement || reader.hasNext()) {
            int event = next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                streamSubtreeToSerializer(serializer, copyNamespaces);
            } else if (event == XMLStreamConstants.COMMENT) {
                serializer.comment(reader.getText());
            } else if (event == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                serializer.processingInstruction(reader.getPITarget(), reader.getPIData());
            } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                serializer.characters(reader.getText(), false);
            } else if (event == XMLStreamConstants.END_DOCUMENT) {
                break;
            }
        }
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
     * Skips events until the cursor has exited the element at targetDepth (i.e. depth < targetDepth).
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
