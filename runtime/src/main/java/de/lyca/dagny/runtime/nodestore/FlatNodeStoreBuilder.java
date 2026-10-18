package de.lyca.dagny.runtime.nodestore;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Objects;

/**
 * Builder for constructing {@link FlatNodeStore} in document order.
 */
public final class FlatNodeStoreBuilder {

    private static final int INITIAL_CAPACITY = 256;
    private static final int INITIAL_TEXT_CAPACITY = 1024;
    private static final int INITIAL_STACK_CAPACITY = 64;
    private static final int INITIAL_NS_CAPACITY = 32;

    private final NamePool namePool;
    private BitSet cdataNodes;

    private int capacity;
    private int nodeCount = 0;

    private int[] parent;
    private int[] firstChild;
    private int[] nextSibling;
    private int[] prevSibling;
    private int[] firstAttribute;
    private int[] nextAttribute;
    private byte[] nodeKind;
    private int[] nameCode;
    private int[] valueOffset;
    private int[] valueLength;
    private int[] subtreeEnd;

    // Optional Source Location Tracking
    private boolean trackSourceLocations = false;
    private int[] lineNumbers;
    private int[] columnNumbers;

    private char[] textBuffer;
    private int textLength = 0;

    // Stack tracking for open elements
    private int[] parentStack;
    private int[] lastChildStack;
    private int stackTop = -1;

    // Current attribute tracking for the active element
    private int lastAttributeId = NodeStore.NULL_NODE;

    // In-scope namespace declarations
    private int[] nsElemIds;
    private int[] nsPrefixCodes;
    private int[] nsUriCodes;
    private int nsTotalCount = 0;

    private String documentUri;
    private String baseUri;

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

    public FlatNodeStoreBuilder trackSourceLocations(boolean track) {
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
        if (trackSourceLocations && lineNumbers != null && nodeId >= 0 && nodeId < nodeCount) {
            lineNumbers[nodeId] = line;
            columnNumbers[nodeId] = column;
        }
        return this;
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
        this.namePool = Objects.requireNonNull(namePool);
        this.capacity = Math.max(initialCapacity, 16);

        this.parent = new int[capacity];
        this.firstChild = new int[capacity];
        this.nextSibling = new int[capacity];
        this.prevSibling = new int[capacity];
        this.firstAttribute = new int[capacity];
        this.nextAttribute = new int[capacity];
        this.nodeKind = new byte[capacity];
        this.nameCode = new int[capacity];
        this.valueOffset = new int[capacity];
        this.valueLength = new int[capacity];
        this.subtreeEnd = new int[capacity];

        Arrays.fill(parent, NodeStore.NULL_NODE);
        Arrays.fill(firstChild, NodeStore.NULL_NODE);
        Arrays.fill(nextSibling, NodeStore.NULL_NODE);
        Arrays.fill(prevSibling, NodeStore.NULL_NODE);
        Arrays.fill(firstAttribute, NodeStore.NULL_NODE);
        Arrays.fill(nextAttribute, NodeStore.NULL_NODE);

        this.textBuffer = new char[INITIAL_TEXT_CAPACITY];

        this.parentStack = new int[INITIAL_STACK_CAPACITY];
        this.lastChildStack = new int[INITIAL_STACK_CAPACITY];

        this.nsElemIds = new int[INITIAL_NS_CAPACITY];
        this.nsPrefixCodes = new int[INITIAL_NS_CAPACITY];
        this.nsUriCodes = new int[INITIAL_NS_CAPACITY];
    }

    public NamePool getNamePool() {
        return namePool;
    }

    public int stackDepth() {
        return stackTop + 1;
    }

    public void addNamespaceDeclaration(int elemId, int prefixCode, int uriCode) {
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
        if (nsTotalCount + additional > nsPrefixCodes.length) {
            int newCap = Math.max(nsPrefixCodes.length * 2, nsTotalCount + additional + 16);
            nsElemIds = Arrays.copyOf(nsElemIds, newCap);
            nsPrefixCodes = Arrays.copyOf(nsPrefixCodes, newCap);
            nsUriCodes = Arrays.copyOf(nsUriCodes, newCap);
        }
    }

    private void ensureCapacity() {
        if (nodeCount >= capacity) {
            int newCap = capacity * 2;
            parent = Arrays.copyOf(parent, newCap);
            firstChild = Arrays.copyOf(firstChild, newCap);
            nextSibling = Arrays.copyOf(nextSibling, newCap);
            prevSibling = Arrays.copyOf(prevSibling, newCap);
            firstAttribute = Arrays.copyOf(firstAttribute, newCap);
            nextAttribute = Arrays.copyOf(nextAttribute, newCap);
            nodeKind = Arrays.copyOf(nodeKind, newCap);
            nameCode = Arrays.copyOf(nameCode, newCap);
            valueOffset = Arrays.copyOf(valueOffset, newCap);
            valueLength = Arrays.copyOf(valueLength, newCap);
            subtreeEnd = Arrays.copyOf(subtreeEnd, newCap);

            Arrays.fill(parent, capacity, newCap, NodeStore.NULL_NODE);
            Arrays.fill(firstChild, capacity, newCap, NodeStore.NULL_NODE);
            Arrays.fill(nextSibling, capacity, newCap, NodeStore.NULL_NODE);
            Arrays.fill(prevSibling, capacity, newCap, NodeStore.NULL_NODE);
            Arrays.fill(firstAttribute, capacity, newCap, NodeStore.NULL_NODE);
            Arrays.fill(nextAttribute, capacity, newCap, NodeStore.NULL_NODE);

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
        if (textLength + len > textBuffer.length) {
            int newCap = Math.max(textBuffer.length * 2, textLength + len + 256);
            textBuffer = Arrays.copyOf(textBuffer, newCap);
        }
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
        valueOffset[docId] = 0;
        valueLength[docId] = 0;
        subtreeEnd[docId] = docId;
        recordLocation(docId, 1, 1);

        pushStack(docId);
        lastAttributeId = NodeStore.NULL_NODE;
        return docId;
    }

    public void endDocument() {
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
        valueOffset[elemId] = 0;
        valueLength[elemId] = 0;
        subtreeEnd[elemId] = elemId;
        parent[elemId] = NodeStore.NULL_NODE;
        recordLocation(elemId, line, column);

        pushStack(elemId);
        lastAttributeId = NodeStore.NULL_NODE;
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
        valueOffset[elemId] = 0;
        valueLength[elemId] = 0;
        subtreeEnd[elemId] = elemId;
        recordLocation(elemId, line, column);

        int currentParent = parentStack[stackTop];
        parent[elemId] = currentParent;

        int prevChild = lastChildStack[stackTop];
        if (prevChild == NodeStore.NULL_NODE) {
            firstChild[currentParent] = elemId;
        } else {
            nextSibling[prevChild] = elemId;
            prevSibling[elemId] = prevChild;
        }
        lastChildStack[stackTop] = elemId;

        pushStack(elemId);
        lastAttributeId = NodeStore.NULL_NODE;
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

    public void endElement() {
        if (stackTop < 0) {
            throw new IllegalStateException("No open element to close");
        }
        int elemId = parentStack[stackTop];
        if (nodeKind[elemId] != NodeKind.ELEMENT) {
            throw new IllegalStateException("Current node is not an element: " + elemId);
        }
        subtreeEnd[elemId] = nodeCount - 1;
        popStack();
        lastAttributeId = NodeStore.NULL_NODE;
    }

    public int addAttribute(int attrNameCode, CharSequence value) {
        return addAttribute(attrNameCode, value, -1, -1);
    }

    public int addAttribute(int attrNameCode, CharSequence value, int line, int column) {
        if (stackTop < 0 || nodeKind[parentStack[stackTop]] != NodeKind.ELEMENT) {
            throw new IllegalStateException("Attributes can only be added to open elements");
        }
        ensureCapacity();
        int attrId = nodeCount++;
        int elemId = parentStack[stackTop];

        nodeKind[attrId] = NodeKind.ATTRIBUTE;
        nameCode[attrId] = attrNameCode;
        parent[attrId] = elemId;
        subtreeEnd[attrId] = attrId;
        recordLocation(attrId, line, column);

        int valLen = value != null ? value.length() : 0;
        if (valLen > 0) {
            ensureTextCapacity(valLen);
            valueOffset[attrId] = textLength;
            valueLength[attrId] = valLen;
            for (int i = 0; i < valLen; i++) {
                textBuffer[textLength++] = value.charAt(i);
            }
        } else {
            valueOffset[attrId] = textLength;
            valueLength[attrId] = 0;
        }

        if (firstAttribute[elemId] == NodeStore.NULL_NODE) {
            firstAttribute[elemId] = attrId;
        } else {
            nextAttribute[lastAttributeId] = attrId;
        }
        lastAttributeId = attrId;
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

    public int addRootAttribute(int attrNameCode, CharSequence value, int line, int column) {
        ensureCapacity();
        int attrId = nodeCount++;
        nodeKind[attrId] = NodeKind.ATTRIBUTE;
        nameCode[attrId] = attrNameCode;
        parent[attrId] = NodeStore.NULL_NODE;
        subtreeEnd[attrId] = attrId;
        recordLocation(attrId, line, column);

        int valLen = value != null ? value.length() : 0;
        if (valLen > 0) {
            ensureTextCapacity(valLen);
            valueOffset[attrId] = textLength;
            valueLength[attrId] = valLen;
            for (int i = 0; i < valLen; i++) {
                textBuffer[textLength++] = value.charAt(i);
            }
        } else {
            valueOffset[attrId] = textLength;
            valueLength[attrId] = 0;
        }
        return attrId;
    }

    public int addRootNamespace(String prefix, String uri) {
        return addRootNamespace(prefix, uri, -1, -1);
    }

    public int addRootNamespace(String prefix, String uri, int line, int column) {
        int code = namePool.allocate("", "", prefix != null ? prefix : "");
        ensureCapacity();
        int nsId = nodeCount++;
        nodeKind[nsId] = NodeKind.NAMESPACE;
        nameCode[nsId] = code;
        parent[nsId] = NodeStore.NULL_NODE;
        subtreeEnd[nsId] = nsId;
        recordLocation(nsId, line, column);

        int valLen = uri != null ? uri.length() : 0;
        if (valLen > 0) {
            ensureTextCapacity(valLen);
            valueOffset[nsId] = textLength;
            valueLength[nsId] = valLen;
            for (int i = 0; i < valLen; i++) {
                textBuffer[textLength++] = uri.charAt(i);
            }
        } else {
            valueOffset[nsId] = textLength;
            valueLength[nsId] = 0;
        }
        return nsId;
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

        int currentParent = parentStack[stackTop];
        int prevChild = lastChildStack[stackTop];

        // XDM normalisation: merge adjacent text nodes
        if (prevChild != NodeStore.NULL_NODE && nodeKind[prevChild] == NodeKind.TEXT) {
            int appendLen = text.length();
            ensureTextCapacity(appendLen);
            for (int i = 0; i < appendLen; i++) {
                textBuffer[textLength++] = text.charAt(i);
            }
            valueLength[prevChild] += appendLen;
            if (!isCdata && cdataNodes != null) {
                cdataNodes.clear(prevChild);
            }
            return prevChild;
        }

        ensureCapacity();
        int textId = nodeCount++;
        nodeKind[textId] = NodeKind.TEXT;
        nameCode[textId] = NamePool.NULL_NAME;
        parent[textId] = currentParent;
        subtreeEnd[textId] = textId;
        recordLocation(textId, line, column);

        int len = text.length();
        ensureTextCapacity(len);
        valueOffset[textId] = textLength;
        valueLength[textId] = len;
        for (int i = 0; i < len; i++) {
            textBuffer[textLength++] = text.charAt(i);
        }

        if (prevChild == NodeStore.NULL_NODE) {
            firstChild[currentParent] = textId;
        } else {
            nextSibling[prevChild] = textId;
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

    public int addRootText(CharSequence text) {
        return addRootText(text, -1, -1);
    }

    public int addRootText(CharSequence text, int line, int column) {
        if (text == null) text = "";
        ensureCapacity();
        int textId = nodeCount++;
        nodeKind[textId] = NodeKind.TEXT;
        nameCode[textId] = NamePool.NULL_NAME;
        parent[textId] = NodeStore.NULL_NODE;
        subtreeEnd[textId] = textId;
        recordLocation(textId, line, column);

        int len = text.length();
        ensureTextCapacity(len);
        valueOffset[textId] = textLength;
        valueLength[textId] = len;
        for (int i = 0; i < len; i++) {
            textBuffer[textLength++] = text.charAt(i);
        }
        return textId;
    }

    public int addText(char[] ch, int start, int length) {
        return addText(ch, start, length, -1, -1);
    }

    public int addText(char[] ch, int start, int length, int line, int column) {
        if (length <= 0) {
            return NodeStore.NULL_NODE;
        }
        if (stackTop < 0) {
            startDocument();
        }

        int currentParent = parentStack[stackTop];
        int prevChild = lastChildStack[stackTop];

        if (prevChild != NodeStore.NULL_NODE && nodeKind[prevChild] == NodeKind.TEXT) {
            ensureTextCapacity(length);
            System.arraycopy(ch, start, textBuffer, textLength, length);
            textLength += length;
            valueLength[prevChild] += length;
            return prevChild;
        }

        ensureCapacity();
        int textId = nodeCount++;
        nodeKind[textId] = NodeKind.TEXT;
        nameCode[textId] = NamePool.NULL_NAME;
        parent[textId] = currentParent;
        subtreeEnd[textId] = textId;
        recordLocation(textId, line, column);

        ensureTextCapacity(length);
        valueOffset[textId] = textLength;
        valueLength[textId] = length;
        System.arraycopy(ch, start, textBuffer, textLength, length);
        textLength += length;

        if (prevChild == NodeStore.NULL_NODE) {
            firstChild[currentParent] = textId;
        } else {
            nextSibling[prevChild] = textId;
            prevSibling[textId] = prevChild;
        }
        lastChildStack[stackTop] = textId;
        return textId;
    }

    public int addComment(CharSequence text) {
        return addComment(text, -1, -1);
    }

    public int addComment(CharSequence text, int line, int column) {
        if (stackTop < 0) {
            startDocument();
        }
        ensureCapacity();
        int commentId = nodeCount++;
        int currentParent = parentStack[stackTop];
        int prevChild = lastChildStack[stackTop];

        nodeKind[commentId] = NodeKind.COMMENT;
        nameCode[commentId] = NamePool.NULL_NAME;
        parent[commentId] = currentParent;
        subtreeEnd[commentId] = commentId;
        recordLocation(commentId, line, column);

        int len = text != null ? text.length() : 0;
        if (len > 0) {
            ensureTextCapacity(len);
            valueOffset[commentId] = textLength;
            valueLength[commentId] = len;
            for (int i = 0; i < len; i++) {
                textBuffer[textLength++] = text.charAt(i);
            }
        } else {
            valueOffset[commentId] = textLength;
            valueLength[commentId] = 0;
        }

        if (prevChild == NodeStore.NULL_NODE) {
            firstChild[currentParent] = commentId;
        } else {
            nextSibling[prevChild] = commentId;
            prevSibling[commentId] = prevChild;
        }
        lastChildStack[stackTop] = commentId;
        return commentId;
    }

    public int addRootComment(CharSequence text) {
        return addRootComment(text, -1, -1);
    }

    public int addRootComment(CharSequence text, int line, int column) {
        if (text == null) text = "";
        ensureCapacity();
        int commentId = nodeCount++;
        nodeKind[commentId] = NodeKind.COMMENT;
        nameCode[commentId] = NamePool.NULL_NAME;
        parent[commentId] = NodeStore.NULL_NODE;
        subtreeEnd[commentId] = commentId;
        recordLocation(commentId, line, column);

        int len = text.length();
        ensureTextCapacity(len);
        valueOffset[commentId] = textLength;
        valueLength[commentId] = len;
        for (int i = 0; i < len; i++) {
            textBuffer[textLength++] = text.charAt(i);
        }
        return commentId;
    }

    public int addProcessingInstruction(int piNameCode, CharSequence data) {
        return addProcessingInstruction(piNameCode, data, -1, -1);
    }

    public int addProcessingInstruction(int piNameCode, CharSequence data, int line, int column) {
        if (stackTop < 0) {
            startDocument();
        }
        ensureCapacity();
        int piId = nodeCount++;
        int currentParent = parentStack[stackTop];
        int prevChild = lastChildStack[stackTop];

        nodeKind[piId] = NodeKind.PROCESSING_INSTRUCTION;
        nameCode[piId] = piNameCode;
        parent[piId] = currentParent;
        subtreeEnd[piId] = piId;
        recordLocation(piId, line, column);

        int len = data != null ? data.length() : 0;
        if (len > 0) {
            ensureTextCapacity(len);
            valueOffset[piId] = textLength;
            valueLength[piId] = len;
            for (int i = 0; i < len; i++) {
                textBuffer[textLength++] = data.charAt(i);
            }
        } else {
            valueOffset[piId] = textLength;
            valueLength[piId] = 0;
        }

        if (prevChild == NodeStore.NULL_NODE) {
            firstChild[currentParent] = piId;
        } else {
            nextSibling[prevChild] = piId;
            prevSibling[piId] = prevChild;
        }
        lastChildStack[stackTop] = piId;
        return piId;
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
        ensureCapacity();
        int piId = nodeCount++;
        nodeKind[piId] = NodeKind.PROCESSING_INSTRUCTION;
        nameCode[piId] = namePool.allocate(target);
        parent[piId] = NodeStore.NULL_NODE;
        subtreeEnd[piId] = piId;
        recordLocation(piId, line, column);

        int len = data != null ? data.length() : 0;
        if (len > 0) {
            ensureTextCapacity(len);
            valueOffset[piId] = textLength;
            valueLength[piId] = len;
            for (int i = 0; i < len; i++) {
                textBuffer[textLength++] = data.charAt(i);
            }
        } else {
            valueOffset[piId] = textLength;
            valueLength[piId] = 0;
        }
        return piId;
    }

    public FlatNodeStore build() {
        if (stackTop == 0 && parentStack[0] == 0 && nodeKind[0] == NodeKind.DOCUMENT) {
            endDocument();
        }
        if (stackTop >= 0) {
            throw new IllegalStateException("Cannot build FlatNodeStore: there are unclosed elements on the stack");
        }

        int[] finalParent = Arrays.copyOf(parent, nodeCount);
        int[] finalFirstChild = Arrays.copyOf(firstChild, nodeCount);
        int[] finalNextSibling = Arrays.copyOf(nextSibling, nodeCount);
        int[] finalPrevSibling = Arrays.copyOf(prevSibling, nodeCount);
        int[] finalFirstAttribute = Arrays.copyOf(firstAttribute, nodeCount);
        int[] finalNextAttribute = Arrays.copyOf(nextAttribute, nodeCount);
        byte[] finalNodeKind = Arrays.copyOf(nodeKind, nodeCount);
        int[] finalNameCode = Arrays.copyOf(nameCode, nodeCount);
        int[] finalValueOffset = Arrays.copyOf(valueOffset, nodeCount);
        int[] finalValueLength = Arrays.copyOf(valueLength, nodeCount);
        int[] finalSubtreeEnd = Arrays.copyOf(subtreeEnd, nodeCount);
        char[] finalTextBuffer = Arrays.copyOf(textBuffer, textLength);

        int[] finalNsDeclStart = new int[nodeCount];
        Arrays.fill(finalNsDeclStart, -1);
        int[] finalNsDeclCount = new int[nodeCount];
        int[] finalNsPrefixCodes;
        int[] finalNsUriCodes;

        if (nsTotalCount == 0) {
            finalNsPrefixCodes = new int[0];
            finalNsUriCodes = new int[0];
        } else {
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
                finalNsPrefixCodes = Arrays.copyOf(nsPrefixCodes, nsTotalCount);
                finalNsUriCodes = Arrays.copyOf(nsUriCodes, nsTotalCount);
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
            finalLineNumbers = Arrays.copyOf(lineNumbers, nodeCount);
            finalColumnNumbers = Arrays.copyOf(columnNumbers, nodeCount);
        }

        return new FlatNodeStore(
                finalParent,
                finalFirstChild,
                finalNextSibling,
                finalPrevSibling,
                finalFirstAttribute,
                finalNextAttribute,
                finalNodeKind,
                finalNameCode,
                finalValueOffset,
                finalValueLength,
                finalSubtreeEnd,
                finalNsDeclStart,
                finalNsDeclCount,
                finalNsPrefixCodes,
                finalNsUriCodes,
                finalTextBuffer,
                namePool,
                nodeCount,
                documentUri,
                baseUri,
                finalLineNumbers,
                finalColumnNumbers,
                cdataNodes
        );
    }
}
