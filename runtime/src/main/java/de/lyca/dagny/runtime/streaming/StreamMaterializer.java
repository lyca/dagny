// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.streaming;

import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.NodeItem;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

final class StreamMaterializer {

    private StreamMaterializer() {
    }

    private static FlatNodeStoreBuilder createBuilder(StaxStreamCursor cursor) {
        Controller ctrl = Controller.current();
        NamePool pool = ctrl != null ? ctrl.namePool() : null;
        FlatNodeStoreBuilder builder = pool != null ? FlatNodeStore.builder(pool) : FlatNodeStore.builder();
        String baseUri = cursor.baseUri();
        if (baseUri != null) {
            builder.setBaseUri(baseUri);
            builder.setDocumentUri(baseUri);
        }
        return builder;
    }

    static NodeItem materializeSubtree(StaxStreamCursor cursor) throws XMLStreamException {
        XMLStreamReader reader = cursor.reader();
        if (reader.getEventType() != XMLStreamConstants.START_ELEMENT) {
            throw new IllegalStateException("Cursor must be at START_ELEMENT to materialize subtree");
        }
        int targetDepth = cursor.depth();
        FlatNodeStoreBuilder builder = createBuilder(cursor);
        builder.startDocument();
        DtdMetadata dtd = cursor.dtdMetadata();
        DtdMetadata[] matDtd = { dtd != null ? dtd.copyEntitiesOnly() : null };
        int rootElemId = copyCurrentElementAndSubtree(cursor, builder, targetDepth, matDtd);
        builder.endDocument();
        if (matDtd[0] != null) {
            builder.setDtdMetadata(matDtd[0]);
        }
        FlatNodeStore store = builder.build();
        return NodeItem.of(store, rootElemId);
    }

    static NodeItem materializeSnapshotSubtree(StaxStreamCursor cursor) throws XMLStreamException {
        XMLStreamReader reader = cursor.reader();
        if (reader.getEventType() != XMLStreamConstants.START_ELEMENT) {
            throw new IllegalStateException("Cursor must be at START_ELEMENT to materialize snapshot subtree");
        }
        int targetDepth = cursor.depth();
        FlatNodeStoreBuilder builder = createBuilder(cursor);
        builder.startDocument();

        // 1. Ancestor spine
        List<StaxStreamCursor.AncestorElement> ancestors = cursor.getAncestorElements();
        for (StaxStreamCursor.AncestorElement a : ancestors) {
            int aid = builder.startElement(a.prefix(), a.uri(), a.localName());
            for (Map.Entry<String, String> nsEntry : a.namespaces().entrySet()) {
                builder.addNamespaceDeclaration(aid, nsEntry.getKey(), nsEntry.getValue());
            }
            for (StaxStreamCursor.AncestorElement.AttributeData ad : a.attributes()) {
                builder.addAttribute(ad.prefix(), ad.uri(), ad.localName(), ad.value());
            }
        }

        // 2. Target element and full subtree
        DtdMetadata dtd = cursor.dtdMetadata();
        DtdMetadata[] matDtd = { dtd != null ? dtd.copyEntitiesOnly() : null };
        int targetNodeId = copyCurrentElementAndSubtree(cursor, builder, targetDepth, matDtd);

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

    static NodeItem materializeSnapshotNode(StaxStreamCursor cursor, StreamedNodeItem sni) throws XMLStreamException {
        XMLStreamReader reader = cursor.reader();
        List<StaxStreamCursor.AncestorElement> ancestorStack = cursor.ancestorStack();
        DtdMetadata dtdMetadata = cursor.dtdMetadata();
        if (sni.nodeKind() == NodeKind.DOCUMENT) {
            return materializeDocument(cursor);
        }
        if (sni.nodeKind() == NodeKind.ELEMENT) {
            if (reader.getEventType() == XMLStreamConstants.START_ELEMENT && cursor.depth() == sni.depth()) {
                return materializeSnapshotSubtree(cursor);
            }
            FlatNodeStoreBuilder builder = createBuilder(cursor);
            builder.startDocument();
            int targetIdx = Math.min(sni.depth() - 1, ancestorStack.size() - 1);
            int targetNodeId = -1;
            for (int i = 0; i <= targetIdx && i < ancestorStack.size(); i++) {
                StaxStreamCursor.AncestorElement a = ancestorStack.get(i);
                int aid = builder.startElement(a.prefix(), a.uri(), a.localName());
                if (i == targetIdx) {
                    targetNodeId = aid;
                }
                for (Map.Entry<String, String> nsEntry : a.namespaces().entrySet()) {
                    builder.addNamespaceDeclaration(aid, nsEntry.getKey(), nsEntry.getValue());
                }
                for (StaxStreamCursor.AncestorElement.AttributeData ad : a.attributes()) {
                    builder.addAttribute(ad.prefix(), ad.uri(), ad.localName(), ad.value());
                }
            }
            for (int i = 0; i <= targetIdx && i < ancestorStack.size(); i++) {
                builder.endElement();
            }
            builder.endDocument();
            if (dtdMetadata != null) {
                builder.setDtdMetadata(dtdMetadata.copyEntitiesOnly());
            }
            FlatNodeStore store = builder.build();
            return NodeItem.of(store, targetNodeId != -1 ? targetNodeId : store.getDocumentNode());
        }
        FlatNodeStoreBuilder builder = createBuilder(cursor);
        builder.startDocument();

        int targetDepth = sni.depth() > 0 ? sni.depth() : ancestorStack.size();
        int count = Math.min(targetDepth, ancestorStack.size());
        List<StaxStreamCursor.AncestorElement> ancestors = count > 0
                ? new ArrayList<>(ancestorStack.subList(0, count))
                : Collections.emptyList();

        for (StaxStreamCursor.AncestorElement a : ancestors) {
            int aid = builder.startElement(a.prefix(), a.uri(), a.localName());
            for (Map.Entry<String, String> nsEntry : a.namespaces().entrySet()) {
                builder.addNamespaceDeclaration(aid, nsEntry.getKey(), nsEntry.getValue());
            }
            for (StaxStreamCursor.AncestorElement.AttributeData ad : a.attributes()) {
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

    static NodeItem materializeDocument(StaxStreamCursor cursor) throws XMLStreamException {
        XMLStreamReader reader = cursor.reader();
        ArrayDeque<StaxStreamCursor.PrologEvent> deferredProlog = cursor.deferredProlog();
        FlatNodeStoreBuilder builder = createBuilder(cursor);
        builder.startDocument();
        while (!deferredProlog.isEmpty()) {
            StaxStreamCursor.PrologEvent pe = deferredProlog.poll();
            if (pe.type() == XMLStreamConstants.COMMENT) {
                builder.addComment(pe.text());
            } else if (pe.type() == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                builder.addProcessingInstruction(pe.target(), pe.text());
            }
        }
        DtdMetadata[] matDtd = { cursor.dtdMetadata() };
        if (!cursor.deferredStartElement() && reader.getEventType() == XMLStreamConstants.START_ELEMENT) {
            copyCurrentElementAndSubtree(cursor, builder, cursor.depth(), matDtd);
        }
        while (cursor.deferredStartElement() || reader.hasNext()) {
            int event = cursor.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                copyCurrentElementAndSubtree(cursor, builder, cursor.depth(), matDtd);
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
        DtdMetadata finalDtd = matDtd[0] != null ? matDtd[0] : cursor.dtdMetadata();
        if (finalDtd != null) {
            builder.setDtdMetadata(finalDtd);
        }
        FlatNodeStore store = builder.build();
        return NodeItem.of(store, store.getDocumentNode());
    }

    private static int copyCurrentElementAndSubtree(StaxStreamCursor cursor, FlatNodeStoreBuilder builder,
            int targetDepth, DtdMetadata[] matDtd) throws XMLStreamException {
        XMLStreamReader reader = cursor.reader();
        String rootPrefix = reader.getPrefix() == null ? "" : reader.getPrefix();
        String rootUri = reader.getNamespaceURI() == null ? "" : reader.getNamespaceURI();
        String rootLocalName = reader.getLocalName();
        int rootElemId = builder.startElement(rootPrefix, rootUri, rootLocalName);

        Map<String, String> inScope = cursor.getInScopeNamespaces();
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
            int event = cursor.next();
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
                if (cursor.depth() < targetDepth) {
                    break;
                }
            }
        }
        return rootElemId;
    }

    static void streamSubtreeToSerializer(StaxStreamCursor cursor, XmlSerializer serializer, boolean copyNamespaces)
            throws XMLStreamException {
        XMLStreamReader reader = cursor.reader();
        if (reader.getEventType() != XMLStreamConstants.START_ELEMENT) {
            throw new IllegalStateException("Cursor must be at START_ELEMENT to stream subtree");
        }
        int targetDepth = cursor.depth();

        String prefix = reader.getPrefix() == null ? "" : reader.getPrefix();
        String uri = reader.getNamespaceURI() == null ? "" : reader.getNamespaceURI();
        String local = reader.getLocalName();
        serializer.startElement(prefix, local, uri);

        if (copyNamespaces) {
            Map<String, String> inScope = cursor.getInScopeNamespaces();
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
            int event = cursor.next();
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
                if (cursor.depth() < targetDepth) {
                    break;
                }
            }
        }
    }

    static void streamDocumentToSerializer(StaxStreamCursor cursor, XmlSerializer serializer, boolean copyNamespaces)
            throws XMLStreamException {
        XMLStreamReader reader = cursor.reader();
        ArrayDeque<StaxStreamCursor.PrologEvent> deferredProlog = cursor.deferredProlog();
        while (!deferredProlog.isEmpty()) {
            StaxStreamCursor.PrologEvent pe = deferredProlog.poll();
            if (pe.type() == XMLStreamConstants.COMMENT) {
                serializer.comment(pe.text());
            } else if (pe.type() == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                serializer.processingInstruction(pe.target(), pe.text());
            }
        }
        if (!cursor.deferredStartElement() && reader.getEventType() == XMLStreamConstants.START_ELEMENT) {
            streamSubtreeToSerializer(cursor, serializer, copyNamespaces);
        }
        while (cursor.deferredStartElement() || reader.hasNext()) {
            int event = cursor.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                streamSubtreeToSerializer(cursor, serializer, copyNamespaces);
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
}
