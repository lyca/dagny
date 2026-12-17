// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Map;
import java.util.Objects;

/**
 * Builder for constructing {@link FlatNodeStore} in document order.
 */
public final class FlatNodeStoreBuilder implements NodeStoreBuilder {

    private static final int INITIAL_CAPACITY = 256;
    private static final int INITIAL_TEXT_CAPACITY = 1024;
    private static final int INITIAL_STACK_CAPACITY = 64;
    private static final int INITIAL_NS_CAPACITY = 32;

    final NamePool namePool;
    BitSet cdataNodes;

    int capacity;
    int nodeCount = 0;

    int[] parent;
    int[] prevSibling;
    int[] firstAttribute;
    byte[] nodeKind;
    int[] nameCode;
    int[] textOffset;
    int[] subtreeEnd;

    // Optional Source Location Tracking
    boolean trackSourceLocations = false;
    int[] lineNumbers;
    int[] columnNumbers;

    char[] textBuffer;
    int textLength = 0;

    // Stack tracking for open elements
    int[] parentStack;
    int[] lastChildStack;
    int stackTop = -1;

    // In-scope namespace declarations (lazily allocated on first declaration)
    int[] nsElemIds;
    int[] nsPrefixCodes;
    int[] nsUriCodes;
    int nsTotalCount = 0;

    private boolean built;

    String documentUri;
    String baseUri;
    Map<Integer, String> entityBaseUris;
    DtdMetadata dtdMetadata;

    public FlatNodeStoreBuilder setDocumentUri(String documentUri) {
        this.documentUri = documentUri;
        return this;
    }

    public FlatNodeStoreBuilder setBaseUri(String baseUri) {
        this.baseUri = baseUri;
        return this;
    }

    public String getBaseUri() {
        return baseUri;
    }

    public FlatNodeStoreBuilder setEntityBaseUris(Map<Integer, String> entityBaseUris) { this.entityBaseUris = entityBaseUris; return this; }
    public FlatNodeStoreBuilder setDtdMetadata(DtdMetadata dtdMetadata) { this.dtdMetadata = dtdMetadata; return this; }

    public FlatNodeStoreBuilder trackSourceLocations(boolean track) {
        checkNotBuilt();
        this.trackSourceLocations = track;
        if (track && this.lineNumbers == null) {
            this.lineNumbers = new int[capacity];
            this.columnNumbers = new int[capacity];
            Arrays.fill(lineNumbers, -1);
            Arrays.fill(columnNumbers, -1);
        }
        return this;
    }

    public boolean isTrackingSourceLocations() {
        return trackSourceLocations;
    }

    public FlatNodeStoreBuilder setNodeLocation(int nodeId, int line, int column) {
        checkNotBuilt();
        if (trackSourceLocations && lineNumbers != null && nodeId >= 0 && nodeId < nodeCount) {
            lineNumbers[nodeId] = line;
            columnNumbers[nodeId] = column;
        }
        return this;
    }

    private void checkNotBuilt() {
        if (built) {
            throw new IllegalStateException("FlatNodeStoreBuilder has already been built");
        }
    }

    private void recordLocation(int nodeId, int line, int column) {
        if (trackSourceLocations && lineNumbers != null && nodeId >= 0 && nodeId < lineNumbers.length) {
            lineNumbers[nodeId] = line;
            columnNumbers[nodeId] = column;
        }
    }

    public FlatNodeStoreBuilder() {
        this(NamePool.getDefault(), INITIAL_CAPACITY);
    }

    public FlatNodeStoreBuilder(NamePool namePool) {
        this(namePool, INITIAL_CAPACITY);
    }

    public FlatNodeStoreBuilder(NamePool namePool, int initialCapacity) {
        this(namePool, initialCapacity, INITIAL_TEXT_CAPACITY);
    }

    public FlatNodeStoreBuilder(NamePool namePool, int initialCapacity, int initialTextCapacity) {
        this.namePool = Objects.requireNonNull(namePool);
        this.capacity = Math.max(initialCapacity, 16);

        this.parent = new int[capacity];
        this.prevSibling = new int[capacity];
        this.firstAttribute = new int[capacity];
        this.nodeKind = new byte[capacity];
        this.nameCode = new int[capacity];
        this.textOffset = new int[capacity + 1];
        this.subtreeEnd = new int[capacity];

        Arrays.fill(parent, NodeStore.NULL_NODE);
        Arrays.fill(prevSibling, NodeStore.NULL_NODE);
        Arrays.fill(firstAttribute, NodeStore.NULL_NODE);

        this.textBuffer = new char[Math.max(initialTextCapacity, INITIAL_TEXT_CAPACITY)];

        this.parentStack = new int[INITIAL_STACK_CAPACITY];
        this.lastChildStack = new int[INITIAL_STACK_CAPACITY];
    }

    public NamePool getNamePool() {
        return namePool;
    }

    public int stackDepth() {
        return stackTop + 1;
    }

    public void addNamespaceDeclaration(int elemId, int prefixCode, int uriCode) {
        checkNotBuilt();
        if (elemId < 0 || elemId >= nodeCount || nodeKind[elemId] != NodeKind.ELEMENT) {
            throw new IllegalArgumentException("Invalid element ID for namespace declaration: " + elemId);
        }
        ensureNsCapacity(1);
        nsElemIds[nsTotalCount] = elemId;
        nsPrefixCodes[nsTotalCount] = prefixCode;
        nsUriCodes[nsTotalCount] = uriCode;
        nsTotalCount++;
    }

    public void addNamespaceDeclaration(int elemId, String prefix, String uri) {
        int prefixCode = namePool.allocatePrefixCode(prefix != null ? prefix : "");
        int uriCode = namePool.allocateUriCode(uri != null ? uri : "");
        addNamespaceDeclaration(elemId, prefixCode, uriCode);
    }

    private void ensureNsCapacity(int additional) {
        if (nsPrefixCodes == null) {
            int initCap = Math.max(INITIAL_NS_CAPACITY, additional);
            nsElemIds = new int[initCap];
            nsPrefixCodes = new int[initCap];
            nsUriCodes = new int[initCap];
        } else if (nsTotalCount + additional > nsPrefixCodes.length) {
            int newCap = Math.max(nsPrefixCodes.length * 2, nsTotalCount + additional + 16);
            nsElemIds = Arrays.copyOf(nsElemIds, newCap);
            nsPrefixCodes = Arrays.copyOf(nsPrefixCodes, newCap);
            nsUriCodes = Arrays.copyOf(nsUriCodes, newCap);
        }
    }

    private void ensureCapacity() {
        checkNotBuilt();
        if (nodeCount >= capacity) {
            int newCap = capacity < 4096 ? capacity * 4 : capacity * 2;
            parent = Arrays.copyOf(parent, newCap);
            prevSibling = Arrays.copyOf(prevSibling, newCap);
            firstAttribute = Arrays.copyOf(firstAttribute, newCap);
            nodeKind = Arrays.copyOf(nodeKind, newCap);
            nameCode = Arrays.copyOf(nameCode, newCap);
            textOffset = Arrays.copyOf(textOffset, newCap + 1);
            subtreeEnd = Arrays.copyOf(subtreeEnd, newCap);

            Arrays.fill(parent, capacity, newCap, NodeStore.NULL_NODE);
            Arrays.fill(prevSibling, capacity, newCap, NodeStore.NULL_NODE);
            Arrays.fill(firstAttribute, capacity, newCap, NodeStore.NULL_NODE);

            if (trackSourceLocations) {
                if (lineNumbers != null) {
                    lineNumbers = Arrays.copyOf(lineNumbers, newCap);
                    columnNumbers = Arrays.copyOf(columnNumbers, newCap);
                    Arrays.fill(lineNumbers, capacity, newCap, -1);
                    Arrays.fill(columnNumbers, capacity, newCap, -1);
                } else {
                    lineNumbers = new int[newCap];
                    columnNumbers = new int[newCap];
                    Arrays.fill(lineNumbers, -1);
                    Arrays.fill(columnNumbers, -1);
                }
            }

            capacity = newCap;
        }
    }

    private void ensureTextCapacity(int len) {
        checkNotBuilt();
        if (textLength + len > textBuffer.length) {
            int grown = textBuffer.length < 16384 ? textBuffer.length * 4 : textBuffer.length * 2;
            int newCap = Math.max(grown, textLength + len + 256);
            textBuffer = Arrays.copyOf(textBuffer, newCap);
        }
    }

    private void appendChars(CharSequence text) {
        int len = text != null ? text.length() : 0;
        if (len <= 0) {
            return;
        }
        ensureTextCapacity(len);
        if (text instanceof String s) {
            s.getChars(0, len, textBuffer, textLength);
        } else if (text instanceof StringBuilder sb) {
            sb.getChars(0, len, textBuffer, textLength);
        } else {
            for (int i = 0; i < len; i++) {
                textBuffer[textLength + i] = text.charAt(i);
            }
        }
        textLength += len;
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

    public int startDocument() {
        ensureCapacity();
        int docId = nodeCount++;
        nodeKind[docId] = NodeKind.DOCUMENT;
        nameCode[docId] = NamePool.NULL_NAME;
        parent[docId] = NodeStore.NULL_NODE;
        textOffset[docId] = textLength;
        subtreeEnd[docId] = docId;
        recordLocation(docId, 1, 1);

        pushStack(docId);
        return docId;
    }

    public void endDocument() {
        checkNotBuilt();
        if (stackTop != 0 || nodeKind[parentStack[0]] != NodeKind.DOCUMENT) {
            throw new IllegalStateException("Mismatched endDocument call; current stack depth: " + stackTop);
        }
        int docId = parentStack[0];
        subtreeEnd[docId] = nodeCount - 1;
        popStack();
    }

    public int startRootElement(String prefix, String uri, String localName) {
        return startRootElement(prefix, uri, localName, -1, -1);
    }

    public int startRootElement(String prefix, String uri, String localName, int line, int column) {
        int code = namePool.allocate(prefix, uri, localName);
        return startRootElement(code, line, column);
    }

    public int startRootElement(int elemNameCode) {
        return startRootElement(elemNameCode, -1, -1);
    }

    public int startRootElement(int elemNameCode, int line, int column) {
        ensureCapacity();
        int elemId = nodeCount++;
        nodeKind[elemId] = NodeKind.ELEMENT;
        nameCode[elemId] = elemNameCode;
        textOffset[elemId] = textLength;
        subtreeEnd[elemId] = elemId;
        parent[elemId] = NodeStore.NULL_NODE;
        recordLocation(elemId, line, column);

        pushStack(elemId);
        return elemId;
    }

    public int startElement(int elemNameCode) {
        return startElement(elemNameCode, -1, -1);
    }

    public int startElement(int elemNameCode, int line, int column) {
        if (stackTop < 0) {
            startDocument();
        }
        ensureCapacity();
        int elemId = nodeCount++;
        nodeKind[elemId] = NodeKind.ELEMENT;
        nameCode[elemId] = elemNameCode;
        textOffset[elemId] = textLength;
        subtreeEnd[elemId] = elemId;
        recordLocation(elemId, line, column);

        int currentParent = parentStack[stackTop];
        parent[elemId] = currentParent;

        int prevChild = lastChildStack[stackTop];
        if (prevChild != NodeStore.NULL_NODE) {
            prevSibling[elemId] = prevChild;
        }
        lastChildStack[stackTop] = elemId;

        pushStack(elemId);
        return elemId;
    }

    public int startElement(String prefix, String uri, String localName) {
        return startElement(prefix, uri, localName, -1, -1);
    }

    public int startElement(String prefix, String uri, String localName, int line, int column) {
        int code = namePool.allocate(prefix, uri, localName);
        return startElement(code, line, column);
    }

    public int startElement(String localName) {
        return startElement(localName, -1, -1);
    }

    public int startElement(String localName, int line, int column) {
        int code = namePool.allocate(localName);
        return startElement(code, line, column);
    }

    public void setElementNameCode(int elemId, int newCode) {
        checkNotBuilt();
        if (elemId >= 0 && elemId < nodeCount) {
            nameCode[elemId] = newCode;
        }
    }

    public void endElement() {
        checkNotBuilt();
        if (stackTop < 0) {
            throw new IllegalStateException("No open element to close");
        }
        int elemId = parentStack[stackTop];
        if (nodeKind[elemId] != NodeKind.ELEMENT) {
            throw new IllegalStateException("Current node is not an element: " + elemId);
        }
        subtreeEnd[elemId] = nodeCount - 1;
        popStack();
    }

    public int addAttribute(int attrNameCode, CharSequence value) {
        return addAttribute(attrNameCode, value, -1, -1);
    }

    public int addAttribute(int attrNameCode, CharSequence value, int line, int column) {
        if (stackTop < 0 || nodeKind[parentStack[stackTop]] != NodeKind.ELEMENT) {
            throw new IllegalStateException("Attributes can only be added to open elements");
        }
        if (lastChildStack[stackTop] != NodeStore.NULL_NODE) {
            throw new IllegalStateException("Attributes must be added before child nodes");
        }
        int elemId = parentStack[stackTop];
        String prefix = namePool.getPrefix(attrNameCode);
        String uri = namePool.getUri(attrNameCode);
        String local = namePool.getLocalName(attrNameCode);

        int dupIdx = FlatNodeStoreAttrHelper.findDuplicateAttr(elemId, uri, local, firstAttribute, nodeCount, parent, nodeKind, nameCode, namePool);
        if (dupIdx >= 0) {
            textLength = FlatNodeStoreAttrHelper.removeAttributeAt(
                    dupIdx, elemId, firstAttribute, nodeCount, parent, prevSibling, nodeKind,
                    nameCode, subtreeEnd, textOffset, textBuffer, textLength, lineNumbers, columnNumbers, cdataNodes);
            nodeCount--;
        }

        if (prefix != null && !prefix.isEmpty() && uri != null && !uri.isEmpty() && !"xml".equals(prefix)) {
            boolean conflict = false;
            int firstAttr = firstAttribute[elemId];
            if (firstAttr != NodeStore.NULL_NODE) {
                for (int a = firstAttr; a < nodeCount; a++) {
                    if (parent[a] == elemId && nodeKind[a] == NodeKind.ATTRIBUTE) {
                        String exPrefix = namePool.getPrefix(nameCode[a]);
                        String exUri = namePool.getUri(nameCode[a]);
                        if (prefix.equals(exPrefix) && !uri.equals(exUri)) {
                            conflict = true;
                            break;
                        }
                    }
                }
            }
            if (conflict) {
                int count = 1;
                String newPrefix;
                while (true) {
                    newPrefix = prefix + "_" + count;
                    boolean used = false;
                    for (int a = firstAttr; a < nodeCount; a++) {
                        if (parent[a] == elemId && nodeKind[a] == NodeKind.ATTRIBUTE) {
                            if (newPrefix.equals(namePool.getPrefix(nameCode[a]))) {
                                used = true;
                                break;
                            }
                        }
                    }
                    if (!used) break;
                    count++;
                }
                attrNameCode = namePool.allocate(newPrefix, uri, local);
                addNamespaceDeclaration(elemId, newPrefix, uri);
            }
        }

        ensureCapacity();
        int attrId = nodeCount++;

        nodeKind[attrId] = NodeKind.ATTRIBUTE;
        nameCode[attrId] = attrNameCode;
        parent[attrId] = elemId;
        subtreeEnd[attrId] = attrId;
        recordLocation(attrId, line, column);

        textOffset[attrId] = textLength;
        appendChars(value);

        if (firstAttribute[elemId] == NodeStore.NULL_NODE) {
            firstAttribute[elemId] = attrId;
        }
        return attrId;
    }

    public int addAttribute(String prefix, String uri, String localName, CharSequence value) {
        return addAttribute(prefix, uri, localName, value, -1, -1);
    }

    public int addAttribute(String prefix, String uri, String localName, CharSequence value, int line, int column) {
        int code = namePool.allocate(prefix, uri, localName);
        return addAttribute(code, value, line, column);
    }

    public int addAttribute(String localName, CharSequence value) {
        return addAttribute(localName, value, -1, -1);
    }

    public int addAttribute(String localName, CharSequence value, int line, int column) {
        int code = namePool.allocate(localName);
        return addAttribute(code, value, line, column);
    }

    public int addRootAttribute(String prefix, String uri, String localName, CharSequence value) {
        return addRootAttribute(prefix, uri, localName, value, -1, -1);
    }

    public int addRootAttribute(String prefix, String uri, String localName, CharSequence value, int line, int column) {
        int code = namePool.allocate(prefix, uri, localName);
        return addRootAttribute(code, value, line, column);
    }

    public int addRootAttribute(int attrNameCode, CharSequence value) {
        return addRootAttribute(attrNameCode, value, -1, -1);
    }

    private int initRootLeaf(byte kind, int code, CharSequence text, int line, int column) {
        ensureCapacity();
        int id = nodeCount++;
        nodeKind[id] = kind;
        nameCode[id] = code;
        parent[id] = NodeStore.NULL_NODE;
        subtreeEnd[id] = id;
        recordLocation(id, line, column);
        textOffset[id] = textLength;
        appendChars(text);
        return id;
    }

    private int initChildLeaf(byte kind, int code, CharSequence text, int line, int column) {
        ensureCapacity();
        int id = nodeCount++;
        int prevChild = lastChildStack[stackTop];
        nodeKind[id] = kind;
        nameCode[id] = code;
        parent[id] = parentStack[stackTop];
        subtreeEnd[id] = id;
        recordLocation(id, line, column);
        textOffset[id] = textLength;
        appendChars(text);
        if (prevChild != NodeStore.NULL_NODE) {
            prevSibling[id] = prevChild;
        }
        lastChildStack[stackTop] = id;
        return id;
    }

    public int addRootAttribute(int attrNameCode, CharSequence value, int line, int column) {
        return initRootLeaf(NodeKind.ATTRIBUTE, attrNameCode, value, line, column);
    }

    public int addRootNamespace(String prefix, String uri) {
        return addRootNamespace(prefix, uri, -1, -1);
    }

    public int addRootNamespace(String prefix, String uri, int line, int column) {
        int code = namePool.allocate("", "", prefix != null ? prefix : "");
        return initRootLeaf(NodeKind.NAMESPACE, code, uri, line, column);
    }

    public int addText(CharSequence text) {
        return addText(text, -1, -1);
    }

    public int addText(CharSequence text, int line, int column) {
        return addText(text, line, column, false);
    }

    public int addText(CharSequence text, int line, int column, boolean isCdata) {
        if (text == null || text.isEmpty()) {
            return NodeStore.NULL_NODE;
        }
        if (stackTop < 0) {
            startDocument();
        }
        int prevChild = lastChildStack[stackTop];
        // XDM normalisation: merge adjacent text nodes
        if (prevChild != NodeStore.NULL_NODE && nodeKind[prevChild] == NodeKind.TEXT) {
            appendChars(text);
            if (!isCdata && cdataNodes != null) {
                cdataNodes.clear(prevChild);
            }
            return prevChild;
        }
        int textId = initChildLeaf(NodeKind.TEXT, NamePool.NULL_NAME, text, line, column);
        if (isCdata) {
            if (cdataNodes == null) {
                cdataNodes = new BitSet();
            }
            cdataNodes.set(textId);
        }
        return textId;
    }

    public int addRootText(CharSequence text) {
        return addRootText(text, -1, -1);
    }

    public int addRootText(CharSequence text, int line, int column) {
        return initRootLeaf(NodeKind.TEXT, NamePool.NULL_NAME, text != null ? text : "", line, column);
    }

    public int addText(char[] ch, int start, int length) {
        return addText(ch, start, length, -1, -1, false);
    }

    public int addText(char[] ch, int start, int length, int line, int column) {
        return addText(ch, start, length, line, column, false);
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
        if (prevChild != NodeStore.NULL_NODE && nodeKind[prevChild] == NodeKind.TEXT) {
            ensureTextCapacity(length);
            System.arraycopy(ch, start, textBuffer, textLength, length);
            textLength += length;
            if (!isCdata && cdataNodes != null) {
                cdataNodes.clear(prevChild);
            }
            return prevChild;
        }

        ensureCapacity();
        int textId = nodeCount++;
        nodeKind[textId] = NodeKind.TEXT;
        nameCode[textId] = NamePool.NULL_NAME;
        parent[textId] = parentStack[stackTop];
        subtreeEnd[textId] = textId;
        recordLocation(textId, line, column);

        ensureTextCapacity(length);
        textOffset[textId] = textLength;
        System.arraycopy(ch, start, textBuffer, textLength, length);
        textLength += length;

        if (prevChild != NodeStore.NULL_NODE) {
            prevSibling[textId] = prevChild;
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

    public int addComment(CharSequence text) {
        return addComment(text, -1, -1);
    }

    public int addComment(CharSequence text, int line, int column) {
        if (stackTop < 0) {
            startDocument();
        }
        return initChildLeaf(NodeKind.COMMENT, NamePool.NULL_NAME, text, line, column);
    }

    public int addRootComment(CharSequence text) {
        return addRootComment(text, -1, -1);
    }

    public int addRootComment(CharSequence text, int line, int column) {
        return initRootLeaf(NodeKind.COMMENT, NamePool.NULL_NAME, text != null ? text : "", line, column);
    }

    public int addProcessingInstruction(int piNameCode, CharSequence data) {
        return addProcessingInstruction(piNameCode, data, -1, -1);
    }

    public int addProcessingInstruction(int piNameCode, CharSequence data, int line, int column) {
        if (stackTop < 0) {
            startDocument();
        }
        return initChildLeaf(NodeKind.PROCESSING_INSTRUCTION, piNameCode, data, line, column);
    }

    public int addProcessingInstruction(String target, CharSequence data) {
        return addProcessingInstruction(target, data, -1, -1);
    }

    public int addProcessingInstruction(String target, CharSequence data, int line, int column) {
        int code = namePool.allocate(target);
        return addProcessingInstruction(code, data, line, column);
    }

    public int addRootProcessingInstruction(String target, CharSequence data) {
        return addRootProcessingInstruction(target, data, -1, -1);
    }

    public int addRootProcessingInstruction(String target, CharSequence data, int line, int column) {
        return initRootLeaf(NodeKind.PROCESSING_INSTRUCTION, namePool.allocate(target), data, line, column);
    }

    @Override public NodeStore buildNodeStore() { return build(); }
    public FlatNodeStore build() {
        checkNotBuilt();
        if (stackTop == 0 && parentStack[0] == 0 && nodeKind[0] == NodeKind.DOCUMENT) {
            endDocument();
        }
        if (stackTop >= 0) {
            throw new IllegalStateException("Cannot build FlatNodeStore: there are unclosed elements on the stack");
        }

        built = true;
        textOffset[nodeCount] = textLength;
        boolean adoptTopology = nodeCount > 0 && nodeCount >= capacity - (capacity / 3);
        int[] finalParent = adoptTopology ? parent : Arrays.copyOf(parent, nodeCount);
        int[] finalPrevSibling = adoptTopology ? prevSibling : Arrays.copyOf(prevSibling, nodeCount);
        int[] finalFirstAttribute = adoptTopology ? firstAttribute : Arrays.copyOf(firstAttribute, nodeCount);
        byte[] finalNodeKind = adoptTopology ? nodeKind : Arrays.copyOf(nodeKind, nodeCount);
        int[] finalNameCode = adoptTopology ? nameCode : Arrays.copyOf(nameCode, nodeCount);
        int[] finalTextOffset = adoptTopology ? textOffset : Arrays.copyOf(textOffset, nodeCount + 1);
        int[] finalSubtreeEnd = adoptTopology ? subtreeEnd : Arrays.copyOf(subtreeEnd, nodeCount);
        char[] finalTextBuffer = textLength == 0
                ? FlatNodeStore.EMPTY_CHAR_ARRAY
                : (textLength >= textBuffer.length - (textBuffer.length / 3)
                        ? textBuffer
                        : Arrays.copyOf(textBuffer, textLength));

        int[] finalNsDeclStart;
        int[] finalNsDeclCount;
        int[] finalNsPrefixCodes;
        int[] finalNsUriCodes;

        if (nsTotalCount == 0) {
            finalNsDeclStart = FlatNodeStore.EMPTY_INT_ARRAY;
            finalNsDeclCount = FlatNodeStore.EMPTY_INT_ARRAY;
            finalNsPrefixCodes = FlatNodeStore.EMPTY_INT_ARRAY;
            finalNsUriCodes = FlatNodeStore.EMPTY_INT_ARRAY;
        } else {
            finalNsDeclStart = new int[nodeCount];
            Arrays.fill(finalNsDeclStart, -1);
            finalNsDeclCount = new int[nodeCount];
            for (int i = 0; i < nsTotalCount; i++) {
                finalNsDeclCount[nsElemIds[i]]++;
            }

            boolean grouped = true;
            int lastElem = -1;
            for (int i = 0; i < nsTotalCount; i++) {
                int elem = nsElemIds[i];
                if (elem != lastElem) {
                    if (finalNsDeclStart[elem] != -1) {
                        grouped = false;
                        break;
                    }
                    finalNsDeclStart[elem] = i;
                    lastElem = elem;
                }
            }

            if (grouped) {
                finalNsPrefixCodes = nsTotalCount == nsPrefixCodes.length
                        ? nsPrefixCodes : Arrays.copyOf(nsPrefixCodes, nsTotalCount);
                finalNsUriCodes = nsTotalCount == nsUriCodes.length
                        ? nsUriCodes : Arrays.copyOf(nsUriCodes, nsTotalCount);
            } else {
                Arrays.fill(finalNsDeclStart, -1);
                int offset = 0;
                for (int elem = 0; elem < nodeCount; elem++) {
                    int count = finalNsDeclCount[elem];
                    if (count > 0) {
                        finalNsDeclStart[elem] = offset;
                        offset += count;
                    }
                }

                finalNsPrefixCodes = new int[nsTotalCount];
                finalNsUriCodes = new int[nsTotalCount];
                int[] currentPos = Arrays.copyOf(finalNsDeclStart, nodeCount);
                for (int i = 0; i < nsTotalCount; i++) {
                    int elem = nsElemIds[i];
                    int pos = currentPos[elem]++;
                    finalNsPrefixCodes[pos] = nsPrefixCodes[i];
                    finalNsUriCodes[pos] = nsUriCodes[i];
                }
            }
        }

        int[] finalLineNumbers = null;
        int[] finalColumnNumbers = null;
        if (trackSourceLocations && lineNumbers != null) {
            finalLineNumbers = nodeCount == lineNumbers.length ? lineNumbers : Arrays.copyOf(lineNumbers, nodeCount);
            finalColumnNumbers = nodeCount == columnNumbers.length ? columnNumbers : Arrays.copyOf(columnNumbers, nodeCount);
        }

        parent = prevSibling = firstAttribute = nameCode = textOffset = subtreeEnd = null;
        nodeKind = null;
        textBuffer = null;
        lineNumbers = columnNumbers = null;
        nsElemIds = nsPrefixCodes = nsUriCodes = null;

        return new FlatNodeStore(finalParent, finalPrevSibling, finalFirstAttribute, finalNodeKind,
                finalNameCode, finalTextOffset, finalSubtreeEnd, finalNsDeclStart, finalNsDeclCount,
                finalNsPrefixCodes, finalNsUriCodes, finalTextBuffer, namePool, nodeCount,
                documentUri, baseUri, finalLineNumbers, finalColumnNumbers, cdataNodes, entityBaseUris, dtdMetadata);
    }
}
