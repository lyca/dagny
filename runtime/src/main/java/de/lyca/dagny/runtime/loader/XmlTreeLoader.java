// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.loader;

import com.ctc.wstx.api.WstxInputProperties;
import com.ctc.wstx.exc.WstxLazyException;
import com.ctc.wstx.stax.WstxInputFactory;
import de.lyca.dagny.runtime.nodestore.AdaptiveNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStoreBuilder;
import org.codehaus.stax2.XMLInputFactory2;
import org.codehaus.stax2.XMLStreamReader2;

import javax.xml.stream.Location;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * High-performance streaming loader that parses XML documents using Woodstox StAX2
 * and constructs an immutable {@link FlatNodeStore} or {@code MemorySegmentNodeStore} in document order.
 */
public final class XmlTreeLoader {

    private final XMLInputFactory2 inputFactory;
    private final NamePool namePool;
    private final XmlSecurityPolicy securityPolicy;
    private boolean trackSourceLocations;
    public static final long DEFAULT_OFFHEAP_THRESHOLD_BYTES = Long.getLong(
            "dagny.nodestore.offheap.thresholdBytes", 10L * 1024 * 1024);

    private boolean stripCommentsAndPis;
    private long offheapThresholdBytes = Long.getLong("dagny.nodestore.offheap.thresholdBytes", DEFAULT_OFFHEAP_THRESHOLD_BYTES);
    private boolean sharedOffheapArena;

    private static class ElementContext {
        final boolean preserveSpace;
        final boolean stripChildren;

        ElementContext(boolean preserveSpace, boolean stripChildren) {
            this.preserveSpace = preserveSpace;
            this.stripChildren = stripChildren;
        }
    }

    public XmlTreeLoader() {
        this(NamePool.getDefault(), false, XmlSecurityPolicy.DEFAULT);
    }

    public XmlTreeLoader(NamePool namePool) {
        this(namePool, false, XmlSecurityPolicy.DEFAULT);
    }

    public XmlTreeLoader(boolean trackSourceLocations) {
        this(NamePool.getDefault(), trackSourceLocations, XmlSecurityPolicy.DEFAULT);
    }

    public XmlTreeLoader(XmlSecurityPolicy securityPolicy) {
        this(NamePool.getDefault(), false, securityPolicy);
    }

    public XmlTreeLoader(NamePool namePool, XmlSecurityPolicy securityPolicy) {
        this(namePool, false, securityPolicy);
    }

    public XmlTreeLoader(NamePool namePool, boolean trackSourceLocations) {
        this(namePool, trackSourceLocations, XmlSecurityPolicy.DEFAULT);
    }

    public XmlTreeLoader(NamePool namePool, boolean trackSourceLocations, XmlSecurityPolicy securityPolicy) {
        this.namePool = Objects.requireNonNull(namePool);
        this.securityPolicy = Objects.requireNonNull(securityPolicy, "securityPolicy must not be null");
        this.inputFactory = createFactory(this.securityPolicy);
        this.trackSourceLocations = trackSourceLocations;
    }

    public XmlSecurityPolicy getSecurityPolicy() {
        return securityPolicy;
    }

    public boolean isTrackSourceLocations() {
        return trackSourceLocations;
    }

    public XmlTreeLoader setTrackSourceLocations(boolean trackSourceLocations) {
        this.trackSourceLocations = trackSourceLocations;
        return this;
    }

    public boolean isStripCommentsAndPis() {
        return stripCommentsAndPis;
    }

    public XmlTreeLoader setStripCommentsAndPis(boolean stripCommentsAndPis) {
        this.stripCommentsAndPis = stripCommentsAndPis;
        return this;
    }

    public long getOffheapThresholdBytes() {
        return offheapThresholdBytes;
    }

    public XmlTreeLoader setOffheapThresholdBytes(long offheapThresholdBytes) {
        this.offheapThresholdBytes = offheapThresholdBytes;
        return this;
    }

    public boolean isSharedOffheapArena() {
        return sharedOffheapArena;
    }

    public XmlTreeLoader setSharedOffheapArena(boolean sharedOffheapArena) {
        this.sharedOffheapArena = sharedOffheapArena;
        return this;
    }

    private NodeStoreBuilder selectBuilder(long estimatedBytes) {
        if (offheapThresholdBytes >= 0 && estimatedBytes >= offheapThresholdBytes) {
            return new MemorySegmentNodeStoreBuilder(namePool);
        }
        return new FlatNodeStoreBuilder(namePool);
    }

    private NodeStoreBuilder selectStreamBuilder() {
        if (offheapThresholdBytes == 0L) {
            return new MemorySegmentNodeStoreBuilder(namePool);
        }
        if (offheapThresholdBytes > 0L) {
            return new AdaptiveNodeStoreBuilder(namePool, offheapThresholdBytes);
        }
        return new FlatNodeStoreBuilder(namePool);
    }

    private static XMLInputFactory2 createFactory(XmlSecurityPolicy policy) {
        WstxInputFactory factory = new WstxInputFactory();
        factory.setProperty(XMLInputFactory2.IS_SUPPORTING_EXTERNAL_ENTITIES, policy.allowsAnyExternalDtd());
        factory.setProperty(XMLInputFactory2.SUPPORT_DTD, Boolean.TRUE);
        factory.setXMLResolver(DtdMetadata.createDtdResolver(policy));
        // Optimize for speed and direct buffer access
        factory.setProperty(XMLInputFactory2.P_INTERN_NAMES, Boolean.TRUE);
        factory.setProperty(XMLInputFactory2.P_INTERN_NS_URIS, Boolean.TRUE);
        factory.setProperty(WstxInputProperties.P_MAX_ENTITY_COUNT, policy.maxEntityCount());
        factory.setProperty(WstxInputProperties.P_MAX_ENTITY_DEPTH, policy.maxEntityDepth());
        factory.setProperty(WstxInputProperties.P_MAX_ATTRIBUTE_SIZE, policy.maxAttributeSize());
        return factory;
    }

    public FlatNodeStore load(Reader reader) throws XMLStreamException {
        return load(reader, null);
    }

    public FlatNodeStore load(Reader reader, WhitespaceFilter filter) throws XMLStreamException {
        return load(reader, filter, null);
    }

    public FlatNodeStore load(Reader reader, WhitespaceFilter filter, String systemId) throws XMLStreamException {
        return load(reader, filter, systemId, systemId);
    }

    public FlatNodeStore load(Reader reader, WhitespaceFilter filter, String documentUri, String baseUri) throws XMLStreamException {
        XMLStreamReader2 sr = baseUri != null
                ? (XMLStreamReader2) inputFactory.createXMLStreamReader(baseUri, reader)
                : (XMLStreamReader2) inputFactory.createXMLStreamReader(reader);
        return load(sr, filter, documentUri, baseUri);
    }

    public FlatNodeStore load(InputStream inputStream) throws XMLStreamException {
        return load(inputStream, null);
    }

    public FlatNodeStore load(InputStream inputStream, WhitespaceFilter filter) throws XMLStreamException {
        return load(inputStream, filter, null);
    }

    public FlatNodeStore load(InputStream inputStream, WhitespaceFilter filter, String systemId) throws XMLStreamException {
        XMLStreamReader2 sr = systemId != null
                ? (XMLStreamReader2) inputFactory.createXMLStreamReader(systemId, inputStream)
                : (XMLStreamReader2) inputFactory.createXMLStreamReader(inputStream);
        return load(sr, filter, systemId);
    }

    public FlatNodeStore load(Path path) throws IOException, XMLStreamException {
        return load(path, null);
    }

    public FlatNodeStore load(Path path, WhitespaceFilter filter) throws IOException, XMLStreamException {
        return load(path, filter, null);
    }

    public FlatNodeStore load(Path path, WhitespaceFilter filter, String documentUri) throws IOException, XMLStreamException {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(path))) {
            String fileUri = path.toUri().toASCIIString();
            XMLStreamReader2 sr = (XMLStreamReader2) inputFactory.createXMLStreamReader(fileUri, in);
            String effUri = (documentUri != null && !documentUri.isEmpty()) ? documentUri : fileUri;
            return load(sr, filter, effUri, effUri, fileUri);
        }
    }

    public FlatNodeStore load(XMLStreamReader reader) throws XMLStreamException {
        return load(reader, null);
    }

    public FlatNodeStore load(XMLStreamReader reader, WhitespaceFilter filter) throws XMLStreamException {
        return load(reader, filter, null);
    }

    public FlatNodeStore load(XMLStreamReader reader, WhitespaceFilter filter, String systemId) throws XMLStreamException {
        return load(reader, filter, systemId, systemId);
    }

    public FlatNodeStore load(XMLStreamReader reader, WhitespaceFilter filter, String documentUri, String baseUri) throws XMLStreamException {
        return load(reader, filter, documentUri, baseUri, baseUri != null ? baseUri : documentUri);
    }

    public NodeStore loadNodeStore(Reader reader, WhitespaceFilter filter, String systemId) throws XMLStreamException {
        XMLStreamReader2 sr = systemId != null
                ? (XMLStreamReader2) inputFactory.createXMLStreamReader(systemId, reader)
                : (XMLStreamReader2) inputFactory.createXMLStreamReader(reader);
        return loadWithBuilder(sr, filter, systemId, systemId, systemId, selectStreamBuilder());
    }

    public NodeStore loadNodeStore(InputStream inputStream, WhitespaceFilter filter, String systemId) throws XMLStreamException {
        XMLStreamReader2 sr = systemId != null
                ? (XMLStreamReader2) inputFactory.createXMLStreamReader(systemId, inputStream)
                : (XMLStreamReader2) inputFactory.createXMLStreamReader(inputStream);
        return loadWithBuilder(sr, filter, systemId, systemId, systemId, selectStreamBuilder());
    }

    public NodeStore loadNodeStore(Path path, WhitespaceFilter filter) throws IOException, XMLStreamException {
        return loadNodeStore(path, filter, null);
    }

    public NodeStore loadNodeStore(Path path, WhitespaceFilter filter, String documentUri) throws IOException, XMLStreamException {
        long size = Files.size(path);
        try (InputStream in = new BufferedInputStream(Files.newInputStream(path))) {
            String fileUri = path.toUri().toASCIIString();
            XMLStreamReader2 sr = (XMLStreamReader2) inputFactory.createXMLStreamReader(fileUri, in);
            String effUri = (documentUri != null && !documentUri.isEmpty()) ? documentUri : fileUri;
            return loadWithBuilder(sr, filter, effUri, effUri, fileUri, selectBuilder(size));
        }
    }

    public FlatNodeStore load(XMLStreamReader reader, WhitespaceFilter filter, String documentUri, String baseUri, String parserSystemId) throws XMLStreamException {
        return (FlatNodeStore) loadWithBuilder(reader, filter, documentUri, baseUri, parserSystemId, new FlatNodeStoreBuilder(namePool));
    }

    private NodeStore loadWithBuilder(XMLStreamReader reader, WhitespaceFilter filter, String documentUri, String baseUri, String parserSystemId, NodeStoreBuilder builder) throws XMLStreamException {
        try (builder) {
            if (trackSourceLocations) {
                builder.trackSourceLocations(true);
            }
            if (documentUri != null) {
                builder.setDocumentUri(documentUri);
            }
            if (baseUri != null) {
                builder.setBaseUri(baseUri);
            }
            builder.startDocument();

            ArrayDeque<ElementContext> elementStack = new ArrayDeque<>();
            StringBuilder textBuffer = new StringBuilder();
            int textLine = -1;
            int textCol = -1;
            boolean hasRegularText = false;
            boolean hasCdata = false;
            String rootNormSysId = normalizeFileUri(parserSystemId != null ? parserSystemId : (baseUri != null ? baseUri : documentUri));
            Map<Integer, String> entityBaseUris = null;
            DtdMetadata dtdMetadata = null;

            try {
                while (reader.hasNext()) {
                    int eventType = reader.next();
                    switch (eventType) {
                        case XMLStreamConstants.START_ELEMENT -> {
                            flushText(builder, textBuffer, elementStack, textLine, textCol, hasCdata && !hasRegularText);
                            textLine = -1;
                            textCol = -1;
                            hasRegularText = false;
                            hasCdata = false;

                            int elemLine = -1;
                            int elemCol = -1;
                            Location loc = reader.getLocation();
                            String elemSysId = loc != null ? loc.getSystemId() : null;
                            if (trackSourceLocations && loc != null) {
                                elemLine = loc.getLineNumber();
                                elemCol = loc.getColumnNumber();
                            }

                            String prefix = reader.getPrefix();
                            String uri = reader.getNamespaceURI();
                            String localName = reader.getLocalName();

                            boolean parentPreserve = !elementStack.isEmpty() && elementStack.peek().preserveSpace;
                            boolean preserve = parentPreserve;
                            int attrCount = reader.getAttributeCount();
                            for (int i = 0; i < attrCount; i++) {
                                String aPrefix = reader.getAttributePrefix(i);
                                String aLocalName = reader.getAttributeLocalName(i);
                                if ("xml".equals(aPrefix) && "space".equals(aLocalName)) {
                                    String val = reader.getAttributeValue(i);
                                    if ("preserve".equals(val)) {
                                        preserve = true;
                                    } else if ("default".equals(val)) {
                                        preserve = false;
                                    }
                                }
                            }

                            String rawQName = (prefix != null && !prefix.isEmpty()) ? prefix + ":" + localName : localName;
                            boolean dtdStrip = !preserve && dtdMetadata != null && dtdMetadata.isElementOnly(rawQName);
                            boolean strip = (!preserve && filter != null && filter.shouldStrip(uri != null ? uri : "", localName)) || dtdStrip;
                            elementStack.push(new ElementContext(preserve, strip));

                            int elemId = builder.startElement(prefix, uri, localName, elemLine, elemCol);
                            if (elemSysId != null && !elemSysId.isEmpty()) {
                                String norm = normalizeFileUri(elemSysId);
                                if (rootNormSysId == null) {
                                    rootNormSysId = norm;
                                } else if (!norm.equals(rootNormSysId)) {
                                    if (entityBaseUris == null) {
                                        entityBaseUris = new HashMap<>();
                                    }
                                    entityBaseUris.put(elemId, elemSysId);
                                }
                            }
                            int nsCount = reader.getNamespaceCount();
                            if (nsCount > 0) {
                                for (int i = 0; i < nsCount; i++) {
                                    String p = reader.getNamespacePrefix(i);
                                    String u = reader.getNamespaceURI(i);
                                    int pCode = namePool.allocatePrefixCode(p != null ? p : "");
                                    int uCode = namePool.allocateUriCode(u != null ? u : "");
                                    builder.addNamespaceDeclaration(elemId, pCode, uCode);
                                }
                            }

                            for (int i = 0; i < attrCount; i++) {
                                String aPrefix = reader.getAttributePrefix(i);
                                String aUri = reader.getAttributeNamespace(i);
                                String aLocalName = reader.getAttributeLocalName(i);
                                String aValue = reader.getAttributeValue(i);
                                int attrId = builder.addAttribute(aPrefix, aUri, aLocalName, aValue, elemLine, elemCol);
                                String aType = reader.getAttributeType(i);
                                dtdMetadata = DtdMetadata.recordAttrType(dtdMetadata, attrId, aType);
                            }
                        }
                        case XMLStreamConstants.END_ELEMENT -> {
                            flushText(builder, textBuffer, elementStack, textLine, textCol, hasCdata && !hasRegularText);
                            textLine = -1;
                            textCol = -1;
                            hasRegularText = false;
                            hasCdata = false;
                            if (!elementStack.isEmpty()) {
                                elementStack.pop();
                            }
                            builder.endElement();
                        }
                        case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE -> {
                            char[] textChars = reader.getTextCharacters();
                            int start = reader.getTextStart();
                            int length = reader.getTextLength();
                            if (length > 0) {
                                hasRegularText = true;
                                if (trackSourceLocations && textBuffer.isEmpty()) {
                                    Location loc = reader.getLocation();
                                    if (loc != null) {
                                        textLine = loc.getLineNumber();
                                        textCol = loc.getColumnNumber();
                                    }
                                }
                                textBuffer.append(textChars, start, length);
                            }
                        }
                        case XMLStreamConstants.CDATA -> {
                            char[] textChars = reader.getTextCharacters();
                            int start = reader.getTextStart();
                            int length = reader.getTextLength();
                            if (length > 0) {
                                hasCdata = true;
                                if (trackSourceLocations && textBuffer.isEmpty()) {
                                    Location loc = reader.getLocation();
                                    if (loc != null) {
                                        textLine = loc.getLineNumber();
                                        textCol = loc.getColumnNumber();
                                    }
                                }
                                textBuffer.append(textChars, start, length);
                            }
                        }
                        case XMLStreamConstants.COMMENT -> {
                            if (stripCommentsAndPis) {
                                break;
                            }
                            flushText(builder, textBuffer, elementStack, textLine, textCol, hasCdata && !hasRegularText);
                            textLine = -1;
                            textCol = -1;
                            hasRegularText = false;
                            hasCdata = false;
                            int cLine = -1;
                            int cCol = -1;
                            if (trackSourceLocations) {
                                Location loc = reader.getLocation();
                                if (loc != null) {
                                    cLine = loc.getLineNumber();
                                    cCol = loc.getColumnNumber();
                                }
                            }
                            String comment = reader.getText();
                            builder.addComment(comment, cLine, cCol);
                        }
                        case XMLStreamConstants.PROCESSING_INSTRUCTION -> {
                            if (stripCommentsAndPis) {
                                break;
                            }
                            flushText(builder, textBuffer, elementStack, textLine, textCol, hasCdata && !hasRegularText);
                            textLine = -1;
                            textCol = -1;
                            hasRegularText = false;
                            hasCdata = false;
                            int piLine = -1;
                            int piCol = -1;
                            Location piLoc = reader.getLocation();
                            String piSysId = piLoc != null ? piLoc.getSystemId() : null;
                            if (trackSourceLocations) {
                                if (piLoc != null) {
                                    piLine = piLoc.getLineNumber();
                                    piCol = piLoc.getColumnNumber();
                                }
                            }
                            String target = reader.getPITarget();
                            String data = reader.getPIData();
                            int piId = builder.addProcessingInstruction(target, data, piLine, piCol);
                            if (piSysId != null && !piSysId.isEmpty() && rootNormSysId != null) {
                                String norm = normalizeFileUri(piSysId);
                                if (!norm.equals(rootNormSysId)) {
                                    if (entityBaseUris == null) entityBaseUris = new HashMap<>();
                                    entityBaseUris.put(piId, piSysId);
                                }
                            }
                        }
                        case XMLStreamConstants.END_DOCUMENT -> {
                            flushText(builder, textBuffer, elementStack, textLine, textCol, hasCdata && !hasRegularText);
                            textLine = -1;
                            textCol = -1;
                            hasRegularText = false;
                            hasCdata = false;
                            builder.endDocument();
                        }
                        case XMLStreamConstants.DTD -> {
                            DtdMetadata parsed = DtdMetadata.fromWoodstoxDtd(reader, baseUri != null ? baseUri : documentUri);
                            if (dtdMetadata == null) {
                                dtdMetadata = parsed != null ? parsed : new DtdMetadata();
                            }
                        }
                        case XMLStreamConstants.ENTITY_REFERENCE -> {
                            if (!securityPolicy.allowsAnyExternalDtd()) {
                                throw new XMLStreamException(
                                        "External entity reference '&" + reader.getLocalName()
                                                + ";' is disallowed by XmlSecurityPolicy");
                            }
                        }
                        default -> {
                            // Ignore remaining prolog/misc events
                        }
                    }
                }
            } catch (WstxLazyException e) {
                if (e.getCause() instanceof XMLStreamException xse) {
                    throw xse;
                }
                throw new XMLStreamException(e.getMessage(), e);
            } finally {
                try {
                    reader.close();
                } catch (XMLStreamException ignored) {
                }
            }

            if (entityBaseUris != null) {
                builder.setEntityBaseUris(entityBaseUris);
            }
            if (dtdMetadata != null) {
                builder.setDtdMetadata(dtdMetadata);
            }
            return builder.buildNodeStore(sharedOffheapArena);
        }
    }

    private static String normalizeFileUri(String sysId) {
        if (sysId == null) return null;
        return sysId.startsWith("file:///") ? "file:/" + sysId.substring(8) : sysId;
    }

    private static void flushText(NodeStoreBuilder builder, StringBuilder textBuffer,
                                  ArrayDeque<ElementContext> elementStack, int textLine, int textCol, boolean isCdata) {
        if (!textBuffer.isEmpty()) {
            boolean stripChildren = !elementStack.isEmpty() && elementStack.peek().stripChildren;
            if (!stripChildren || !isAllWhitespace(textBuffer)) {
                builder.addText(textBuffer.toString(), textLine, textCol, isCdata);
            }
            textBuffer.setLength(0);
        }
    }

    private static boolean isAllWhitespace(CharSequence cs) {
        int len = cs.length();
        for (int i = 0; i < len; i++) {
            char c = cs.charAt(i);
            if (c != ' ' && c != '\t' && c != '\r' && c != '\n') {
                return false;
            }
        }
        return true;
    }
}
