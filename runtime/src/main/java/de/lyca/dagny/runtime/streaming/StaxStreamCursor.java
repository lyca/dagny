package de.lyca.dagny.runtime.streaming;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.xdm.NodeItem;
import org.codehaus.stax2.XMLStreamReader2;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Lightweight StAX-based cursor that wraps an {@link XMLStreamReader}
 * and tracks element nesting depth for streamable evaluation.
 */
public class StaxStreamCursor implements AutoCloseable {

    @FunctionalInterface
    public interface AccumulatorHook {
        void onEvent(int eventType, int depth, XMLStreamReader reader);
    }

    private final XMLStreamReader reader;
    private final AutoCloseable closeableResource;
    private int depth;
    private final java.util.List<AccumulatorHook> preDescentHooks = new java.util.ArrayList<>();
    private final java.util.List<AccumulatorHook> postDescentHooks = new java.util.ArrayList<>();

    public StaxStreamCursor(XMLStreamReader reader) {
        this(reader, null);
    }

    public StaxStreamCursor(XMLStreamReader reader, AutoCloseable closeableResource) {
        this.reader = Objects.requireNonNull(reader, "reader must not be null");
        this.closeableResource = closeableResource;
        this.depth = 0;
    }

    public void addPreDescentHook(AccumulatorHook hook) {
        preDescentHooks.add(Objects.requireNonNull(hook));
    }

    public void addPostDescentHook(AccumulatorHook hook) {
        postDescentHooks.add(Objects.requireNonNull(hook));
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

    public int getEventType() {
        return reader.getEventType();
    }

    public boolean hasNext() throws XMLStreamException {
        return reader.hasNext();
    }

    public int next() throws XMLStreamException {
        int event = reader.next();
        if (event == XMLStreamConstants.START_ELEMENT) {
            depth++;
            for (AccumulatorHook hook : preDescentHooks) {
                hook.onEvent(event, depth, reader);
            }
        } else if (event == XMLStreamConstants.END_ELEMENT) {
            for (AccumulatorHook hook : postDescentHooks) {
                hook.onEvent(event, depth, reader);
            }
            depth--;
        }
        return event;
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
            } else if (event == XMLStreamConstants.END_ELEMENT && depth < targetDepth) {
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
        int initialDepth = depth;
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        copyCurrentElementAndSubtree(builder, initialDepth);
        builder.endDocument();
        FlatNodeStore store = builder.build();
        int rootElem = store.getFirstChild(store.getDocumentNode());
        return NodeItem.of(store, rootElem != -1 ? rootElem : store.getDocumentNode());
    }

    private void copyCurrentElementAndSubtree(FlatNodeStoreBuilder builder, int initialDepth) throws XMLStreamException {
        String prefix = reader.getPrefix() == null ? "" : reader.getPrefix();
        String localName = reader.getLocalName();
        String uri = reader.getNamespaceURI() == null ? "" : reader.getNamespaceURI();
        int elemId = builder.startElement(prefix, uri, localName);

        int nsCount = reader.getNamespaceCount();
        if (nsCount > 0) {
            NamePool np = builder.getNamePool();
            for (int i = 0; i < nsCount; i++) {
                String p = reader.getNamespacePrefix(i);
                String u = reader.getNamespaceURI(i);
                int pCode = np.allocatePrefixCode(p != null ? p : "");
                int uCode = np.allocateUriCode(u != null ? u : "");
                builder.addNamespaceDeclaration(elemId, pCode, uCode);
            }
        }

        for (int i = 0; i < reader.getAttributeCount(); i++) {
            String aPrefix = reader.getAttributePrefix(i) == null ? "" : reader.getAttributePrefix(i);
            String aLocal = reader.getAttributeLocalName(i);
            String aUri = reader.getAttributeNamespace(i) == null ? "" : reader.getAttributeNamespace(i);
            String aVal = reader.getAttributeValue(i);
            builder.addAttribute(aPrefix, aUri, aLocal, aVal);
        }

        while (reader.hasNext()) {
            int event = next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                copyCurrentElementAndSubtree(builder, initialDepth);
            } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                builder.addText(reader.getText());
            } else if (event == XMLStreamConstants.COMMENT) {
                builder.addComment(reader.getText());
            } else if (event == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                builder.addProcessingInstruction(reader.getPITarget(), reader.getPIData());
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                builder.endElement();
                if (depth < initialDepth) {
                    break;
                }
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

    @Override
    public void close() throws Exception {
        try {
            reader.close();
        } finally {
            if (closeableResource != null) {
                closeableResource.close();
            }
        }
    }
}
