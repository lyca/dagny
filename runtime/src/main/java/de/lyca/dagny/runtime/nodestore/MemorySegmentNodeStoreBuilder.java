// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Map;
import java.util.Objects;

import static de.lyca.dagny.runtime.nodestore.OffHeapBuilderHelper.allocInts;
import static de.lyca.dagny.runtime.nodestore.OffHeapBuilderHelper.getByte;
import static de.lyca.dagny.runtime.nodestore.OffHeapBuilderHelper.getInt;
import static de.lyca.dagny.runtime.nodestore.OffHeapBuilderHelper.growInts;
import static de.lyca.dagny.runtime.nodestore.OffHeapBuilderHelper.setByte;
import static de.lyca.dagny.runtime.nodestore.OffHeapBuilderHelper.setInt;

/**
 * Document-order builder constructing an off-heap {@link MemorySegmentNodeStore}.
 * Uses a confined off-heap scratch {@link Arena} during construction and deterministically releases
 * it immediately upon {@link #build()} or {@link #close()}, after compacting into a single
 * exact-size {@link MemorySegment}.
 */
public final class MemorySegmentNodeStoreBuilder implements NodeStoreBuilder {

    private static final int INITIAL_CAPACITY = 256;
    private static final int INITIAL_TEXT_CAPACITY = 1024;
    private static final int INITIAL_STACK_CAPACITY = 64;
    private static final int INITIAL_NS_CAPACITY = 32;

    private final NamePool namePool;
    private final Arena scratchArena = Arena.ofConfined();
    private BitSet cdataNodes;

    private int capacity;
    private int nodeCount;

    private MemorySegment parent;
    private MemorySegment prevSibling;
    private MemorySegment firstAttribute;
    private MemorySegment nodeKind;
    private MemorySegment nameCode;
    private MemorySegment textOffset;
    private MemorySegment subtreeEnd;

    private boolean trackSourceLocations;
    private MemorySegment lineNumbers;
    private MemorySegment columnNumbers;

    private MemorySegment textBuffer;
    private int textCapacity;
    private int textLength;

    private int[] parentStack;
    private int[] lastChildStack;
    private int stackTop = -1;

    private int nsCapacity = INITIAL_NS_CAPACITY;
    private MemorySegment nsElemIds;
    private MemorySegment nsPrefixCodes;
    private MemorySegment nsUriCodes;
    private int nsTotalCount;

    private String documentUri;
    private String baseUri;
    private Map<Integer, String> entityBaseUris;
    private DtdMetadata dtdMetadata;

    public MemorySegmentNodeStoreBuilder() {
        this(NamePool.getDefault(), INITIAL_CAPACITY);
    }

    public MemorySegmentNodeStoreBuilder(NamePool namePool) {
        this(namePool, INITIAL_CAPACITY);
    }

    public MemorySegmentNodeStoreBuilder(NamePool namePool, int initialCapacity) {
        this(namePool, initialCapacity, INITIAL_TEXT_CAPACITY, INITIAL_NS_CAPACITY);
    }

    MemorySegmentNodeStoreBuilder(
            NamePool namePool, int initialCapacity, int initialTextCapacity, int initialNsCapacity) {
        this.namePool = Objects.requireNonNull(namePool);
        this.capacity = Math.max(initialCapacity, 16);
        this.parent = allocInts(scratchArena, capacity, NodeStore.NULL_NODE);
        this.prevSibling = allocInts(scratchArena, capacity, NodeStore.NULL_NODE);
        this.firstAttribute = allocInts(scratchArena, capacity, NodeStore.NULL_NODE);
        this.nodeKind = scratchArena.allocate(capacity, 1);
        this.nameCode = allocInts(scratchArena, capacity, 0);
        this.textOffset = allocInts(scratchArena, capacity + 1, 0);
        this.subtreeEnd = allocInts(scratchArena, capacity, 0);
        this.textCapacity = Math.max(initialTextCapacity, INITIAL_TEXT_CAPACITY);
        this.textBuffer = scratchArena.allocate(((long) textCapacity) << 1, 2);
        this.parentStack = new int[INITIAL_STACK_CAPACITY];
        this.lastChildStack = new int[INITIAL_STACK_CAPACITY];
        this.nsCapacity = Math.max(initialNsCapacity, INITIAL_NS_CAPACITY);
        this.nsElemIds = allocInts(scratchArena, nsCapacity, 0);
        this.nsPrefixCodes = allocInts(scratchArena, nsCapacity, 0);
        this.nsUriCodes = allocInts(scratchArena, nsCapacity, 0);
    }

    static MemorySegmentNodeStoreBuilder fromFlatBuilder(FlatNodeStoreBuilder flat) {
        MemorySegmentNodeStoreBuilder mem = new MemorySegmentNodeStoreBuilder(
                flat.namePool,
                Math.max(flat.capacity, INITIAL_CAPACITY),
                Math.max(flat.textLength, INITIAL_TEXT_CAPACITY),
                Math.max(flat.nsTotalCount, INITIAL_NS_CAPACITY));
        try {
            int n = flat.nodeCount;
            mem.nodeCount = n;
            if (n > 0) {
                MemorySegment.copy(flat.parent, 0, mem.parent, ValueLayout.JAVA_INT, 0L, n);
                MemorySegment.copy(flat.prevSibling, 0, mem.prevSibling, ValueLayout.JAVA_INT, 0L, n);
                MemorySegment.copy(flat.firstAttribute, 0, mem.firstAttribute, ValueLayout.JAVA_INT, 0L, n);
                MemorySegment.copy(flat.nodeKind, 0, mem.nodeKind, ValueLayout.JAVA_BYTE, 0L, n);
                MemorySegment.copy(flat.nameCode, 0, mem.nameCode, ValueLayout.JAVA_INT, 0L, n);
                MemorySegment.copy(flat.textOffset, 0, mem.textOffset, ValueLayout.JAVA_INT, 0L, n + 1);
                MemorySegment.copy(flat.subtreeEnd, 0, mem.subtreeEnd, ValueLayout.JAVA_INT, 0L, n);
            }
            if (flat.trackSourceLocations) {
                mem.trackSourceLocations(true);
                if (n > 0 && flat.lineNumbers != null) {
                    MemorySegment.copy(flat.lineNumbers, 0, mem.lineNumbers, ValueLayout.JAVA_INT, 0L, n);
                    MemorySegment.copy(flat.columnNumbers, 0, mem.columnNumbers, ValueLayout.JAVA_INT, 0L, n);
                }
            }
            mem.textLength = flat.textLength;
            if (flat.textLength > 0) {
                MemorySegment.copy(flat.textBuffer, 0, mem.textBuffer, ValueLayout.JAVA_CHAR, 0L, flat.textLength);
            }
            mem.stackTop = flat.stackTop;
            mem.parentStack = Arrays.copyOf(flat.parentStack, flat.parentStack.length);
            mem.lastChildStack = Arrays.copyOf(flat.lastChildStack, flat.lastChildStack.length);
            mem.nsTotalCount = flat.nsTotalCount;
            if (flat.nsTotalCount > 0) {
                MemorySegment.copy(flat.nsElemIds, 0, mem.nsElemIds, ValueLayout.JAVA_INT, 0L, flat.nsTotalCount);
                MemorySegment.copy(flat.nsPrefixCodes, 0, mem.nsPrefixCodes, ValueLayout.JAVA_INT, 0L, flat.nsTotalCount);
                MemorySegment.copy(flat.nsUriCodes, 0, mem.nsUriCodes, ValueLayout.JAVA_INT, 0L, flat.nsTotalCount);
            }
            mem.cdataNodes = flat.cdataNodes != null ? (BitSet) flat.cdataNodes.clone() : null;
            mem.documentUri = flat.documentUri;
            mem.baseUri = flat.baseUri;
            mem.entityBaseUris = flat.entityBaseUris;
            mem.dtdMetadata = flat.dtdMetadata;
            return mem;
        } catch (Throwable t) {
            mem.close();
            throw t;
        }
    }

    boolean isScratchAlive() {
        return scratchArena.scope().isAlive();
    }

    @Override
    public void close() {
        if (scratchArena.scope().isAlive()) {
            scratchArena.close();
        }
    }

    @Override public NamePool getNamePool() { return namePool; }

    @Override
    public MemorySegmentNodeStoreBuilder setDocumentUri(String documentUri) {
        this.documentUri = documentUri;
        return this;
    }

    @Override
    public MemorySegmentNodeStoreBuilder setBaseUri(String baseUri) {
        this.baseUri = baseUri;
        return this;
    }

    @Override
    public MemorySegmentNodeStoreBuilder setEntityBaseUris(Map<Integer, String> entityBaseUris) {
        this.entityBaseUris = entityBaseUris;
        return this;
    }

    @Override
    public MemorySegmentNodeStoreBuilder setDtdMetadata(DtdMetadata dtdMetadata) {
        this.dtdMetadata = dtdMetadata;
        return this;
    }

    @Override
    public MemorySegmentNodeStoreBuilder trackSourceLocations(boolean track) {
        this.trackSourceLocations = track;
        if (track && this.lineNumbers == null) {
            this.lineNumbers = allocInts(scratchArena, capacity, -1);
            this.columnNumbers = allocInts(scratchArena, capacity, -1);
        }
        return this;
    }

    private void recordLocation(int nodeId, int line, int column) {
        if (trackSourceLocations && lineNumbers != null && nodeId >= 0 && nodeId < capacity) {
            setInt(lineNumbers, nodeId, line);
            setInt(columnNumbers, nodeId, column);
        }
    }

    private void ensureCapacity() {
        if (nodeCount >= capacity) {
            int newCap = capacity * 2;
            parent = growInts(scratchArena, parent, nodeCount, newCap, NodeStore.NULL_NODE);
            prevSibling = growInts(scratchArena, prevSibling, nodeCount, newCap, NodeStore.NULL_NODE);
            firstAttribute = growInts(scratchArena, firstAttribute, nodeCount, newCap, NodeStore.NULL_NODE);
            MemorySegment newKind = scratchArena.allocate(newCap, 1);
            MemorySegment.copy(nodeKind, 0, newKind, 0, nodeCount);
            nodeKind = newKind;
            nameCode = growInts(scratchArena, nameCode, nodeCount, newCap, 0);
            textOffset = growInts(scratchArena, textOffset, nodeCount + 1, newCap + 1, 0);
            subtreeEnd = growInts(scratchArena, subtreeEnd, nodeCount, newCap, 0);
            if (trackSourceLocations) {
                lineNumbers = lineNumbers != null
                        ? growInts(scratchArena, lineNumbers, nodeCount, newCap, -1)
                        : allocInts(scratchArena, newCap, -1);
                columnNumbers = columnNumbers != null
                        ? growInts(scratchArena, columnNumbers, nodeCount, newCap, -1)
                        : allocInts(scratchArena, newCap, -1);
            }
            capacity = newCap;
        }
    }

    private void ensureTextCapacity(int additional) {
        if (textLength + additional > textCapacity) {
            int newCap = Math.max(textCapacity * 2, textLength + additional + 256);
            MemorySegment next = scratchArena.allocate(((long) newCap) << 1, 2);
            MemorySegment.copy(textBuffer, 0, next, 0, ((long) textLength) << 1);
            textBuffer = next;
            textCapacity = newCap;
        }
    }

    private void appendChars(CharSequence text) {
        int len = text != null ? text.length() : 0;
        if (len <= 0) {
            return;
        }
        ensureTextCapacity(len);
        for (int i = 0; i < len; i++) {
            textBuffer.set(ValueLayout.JAVA_CHAR, ((long) textLength++) << 1, text.charAt(i));
        }
    }

    private void appendChars(char[] ch, int start, int length) {
        if (length <= 0) {
            return;
        }
        ensureTextCapacity(length);
        MemorySegment.copy(ch, start, textBuffer, ValueLayout.JAVA_CHAR, ((long) textLength) << 1, length);
        textLength += length;
    }

    private void pushStack(int parentId) {
        stackTop++;
        if (stackTop >= parentStack.length) {
            int newCap = parentStack.length * 2;
            parentStack = Arrays.copyOf(parentStack, newCap);
            lastChildStack = Arrays.copyOf(lastChildStack, newCap);
        }
        parentStack[stackTop] = parentId;
        lastChildStack[stackTop] = NodeStore.NULL_NODE;
    }

    private void popStack() {
        if (stackTop < 0) {
            throw new IllegalStateException("Stack underflow: mismatched endElement / endDocument");
        }
        stackTop--;
    }

    @Override
    public int startDocument() {
        ensureCapacity();
        int docId = nodeCount++;
        setByte(nodeKind, docId, NodeKind.DOCUMENT);
        setInt(nameCode, docId, NamePool.NULL_NAME);
        setInt(parent, docId, NodeStore.NULL_NODE);
        setInt(textOffset, docId, textLength);
        setInt(subtreeEnd, docId, docId);
        recordLocation(docId, 1, 1);
        pushStack(docId);
        return docId;
    }

    @Override
    public void endDocument() {
        if (stackTop != 0 || getByte(nodeKind, parentStack[0]) != NodeKind.DOCUMENT) {
            throw new IllegalStateException("Mismatched endDocument call; current stack depth: " + stackTop);
        }
        setInt(subtreeEnd, parentStack[0], nodeCount - 1);
        popStack();
    }

    @Override
    public int startElement(String prefix, String uri, String localName, int line, int column) {
        return startElement(namePool.allocate(prefix, uri, localName), line, column);
    }

    @Override
    public int startElement(String localName) {
        return startElement(namePool.allocate(localName), -1, -1);
    }

    public int startElement(int elemNameCode, int line, int column) {
        if (stackTop < 0) {
            startDocument();
        }
        ensureCapacity();
        int elemId = nodeCount++;
        setByte(nodeKind, elemId, NodeKind.ELEMENT);
        setInt(nameCode, elemId, elemNameCode);
        setInt(textOffset, elemId, textLength);
        setInt(subtreeEnd, elemId, elemId);
        recordLocation(elemId, line, column);
        setInt(parent, elemId, parentStack[stackTop]);
        int prevChild = lastChildStack[stackTop];
        if (prevChild != NodeStore.NULL_NODE) {
            setInt(prevSibling, elemId, prevChild);
        }
        lastChildStack[stackTop] = elemId;
        pushStack(elemId);
        return elemId;
    }

    @Override
    public void endElement() {
        if (stackTop < 0) {
            throw new IllegalStateException("No open element to close");
        }
        int elemId = parentStack[stackTop];
        if (getByte(nodeKind, elemId) != NodeKind.ELEMENT) {
            throw new IllegalStateException("Current node is not an element: " + elemId);
        }
        setInt(subtreeEnd, elemId, nodeCount - 1);
        popStack();
    }

    @Override
    public void addNamespaceDeclaration(int elemId, int prefixCode, int uriCode) {
        if (elemId < 0 || elemId >= nodeCount || getByte(nodeKind, elemId) != NodeKind.ELEMENT) {
            throw new IllegalArgumentException("Invalid element ID for namespace declaration: " + elemId);
        }
        if (nsTotalCount >= nsCapacity) {
            int newCap = Math.max(nsCapacity * 2, nsTotalCount + 16);
            nsElemIds = growInts(scratchArena, nsElemIds, nsTotalCount, newCap, 0);
            nsPrefixCodes = growInts(scratchArena, nsPrefixCodes, nsTotalCount, newCap, 0);
            nsUriCodes = growInts(scratchArena, nsUriCodes, nsTotalCount, newCap, 0);
            nsCapacity = newCap;
        }
        setInt(nsElemIds, nsTotalCount, elemId);
        setInt(nsPrefixCodes, nsTotalCount, prefixCode);
        setInt(nsUriCodes, nsTotalCount, uriCode);
        nsTotalCount++;
    }

    @Override
    public void addNamespaceDeclaration(int elemId, String prefix, String uri) {
        addNamespaceDeclaration(elemId,
                namePool.allocatePrefixCode(prefix != null ? prefix : ""),
                namePool.allocateUriCode(uri != null ? uri : ""));
    }

    @Override
    public int addAttribute(String localName, CharSequence value) {
        return addAttribute(null, null, localName, value, -1, -1);
    }

    @Override
    public int addAttribute(String prefix, String uri, String localName, CharSequence value, int line, int column) {
        int attrNameCode = namePool.allocate(prefix, uri, localName);
        if (stackTop < 0 || getByte(nodeKind, parentStack[stackTop]) != NodeKind.ELEMENT) {
            throw new IllegalStateException("Attributes can only be added to open elements");
        }
        if (lastChildStack[stackTop] != NodeStore.NULL_NODE) {
            throw new IllegalStateException("Attributes must be added before child nodes");
        }
        int elemId = parentStack[stackTop];
        int dupIdx = OffHeapBuilderHelper.findDuplicateAttr(
                elemId, namePool.getUri(attrNameCode), namePool.getLocalName(attrNameCode),
                firstAttribute, nodeCount, parent, nodeKind, nameCode, namePool);
        if (dupIdx >= 0) {
            textLength = OffHeapBuilderHelper.removeAttributeAt(
                    dupIdx, elemId, nodeCount, textLength, parent, prevSibling, firstAttribute,
                    nodeKind, nameCode, subtreeEnd, textOffset, textBuffer, lineNumbers, columnNumbers);
            nodeCount--;
        }
        attrNameCode = resolvePrefixConflict(elemId, attrNameCode);

        ensureCapacity();
        int attrId = nodeCount++;
        setByte(nodeKind, attrId, NodeKind.ATTRIBUTE);
        setInt(nameCode, attrId, attrNameCode);
        setInt(parent, attrId, elemId);
        setInt(subtreeEnd, attrId, attrId);
        recordLocation(attrId, line, column);
        setInt(textOffset, attrId, textLength);
        appendChars(value);
        if (getInt(firstAttribute, elemId) == NodeStore.NULL_NODE) {
            setInt(firstAttribute, elemId, attrId);
        }
        return attrId;
    }

    private int resolvePrefixConflict(int elemId, int attrNameCode) {
        String prefix = namePool.getPrefix(attrNameCode);
        String uri = namePool.getUri(attrNameCode);
        if (prefix == null || prefix.isEmpty() || uri == null || uri.isEmpty() || "xml".equals(prefix)) {
            return attrNameCode;
        }
        int firstAttr = getInt(firstAttribute, elemId);
        boolean conflict = false;
        if (firstAttr != NodeStore.NULL_NODE) {
            for (int a = firstAttr; a < nodeCount; a++) {
                if (getInt(parent, a) == elemId && getByte(nodeKind, a) == NodeKind.ATTRIBUTE) {
                    int code = getInt(nameCode, a);
                    if (prefix.equals(namePool.getPrefix(code)) && !uri.equals(namePool.getUri(code))) {
                        conflict = true;
                        break;
                    }
                }
            }
        }
        if (!conflict) {
            return attrNameCode;
        }
        int count = 1;
        while (true) {
            String cand = prefix + "_" + count++;
            boolean used = false;
            for (int a = firstAttr; a < nodeCount; a++) {
                if (getInt(parent, a) == elemId && getByte(nodeKind, a) == NodeKind.ATTRIBUTE
                        && cand.equals(namePool.getPrefix(getInt(nameCode, a)))) {
                    used = true;
                    break;
                }
            }
            if (!used) {
                addNamespaceDeclaration(elemId, cand, uri);
                return namePool.allocate(cand, uri, namePool.getLocalName(attrNameCode));
            }
        }
    }

    @Override
    public int addText(CharSequence text) {
        return addText(text, -1, -1, false);
    }

    @Override
    public int addText(CharSequence text, int line, int column, boolean isCdata) {
        if (text == null || text.isEmpty()) {
            return NodeStore.NULL_NODE;
        }
        if (stackTop < 0) {
            startDocument();
        }
        int prevChild = lastChildStack[stackTop];
        if (prevChild != NodeStore.NULL_NODE && getByte(nodeKind, prevChild) == NodeKind.TEXT) {
            appendChars(text);
            if (!isCdata && cdataNodes != null) {
                cdataNodes.clear(prevChild);
            }
            return prevChild;
        }
        int textId = initLeafChild(NodeKind.TEXT, NamePool.NULL_NAME, line, column, text);
        if (isCdata) {
            if (cdataNodes == null) {
                cdataNodes = new BitSet();
            }
            cdataNodes.set(textId);
        }
        return textId;
    }

    @Override
    public int addText(char[] ch, int start, int length, int line, int column, boolean isCdata) {
        if (length <= 0) {
            return NodeStore.NULL_NODE;
        }
        if (stackTop < 0) {
            startDocument();
        }
        int prevChild = lastChildStack[stackTop];
        if (prevChild != NodeStore.NULL_NODE && getByte(nodeKind, prevChild) == NodeKind.TEXT) {
            appendChars(ch, start, length);
            if (!isCdata && cdataNodes != null) {
                cdataNodes.clear(prevChild);
            }
            return prevChild;
        }
        ensureCapacity();
        int textId = nodeCount++;
        setByte(nodeKind, textId, NodeKind.TEXT);
        setInt(nameCode, textId, NamePool.NULL_NAME);
        setInt(parent, textId, parentStack[stackTop]);
        setInt(subtreeEnd, textId, textId);
        recordLocation(textId, line, column);
        setInt(textOffset, textId, textLength);
        appendChars(ch, start, length);
        if (prevChild != NodeStore.NULL_NODE) {
            setInt(prevSibling, textId, prevChild);
        }
        lastChildStack[stackTop] = textId;
        if (isCdata) {
            if (cdataNodes == null) {
                cdataNodes = new BitSet();
            }
            cdataNodes.set(textId);
        }
        return textId;
    }

    @Override
    public int addComment(CharSequence text, int line, int column) {
        if (stackTop < 0) {
            startDocument();
        }
        return initLeafChild(NodeKind.COMMENT, NamePool.NULL_NAME, line, column, text);
    }

    @Override
    public int addProcessingInstruction(String target, CharSequence data, int line, int column) {
        if (stackTop < 0) {
            startDocument();
        }
        return initLeafChild(NodeKind.PROCESSING_INSTRUCTION, namePool.allocate(target), line, column, data);
    }

    private int initLeafChild(byte kind, int code, int line, int column, CharSequence text) {
        ensureCapacity();
        int id = nodeCount++;
        setByte(nodeKind, id, kind);
        setInt(nameCode, id, code);
        setInt(parent, id, parentStack[stackTop]);
        setInt(subtreeEnd, id, id);
        recordLocation(id, line, column);
        setInt(textOffset, id, textLength);
        appendChars(text);
        int prevChild = lastChildStack[stackTop];
        if (prevChild != NodeStore.NULL_NODE) {
            setInt(prevSibling, id, prevChild);
        }
        lastChildStack[stackTop] = id;
        return id;
    }

    @Override
    public NodeStore buildNodeStore() {
        return build();
    }

    @Override
    public NodeStore buildNodeStore(boolean sharedOffheapArena) {
        return sharedOffheapArena ? buildShared() : build();
    }

    public MemorySegmentNodeStore build() {
        return buildInternal(null, false);
    }

    public MemorySegmentNodeStore buildShared() {
        return buildInternal(null, true);
    }

    public MemorySegmentNodeStore build(Arena targetArena) {
        return buildInternal(Objects.requireNonNull(targetArena, "targetArena must not be null"), false);
    }

    private MemorySegmentNodeStore buildInternal(Arena explicitArena, boolean ownArena) {
        Arena targetArena = null;
        boolean constructed = false;
        try {
            if (!scratchArena.scope().isAlive()) {
                throw new IllegalStateException("MemorySegmentNodeStoreBuilder has already been closed or built");
            }
            if (stackTop == 0 && parentStack[0] == 0 && getByte(nodeKind, 0) == NodeKind.DOCUMENT) {
                endDocument();
            }
            if (stackTop >= 0) {
                throw new IllegalStateException(
                        "Cannot build MemorySegmentNodeStore: there are unclosed elements on the stack");
            }
            setInt(textOffset, nodeCount, textLength);
            boolean hasLocations = trackSourceLocations && lineNumbers != null;
            OffHeapLayout layout = OffHeapLayout.compute(nodeCount, nsTotalCount, textLength, hasLocations);
            targetArena = explicitArena != null
                    ? explicitArena
                    : (ownArena ? Arena.ofShared() : Arena.ofAuto());
            MemorySegment packed = targetArena.allocate(layout.totalBytes(), 8);

            long nodeIntBytes = ((long) nodeCount) << 2;
            MemorySegment.copy(parent, 0, packed, layout.parentOff(), nodeIntBytes);
            MemorySegment.copy(prevSibling, 0, packed, layout.prevSiblingOff(), nodeIntBytes);
            MemorySegment.copy(firstAttribute, 0, packed, layout.firstAttrOff(), nodeIntBytes);
            MemorySegment.copy(nameCode, 0, packed, layout.nameCodeOff(), nodeIntBytes);
            MemorySegment.copy(textOffset, 0, packed, layout.textOffsetOff(), ((long) nodeCount + 1L) << 2);
            MemorySegment.copy(subtreeEnd, 0, packed, layout.subtreeEndOff(), nodeIntBytes);
            MemorySegment.copy(nodeKind, 0, packed, layout.nodeKindOff(), nodeCount);
            if (textLength > 0) {
                MemorySegment.copy(textBuffer, 0, packed, layout.textBufOff(), ((long) textLength) << 1);
            }
            if (hasLocations) {
                MemorySegment.copy(lineNumbers, 0, packed, layout.lineOff(), nodeIntBytes);
                MemorySegment.copy(columnNumbers, 0, packed, layout.colOff(), nodeIntBytes);
            }
            OffHeapBuilderHelper.packNamespaces(
                    packed, layout, nodeCount, nsTotalCount, nsElemIds, nsPrefixCodes, nsUriCodes);

            MemorySegmentNodeStore store = new MemorySegmentNodeStore(
                    packed, ownArena ? targetArena : null, layout, nodeCount, nsTotalCount, textLength,
                    namePool, documentUri, baseUri, cdataNodes, entityBaseUris, dtdMetadata);
            constructed = true;
            return store;
        } finally {
            if (!constructed && ownArena && targetArena != null && targetArena.scope().isAlive()) {
                targetArena.close();
            }
            close();
        }
    }
}
