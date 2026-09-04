package de.lyca.dagny.runtime.loader;

import com.ctc.wstx.stax.WstxInputFactory;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import org.codehaus.stax2.XMLInputFactory2;
import org.codehaus.stax2.XMLStreamReader2;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * High-performance streaming loader that parses XML documents using Woodstox StAX2
 * and constructs an immutable {@link FlatNodeStore} in document order.
 */
public final class XmlTreeLoader {

    private final XMLInputFactory2 inputFactory;
    private final NamePool namePool;

    public XmlTreeLoader() {
        this(NamePool.getDefault());
    }

    public XmlTreeLoader(NamePool namePool) {
        this.namePool = Objects.requireNonNull(namePool);
        this.inputFactory = createDefaultFactory();
    }

    private static XMLInputFactory2 createDefaultFactory() {
        WstxInputFactory factory = new WstxInputFactory();
        // Secure defaults
        factory.setProperty(XMLInputFactory2.IS_SUPPORTING_EXTERNAL_ENTITIES, Boolean.FALSE);
        factory.setProperty(XMLInputFactory2.SUPPORT_DTD, Boolean.FALSE);
        // Optimize for speed and direct buffer access
        factory.setProperty(XMLInputFactory2.P_INTERN_NAMES, Boolean.TRUE);
        factory.setProperty(XMLInputFactory2.P_INTERN_NS_URIS, Boolean.TRUE);
        return factory;
    }

    public FlatNodeStore load(Reader reader) throws XMLStreamException {
        XMLStreamReader2 sr = (XMLStreamReader2) inputFactory.createXMLStreamReader(reader);
        return load(sr);
    }

    public FlatNodeStore load(InputStream inputStream) throws XMLStreamException {
        XMLStreamReader2 sr = (XMLStreamReader2) inputFactory.createXMLStreamReader(inputStream);
        return load(sr);
    }

    public FlatNodeStore load(Path path) throws IOException, XMLStreamException {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(path))) {
            return load(in);
        }
    }

    public FlatNodeStore load(XMLStreamReader reader) throws XMLStreamException {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(namePool);
        builder.startDocument();

        try {
            while (reader.hasNext()) {
                int eventType = reader.next();
                switch (eventType) {
                    case XMLStreamConstants.START_ELEMENT -> {
                        String prefix = reader.getPrefix();
                        String uri = reader.getNamespaceURI();
                        String localName = reader.getLocalName();
                        builder.startElement(prefix, uri, localName);

                        int attrCount = reader.getAttributeCount();
                        for (int i = 0; i < attrCount; i++) {
                            String aPrefix = reader.getAttributePrefix(i);
                            String aUri = reader.getAttributeNamespace(i);
                            String aLocalName = reader.getAttributeLocalName(i);
                            String aValue = reader.getAttributeValue(i);
                            builder.addAttribute(aPrefix, aUri, aLocalName, aValue);
                        }
                    }
                    case XMLStreamConstants.END_ELEMENT -> builder.endElement();
                    case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> {
                        char[] textChars = reader.getTextCharacters();
                        int start = reader.getTextStart();
                        int length = reader.getTextLength();
                        if (length > 0) {
                            builder.addText(textChars, start, length);
                        }
                    }
                    case XMLStreamConstants.COMMENT -> {
                        String comment = reader.getText();
                        builder.addComment(comment);
                    }
                    case XMLStreamConstants.PROCESSING_INSTRUCTION -> {
                        String target = reader.getPITarget();
                        String data = reader.getPIData();
                        builder.addProcessingInstruction(target, data);
                    }
                    case XMLStreamConstants.END_DOCUMENT -> builder.endDocument();
                    default -> {
                        // Ignore DTD, SPACE, ENTITY_REFERENCE, etc.
                    }
                }
            }
        } finally {
            try {
                reader.close();
            } catch (XMLStreamException ignored) {
            }
        }

        return builder.build();
    }
}
