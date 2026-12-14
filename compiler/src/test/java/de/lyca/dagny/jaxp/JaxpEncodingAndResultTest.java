// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.error.DynamicError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.FilterWriter;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JaxpEncodingAndResultTest {

    @Test
    void testIso88591OutputEncodingToOutputStream() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="xml" encoding="ISO-8859-1"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="/in"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<in>äöü €</in>";

        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));

        AtomicBoolean closed = new AtomicBoolean(false);
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        FilterOutputStream tracked = new FilterOutputStream(raw) {
            @Override
            public void close() throws IOException {
                closed.set(true);
                super.close();
            }
        };

        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(tracked));

        assertThat(closed.get()).as("caller-supplied OutputStream must not be closed").isFalse();

        byte[] bytes = raw.toByteArray();
        String expected = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><out>äöü &#x20AC;</out>";
        assertThat(bytes).isEqualTo(expected.getBytes(StandardCharsets.ISO_8859_1));
        assertThat(bytes).contains((byte) 0xE4, (byte) 0xF6, (byte) 0xFC);

        Document parsed = DocumentBuilderFactory.newDefaultNSInstance()
                .newDocumentBuilder()
                .parse(new ByteArrayInputStream(bytes));
        assertThat(parsed.getDocumentElement().getTextContent()).isEqualTo("äöü €");
    }

    @Test
    void testUtf16BeOutputPropertyToOutputStream() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:value-of select="/in"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-16BE");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        transformer.transform(new StreamSource(new StringReader("<in>äöü</in>")), new StreamResult(out));

        byte[] bytes = out.toByteArray();
        String expected = "<?xml version=\"1.0\" encoding=\"UTF-16BE\"?><out>äöü</out>";
        assertThat(bytes).isEqualTo(expected.getBytes(StandardCharsets.UTF_16BE));
        // Must start directly with UTF-16BE '<' (0x00, 0x3C), no BOM
        assertThat(bytes[0]).isEqualTo((byte) 0x00);
        assertThat(bytes[1]).isEqualTo((byte) '<');
    }

    @Test
    void testUtf16AndUtf8ByteOrderMarkNeverDuplicatesBom() throws Exception {
        String utf16BomXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="xml" encoding="UTF-16" byte-order-mark="yes"/>
                    <xsl:template match="/"><ok>ä</ok></xsl:template>
                </xsl:stylesheet>
                """;
        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer utf16Tr = factory.newTransformer(new StreamSource(new StringReader(utf16BomXslt)));
        ByteArrayOutputStream utf16Out = new ByteArrayOutputStream();
        utf16Tr.transform(new StreamSource(new StringReader("<r/>")), new StreamResult(utf16Out));

        byte[] utf16Bytes = utf16Out.toByteArray();
        // Single FE FF BOM followed immediately by UTF-16BE '<' (00 3C), NOT FE FF FE FF
        assertThat(utf16Bytes).startsWith((byte) 0xFE, (byte) 0xFF, (byte) 0x00, (byte) '<');
        String decodedUtf16 = new String(utf16Bytes, StandardCharsets.UTF_16);
        assertThat(decodedUtf16).startsWith("<?xml version=\"1.0\" encoding=\"UTF-16\"?><ok>ä</ok>");

        String utf8BomXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="xml" encoding="UTF-8" byte-order-mark="yes"/>
                    <xsl:template match="/"><ok>ä</ok></xsl:template>
                </xsl:stylesheet>
                """;
        Transformer utf8Tr = factory.newTransformer(new StreamSource(new StringReader(utf8BomXslt)));
        ByteArrayOutputStream utf8Out = new ByteArrayOutputStream();
        utf8Tr.transform(new StreamSource(new StringReader("<r/>")), new StreamResult(utf8Out));

        byte[] utf8Bytes = utf8Out.toByteArray();
        assertThat(utf8Bytes).startsWith((byte) 0xEF, (byte) 0xBB, (byte) 0xBF, (byte) '<');
    }

    @Test
    void testStreamResultWithFileAndSpacesInPath(@TempDir Path tempDir) throws Exception {
        Path subDir = tempDir.resolve("dir with spaces");
        Files.createDirectories(subDir);
        Path outFile = subDir.resolve("output.xml");

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="xml" encoding="ISO-8859-1"/>
                    <xsl:template match="/">
                        <doc><xsl:value-of select="/root"/></doc>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        transformer.transform(
                new StreamSource(new StringReader("<root>Größe</root>")),
                new StreamResult(outFile.toFile())
        );

        assertThat(Files.exists(outFile)).isTrue();
        byte[] fileBytes = Files.readAllBytes(outFile);
        assertThat(fileBytes).isEqualTo("<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><doc>Größe</doc>"
                .getBytes(StandardCharsets.ISO_8859_1));
        // File must be closed cleanly and deletable immediately after transform()
        Files.delete(outFile);
        assertThat(Files.exists(outFile)).isFalse();
    }

    @Test
    void testStreamResultWithPlainPathSystemId(@TempDir Path tempDir) throws Exception {
        Path outFile = tempDir.resolve("plain-path.xml");
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><res>ok</res></xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        transformer.transform(
                new StreamSource(new StringReader("<r/>")),
                new StreamResult(outFile.toString())
        );

        assertThat(Files.readString(outFile, StandardCharsets.UTF_8))
                .isEqualTo("<?xml version=\"1.0\" encoding=\"UTF-8\"?><res>ok</res>");
    }

    @Test
    void testCallerSuppliedWriterIsFlushedNotClosed() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><ping>ok</ping></xsl:template>
                </xsl:stylesheet>
                """;

        AtomicBoolean closed = new AtomicBoolean(false);
        AtomicBoolean flushed = new AtomicBoolean(false);
        StringWriter backing = new StringWriter();
        FilterWriter tracked = new FilterWriter(backing) {
            @Override
            public void flush() throws IOException {
                flushed.set(true);
                super.flush();
            }

            @Override
            public void close() throws IOException {
                closed.set(true);
                super.close();
            }
        };

        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        transformer.transform(new StreamSource(new StringReader("<r/>")), new StreamResult(tracked));

        assertThat(flushed.get()).isTrue();
        assertThat(closed.get()).isFalse();
        assertThat(backing.toString()).contains("<ping>ok</ping>");
    }

    @Test
    void testInvalidEncodingRaisesSesu0007WithoutCreatingFile(@TempDir Path tempDir) throws Exception {
        Path outFile = tempDir.resolve("should-not-exist.xml");
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><ok/></xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        transformer.setOutputProperty(OutputKeys.ENCODING, "NON-EXISTENT-ENCODING-XYZ");

        assertThatThrownBy(() -> transformer.transform(
                new StreamSource(new StringReader("<r/>")),
                new StreamResult(outFile.toFile())))
                .isInstanceOf(TransformerException.class)
                .hasCauseInstanceOf(DynamicError.class)
                .cause()
                .extracting(e -> ((DynamicError) e).getErrorCode())
                .isEqualTo("SESU0007");

        assertThat(Files.exists(outFile)).isFalse();
    }
}
