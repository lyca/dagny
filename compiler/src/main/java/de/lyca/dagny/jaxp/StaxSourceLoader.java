// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.AdaptiveNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStoreBuilder;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CopyRuntime;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import javax.xml.stream.Location;
import javax.xml.stream.XMLEventReader;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import javax.xml.stream.events.Attribute;
import javax.xml.stream.events.Characters;
import javax.xml.stream.events.Comment;
import javax.xml.stream.events.EntityReference;
import javax.xml.stream.events.Namespace;
import javax.xml.stream.events.ProcessingInstruction;
import javax.xml.stream.events.StartElement;
import javax.xml.stream.events.XMLEvent;
import javax.xml.transform.stax.StAXSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Objects;
import java.util.Set;

/**
 * Loads JAXP {@link StAXSource} inputs ({@link XMLStreamReader} and {@link XMLEventReader})
 * iteratively into {@link NodeStore} instances or stylesheet {@link InputSource}s.
 * Supports readers positioned at {@link XMLStreamConstants#START_DOCUMENT} or
 * {@link XMLStreamConstants#START_ELEMENT}, without closing caller-owned readers.
 */
public final class StaxSourceLoader {

    private static final byte CTX_PRESERVE_SPACE = 1;
    private static final byte CTX_STRIP_CHILDREN = 2;
    private static final QName XML_SPACE_QNAME = new QName(XMLConstants.XML_NS_URI, "space");

    private StaxSourceLoader() {}

    /** Loads a {@link StAXSource} into a {@link NodeStore} (using adaptive off-heap storage if enabled). */
    public static NodeStore loadNodeStore(
            StAXSource source, NamePool namePool, WhitespaceFilter filter,
            XmlSecurityPolicy securityPolicy, String fallbackSystemId, boolean sharedOffheapArena)
            throws XMLStreamException {
        return loadInternal(source, namePool, filter, securityPolicy, fallbackSystemId, true, sharedOffheapArena);
    }

    /** Loads a {@link StAXSource} into a heap-backed {@link FlatNodeStore}. */
    public static FlatNodeStore loadFlatNodeStore(
            StAXSource source, NamePool namePool, WhitespaceFilter filter,
            XmlSecurityPolicy securityPolicy, String fallbackSystemId) throws XMLStreamException {
        return (FlatNodeStore) loadInternal(source, namePool, filter, securityPolicy, fallbackSystemId, false, false);
    }

    /** Converts a {@link StAXSource} stylesheet into a SAX {@link InputSource} for {@code XsltLoader}. */
    public static InputSource toInputSource(
            StAXSource source, NamePool namePool, XmlSecurityPolicy securityPolicy) throws XMLStreamException {
        Objects.requireNonNull(source, "source must not be null");
        String sysId = source.getSystemId();
        FlatNodeStore store = loadFlatNodeStore(source, namePool, null, securityPolicy, sysId);
        StringWriter sw = new StringWriter();
        XmlSerializer ser = new XmlSerializer(sw, OutputProperties.DEFAULT);
        CopyRuntime.serializeNodeSubtree(store, store.getDocumentNode(), ser);
        ser.ensureDocumentEnded();
        InputSource is = new InputSource(new StringReader(sw.toString()));
        if (sysId != null && !sysId.isEmpty()) {
            is.setSystemId(sysId);
        }
        return is;
    }

    private static NodeStore loadInternal(
            StAXSource source, NamePool namePool, WhitespaceFilter filter,
            XmlSecurityPolicy securityPolicy, String fallbackSystemId,
            boolean allowAdaptive, boolean sharedOffheapArena) throws XMLStreamException {
        Objects.requireNonNull(source, "source must not be null");
        NamePool pool = Objects.requireNonNull(namePool, "namePool must not be null");
        XmlSecurityPolicy policy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
        String sysId = (fallbackSystemId != null && !fallbackSystemId.isEmpty())
                ? fallbackSystemId : source.getSystemId();

        XMLStreamReader streamReader = source.getXMLStreamReader();
        if (streamReader != null) {
            XmlTreeLoader loader = new XmlTreeLoader(pool, policy).setSharedOffheapArena(sharedOffheapArena);
            return allowAdaptive
                    ? loader.loadNodeStore(streamReader, filter, sysId)
                    : loader.load(streamReader, filter, sysId);
        }
        XMLEventReader eventReader = source.getXMLEventReader();
        if (eventReader != null) {
            NodeStoreBuilder builder = selectEventBuilder(pool, allowAdaptive);
            return loadEventReader(eventReader, filter, policy, sysId, builder, sharedOffheapArena);
        }
        throw new IllegalArgumentException("StAXSource has neither an XMLStreamReader nor an XMLEventReader");
    }

    private static NodeStoreBuilder selectEventBuilder(NamePool namePool, boolean allowAdaptive) {
        if (!allowAdaptive) {
            return new FlatNodeStoreBuilder(namePool);
        }
        long threshold = XmlTreeLoader.DEFAULT_OFFHEAP_THRESHOLD_BYTES;
        if (threshold == 0L) {
            return new MemorySegmentNodeStoreBuilder(namePool);
        }
        return threshold > 0L
                ? new AdaptiveNodeStoreBuilder(namePool, threshold)
                : new FlatNodeStoreBuilder(namePool);
    }

    private static NodeStore loadEventReader(
            XMLEventReader reader, WhitespaceFilter filter, XmlSecurityPolicy policy,
            String systemId, NodeStoreBuilder builder, boolean sharedOffheapArena) throws XMLStreamException {
        try (builder) {
            if (systemId != null && !systemId.isEmpty()) {
                builder.setDocumentUri(systemId);
                builder.setBaseUri(systemId);
            }
            builder.startDocument();
            XMLEvent first = reader.peek();
            boolean startedAtElement = first != null && first.isStartElement();
            boolean documentEnded = false;
            byte[] contextStack = new byte[16];
            int contextDepth = 0;
            StringBuilder textBuffer = null;
            boolean hasRegularText = false;
            boolean hasCdata = false;

            while (reader.hasNext()) {
                XMLEvent event = reader.nextEvent();
                switch (event.getEventType()) {
                    case XMLStreamConstants.START_ELEMENT -> {
                        flushText(builder, textBuffer, contextStack, contextDepth, hasCdata && !hasRegularText);
                        hasRegularText = false;
                        hasCdata = false;
                        StartElement se = event.asStartElement();
                        QName qn = se.getName();
                        String prefix = nonNull(qn.getPrefix());
                        String uri = nonNull(qn.getNamespaceURI());
                        String local = nonNull(qn.getLocalPart());
                        boolean parentPreserve = contextDepth > 0 && (contextStack[contextDepth - 1] & CTX_PRESERVE_SPACE) != 0;
                        boolean preserve = resolveXmlSpace(se, parentPreserve);
                        boolean strip = !preserve && filter != null && filter.shouldStrip(uri, local);
                        if (contextDepth == contextStack.length) {
                            contextStack = Arrays.copyOf(contextStack, contextStack.length * 2);
                        }
                        contextStack[contextDepth++] = (byte) ((preserve ? CTX_PRESERVE_SPACE : 0) | (strip ? CTX_STRIP_CHILDREN : 0));
                        addStartElement(se, prefix, uri, local, startedAtElement && contextDepth == 1, builder);
                    }
                    case XMLStreamConstants.END_ELEMENT -> {
                        flushText(builder, textBuffer, contextStack, contextDepth, hasCdata && !hasRegularText);
                        hasRegularText = false;
                        hasCdata = false;
                        if (contextDepth > 0) contextDepth--;
                        builder.endElement();
                        if (startedAtElement && contextDepth == 0) {
                            builder.endDocument();
                            documentEnded = true;
                            return builder.buildNodeStore(sharedOffheapArena);
                        }
                    }
                    case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE, XMLStreamConstants.CDATA -> {
                        Characters chars = event.asCharacters();
                        String data = chars.getData();
                        if (data != null && !data.isEmpty()) {
                            boolean isCdata = chars.isCData() || event.getEventType() == XMLStreamConstants.CDATA;
                            boolean strip = contextDepth > 0 && (contextStack[contextDepth - 1] & CTX_STRIP_CHILDREN) != 0;
                            if (!strip) {
                                builder.addText(data, -1, -1, isCdata);
                            } else {
                                if (isCdata) hasCdata = true; else hasRegularText = true;
                                if (textBuffer == null) textBuffer = new StringBuilder(Math.max(64, data.length()));
                                textBuffer.append(data);
                            }
                        }
                    }
                    case XMLStreamConstants.COMMENT -> {
                        flushText(builder, textBuffer, contextStack, contextDepth, hasCdata && !hasRegularText);
                        hasRegularText = false;
                        hasCdata = false;
                        builder.addComment(nonNull(((Comment) event).getText()), -1, -1);
                    }
                    case XMLStreamConstants.PROCESSING_INSTRUCTION -> {
                        flushText(builder, textBuffer, contextStack, contextDepth, hasCdata && !hasRegularText);
                        hasRegularText = false;
                        hasCdata = false;
                        ProcessingInstruction pi = (ProcessingInstruction) event;
                        builder.addProcessingInstruction(nonNull(pi.getTarget()), nonNull(pi.getData()), -1, -1);
                    }
                    case XMLStreamConstants.ENTITY_REFERENCE -> {
                        if (!policy.allowsAnyExternalDtd()) {
                            throw new XMLStreamException("External entity reference '&"
                                    + ((EntityReference) event).getName() + ";' is disallowed by XmlSecurityPolicy");
                        }
                    }
                    case XMLStreamConstants.END_DOCUMENT -> {
                        flushText(builder, textBuffer, contextStack, contextDepth, hasCdata && !hasRegularText);
                        builder.endDocument();
                        documentEnded = true;
                        return builder.buildNodeStore(sharedOffheapArena);
                    }
                    default -> { /* ignore START_DOCUMENT / DTD / notation / entity declarations */ }
                }
            }
            if (!documentEnded) {
                flushText(builder, textBuffer, contextStack, contextDepth, hasCdata && !hasRegularText);
                builder.endDocument();
            }
            return builder.buildNodeStore(sharedOffheapArena);
        }
    }

    private static void addStartElement(
            StartElement se, String prefix, String uri, String local, boolean fragmentRoot, NodeStoreBuilder builder) {
        Location loc = se.getLocation();
        int line = loc != null ? loc.getLineNumber() : -1;
        int col = loc != null ? loc.getColumnNumber() : -1;
        int elemId = builder.startElement(prefix, uri, local, line, col);
        Set<String> declared = fragmentRoot ? new HashSet<>() : null;
        Iterator<Namespace> nsIt = se.getNamespaces();
        while (nsIt.hasNext()) {
            Namespace ns = nsIt.next();
            String np = nonNull(ns.getPrefix());
            builder.addNamespaceDeclaration(elemId, np, nonNull(ns.getNamespaceURI()));
            if (declared != null) declared.add(np);
        }
        if (fragmentRoot && !uri.isEmpty() && !declared.contains(prefix)) {
            builder.addNamespaceDeclaration(elemId, prefix, uri);
            declared.add(prefix);
        }
        Iterator<Attribute> attrIt = se.getAttributes();
        while (attrIt.hasNext()) {
            Attribute attr = attrIt.next();
            QName aqn = attr.getName();
            String ap = nonNull(aqn.getPrefix());
            String au = nonNull(aqn.getNamespaceURI());
            builder.addAttribute(ap, au, nonNull(aqn.getLocalPart()), nonNull(attr.getValue()), line, col);
            if (fragmentRoot && !au.isEmpty() && !ap.isEmpty() && !"xml".equals(ap) && !declared.contains(ap)) {
                builder.addNamespaceDeclaration(elemId, ap, au);
                declared.add(ap);
            }
        }
    }

    private static boolean resolveXmlSpace(StartElement se, boolean parentPreserve) {
        Attribute xmlSpace = se.getAttributeByName(XML_SPACE_QNAME);
        if (xmlSpace != null) {
            if ("preserve".equals(xmlSpace.getValue())) return true;
            if ("default".equals(xmlSpace.getValue())) return false;
        }
        return parentPreserve;
    }

    private static void flushText(
            NodeStoreBuilder builder, StringBuilder textBuffer, byte[] contextStack, int contextDepth, boolean isCdata) {
        if (textBuffer != null && !textBuffer.isEmpty()) {
            boolean strip = contextDepth > 0 && (contextStack[contextDepth - 1] & CTX_STRIP_CHILDREN) != 0;
            if (!strip || !isAllWhitespace(textBuffer)) {
                builder.addText(textBuffer, -1, -1, isCdata);
            }
            textBuffer.setLength(0);
        }
    }

    private static boolean isAllWhitespace(CharSequence cs) {
        for (int i = 0; i < cs.length(); i++) {
            char c = cs.charAt(i);
            if (c != ' ' && c != '\t' && c != '\r' && c != '\n') return false;
        }
        return true;
    }

    private static String nonNull(String s) {
        return s != null ? s : "";
    }
}
