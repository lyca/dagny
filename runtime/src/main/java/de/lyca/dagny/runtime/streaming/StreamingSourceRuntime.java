// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.streaming;

import com.ctc.wstx.api.WstxInputProperties;
import com.ctc.wstx.stax.WstxInputFactory;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.DocumentRuntime;
import de.lyca.dagny.runtime.transform.SourceDocumentFragmentHelper;
import de.lyca.dagny.runtime.transform.UnparsedTextRuntime;
import org.codehaus.stax2.XMLInputFactory2;
import org.codehaus.stax2.XMLStreamReader2;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.InputStream;
import java.io.Reader;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Runtime helper for opening and executing streamable {@code xsl:source-document}
 * pipelines backed by StAX / Woodstox {@link XMLStreamReader2}.
 */
public final class StreamingSourceRuntime {

    private static final int DEFAULT_MAX_ENTITY_COUNT = 100_000;
    private static final int DEFAULT_MAX_ENTITY_DEPTH = 500;

    private StreamingSourceRuntime() {}

    /**
     * Creates a pre-configured Woodstox XMLInputFactory2 instance with namespace awareness,
     * symbol interning, and entity expansion limits to prevent XML bomb (Billion Laughs) attacks.
     */
    public static XMLInputFactory2 createInputFactory() {
        XMLInputFactory2 factory = new WstxInputFactory();
        factory.setProperty(XMLInputFactory2.IS_NAMESPACE_AWARE, Boolean.TRUE);
        factory.setProperty(XMLInputFactory2.IS_COALESCING, Boolean.TRUE);
        factory.setProperty(XMLInputFactory2.P_INTERN_NAMES, Boolean.TRUE);
        factory.setProperty(XMLInputFactory2.P_INTERN_NS_URIS, Boolean.TRUE);
        factory.setProperty(XMLInputFactory2.IS_SUPPORTING_EXTERNAL_ENTITIES, Boolean.TRUE);
        factory.setProperty(XMLInputFactory2.SUPPORT_DTD, Boolean.TRUE);
        factory.setXMLResolver(DtdMetadata.createSafeDtdResolver());
        factory.setProperty(WstxInputProperties.P_MAX_ENTITY_COUNT, DEFAULT_MAX_ENTITY_COUNT);
        factory.setProperty(WstxInputProperties.P_MAX_ENTITY_DEPTH, DEFAULT_MAX_ENTITY_DEPTH);
        factory.setProperty(WstxInputProperties.P_MAX_ATTRIBUTE_SIZE, Integer.MAX_VALUE);
        return factory;
    }

    /**
     * Implements {@code fn:stream-available($uri)}: verifies URI resolution, read access,
     * and well-formed XML start-of-stream up to the document root start element.
     */
    public static boolean isStreamAvailable(Controller ctrl, String href) {
        if (href == null) {
            return false;
        }
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        try {
            if (href.contains("\\") || href.contains("#")) {
                return false;
            }
            URI uri;
            if (href.isEmpty()) {
                String curBase = DocumentRuntime.currentBaseUri(ctrl);
                if (curBase == null || curBase.isEmpty()) {
                    return false;
                }
                int hash = curBase.indexOf('#');
                String cleanBase = hash >= 0 ? curBase.substring(0, hash) : curBase;
                uri = new URI(cleanBase);
            } else {
                uri = resolveUri(href, null, ctrl);
            }
            if (ctrl != null) {
                ctrl.checkReadUriAllowed(uri.toString());
            }
            Controller.ResourceMapping mapping = UnparsedTextRuntime.findResourceMapping(ctrl, uri, href);
            InputStream rawIn;
            String systemId = uri.toString();
            if (mapping != null && mapping.filePath() != null) {
                Path path = mapping.filePath();
                if (!Files.exists(path) || !Files.isRegularFile(path) || !Files.isReadable(path)) {
                    return false;
                }
                rawIn = Files.newInputStream(path);
                systemId = path.toUri().toASCIIString();
            } else {
                String scheme = uri.getScheme();
                if (scheme == null || "file".equalsIgnoreCase(scheme)) {
                    File file = "file".equalsIgnoreCase(scheme)
                            ? new File(uri)
                            : new File(uri.getPath() != null ? uri.getPath() : uri.toString());
                    if (!file.exists() || !file.isFile() || !file.canRead()) {
                        return false;
                    }
                    rawIn = new java.io.FileInputStream(file);
                    systemId = file.toURI().toASCIIString();
                } else if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    rawIn = uri.toURL().openStream();
                } else {
                    return false;
                }
            }
            try (InputStream in = new BufferedInputStream(rawIn)) {
                XMLInputFactory2 factory = createInputFactory();
                XMLStreamReader2 reader = (XMLStreamReader2) factory.createXMLStreamReader(systemId, in);
                try {
                    while (reader.hasNext()) {
                        if (reader.next() == XMLStreamConstants.START_ELEMENT) {
                            return true;
                        }
                    }
                    return false;
                } finally {
                    reader.close();
                }
            }
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Opens a streaming input cursor for the given href and base URI, executes the consumer,
     * and safely closes all underlying StAX and I/O resources in a finally block.
     */
    public static void openStream(String href, String baseUri, Controller controller, Consumer<StaxStreamCursor> streamConsumer) {
        openStream(href, baseUri, controller, "#all", streamConsumer);
    }

    /**
     * Opens a streaming input cursor for the given href and base URI with the specified use-accumulators
     * configuration, executes the consumer, and safely closes all resources in a finally block.
     */
    public static void openStream(String href, String baseUri, Controller controller, String useAccumulators, Consumer<StaxStreamCursor> streamConsumer) {
        Objects.requireNonNull(streamConsumer, "streamConsumer must not be null");
        StaxStreamCursor cursor = openCursor(href, baseUri, controller);
        enterStream(controller, cursor, useAccumulators);
        try {
            streamConsumer.accept(cursor);
        } finally {
            exitStream(controller, cursor);
        }
    }

    /**
     * Evaluates the AVT href if needed, opens a streaming cursor, executes the consumer,
     * and safely closes resources in a finally block.
     */
    public static void openStream(Controller controller, NodeStore currentStore, int currentContextNode,
                                  String hrefAvt, String baseUri, Consumer<StaxStreamCursor> streamConsumer) {
        openStream(controller, currentStore, currentContextNode, hrefAvt, baseUri, "#all", streamConsumer);
    }

    /**
     * Evaluates the AVT href if needed, opens a streaming cursor with the specified use-accumulators
     * configuration, executes the consumer, and safely closes resources in a finally block.
     */
    public static void openStream(Controller controller, NodeStore currentStore, int currentContextNode,
                                  String hrefAvt, String baseUri, String useAccumulators, Consumer<StaxStreamCursor> streamConsumer) {
        Objects.requireNonNull(streamConsumer, "streamConsumer must not be null");
        StaxStreamCursor cursor = openCursor(controller, currentStore, currentContextNode, hrefAvt, baseUri);
        enterStream(controller, cursor, useAccumulators);
        try {
            streamConsumer.accept(cursor);
        } finally {
            exitStream(controller, cursor);
        }
    }

    /**
     * Resolves the target URI and opens a {@link StaxStreamCursor} backed by Woodstox.
     */
    public static StaxStreamCursor openCursor(String href, String baseUri, Controller controller) {
        if (controller == null) {
            controller = Controller.current();
        }
        String fragment = SourceDocumentFragmentHelper.extractFragment(href);
        String cleanHref = SourceDocumentFragmentHelper.stripFragment(href);
        URI uri = resolveUri(cleanHref, baseUri, controller);
        InputStream in = null;
        String systemId = uri.toString();
        try {
            if (uri.getScheme() == null || "file".equalsIgnoreCase(uri.getScheme())) {
                File file;
                if ("file".equalsIgnoreCase(uri.getScheme())) {
                    file = new File(uri);
                } else {
                    file = new File(uri.getPath() != null ? uri.getPath() : uri.toString());
                }
                if (!file.exists() || !file.canRead() || file.isDirectory()) {
                    throw new XsltDynamicError("FODC0002", "Resource not found or cannot be read: " + file.getAbsolutePath());
                }
                in = new BufferedInputStream(new java.io.FileInputStream(file));
                systemId = file.toURI().toASCIIString();
            } else if ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) {
                in = new BufferedInputStream(uri.toURL().openStream());
            } else {
                throw new XsltDynamicError("FODC0002", "Unsupported URI scheme: " + uri.getScheme());
            }
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FODC0002", "Error retrieving resource: " + href, e);
        }

        StaxStreamCursor cursor = null;
        try {
            XMLInputFactory2 factory = createInputFactory();
            XMLStreamReader2 reader = (XMLStreamReader2) factory.createXMLStreamReader(systemId, in);
            cursor = new StaxStreamCursor(reader, in, systemId);
            if (controller != null) {
                WhitespaceFilter filter = null;
                CompiledStylesheet sheet = controller.activeCompiledStylesheet();
                if (sheet != null) {
                    filter = sheet.getWhitespaceFilter();
                }
                if (filter == null) {
                    filter = controller.getAttachment("whitespaceFilter");
                }
                cursor.setWhitespaceFilter(filter);
            }
            if (fragment != null) {
                SourceDocumentFragmentHelper.advanceToFragment(cursor, fragment);
            }
            if (controller != null) {
                controller.recordReadUri(systemId);
            }
            return cursor;
        } catch (XsltDynamicError e) {
            closeCursor(cursor);
            throw e;
        } catch (Exception e) {
            closeCursor(cursor);
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {}
            }
            throw new XsltDynamicError("FODC0002", "Failed to open stream for document: " + href, e);
        }
    }

    /**
     * Evaluates AVT href if necessary, then opens a {@link StaxStreamCursor}.
     */
    public static StaxStreamCursor openCursor(Controller ctrl, NodeStore currentStore, int currentContextNode,
                                            String hrefAvt, String baseUri) {
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        String href = ctrl != null ? ctrl.evaluateAvt(currentStore, currentContextNode, hrefAvt) : hrefAvt;
        return openCursor(href, baseUri, ctrl);
    }

    /**
     * Creates a {@link StaxStreamCursor} from an existing Reader (primarily for testing).
     */
    public static StaxStreamCursor openCursor(Reader reader) throws XMLStreamException {
        return openCursor(reader, null);
    }

    /**
     * Creates a {@link StaxStreamCursor} from an existing Reader and base URI (primarily for testing).
     */
    public static StaxStreamCursor openCursor(Reader reader, String systemId) throws XMLStreamException {
        Objects.requireNonNull(reader, "reader must not be null");
        XMLInputFactory2 factory = createInputFactory();
        XMLStreamReader2 xmlReader = (XMLStreamReader2) factory.createXMLStreamReader(systemId, reader);
        return new StaxStreamCursor(xmlReader, reader, systemId);
    }

    /**
     * Creates a {@link StaxStreamCursor} from an existing InputStream (primarily for testing).
     */
    public static StaxStreamCursor openCursor(InputStream in, String systemId) throws XMLStreamException {
        Objects.requireNonNull(in, "in must not be null");
        XMLInputFactory2 factory = createInputFactory();
        XMLStreamReader2 xmlReader = (XMLStreamReader2) factory.createXMLStreamReader(systemId, readerSafe(in));
        return new StaxStreamCursor(xmlReader, in, systemId);
    }

    private static InputStream readerSafe(InputStream in) {
        return in;
    }

    /**
     * Binds a {@link StreamContext} wrapping the cursor to the controller.
     */
    public static StreamContext enterStream(Controller controller, StaxStreamCursor cursor) {
        return enterStream(controller, cursor, "#all");
    }

    /**
     * Binds a {@link StreamContext} wrapping the cursor and synchronizes streamable accumulators.
     */
    public static StreamContext enterStream(Controller controller, StaxStreamCursor cursor, String useAccumulators) {
        if (controller != null && cursor != null && cursor.getWhitespaceFilter() == null) {
            WhitespaceFilter filter = null;
            CompiledStylesheet sheet = controller.activeCompiledStylesheet();
            if (sheet != null) {
                filter = sheet.getWhitespaceFilter();
            }
            if (filter == null) {
                filter = controller.getAttachment("whitespaceFilter");
            }
            cursor.setWhitespaceFilter(filter);
        }
        StreamContext streamContext = new StreamContext(cursor);
        if (controller != null) {
            controller.pushStreamContext(streamContext);
            streamContext.initAccumulators(controller, useAccumulators);
        }
        return streamContext;
    }

    /**
     * Unbinds the stream context and safely closes the cursor.
     */
    public static void exitStream(Controller controller, StaxStreamCursor cursor) {
        try {
            if (controller != null) {
                controller.popStreamContext();
            }
        } finally {
            closeCursor(cursor);
        }
    }

    /**
     * Safely closes the cursor and its underlying stream.
     */
    public static void closeCursor(StaxStreamCursor cursor) {
        if (cursor != null) {
            try {
                cursor.close();
            } catch (Exception ignored) {}
        }
    }

    /**
     * Resolves the target URI from href and base URI.
     */
    public static URI resolveUri(String href, String baseUri, Controller ctrl) {
        if (href == null || href.isEmpty()) {
            throw new XsltDynamicError("FODC0002", "Empty href for xsl:source-document");
        }
        if (href.contains("\\")) {
            throw new XsltDynamicError("FODC0005", "Invalid URI containing backslashes: " + href);
        }
        if (href.contains("#")) {
            throw new XsltDynamicError("FODC0005", "URI must not contain fragment identifier: " + href);
        }
        try {
            URI rawUri = new URI(href);
            if (!rawUri.isAbsolute()) {
                if (baseUri != null && !baseUri.isEmpty()) {
                    URI base = new URI(baseUri);
                    return base.resolve(rawUri);
                } else {
                    String curBase = DocumentRuntime.currentBaseUri(ctrl);
                    if (curBase != null && !curBase.isEmpty()) {
                        return new URI(curBase).resolve(rawUri);
                    } else {
                        return rawUri;
                    }
                }
            } else {
                return rawUri;
            }
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FODC0005", "Invalid URI: " + href, e);
        }
    }
}
