// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.loader;

import com.ctc.wstx.exc.WstxLazyException;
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
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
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

    private static final byte CTX_PRESERVE_SPACE = 1;
    private static final byte CTX_STRIP_CHILDREN = 2;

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
        this.inputFactory = WoodstoxFactoryCache.forTree(this.securityPolicy);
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

    private FlatNodeStoreBuilder newFlatBuilder(long estimatedBytes) {
        if (estimatedBytes <= 0L) {
            return new FlatNodeStoreBuilder(namePool);
        }
        int initNodes = (int) Math.min(1_048_576L, Math.max(64L, estimatedBytes / 16L));
        int initChars = (int) Math.min(16_777_216L, Math.max(256L, (estimatedBytes * 2L) / 3L));
        return new FlatNodeStoreBuilder(namePool, initNodes, initChars);
    }

    private NodeStoreBuilder selectBuilder(long estimatedBytes) {
        if (offheapThresholdBytes >= 0 && estimatedBytes >= offheapThresholdBytes) {
            return new MemorySegmentNodeStoreBuilder(namePool);
        }
        return newFlatBuilder(estimatedBytes);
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
        return (FlatNodeStore) loadWithBuilder(
                sr, filter, documentUri, baseUri, baseUri != null ? baseUri : documentUri,
                new FlatNodeStoreBuilder(namePool), true);
    }

    public FlatNodeStore load(InputStream inputStream) throws XMLStreamException {
        return load(inputStream, null);
    }

    public FlatNodeStore load(InputStream inputStream, WhitespaceFilter filter) throws XMLStreamException {
        return load(inputStream, filter, null);
    }

    public FlatNodeStore load(InputStream inputStream, WhitespaceFilter filter, String systemId) throws XMLStreamException {
        long estimatedBytes = (inputStream instanceof ByteArrayInputStream bais) ? bais.available() : -1L;
        XMLStreamReader2 sr = systemId != null
                ? (XMLStreamReader2) inputFactory.createXMLStreamReader(systemId, inputStream)
                : (XMLStreamReader2) inputFactory.createXMLStreamReader(inputStream);
        return (FlatNodeStore) loadWithBuilder(sr, filter, systemId, systemId, systemId, newFlatBuilder(estimatedBytes), true);
    }

    public FlatNodeStore load(Path path) throws IOException, XMLStreamException {
        return load(path, null);
    }

    public FlatNodeStore load(Path path, WhitespaceFilter filter) throws IOException, XMLStreamException {
        return load(path, filter, null);
    }

    public FlatNodeStore load(Path path, WhitespaceFilter filter, String documentUri) throws IOException, XMLStreamException {
        long size = Files.size(path);
        try (InputStream in = new BufferedInputStream(Files.newInputStream(path))) {
            String fileUri = path.toUri().toASCIIString();
            XMLStreamReader2 sr = (XMLStreamReader2) inputFactory.createXMLStreamReader(fileUri, in);
            String effUri = (documentUri != null && !documentUri.isEmpty()) ? documentUri : fileUri;
            return (FlatNodeStore) loadWithBuilder(sr, filter, effUri, effUri, fileUri, newFlatBuilder(size), true);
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
        return loadWithBuilder(sr, filter, systemId, systemId, systemId, selectStreamBuilder(), true);
    }

    public NodeStore loadNodeStore(InputStream inputStream, WhitespaceFilter filter, String systemId) throws XMLStreamException {
        XMLStreamReader2 sr = systemId != null
                ? (XMLStreamReader2) inputFactory.createXMLStreamReader(systemId, inputStream)
                : (XMLStreamReader2) inputFactory.createXMLStreamReader(inputStream);
        return loadWithBuilder(sr, filter, systemId, systemId, systemId, selectStreamBuilder(), true);
    }

    public NodeStore loadNodeStore(XMLStreamReader reader, WhitespaceFilter filter, String systemId) throws XMLStreamException {
        return loadWithBuilder(reader, filter, systemId, systemId, systemId, selectStreamBuilder(), false);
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
            return loadWithBuilder(sr, filter, effUri, effUri, fileUri, selectBuilder(size), true);
        }
    }

    public FlatNodeStore load(XMLStreamReader reader, WhitespaceFilter filter, String documentUri, String baseUri, String parserSystemId) throws XMLStreamException {
        return (FlatNodeStore) loadWithBuilder(reader, filter, documentUri, baseUri, parserSystemId, new FlatNodeStoreBuilder(namePool), false);
    }

    private NodeStore loadWithBuilder(
            XMLStreamReader reader,
            WhitespaceFilter filter,
            String documentUri,
            String baseUri,
            String parserSystemId,
            NodeStoreBuilder builder,
            boolean closeReader) throws XMLStreamException {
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

            byte[] contextStack = new byte[16];
            int contextDepth = 0;
            StringBuilder textBuffer = null;
            int textLine = -1;
            int textCol = -1;
            boolean hasRegularText = false;
            boolean hasCdata = false;
            boolean inDirectText = false;
            String rootNormSysId = null;
            boolean rootNormSysIdInit = false;
            Map<Integer, String> entityBaseUris = null;
            DtdMetadata dtdMetadata = null;
            boolean hasDtd = false;

            boolean startedAtElement = reader.getEventType() == XMLStreamConstants.START_ELEMENT;
            boolean useCurrentEvent = startedAtElement;
            boolean documentEnded = false;
            boolean done = false;
            try {
                while (!done && (useCurrentEvent || reader.hasNext())) {
                    int eventType = useCurrentEvent ? reader.getEventType() : reader.next();
                    useCurrentEvent = false;
                    switch (eventType) {
                        case XMLStreamConstants.START_ELEMENT -> {
                            flushText(builder, textBuffer, contextStack, contextDepth, textLine, textCol, hasCdata && !hasRegularText);
                            textLine = -1;
                            textCol = -1;
                            hasRegularText = false;
                            hasCdata = false;
                            inDirectText = false;

                            int elemLine = -1;
                            int elemCol = -1;
                            String elemSysId = null;
                            if (trackSourceLocations || hasDtd) {
                                Location loc = reader.getLocation();
                                if (loc != null) {
                                    elemSysId = loc.getSystemId();
                                    if (trackSourceLocations) {
                                        elemLine = loc.getLineNumber();
                                        elemCol = loc.getColumnNumber();
                                    }
                                }
                            }

                            String prefix = reader.getPrefix();
                            String uri = reader.getNamespaceURI();
                            String localName = reader.getLocalName();

                            boolean parentPreserve = contextDepth > 0 && (contextStack[contextDepth - 1] & CTX_PRESERVE_SPACE) != 0;
                            boolean preserve = parentPreserve;
                            int attrCount = reader.getAttributeCount();
                            for (int i = 0; i < attrCount; i++) {
                                if ("xml".equals(reader.getAttributePrefix(i))
                                        && "space".equals(reader.getAttributeLocalName(i))) {
                                    String val = reader.getAttributeValue(i);
                                    if ("preserve".equals(val)) {
                                        preserve = true;
                                    } else if ("default".equals(val)) {
                                        preserve = false;
                                    }
                                }
                            }

                            boolean dtdStrip = false;
                            if (!preserve && dtdMetadata != null && dtdMetadata.hasElementOnlyNames()) {
                                String rawQName = (prefix != null && !prefix.isEmpty())
                                        ? prefix + ":" + localName
                                        : localName;
                                dtdStrip = dtdMetadata.isElementOnly(rawQName);
                            }
                            boolean strip = (!preserve && filter != null
                                    && filter.shouldStrip(uri != null ? uri : "", localName)) || dtdStrip;
                            if (contextDepth == contextStack.length) {
                                contextStack = Arrays.copyOf(contextStack, contextStack.length * 2);
                            }
                            contextStack[contextDepth++] = (byte) ((preserve ? CTX_PRESERVE_SPACE : 0)
                                    | (strip ? CTX_STRIP_CHILDREN : 0));

                            int elemId = builder.startElement(prefix, uri, localName, elemLine, elemCol);
                            if (elemSysId != null && !elemSysId.isEmpty()) {
                                if (!rootNormSysIdInit) {
                                    rootNormSysId = normalizeFileUri(parserSystemId != null
                                            ? parserSystemId : (baseUri != null ? baseUri : documentUri));
                                    rootNormSysIdInit = true;
                                }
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
                            boolean elemNsDeclared = false;
                            if (nsCount > 0) {
                                for (int i = 0; i < nsCount; i++) {
                                    String p = reader.getNamespacePrefix(i);
                                    String u = reader.getNamespaceURI(i);
                                    String normP = p != null ? p : "";
                                    String normU = u != null ? u : "";
                                    if (startedAtElement && contextDepth == 1
                                            && normP.equals(prefix != null ? prefix : "")
                                            && normU.equals(uri != null ? uri : "")) {
                                        elemNsDeclared = true;
                                    }
                                    int pCode = namePool.allocatePrefixCode(normP);
                                    int uCode = namePool.allocateUriCode(normU);
                                    builder.addNamespaceDeclaration(elemId, pCode, uCode);
                                }
                            }
                            if (startedAtElement && contextDepth == 1 && uri != null && !uri.isEmpty() && !elemNsDeclared) {
                                int pCode = namePool.allocatePrefixCode(prefix != null ? prefix : "");
                                int uCode = namePool.allocateUriCode(uri);
                                builder.addNamespaceDeclaration(elemId, pCode, uCode);
                            }

                            for (int i = 0; i < attrCount; i++) {
                                String aPrefix = reader.getAttributePrefix(i);
                                String aUri = reader.getAttributeNamespace(i);
                                String aLocalName = reader.getAttributeLocalName(i);
                                String aValue = reader.getAttributeValue(i);
                                int attrId = builder.addAttribute(aPrefix, aUri, aLocalName, aValue, elemLine, elemCol);
                                if (startedAtElement && contextDepth == 1 && aUri != null && !aUri.isEmpty()
                                        && aPrefix != null && !aPrefix.isEmpty() && !"xml".equals(aPrefix)) {
                                    builder.addNamespaceDeclaration(elemId, aPrefix, aUri);
                                }
                                String aType = reader.getAttributeType(i);
                                dtdMetadata = DtdMetadata.recordAttrType(dtdMetadata, attrId, aType);
                            }
                        }
                        case XMLStreamConstants.END_ELEMENT -> {
                            flushText(builder, textBuffer, contextStack, contextDepth, textLine, textCol, hasCdata && !hasRegularText);
                            textLine = -1;
                            textCol = -1;
                            hasRegularText = false;
                            hasCdata = false;
                            inDirectText = false;
                            if (contextDepth > 0) {
                                contextDepth--;
                            }
                            builder.endElement();
                            if (startedAtElement && contextDepth == 0) {
                                done = true;
                            }
                        }
                        case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE -> {
                            char[] textChars = reader.getTextCharacters();
                            int start = reader.getTextStart();
                            int length = reader.getTextLength();
                            if (length > 0) {
                                boolean stripChildren = contextDepth > 0
                                        && (contextStack[contextDepth - 1] & CTX_STRIP_CHILDREN) != 0;
                                if (!stripChildren) {
                                    int line = -1;
                                    int col = -1;
                                    if (trackSourceLocations && !inDirectText) {
                                        Location loc = reader.getLocation();
                                        if (loc != null) {
                                            line = loc.getLineNumber();
                                            col = loc.getColumnNumber();
                                        }
                                    }
                                    builder.addText(textChars, start, length, line, col, false);
                                    inDirectText = true;
                                } else {
                                    hasRegularText = true;
                                    if (textBuffer == null) {
                                        textBuffer = new StringBuilder(Math.max(64, length));
                                    }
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
                        }
                        case XMLStreamConstants.CDATA -> {
                            char[] textChars = reader.getTextCharacters();
                            int start = reader.getTextStart();
                            int length = reader.getTextLength();
                            if (length > 0) {
                                boolean stripChildren = contextDepth > 0
                                        && (contextStack[contextDepth - 1] & CTX_STRIP_CHILDREN) != 0;
                                if (!stripChildren) {
                                    int line = -1;
                                    int col = -1;
                                    if (trackSourceLocations && !inDirectText) {
                                        Location loc = reader.getLocation();
                                        if (loc != null) {
                                            line = loc.getLineNumber();
                                            col = loc.getColumnNumber();
                                        }
                                    }
                                    builder.addText(textChars, start, length, line, col, true);
                                    inDirectText = true;
                                } else {
                                    hasCdata = true;
                                    if (textBuffer == null) {
                                        textBuffer = new StringBuilder(Math.max(64, length));
                                    }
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
                        }
                        case XMLStreamConstants.COMMENT -> {
                            if (stripCommentsAndPis) {
                                break;
                            }
                            flushText(builder, textBuffer, contextStack, contextDepth, textLine, textCol, hasCdata && !hasRegularText);
                            textLine = -1;
                            textCol = -1;
                            hasRegularText = false;
                            hasCdata = false;
                            inDirectText = false;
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
                            flushText(builder, textBuffer, contextStack, contextDepth, textLine, textCol, hasCdata && !hasRegularText);
                            textLine = -1;
                            textCol = -1;
                            hasRegularText = false;
                            hasCdata = false;
                            inDirectText = false;
                            int piLine = -1;
                            int piCol = -1;
                            String piSysId = null;
                            if (trackSourceLocations || hasDtd) {
                                Location piLoc = reader.getLocation();
                                if (piLoc != null) {
                                    piSysId = piLoc.getSystemId();
                                    if (trackSourceLocations) {
                                        piLine = piLoc.getLineNumber();
                                        piCol = piLoc.getColumnNumber();
                                    }
                                }
                            }
                            String target = reader.getPITarget();
                            String data = reader.getPIData();
                            int piId = builder.addProcessingInstruction(target, data, piLine, piCol);
                            if (piSysId != null && !piSysId.isEmpty()) {
                                if (!rootNormSysIdInit) {
                                    rootNormSysId = normalizeFileUri(parserSystemId != null
                                            ? parserSystemId : (baseUri != null ? baseUri : documentUri));
                                    rootNormSysIdInit = true;
                                }
                                if (rootNormSysId != null) {
                                    String norm = normalizeFileUri(piSysId);
                                    if (!norm.equals(rootNormSysId)) {
                                        if (entityBaseUris == null) entityBaseUris = new HashMap<>();
                                        entityBaseUris.put(piId, piSysId);
                                    }
                                }
                            }
                        }
                        case XMLStreamConstants.END_DOCUMENT -> {
                            flushText(builder, textBuffer, contextStack, contextDepth, textLine, textCol, hasCdata && !hasRegularText);
                            textLine = -1;
                            textCol = -1;
                            hasRegularText = false;
                            hasCdata = false;
                            inDirectText = false;
                            builder.endDocument();
                            documentEnded = true;
                            done = true;
                        }
                        case XMLStreamConstants.DTD -> {
                            hasDtd = true;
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
                if (!documentEnded) {
                    flushText(builder, textBuffer, contextStack, contextDepth, textLine, textCol, hasCdata && !hasRegularText);
                    builder.endDocument();
                }
            } catch (WstxLazyException e) {
                if (e.getCause() instanceof XMLStreamException xse) {
                    throw xse;
                }
                throw new XMLStreamException(e.getMessage(), e);
            } finally {
                if (closeReader) {
                    try {
                        reader.close();
                    } catch (XMLStreamException ignored) {
                    }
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
                                  byte[] contextStack, int contextDepth, int textLine, int textCol, boolean isCdata) {
        if (textBuffer != null && !textBuffer.isEmpty()) {
            boolean stripChildren = contextDepth > 0 && (contextStack[contextDepth - 1] & CTX_STRIP_CHILDREN) != 0;
            if (!stripChildren || !isAllWhitespace(textBuffer)) {
                builder.addText(textBuffer, textLine, textCol, isCdata);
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
