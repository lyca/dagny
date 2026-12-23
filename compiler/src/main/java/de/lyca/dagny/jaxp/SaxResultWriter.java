// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import org.xml.sax.ContentHandler;
import org.xml.sax.SAXException;
import org.xml.sax.ext.LexicalHandler;
import org.xml.sax.helpers.AttributesImpl;

import javax.xml.transform.sax.SAXResult;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Iteratively transfers a captured {@link NodeStore} document tree into a JAXP {@link SAXResult}.
 * Uses an explicit {@link ArrayDeque} stack (zero Java call-stack recursion) so arbitrarily deep
 * element hierarchies are emitted safely without {@link StackOverflowError}.
 */
final class SaxResultWriter {

    private static final class Frame {
        int nextChildId;
        final boolean isElement;
        final String uri;
        final String local;
        final String qName;
        final Map<String, String> nsScope;
        final List<String> declaredPrefixes;

        Frame(int nextChildId, boolean isElement, String uri, String local, String qName,
              Map<String, String> nsScope, List<String> declaredPrefixes) {
            this.nextChildId = nextChildId;
            this.isElement = isElement;
            this.uri = uri;
            this.local = local;
            this.qName = qName;
            this.nsScope = nsScope;
            this.declaredPrefixes = declaredPrefixes;
        }
    }

    private static final class NsBindingCollector {
        final Map<String, String> parentScope;
        Map<String, String> elemScope;
        List<String> declaredPrefixes;

        NsBindingCollector(Map<String, String> parentScope) {
            this.parentScope = parentScope;
            this.elemScope = parentScope;
        }

        void bind(String prefix, String uri) {
            if ("xml".equals(prefix) || "xmlns".equals(prefix)) {
                return;
            }
            if (uri.equals(elemScope.getOrDefault(prefix, ""))) {
                return;
            }
            if (elemScope == parentScope) {
                elemScope = new HashMap<>(parentScope);
            }
            elemScope.put(prefix, uri);
            if (declaredPrefixes == null) {
                declaredPrefixes = new ArrayList<>(4);
            }
            declaredPrefixes.add(prefix);
        }

        List<String> prefixes() {
            return declaredPrefixes != null ? declaredPrefixes : List.of();
        }
    }

    private SaxResultWriter() {}

    static void writeDocument(NodeStore store, int documentNodeId, SAXResult saxResult) throws SAXException {
        ContentHandler handler = saxResult.getHandler();
        if (handler == null) {
            throw new IllegalArgumentException("SAXResult has no ContentHandler");
        }
        LexicalHandler lexicalHandler = saxResult.getLexicalHandler();
        if (lexicalHandler == null && handler instanceof LexicalHandler lh) {
            lexicalHandler = lh;
        }

        handler.startDocument();
        if (store != null && documentNodeId != NodeStore.NULL_NODE) {
            boolean isDocRoot = store.getNodeKind(documentNodeId) == NodeKind.DOCUMENT;
            int firstChild = isDocRoot ? store.getFirstChild(documentNodeId) : documentNodeId;
            if (firstChild != NodeStore.NULL_NODE) {
                emitSubtree(store, firstChild, !isDocRoot, handler, lexicalHandler);
            }
        }
        handler.endDocument();
    }

    private static void emitSubtree(
            NodeStore store, int firstChild, boolean singleRoot,
            ContentHandler handler, LexicalHandler lexicalHandler) throws SAXException {
        Deque<Frame> stack = new ArrayDeque<>();
        stack.push(new Frame(firstChild, false, "", "", "", Map.of(), List.of()));

        while (!stack.isEmpty()) {
            Frame top = stack.peek();
            int nodeId = top.nextChildId;
            if (nodeId == NodeStore.NULL_NODE) {
                stack.pop();
                if (top.isElement) {
                    closeElement(top.uri, top.local, top.qName, top.declaredPrefixes, handler);
                }
                continue;
            }
            top.nextChildId = (!top.isElement && singleRoot)
                    ? NodeStore.NULL_NODE : store.getNextSibling(nodeId);

            switch (store.getNodeKind(nodeId)) {
                case NodeKind.ELEMENT -> emitElement(store, nodeId, top.nsScope, handler, stack);
                case NodeKind.TEXT -> emitText(store, nodeId, handler, lexicalHandler);
                case NodeKind.COMMENT -> {
                    if (lexicalHandler != null) {
                        char[] chars = nonNull(store.getStringValue(nodeId)).toCharArray();
                        lexicalHandler.comment(chars, 0, chars.length);
                    }
                }
                case NodeKind.PROCESSING_INSTRUCTION -> handler.processingInstruction(
                        nonNull(store.getLocalName(nodeId)), nonNull(store.getStringValue(nodeId)));
                default -> { /* ignore non-child node kinds */ }
            }
        }
    }

    private static void emitElement(
            NodeStore store, int elemId, Map<String, String> parentScope,
            ContentHandler handler, Deque<Frame> stack) throws SAXException {
        String prefix = nonNull(store.getPrefix(elemId));
        String uri = nonNull(store.getUri(elemId));
        String local = nonNull(store.getLocalName(elemId));
        String qName = prefix.isEmpty() ? local : prefix + ":" + local;

        NsBindingCollector ns = new NsBindingCollector(parentScope);
        if (store.hasDeclaredNamespaces(elemId)) {
            store.forEachDeclaredNamespace(elemId, (p, u) -> ns.bind(nonNull(p), nonNull(u)));
        }
        if (!uri.isEmpty()) {
            ns.bind(prefix, uri);
        } else if (prefix.isEmpty() && !ns.elemScope.getOrDefault("", "").isEmpty()) {
            ns.bind("", "");
        }

        AttributesImpl attrs = new AttributesImpl();
        for (int attr = store.getFirstAttribute(elemId); attr != NodeStore.NULL_NODE; attr = store.getNextAttribute(attr)) {
            String aPrefix = nonNull(store.getPrefix(attr));
            String aUri = nonNull(store.getUri(attr));
            String aLocal = nonNull(store.getLocalName(attr));
            String aVal = nonNull(store.getStringValue(attr));
            String aQName = aPrefix.isEmpty() ? aLocal : aPrefix + ":" + aLocal;
            if (!aUri.isEmpty() && !aPrefix.isEmpty() && !"xml".equals(aPrefix)) {
                ns.bind(aPrefix, aUri);
            }
            attrs.addAttribute(aUri, aLocal, aQName, "CDATA", aVal);
        }

        List<String> declaredPrefixes = ns.prefixes();
        for (int i = 0; i < declaredPrefixes.size(); i++) {
            String p = declaredPrefixes.get(i);
            handler.startPrefixMapping(p, ns.elemScope.getOrDefault(p, ""));
        }
        handler.startElement(uri, local, qName, attrs);

        int firstChild = store.getFirstChild(elemId);
        if (firstChild != NodeStore.NULL_NODE) {
            stack.push(new Frame(firstChild, true, uri, local, qName, ns.elemScope, declaredPrefixes));
        } else {
            closeElement(uri, local, qName, declaredPrefixes, handler);
        }
    }

    private static void closeElement(
            String uri, String local, String qName,
            List<String> declaredPrefixes, ContentHandler handler) throws SAXException {
        handler.endElement(uri, local, qName);
        for (int i = declaredPrefixes.size() - 1; i >= 0; i--) {
            handler.endPrefixMapping(declaredPrefixes.get(i));
        }
    }

    private static void emitText(
            NodeStore store, int nodeId, ContentHandler handler, LexicalHandler lexicalHandler) throws SAXException {
        String text = store.getStringValue(nodeId);
        if (text == null || text.isEmpty()) {
            return;
        }
        char[] chars = text.toCharArray();
        boolean cdata = lexicalHandler != null && store.isCdata(nodeId);
        if (cdata) {
            lexicalHandler.startCDATA();
        }
        handler.characters(chars, 0, chars.length);
        if (cdata) {
            lexicalHandler.endCDATA();
        }
    }

    private static String nonNull(String s) {
        return s != null ? s : "";
    }
}
