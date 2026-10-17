package de.lyca.dagny.runtime.nodestore;

import java.lang.foreign.MemorySegment;
import java.util.Arrays;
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

    private char[] textBuffer;
    private int textLength = 0;
    private MemorySegment memorySegment;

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

    public void setMemorySegment(MemorySegment segment) {
        this.memorySegment = segment;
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
        int code = namePool.allocate(prefix, uri, localName);
        return startRootElement(code);
    }

    public int startRootElement(int elemNameCode) {
        ensureCapacity();
        int elemId = nodeCount++;
        nodeKind[elemId] = NodeKind.ELEMENT;
        nameCode[elemId] = elemNameCode;
        valueOffset[elemId] = 0;
        valueLength[elemId] = 0;
        subtreeEnd[elemId] = elemId;
        parent[elemId] = NodeStore.NULL_NODE;

        pushStack(elemId);
        lastAttributeId = NodeStore.NULL_NODE;
        return elemId;
    }

    public int startElement(int elemNameCode) {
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
        int code = namePool.allocate(prefix, uri, localName);
        return startElement(code);
    }

    public int startElement(String localName) {
        int code = namePool.allocate(localName);
        return startElement(code);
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
        int code = namePool.allocate(prefix, uri, localName);
        return addAttribute(code, value);
    }

    public int addAttribute(String localName, CharSequence value) {
        int code = namePool.allocate(localName);
        return addAttribute(code, value);
    }

    public int addRootAttribute(String prefix, String uri, String localName, CharSequence value) {
        int code = namePool.allocate(prefix, uri, localName);
        return addRootAttribute(code, value);
    }

    public int addRootAttribute(int attrNameCode, CharSequence value) {
        ensureCapacity();
        int attrId = nodeCount++;
        nodeKind[attrId] = NodeKind.ATTRIBUTE;
        nameCode[attrId] = attrNameCode;
        parent[attrId] = NodeStore.NULL_NODE;
        subtreeEnd[attrId] = attrId;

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
        int code = namePool.allocate("", "", prefix != null ? prefix : "");
        ensureCapacity();
        int nsId = nodeCount++;
        nodeKind[nsId] = NodeKind.NAMESPACE;
        nameCode[nsId] = code;
        parent[nsId] = NodeStore.NULL_NODE;
        subtreeEnd[nsId] = nsId;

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
            return prevChild;
        }

        ensureCapacity();
        int textId = nodeCount++;
        nodeKind[textId] = NodeKind.TEXT;
        nameCode[textId] = NamePool.NULL_NAME;
        parent[textId] = currentParent;
        subtreeEnd[textId] = textId;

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
        return textId;
    }

    public int addRootText(CharSequence text) {
        if (text == null) text = "";
        ensureCapacity();
        int textId = nodeCount++;
        nodeKind[textId] = NodeKind.TEXT;
        nameCode[textId] = NamePool.NULL_NAME;
        parent[textId] = NodeStore.NULL_NODE;
        subtreeEnd[textId] = textId;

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
        if (text == null) text = "";
        ensureCapacity();
        int commentId = nodeCount++;
        nodeKind[commentId] = NodeKind.COMMENT;
        nameCode[commentId] = NamePool.NULL_NAME;
        parent[commentId] = NodeStore.NULL_NODE;
        subtreeEnd[commentId] = commentId;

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
        int code = namePool.allocate(target);
        return addProcessingInstruction(code, data);
    }

    public int addRootProcessingInstruction(String target, CharSequence data) {
        ensureCapacity();
        int piId = nodeCount++;
        nodeKind[piId] = NodeKind.PROCESSING_INSTRUCTION;
        nameCode[piId] = namePool.allocate(target);
        parent[piId] = NodeStore.NULL_NODE;
        subtreeEnd[piId] = piId;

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
                memorySegment,
                namePool,
                nodeCount,
                documentUri,
                baseUri
        );
    }
}
