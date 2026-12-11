// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.streaming;

import com.ctc.wstx.api.WstxInputProperties;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.transform.Controller;
import org.codehaus.stax2.XMLInputFactory2;
import org.codehaus.stax2.XMLStreamReader2;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.xml.stream.XMLStreamConstants;
import java.io.Reader;
import java.io.StringReader;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StreamingSourceRuntimeTest {

    private static StaxStreamCursor openTestCursor(Reader reader) throws Exception {
        XMLInputFactory2 factory = StreamingSourceRuntime.createInputFactory();
        XMLStreamReader2 xmlReader = (XMLStreamReader2) factory.createXMLStreamReader((String) null, reader);
        return new StaxStreamCursor(xmlReader, reader, null);
    }

    @Test
    @DisplayName("Input factory is configured with namespace awareness and entity limits")
    void testInputFactoryConfiguration() {
        XMLInputFactory2 factory = StreamingSourceRuntime.createInputFactory();
        assertThat(factory.isPropertySupported(XMLInputFactory2.IS_NAMESPACE_AWARE)).isTrue();
        assertThat(factory.getProperty(XMLInputFactory2.IS_NAMESPACE_AWARE)).isEqualTo(Boolean.TRUE);
        assertThat(((Number) factory.getProperty(WstxInputProperties.P_MAX_ENTITY_COUNT)).longValue())
                .isEqualTo(XmlSecurityPolicy.DEFAULT_MAX_ENTITY_COUNT);
        assertThat(((Number) factory.getProperty(WstxInputProperties.P_MAX_ENTITY_DEPTH)).intValue())
                .isEqualTo(XmlSecurityPolicy.DEFAULT_MAX_ENTITY_DEPTH);
    }

    @Test
    @DisplayName("resolveUri correctly validates and resolves URIs")
    void testResolveUri() {
        Controller controller = new Controller();

        // Valid absolute URI
        URI uri = StreamingSourceRuntime.resolveUri("file:///tmp/test.xml", null, controller);
        assertThat(uri.toString()).isEqualTo("file:///tmp/test.xml");

        // Relative URI with base URI
        URI resolved = StreamingSourceRuntime.resolveUri("data.xml", "file:/base/dir/", controller);
        assertThat(resolved.toString()).isEqualTo("file:/base/dir/data.xml");

        // Empty href -> FODC0002
        assertThatThrownBy(() -> StreamingSourceRuntime.resolveUri("", null, controller))
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> assertThat(((DynamicError) e).getErrorCode()).isEqualTo("FODC0002"));

        // Backslash -> FODC0005
        assertThatThrownBy(() -> StreamingSourceRuntime.resolveUri("c:\\path\\file.xml", null, controller))
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> assertThat(((DynamicError) e).getErrorCode()).isEqualTo("FODC0005"));

        // Fragment identifier -> FODC0005
        assertThatThrownBy(() -> StreamingSourceRuntime.resolveUri("file:///tmp/file.xml#frag", null, controller))
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> assertThat(((DynamicError) e).getErrorCode()).isEqualTo("FODC0005"));
    }

    @Test
    @DisplayName("openStream manages lifecycle and Controller stream context")
    void testOpenStreamLifecycle(@TempDir Path tempDir) throws Exception {
        Path xmlFile = tempDir.resolve("sample.xml");
        Files.writeString(xmlFile, "<catalog><book id=\"b1\"><title>XSLT 3.0</title></book></catalog>");

        Controller controller = new Controller();
        AtomicBoolean ran = new AtomicBoolean(false);
        AtomicReference<String> rootTag = new AtomicReference<>();

        StreamingSourceRuntime.openStream(xmlFile.toUri().toString(), null, controller, cursor -> {
            ran.set(true);
            assertThat(controller.hasStreamContext()).isTrue();
            assertThat(controller.streamContext()).isNotNull();
            assertThat(controller.streamContext().currentNode().nodeKind()).isEqualTo(NodeKind.DOCUMENT);

            try {
                // Advance to <catalog>
                int event = controller.streamContext().next();
                assertThat(event).isEqualTo(XMLStreamConstants.START_ELEMENT);
                rootTag.set(controller.streamContext().currentNode().localName());
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        assertThat(ran.get()).isTrue();
        assertThat(rootTag.get()).isEqualTo("catalog");
        // Ensure stream context is cleaned up
        assertThat(controller.hasStreamContext()).isFalse();
    }

    @Test
    @DisplayName("openStream safely cleans up resources on exception")
    void testOpenStreamCleanupOnException(@TempDir Path tempDir) throws Exception {
        Path xmlFile = tempDir.resolve("sample.xml");
        Files.writeString(xmlFile, "<root><child/></root>");

        Controller controller = new Controller();

        assertThatThrownBy(() -> StreamingSourceRuntime.openStream(xmlFile.toUri().toString(), null, controller, cursor -> {
            assertThat(controller.hasStreamContext()).isTrue();
            throw new IllegalStateException("Simulated processing failure");
        })).isInstanceOf(IllegalStateException.class)
           .hasMessage("Simulated processing failure");

        // Controller stream context must be clean
        assertThat(controller.hasStreamContext()).isFalse();
    }

    @Test
    @DisplayName("Non-existent file throws FODC0002")
    void testNonExistentFileThrowsFODC0002() {
        Controller controller = new Controller();
        assertThatThrownBy(() -> StreamingSourceRuntime.openCursor("file:///non_existent_file_12345.xml", null, controller))
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> assertThat(((DynamicError) e).getErrorCode()).isEqualTo("FODC0002"));
    }

    @Test
    @DisplayName("StaxStreamCursor from Reader works without error")
    void testOpenCursorFromReader() throws Exception {
        String xml = "<items><item n=\"1\"/><item n=\"2\"/></items>";
        try (StaxStreamCursor cursor = openTestCursor(new StringReader(xml))) {
            assertThat(cursor.getEventType()).isEqualTo(XMLStreamConstants.START_DOCUMENT);
            int event = cursor.next();
            assertThat(event).isEqualTo(XMLStreamConstants.START_ELEMENT);
            assertThat(cursor.getReader().getLocalName()).isEqualTo("items");
        }
    }
}
