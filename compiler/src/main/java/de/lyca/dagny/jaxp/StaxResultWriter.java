// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.OutputProperties;

import javax.xml.stream.XMLEventFactory;
import javax.xml.stream.XMLEventWriter;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import javax.xml.stream.events.Attribute;
import javax.xml.stream.events.Namespace;
import javax.xml.transform.stax.StAXResult;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Iteratively transfers a captured {@link NodeStore} document tree into a JAXP {@link StAXResult}
 * ({@link XMLStreamWriter} or {@link XMLEventWriter}) using an explicit {@link ArrayDeque} stack.
 * Flushes the caller-owned StAX writer on completion without closing it.
 */
final class StaxResultWriter {

    private static final class Frame {
        int nextChildId;
        final boolean isElement;
        final String prefix;
        final String uri;
        final String local;
        final Map<String, String> nsScope;
        final List<Namespace> eventNamespaces;

        Frame(int nextChildId, boolean isElement, String prefix, String uri, String local,
              Map<String, String> nsScope, List<Namespace> eventNamespaces) {
            this.nextChildId = nextChildId;
            this.isElement = isElement;
            this.prefix = prefix;
            this.uri = uri;
            this.local = local;
            this.nsScope = nsScope;
            this.eventNamespaces = eventNamespaces;
        }
    }

    private static final class NsCollector {
        final Map<String, String> parentScope;
        Map<String, String> elemScope;
        List<String> prefixes;

        NsCollector(Map<String, String> parentScope) {
            this.parentScope = parentScope;
            this.elemScope = parentScope;
        }

        void bind(String prefix, String uri) {
            if ("xml".equals(prefix) || "xmlns".equals(prefix) || uri.equals(elemScope.getOrDefault(prefix, ""))) {
                return;
            }
            if (elemScope == parentScope) {
                elemScope = new HashMap<>(parentScope);
            }
            elemScope.put(prefix, uri);
            if (prefixes == null) {
                prefixes = new ArrayList<>(4);
            }
            prefixes.add(prefix);
        }

        List<String> declaredPrefixes() {
            return prefixes != null ? prefixes : List.of();
        }
    }

    private StaxResultWriter() {}

    static void writeDocument(
            NodeStore store, int documentNodeId, StAXResult staxResult, OutputProperties outputProps)
            throws XMLStreamException {
        boolean omitDecl = outputProps != null && outputProps.omitXmlDeclaration();
        String encoding = outputProps != null && outputProps.encoding() != null ? outputProps.encoding() : "UTF-8";
        String version = outputProps != null && outputProps.version() != null ? outputProps.version() : "1.0";

        XMLStreamWriter streamWriter = staxResult.getXMLStreamWriter();
        if (streamWriter != null) {
            writeToStreamWriter(store, documentNodeId, streamWriter, omitDecl, encoding, version);
            return;
        }
        XMLEventWriter eventWriter = staxResult.getXMLEventWriter();
        if (eventWriter != null) {
            writeToEventWriter(store, documentNodeId, eventWriter, omitDecl, encoding, version);
            return;
        }
        throw new IllegalArgumentException("StAXResult has neither an XMLStreamWriter nor an XMLEventWriter");
    }

    private static void writeToStreamWriter(
            NodeStore store, int documentNodeId, XMLStreamWriter writer,
            boolean omitDecl, String encoding, String version) throws XMLStreamException {
        if (!omitDecl) writer.writeStartDocument(encoding, version);
        if (store != null && documentNodeId != NodeStore.NULL_NODE) {
            boolean isDocRoot = store.getNodeKind(documentNodeId) == NodeKind.DOCUMENT;
            int firstChild = isDocRoot ? store.getFirstChild(documentNodeId) : documentNodeId;
            if (firstChild != NodeStore.NULL_NODE) {
                emitToStreamWriter(store, firstChild, !isDocRoot, writer);
            }
        }
        if (!omitDecl) writer.writeEndDocument();
        writer.flush();
    }

    private static void emitToStreamWriter(
            NodeStore store, int firstChild, boolean singleRoot, XMLStreamWriter writer) throws XMLStreamException {
        Deque<Frame> stack = new ArrayDeque<>();
        stack.push(new Frame(firstChild, false, "", "", "", Map.of(), List.of()));
        while (!stack.isEmpty()) {
            Frame top = stack.peek();
            int nodeId = top.nextChildId;
            if (nodeId == NodeStore.NULL_NODE) {
                stack.pop();
                if (top.isElement) writer.writeEndElement();
                continue;
            }
            top.nextChildId = (!top.isElement && singleRoot) ? NodeStore.NULL_NODE : store.getNextSibling(nodeId);
            switch (store.getNodeKind(nodeId)) {
                case NodeKind.ELEMENT -> emitElementToStream(store, nodeId, top.nsScope, writer, stack);
                case NodeKind.TEXT -> {
                    String text = store.getStringValue(nodeId);
                    if (text != null && !text.isEmpty()) {
                        if (store.isCdata(nodeId)) writer.writeCData(text);
                        else writer.writeCharacters(text);
                    }
                }
                case NodeKind.COMMENT -> writer.writeComment(nonNull(store.getStringValue(nodeId)));
                case NodeKind.PROCESSING_INSTRUCTION -> {
                    String target = nonNull(store.getLocalName(nodeId));
                    String data = nonNull(store.getStringValue(nodeId));
                    if (data.isEmpty()) writer.writeProcessingInstruction(target);
                    else writer.writeProcessingInstruction(target, data);
                }
                default -> { /* ignore non-child node kinds */ }
            }
        }
    }

    private static void emitElementToStream(
            NodeStore store, int elemId, Map<String, String> parentScope,
            XMLStreamWriter writer, Deque<Frame> stack) throws XMLStreamException {
        String prefix = nonNull(store.getPrefix(elemId));
        String uri = nonNull(store.getUri(elemId));
        String local = nonNull(store.getLocalName(elemId));
        NsCollector ns = collectElementNamespaces(store, elemId, prefix, uri, parentScope);

        if (uri.isEmpty()) writer.writeStartElement(local);
        else writer.writeStartElement(prefix, local, uri);
        for (String p : ns.declaredPrefixes()) {
            String u = ns.elemScope.getOrDefault(p, "");
            if (p.isEmpty()) writer.writeDefaultNamespace(u);
            else writer.writeNamespace(p, u);
        }
        for (int attr = store.getFirstAttribute(elemId); attr != NodeStore.NULL_NODE; attr = store.getNextAttribute(attr)) {
            String aPrefix = nonNull(store.getPrefix(attr));
            String aUri = nonNull(store.getUri(attr));
            String aLocal = nonNull(store.getLocalName(attr));
            String aVal = nonNull(store.getStringValue(attr));
            if (aUri.isEmpty()) writer.writeAttribute(aLocal, aVal);
            else if (aPrefix.isEmpty()) writer.writeAttribute(aUri, aLocal, aVal);
            else writer.writeAttribute(aPrefix, aUri, aLocal, aVal);
        }
        int firstChild = store.getFirstChild(elemId);
        if (firstChild != NodeStore.NULL_NODE) {
            stack.push(new Frame(firstChild, true, prefix, uri, local, ns.elemScope, List.of()));
        } else {
            writer.writeEndElement();
        }
    }

    private static void writeToEventWriter(
            NodeStore store, int documentNodeId, XMLEventWriter writer,
            boolean omitDecl, String encoding, String version) throws XMLStreamException {
        XMLEventFactory ef = XMLEventFactory.newDefaultFactory();
        if (!omitDecl) writer.add(ef.createStartDocument(encoding, version));
        if (store != null && documentNodeId != NodeStore.NULL_NODE) {
            boolean isDocRoot = store.getNodeKind(documentNodeId) == NodeKind.DOCUMENT;
            int firstChild = isDocRoot ? store.getFirstChild(documentNodeId) : documentNodeId;
            if (firstChild != NodeStore.NULL_NODE) {
                emitToEventWriter(store, firstChild, !isDocRoot, writer, ef);
            }
        }
        if (!omitDecl) writer.add(ef.createEndDocument());
        writer.flush();
    }

    private static void emitToEventWriter(
            NodeStore store, int firstChild, boolean singleRoot,
            XMLEventWriter writer, XMLEventFactory ef) throws XMLStreamException {
        Deque<Frame> stack = new ArrayDeque<>();
        stack.push(new Frame(firstChild, false, "", "", "", Map.of(), List.of()));
        while (!stack.isEmpty()) {
            Frame top = stack.peek();
            int nodeId = top.nextChildId;
            if (nodeId == NodeStore.NULL_NODE) {
                stack.pop();
                if (top.isElement) {
                    writer.add(ef.createEndElement(top.prefix, top.uri, top.local, top.eventNamespaces.iterator()));
                }
                continue;
            }
            top.nextChildId = (!top.isElement && singleRoot) ? NodeStore.NULL_NODE : store.getNextSibling(nodeId);
            switch (store.getNodeKind(nodeId)) {
                case NodeKind.ELEMENT -> emitElementToEvents(store, nodeId, top.nsScope, writer, ef, stack);
                case NodeKind.TEXT -> {
                    String text = store.getStringValue(nodeId);
                    if (text != null && !text.isEmpty()) {
                        writer.add(store.isCdata(nodeId) ? ef.createCData(text) : ef.createCharacters(text));
                    }
                }
                case NodeKind.COMMENT -> writer.add(ef.createComment(nonNull(store.getStringValue(nodeId))));
                case NodeKind.PROCESSING_INSTRUCTION -> writer.add(ef.createProcessingInstruction(
                        nonNull(store.getLocalName(nodeId)), nonNull(store.getStringValue(nodeId))));
                default -> { /* ignore non-child node kinds */ }
            }
        }
    }

    private static void emitElementToEvents(
            NodeStore store, int elemId, Map<String, String> parentScope,
            XMLEventWriter writer, XMLEventFactory ef, Deque<Frame> stack) throws XMLStreamException {
        String prefix = nonNull(store.getPrefix(elemId));
        String uri = nonNull(store.getUri(elemId));
        String local = nonNull(store.getLocalName(elemId));
        NsCollector ns = collectElementNamespaces(store, elemId, prefix, uri, parentScope);

        List<Namespace> nsEvents = List.of();
        List<String> declared = ns.declaredPrefixes();
        if (!declared.isEmpty()) {
            nsEvents = new ArrayList<>(declared.size());
            for (String p : declared) {
                String u = ns.elemScope.getOrDefault(p, "");
                nsEvents.add(p.isEmpty() ? ef.createNamespace(u) : ef.createNamespace(p, u));
            }
        }
        List<Attribute> attrEvents = List.of();
        int firstAttr = store.getFirstAttribute(elemId);
        if (firstAttr != NodeStore.NULL_NODE) {
            attrEvents = new ArrayList<>(4);
            for (int attr = firstAttr; attr != NodeStore.NULL_NODE; attr = store.getNextAttribute(attr)) {
                String aPrefix = nonNull(store.getPrefix(attr));
                String aUri = nonNull(store.getUri(attr));
                String aLocal = nonNull(store.getLocalName(attr));
                String aVal = nonNull(store.getStringValue(attr));
                attrEvents.add(aUri.isEmpty()
                        ? ef.createAttribute(aLocal, aVal)
                        : ef.createAttribute(aPrefix, aUri, aLocal, aVal));
            }
        }
        writer.add(ef.createStartElement(prefix, uri, local, attrEvents.iterator(), nsEvents.iterator()));
        int firstChild = store.getFirstChild(elemId);
        if (firstChild != NodeStore.NULL_NODE) {
            stack.push(new Frame(firstChild, true, prefix, uri, local, ns.elemScope, nsEvents));
        } else {
            writer.add(ef.createEndElement(prefix, uri, local, nsEvents.iterator()));
        }
    }

    private static NsCollector collectElementNamespaces(
            NodeStore store, int elemId, String prefix, String uri, Map<String, String> parentScope) {
        NsCollector ns = new NsCollector(parentScope);
        if (store.hasDeclaredNamespaces(elemId)) {
            store.forEachDeclaredNamespace(elemId, (p, u) -> ns.bind(nonNull(p), nonNull(u)));
        }
        if (!uri.isEmpty()) {
            ns.bind(prefix, uri);
        } else if (prefix.isEmpty() && !ns.elemScope.getOrDefault("", "").isEmpty()) {
            ns.bind("", "");
        }
        for (int attr = store.getFirstAttribute(elemId); attr != NodeStore.NULL_NODE; attr = store.getNextAttribute(attr)) {
            String aPrefix = nonNull(store.getPrefix(attr));
            String aUri = nonNull(store.getUri(attr));
            if (!aUri.isEmpty() && !aPrefix.isEmpty() && !"xml".equals(aPrefix)) {
                ns.bind(aPrefix, aUri);
            }
        }
        return ns;
    }

    private static String nonNull(String s) {
        return s != null ? s : "";
    }
}
