// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.util.Map;
import java.util.Objects;

/**
 * Adaptive {@link NodeStoreBuilder} for streaming inputs ({@code InputStream}, {@code Reader})
 * without a known up-front size. Starts on the JVM heap using {@link FlatNodeStoreBuilder} and
 * spills over once to {@link MemorySegmentNodeStoreBuilder} as soon as the estimated NodeStore
 * footprint exceeds {@code thresholdBytes}.
 */
public final class AdaptiveNodeStoreBuilder implements NodeStoreBuilder {

    private final long thresholdBytes;
    private FlatNodeStoreBuilder flat;
    private MemorySegmentNodeStoreBuilder offheap;

    public AdaptiveNodeStoreBuilder(NamePool namePool, long thresholdBytes) {
        if (thresholdBytes <= 0L) {
            throw new IllegalArgumentException("thresholdBytes must be > 0, got: " + thresholdBytes);
        }
        this.thresholdBytes = thresholdBytes;
        this.flat = new FlatNodeStoreBuilder(Objects.requireNonNull(namePool));
    }

    boolean isOffheapActive() {
        return offheap != null;
    }

    private void checkSpill(int extraNodes, int extraChars, int extraNs) {
        if (offheap != null) {
            return;
        }
        long projectedNodes = (long) flat.nodeCount + extraNodes;
        long projectedChars = (long) flat.textLength + extraChars;
        long projectedNs = (long) flat.nsTotalCount + extraNs;
        long estimatedBytes = (projectedNodes * 29L) + (projectedChars << 1) + (projectedNs * 12L);
        if (estimatedBytes >= thresholdBytes) {
            offheap = MemorySegmentNodeStoreBuilder.fromFlatBuilder(flat);
            flat = null;
        }
    }

    @Override
    public NamePool getNamePool() {
        return offheap != null ? offheap.getNamePool() : flat.getNamePool();
    }

    @Override
    public NodeStoreBuilder setDocumentUri(String documentUri) {
        if (offheap != null) {
            offheap.setDocumentUri(documentUri);
        } else {
            flat.setDocumentUri(documentUri);
        }
        return this;
    }

    @Override
    public NodeStoreBuilder setBaseUri(String baseUri) {
        if (offheap != null) {
            offheap.setBaseUri(baseUri);
        } else {
            flat.setBaseUri(baseUri);
        }
        return this;
    }

    @Override
    public NodeStoreBuilder setEntityBaseUris(Map<Integer, String> entityBaseUris) {
        if (offheap != null) {
            offheap.setEntityBaseUris(entityBaseUris);
        } else {
            flat.setEntityBaseUris(entityBaseUris);
        }
        return this;
    }

    @Override
    public NodeStoreBuilder setDtdMetadata(DtdMetadata dtdMetadata) {
        if (offheap != null) {
            offheap.setDtdMetadata(dtdMetadata);
        } else {
            flat.setDtdMetadata(dtdMetadata);
        }
        return this;
    }

    @Override
    public NodeStoreBuilder trackSourceLocations(boolean track) {
        if (offheap != null) {
            offheap.trackSourceLocations(track);
        } else {
            flat.trackSourceLocations(track);
        }
        return this;
    }

    @Override
    public int startDocument() {
        checkSpill(1, 0, 0);
        return offheap != null ? offheap.startDocument() : flat.startDocument();
    }

    @Override
    public void endDocument() {
        if (offheap != null) {
            offheap.endDocument();
        } else {
            flat.endDocument();
        }
    }

    @Override
    public int startElement(String prefix, String uri, String localName, int line, int column) {
        checkSpill(1, 0, 0);
        return offheap != null
                ? offheap.startElement(prefix, uri, localName, line, column)
                : flat.startElement(prefix, uri, localName, line, column);
    }

    @Override
    public int startElement(String localName) {
        checkSpill(1, 0, 0);
        return offheap != null ? offheap.startElement(localName) : flat.startElement(localName);
    }

    @Override
    public void endElement() {
        if (offheap != null) {
            offheap.endElement();
        } else {
            flat.endElement();
        }
    }

    @Override
    public int addAttribute(String prefix, String uri, String localName, CharSequence value, int line, int column) {
        int valLen = value != null ? value.length() : 0;
        checkSpill(1, valLen, 0);
        return offheap != null
                ? offheap.addAttribute(prefix, uri, localName, value, line, column)
                : flat.addAttribute(prefix, uri, localName, value, line, column);
    }

    @Override
    public int addAttribute(String localName, CharSequence value) {
        int valLen = value != null ? value.length() : 0;
        checkSpill(1, valLen, 0);
        return offheap != null ? offheap.addAttribute(localName, value) : flat.addAttribute(localName, value);
    }

    @Override
    public int addText(CharSequence text) {
        int len = text != null ? text.length() : 0;
        if (len == 0) {
            return NodeStore.NULL_NODE;
        }
        checkSpill(1, len, 0);
        return offheap != null ? offheap.addText(text) : flat.addText(text);
    }

    @Override
    public int addText(CharSequence text, int line, int column, boolean isCdata) {
        int len = text != null ? text.length() : 0;
        if (len == 0) {
            return NodeStore.NULL_NODE;
        }
        checkSpill(1, len, 0);
        return offheap != null
                ? offheap.addText(text, line, column, isCdata)
                : flat.addText(text, line, column, isCdata);
    }

    @Override
    public int addText(char[] ch, int start, int length, int line, int column, boolean isCdata) {
        if (length <= 0) {
            return NodeStore.NULL_NODE;
        }
        checkSpill(1, length, 0);
        return offheap != null
                ? offheap.addText(ch, start, length, line, column, isCdata)
                : flat.addText(ch, start, length, line, column, isCdata);
    }

    @Override
    public int addComment(CharSequence text, int line, int column) {
        int len = text != null ? text.length() : 0;
        checkSpill(1, len, 0);
        return offheap != null
                ? offheap.addComment(text, line, column)
                : flat.addComment(text, line, column);
    }

    @Override
    public int addProcessingInstruction(String target, CharSequence data, int line, int column) {
        int len = data != null ? data.length() : 0;
        checkSpill(1, len, 0);
        return offheap != null
                ? offheap.addProcessingInstruction(target, data, line, column)
                : flat.addProcessingInstruction(target, data, line, column);
    }

    @Override
    public void addNamespaceDeclaration(int elemId, int prefixCode, int uriCode) {
        checkSpill(0, 0, 1);
        if (offheap != null) {
            offheap.addNamespaceDeclaration(elemId, prefixCode, uriCode);
        } else {
            flat.addNamespaceDeclaration(elemId, prefixCode, uriCode);
        }
    }

    @Override
    public void addNamespaceDeclaration(int elemId, String prefix, String uri) {
        checkSpill(0, 0, 1);
        if (offheap != null) {
            offheap.addNamespaceDeclaration(elemId, prefix, uri);
        } else {
            flat.addNamespaceDeclaration(elemId, prefix, uri);
        }
    }

    @Override
    public NodeStore buildNodeStore() {
        return buildNodeStore(false);
    }

    @Override
    public NodeStore buildNodeStore(boolean sharedOffheapArena) {
        try {
            return offheap != null
                    ? offheap.buildNodeStore(sharedOffheapArena)
                    : flat.buildNodeStore(sharedOffheapArena);
        } finally {
            flat = null;
        }
    }

    @Override
    public void close() {
        if (offheap != null) {
            offheap.close();
        }
        flat = null;
    }
}
