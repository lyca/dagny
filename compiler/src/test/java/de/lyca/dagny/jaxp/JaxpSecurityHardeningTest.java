// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import com.sun.net.httpserver.HttpServer;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathExpressionException;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class JaxpSecurityHardeningTest {

    private static final String BILLION_LAUGHS_XML = """
            <!DOCTYPE lolz [
              <!ENTITY lol "lol">
              <!ENTITY lol1 "&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;">
              <!ENTITY lol2 "&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;">
              <!ENTITY lol3 "&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;">
              <!ENTITY lol4 "&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;">
              <!ENTITY lol5 "&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;">
              <!ENTITY lol6 "&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;">
            ]>
            <lolz>&lol6;</lolz>
            """;

    private static void assertHasDynamicErrorCode(Throwable throwable, String expectedCode) {
        Throwable cur = throwable;
        while (cur != null) {
            if (cur instanceof DynamicError de && expectedCode.equals(de.getErrorCode())) {
                return;
            }
            cur = cur.getCause();
        }
        throw new AssertionError("Expected cause chain to contain DynamicError(" + expectedCode + "), got: " + throwable, throwable);
    }

    private static String transform(Templates tpl, String inputXml) throws TransformerException {
        StringWriter out = new StringWriter();
        tpl.newTransformer().transform(new StreamSource(new StringReader(inputXml)), new StreamResult(out));
        return out.toString();
    }

    @Test
    void testJaxpFeaturesAndAttributesContract() throws Exception {
        DagnyTransformerFactory factory = new DagnyTransformerFactory();

        assertThat(factory.getFeature(StreamSource.FEATURE)).isTrue();
        assertThat(factory.getFeature(StreamResult.FEATURE)).isTrue();
        assertThat(factory.getFeature(SAXSource.FEATURE)).isTrue();
        assertThat(factory.getFeature(XMLConstants.FEATURE_SECURE_PROCESSING)).isFalse();
        assertThat(factory.getFeature("urn:dagny:unknown-feature")).isFalse();
        assertThatThrownBy(() -> factory.getFeature(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> factory.setFeature(null, true)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> factory.setFeature("urn:dagny:unknown-feature", true))
                .isInstanceOf(TransformerConfigurationException.class);

        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_DTD)).isEqualTo("file");
        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET)).isEqualTo("all");
        assertThat(factory.getAttribute(DagnyTransformerFactory.ACCESS_EXTERNAL_RESOURCES)).isEqualTo("all");

        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        assertThat(factory.getFeature(XMLConstants.FEATURE_SECURE_PROCESSING)).isTrue();
        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_DTD)).isEqualTo("");
        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET)).isEqualTo("");
        assertThat(factory.getAttribute(DagnyTransformerFactory.ACCESS_EXTERNAL_RESOURCES)).isEqualTo("");

        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "file");
        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_DTD)).isEqualTo("file");
        assertThat(factory.getSecurityPolicy().secureProcessing()).isTrue();

        factory.setAttribute(DagnyTransformerFactory.ACCESS_EXTERNAL_RESOURCES, "file");
        assertThat(factory.getAttribute(DagnyTransformerFactory.ACCESS_EXTERNAL_RESOURCES)).isEqualTo("file");
        assertThat(factory.getSecurityPolicy().allowsExternalResource("file")).isTrue();
        assertThat(factory.getSecurityPolicy().allowsExternalResource("http")).isFalse();

        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, false);
        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_DTD)).isEqualTo("file");
        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET)).isEqualTo("all");
        assertThat(factory.getAttribute(DagnyTransformerFactory.ACCESS_EXTERNAL_RESOURCES)).isEqualTo("file");

        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, null);
        factory.setAttribute(DagnyTransformerFactory.ACCESS_EXTERNAL_RESOURCES, null);
        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_DTD)).isEqualTo("file");
        assertThat(factory.getAttribute(DagnyTransformerFactory.ACCESS_EXTERNAL_RESOURCES)).isEqualTo("all");

        assertThatThrownBy(() -> factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, 42))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> factory.setAttribute(null, "file"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> factory.getAttribute(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void testSecureProcessingBlocksLocalFileXxeInInputStylesheetDocParseXmlAndStreaming(@TempDir Path tempDir) throws Exception {
        Path secretFile = tempDir.resolve("secret.txt");
        String secret = "TOP_SECRET_XXE_TOKEN_98765";
        Files.writeString(secretFile, secret, StandardCharsets.UTF_8);
        String fileUri = secretFile.toUri().toString();

        String xxeDocXml = """
                <!DOCTYPE root [ <!ENTITY xxe SYSTEM "%s"> ]>
                <root>&xxe;</root>
                """.formatted(fileUri);
        Path docFile = tempDir.resolve("doc.xml");
        Files.writeString(docFile, xxeDocXml, StandardCharsets.UTF_8);

        DagnyTransformerFactory strictFactory = new DagnyTransformerFactory();
        strictFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);

        String copyXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><out><xsl:value-of select="/root"/></out></xsl:template>
                </xsl:stylesheet>
                """;
        Templates copyTpl = strictFactory.newTemplates(new StreamSource(new StringReader(copyXslt)));

        StringWriter inputOut = new StringWriter();
        assertThatThrownBy(() -> copyTpl.newTransformer().transform(
                new StreamSource(new StringReader(xxeDocXml)), new StreamResult(inputOut)))
                .isInstanceOf(TransformerException.class);
        assertThat(inputOut.toString()).doesNotContain(secret);

        StringWriter saxOut = new StringWriter();
        assertThatThrownBy(() -> copyTpl.newTransformer().transform(
                new SAXSource(new InputSource(new StringReader(xxeDocXml))), new StreamResult(saxOut)))
                .isInstanceOf(TransformerException.class);
        assertThat(saxOut.toString()).doesNotContain(secret);

        String xxeStylesheet = """
                <!DOCTYPE xsl:stylesheet [ <!ENTITY xxe SYSTEM "%s"> ]>
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><out>&xxe;</out></xsl:template>
                </xsl:stylesheet>
                """.formatted(fileUri);
        assertThatThrownBy(() -> strictFactory.newTemplates(new StreamSource(new StringReader(xxeStylesheet))))
                .isInstanceOf(TransformerConfigurationException.class);

        String docFnXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:value-of select="doc('%s')/root"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(docFile.toUri());
        Templates docTpl = strictFactory.newTemplates(new StreamSource(new StringReader(docFnXslt)));
        StringWriter docOut = new StringWriter();
        assertThatThrownBy(() -> docTpl.newTransformer().transform(
                new StreamSource(new StringReader("<seed/>")), new StreamResult(docOut)))
                .isInstanceOf(TransformerException.class);
        assertThat(docOut.toString()).doesNotContain(secret);

        String parseXmlXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:param name="payload" as="xs:string" xmlns:xs="http://www.w3.org/2001/XMLSchema"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="parse-xml($payload)/root"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Transformer parseTr = strictFactory.newTransformer(new StreamSource(new StringReader(parseXmlXslt)));
        parseTr.setParameter("payload", xxeDocXml);
        StringWriter parseOut = new StringWriter();
        assertThatThrownBy(() -> parseTr.transform(
                new StreamSource(new StringReader("<seed/>")), new StreamResult(parseOut)))
                .isInstanceOf(TransformerException.class);
        assertThat(parseOut.toString()).doesNotContain(secret);

        String streamXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:source-document href="%s" streamable="yes">
                            <out><xsl:value-of select="/root"/></out>
                        </xsl:source-document>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(docFile.toUri());
        Templates streamTpl = strictFactory.newTemplates(new StreamSource(new StringReader(streamXslt)));
        StringWriter streamOut = new StringWriter();
        assertThatThrownBy(() -> streamTpl.newTransformer().transform(
                new StreamSource(new StringReader("<seed/>")), new StreamResult(streamOut)))
                .isInstanceOf(TransformerException.class);
        assertThat(streamOut.toString()).doesNotContain(secret);
    }

    @Test
    void testSsrfHttpEntityAndBillionLaughsBlockedWithoutNetworkCall() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/xxe", exchange -> {
            hits.incrementAndGet();
            byte[] body = "HTTP_SECRET".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String ssrfXml = """
                    <!DOCTYPE root [ <!ENTITY ssrf SYSTEM "http://127.0.0.1:%d/xxe"> ]>
                    <root>&ssrf;</root>
                    """.formatted(server.getAddress().getPort());

            String copyXslt = """
                    <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                        <xsl:template match="/"><out><xsl:value-of select="/root"/></out></xsl:template>
                    </xsl:stylesheet>
                    """;

            for (boolean strict : new boolean[]{false, true}) {
                DagnyTransformerFactory factory = new DagnyTransformerFactory();
                factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, strict);
                Templates tpl = factory.newTemplates(new StreamSource(new StringReader(copyXslt)));

                StringWriter out = new StringWriter();
                assertThatThrownBy(() -> tpl.newTransformer().transform(
                        new StreamSource(new StringReader(ssrfXml)), new StreamResult(out)))
                        .isInstanceOf(TransformerException.class);
                assertThat(out.toString()).doesNotContain("HTTP_SECRET");

                assertTimeoutPreemptively(Duration.ofSeconds(3), () ->
                        assertThatThrownBy(() -> tpl.newTransformer().transform(
                                new StreamSource(new StringReader(BILLION_LAUGHS_XML)),
                                new StreamResult(new StringWriter())))
                                .isInstanceOf(TransformerException.class));
            }
            assertThat(hits.get()).isZero();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void testAccessExternalStylesheetBlocksIncludeAndImport(@TempDir Path tempDir) throws Exception {
        Path helperFile = tempDir.resolve("helper.xsl");
        Files.writeString(helperFile, """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="helper"><ok>yes</ok></xsl:template>
                </xsl:stylesheet>
                """, StandardCharsets.UTF_8);

        Path mainInclude = tempDir.resolve("main-include.xsl");
        Files.writeString(mainInclude, """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:include href="helper.xsl"/>
                    <xsl:template match="/"><xsl:call-template name="helper"/></xsl:template>
                </xsl:stylesheet>
                """, StandardCharsets.UTF_8);

        Path mainImport = tempDir.resolve("main-import.xsl");
        Files.writeString(mainImport, """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="helper.xsl"/>
                    <xsl:template match="/"><xsl:call-template name="helper"/></xsl:template>
                </xsl:stylesheet>
                """, StandardCharsets.UTF_8);

        DagnyTransformerFactory blockedFactory = new DagnyTransformerFactory();
        blockedFactory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");

        assertThatThrownBy(() -> blockedFactory.newTemplates(new StreamSource(mainInclude.toFile())))
                .isInstanceOf(TransformerConfigurationException.class);
        assertThatThrownBy(() -> blockedFactory.newTemplates(new StreamSource(mainImport.toFile())))
                .isInstanceOf(TransformerConfigurationException.class);

        DagnyTransformerFactory fileAllowedStrict = new DagnyTransformerFactory();
        fileAllowedStrict.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        fileAllowedStrict.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "file");

        Templates okTpl = fileAllowedStrict.newTemplates(new StreamSource(mainInclude.toFile()));
        StringWriter okOut = new StringWriter();
        okTpl.newTransformer().transform(new StreamSource(new StringReader("<r/>")), new StreamResult(okOut));
        assertThat(okOut.toString()).contains("<ok>yes</ok>");

        AtomicInteger httpHits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/inc.xsl", exchange -> {
            httpHits.incrementAndGet();
            byte[] bytes = "<xsl:stylesheet version='3.0' xmlns:xsl='http://www.w3.org/1999/XSL/Transform'/>"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            String httpImportXslt = """
                    <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                        <xsl:import href="http://127.0.0.1:%d/inc.xsl"/>
                        <xsl:template match="/"><x/></xsl:template>
                    </xsl:stylesheet>
                    """.formatted(server.getAddress().getPort());
            assertThatThrownBy(() -> fileAllowedStrict.newTemplates(new StreamSource(new StringReader(httpImportXslt))))
                    .isInstanceOf(TransformerConfigurationException.class);
            assertThat(httpHits.get()).isZero();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void testFnTransformInheritsCallerSecurityPolicy(@TempDir Path tempDir) throws Exception {
        Path secretFile = tempDir.resolve("secret.txt");
        String secret = "FN_TRANSFORM_SECRET_4321";
        Files.writeString(secretFile, secret, StandardCharsets.UTF_8);

        Path childXsl = tempDir.resolve("child.xsl");
        Files.writeString(childXsl, """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><child/></xsl:template>
                </xsl:stylesheet>
                """, StandardCharsets.UTF_8);

        Path xmlInput = tempDir.resolve("input.xml");
        Files.writeString(xmlInput, "<data>secret</data>", StandardCharsets.UTF_8);

        DagnyTransformerFactory strictFactory = new DagnyTransformerFactory();
        strictFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);

        String escapedXxeChild = """
                <!DOCTYPE xsl:stylesheet [ <!ENTITY xxe SYSTEM "%s"> ]>
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="go"><out>&xxe;</out></xsl:template>
                </xsl:stylesheet>
                """.formatted(secretFile.toUri());

        String callerWithInlineXxe = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:param name="childText" as="xs:string" xmlns:xs="http://www.w3.org/2001/XMLSchema"/>
                    <xsl:template match="/">
                        <xsl:sequence select="transform(map {
                            'stylesheet-text': $childText,
                            'initial-template': QName('','go')
                        })?output"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Transformer tr1 = strictFactory.newTransformer(new StreamSource(new StringReader(callerWithInlineXxe)));
        tr1.setParameter("childText", escapedXxeChild);
        StringWriter out1 = new StringWriter();
        assertThatThrownBy(() -> tr1.transform(new StreamSource(new StringReader("<seed/>")), new StreamResult(out1)))
                .isInstanceOf(TransformerException.class);
        assertThat(out1.toString()).doesNotContain(secret);

        String callerWithStylesheetLoc = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:sequence select="transform(map {
                            'stylesheet-location': '%s'
                        })?output"/>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(childXsl.toUri());
        Transformer tr2 = strictFactory.newTransformer(new StreamSource(new StringReader(callerWithStylesheetLoc)));
        assertThatThrownBy(() -> tr2.transform(
                new StreamSource(new StringReader("<seed/>")), new StreamResult(new StringWriter())))
                .isInstanceOf(TransformerException.class);

        String callerWithSourceLoc = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:sequence select="transform(map {
                            'stylesheet-text': '&lt;xsl:stylesheet version=&quot;3.0&quot; xmlns:xsl=&quot;http://www.w3.org/1999/XSL/Transform&quot;&gt;&lt;xsl:template match=&quot;/&quot;&gt;&lt;out&gt;&lt;xsl:value-of select=&quot;/data&quot;/&gt;&lt;/out&gt;&lt;/xsl:template&gt;&lt;/xsl:stylesheet&gt;',
                            'source-location': '%s'
                        })?output"/>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(xmlInput.toUri());
        Transformer tr3 = strictFactory.newTransformer(new StreamSource(new StringReader(callerWithSourceLoc)));
        assertThatThrownBy(() -> tr3.transform(
                new StreamSource(new StringReader("<seed/>")), new StreamResult(new StringWriter())))
                .isInstanceOf(TransformerException.class);
    }

    @Test
    void testStrictSecureBlocksAllExternalFileAndNetworkResourceReaders(@TempDir Path tempDir) throws Exception {
        Path secretText = tempDir.resolve("secret.txt");
        Files.writeString(secretText, "SECRET_TEXT_123\nSECOND_LINE", StandardCharsets.UTF_8);
        Path benignXml = tempDir.resolve("data.xml");
        Files.writeString(benignXml, "<root>SECRET_XML_DATA</root>", StandardCharsets.UTF_8);
        Path jsonFile = tempDir.resolve("data.json");
        Files.writeString(jsonFile, "{\"secret\": \"SECRET_JSON\"}", StandardCharsets.UTF_8);

        DagnyTransformerFactory strictFactory = new DagnyTransformerFactory();
        strictFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);

        String unparsedXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><out><xsl:value-of select="unparsed-text('%s')"/></out></xsl:template>
                </xsl:stylesheet>
                """.formatted(secretText.toUri());
        Templates unparsedTpl = strictFactory.newTemplates(new StreamSource(new StringReader(unparsedXslt)));
        assertThatThrownBy(() -> transform(unparsedTpl, "<seed/>"))
                .isInstanceOf(TransformerException.class)
                .satisfies(e -> assertHasDynamicErrorCode(e, "FOUT1170"));

        String unparsedLinesXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><out><xsl:value-of select="unparsed-text-lines('%s')"/></out></xsl:template>
                </xsl:stylesheet>
                """.formatted(secretText.toUri());
        Templates unparsedLinesTpl = strictFactory.newTemplates(new StreamSource(new StringReader(unparsedLinesXslt)));
        assertThatThrownBy(() -> transform(unparsedLinesTpl, "<seed/>"))
                .isInstanceOf(TransformerException.class)
                .satisfies(e -> assertHasDynamicErrorCode(e, "FOUT1170"));

        String jsonDocXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><out><xsl:value-of select="json-doc('%s')?secret"/></out></xsl:template>
                </xsl:stylesheet>
                """.formatted(jsonFile.toUri());
        Templates jsonDocTpl = strictFactory.newTemplates(new StreamSource(new StringReader(jsonDocXslt)));
        assertThatThrownBy(() -> transform(jsonDocTpl, "<seed/>"))
                .isInstanceOf(TransformerException.class)
                .satisfies(e -> assertHasDynamicErrorCode(e, "FOUT1170"));

        String docXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><out><xsl:value-of select="doc('%s')/root"/></out></xsl:template>
                </xsl:stylesheet>
                """.formatted(benignXml.toUri());
        Templates docTpl = strictFactory.newTemplates(new StreamSource(new StringReader(docXslt)));
        assertThatThrownBy(() -> transform(docTpl, "<seed/>"))
                .isInstanceOf(TransformerException.class)
                .satisfies(e -> assertHasDynamicErrorCode(e, "FODC0002"));

        String documentXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><out><xsl:value-of select="document('%s')/root"/></out></xsl:template>
                </xsl:stylesheet>
                """.formatted(benignXml.toUri());
        Templates documentTpl = strictFactory.newTemplates(new StreamSource(new StringReader(documentXslt)));
        assertThatThrownBy(() -> transform(documentTpl, "<seed/>"))
                .isInstanceOf(TransformerException.class)
                .satisfies(e -> assertHasDynamicErrorCode(e, "FODC0002"));

        String nonStreamSourceDocXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:source-document href="%s" streamable="no">
                            <out><xsl:value-of select="/root"/></out>
                        </xsl:source-document>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(benignXml.toUri());
        Templates nonStreamSourceDocTpl = strictFactory.newTemplates(new StreamSource(new StringReader(nonStreamSourceDocXslt)));
        assertThatThrownBy(() -> transform(nonStreamSourceDocTpl, "<seed/>"))
                .isInstanceOf(TransformerException.class)
                .satisfies(e -> assertHasDynamicErrorCode(e, "FODC0002"));

        String availabilityXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <avail text="{unparsed-text-available('%s')}" doc="{doc-available('%s')}" stream="{stream-available('%s')}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(secretText.toUri(), benignXml.toUri(), benignXml.toUri());
        Templates availabilityTpl = strictFactory.newTemplates(new StreamSource(new StringReader(availabilityXslt)));
        assertThat(transform(availabilityTpl, "<seed/>"))
                .contains("text=\"false\"")
                .contains("doc=\"false\"")
                .contains("stream=\"false\"");

        AtomicInteger httpHits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/res", exchange -> {
            httpHits.incrementAndGet();
            byte[] body = "<root>HTTP_DATA</root>".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String httpBase = "http://127.0.0.1:" + server.getAddress().getPort() + "/res";
            Templates httpDocTpl = strictFactory.newTemplates(new StreamSource(new StringReader("""
                    <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                        <xsl:template match="/"><out><xsl:value-of select="doc('%s')/root"/></out></xsl:template>
                    </xsl:stylesheet>
                    """.formatted(httpBase))));
            assertThatThrownBy(() -> transform(httpDocTpl, "<seed/>"))
                    .isInstanceOf(TransformerException.class)
                    .satisfies(e -> assertHasDynamicErrorCode(e, "FODC0002"));

            Templates httpUnparsedTpl = strictFactory.newTemplates(new StreamSource(new StringReader("""
                    <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                        <xsl:template match="/"><out><xsl:value-of select="unparsed-text('%s')"/></out></xsl:template>
                    </xsl:stylesheet>
                    """.formatted(httpBase))));
            assertThatThrownBy(() -> transform(httpUnparsedTpl, "<seed/>"))
                    .isInstanceOf(TransformerException.class)
                    .satisfies(e -> assertHasDynamicErrorCode(e, "FOUT1170"));

            Templates httpStreamTpl = strictFactory.newTemplates(new StreamSource(new StringReader("""
                    <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                        <xsl:template match="/">
                            <xsl:source-document href="%s" streamable="yes">
                                <out><xsl:value-of select="/root"/></out>
                            </xsl:source-document>
                        </xsl:template>
                    </xsl:stylesheet>
                    """.formatted(httpBase))));
            assertThatThrownBy(() -> transform(httpStreamTpl, "<seed/>"))
                    .isInstanceOf(TransformerException.class)
                    .satisfies(e -> assertHasDynamicErrorCode(e, "FODC0002"));

            assertThat(httpHits.get()).isZero();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void testStrictSecureBlocksSerializationParameterDocumentAndXPathExternalInputs(@TempDir Path tempDir) throws Exception {
        Path paramDoc = tempDir.resolve("ser-params.xml");
        Files.writeString(paramDoc, """
                <output:serialization-parameters xmlns:output="http://www.w3.org/2010/xslt-xquery-serialization">
                    <output:method value="xml"/>
                </output:serialization-parameters>
                """, StandardCharsets.UTF_8);

        DagnyTransformerFactory strictFactory = new DagnyTransformerFactory();
        strictFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);

        String xslOutputParamXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output parameter-document="%s"/>
                    <xsl:template match="/"><out/></xsl:template>
                </xsl:stylesheet>
                """.formatted(paramDoc.toUri());
        assertThatThrownBy(() -> strictFactory.newTemplates(new StreamSource(new StringReader(xslOutputParamXslt))))
                .isInstanceOf(TransformerConfigurationException.class)
                .satisfies(e -> assertHasDynamicErrorCode(e, "SEPM0016"));

        String resultDocParamXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:result-document href="%s" parameter-document="%s">
                            <out/>
                        </xsl:result-document>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(tempDir.resolve("out.xml").toUri(), paramDoc.toUri());
        Templates resultDocTpl = strictFactory.newTemplates(new StreamSource(new StringReader(resultDocParamXslt)));
        assertThatThrownBy(() -> transform(resultDocTpl, "<seed/>"))
                .isInstanceOf(TransformerException.class)
                .satisfies(e -> assertHasDynamicErrorCode(e, "SEPM0016"));

        Path xmlFile = tempDir.resolve("xpath-doc.xml");
        Files.writeString(xmlFile, "<root>XPATH_FILE_SECRET</root>", StandardCharsets.UTF_8);

        DagnyXPathFactory strictXpathFactory = new DagnyXPathFactory();
        strictXpathFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        XPath xpath = strictXpathFactory.newXPath();

        assertThatThrownBy(() -> xpath.evaluate("/root", new StreamSource(xmlFile.toUri().toString())))
                .isInstanceOf(XPathExpressionException.class);
        assertThatThrownBy(() -> xpath.evaluate("/root", new InputSource(xmlFile.toUri().toString())))
                .isInstanceOf(XPathExpressionException.class);

        AtomicInteger xpathHits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/xpath.xml", exchange -> {
            xpathHits.incrementAndGet();
            byte[] body = "<root>HTTP_XPATH</root>".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/xpath.xml";
            assertThatThrownBy(() -> xpath.evaluate("/root", new StreamSource(url)))
                    .isInstanceOf(XPathExpressionException.class);
            assertThat(xpathHits.get()).isZero();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void testRegisteredResourcesRemainAccessibleUnderStrictSecure(@TempDir Path tempDir) throws Exception {
        Path docFile = tempDir.resolve("reg-doc.xml");
        Files.writeString(docFile, "<root>ALLOWED_REGISTERED_XML</root>", StandardCharsets.UTF_8);
        Path txtFile = tempDir.resolve("reg-text.txt");
        Files.writeString(txtFile, "ALLOWED_REGISTERED_TEXT", StandardCharsets.UTF_8);

        DagnyTransformerFactory strictFactory = new DagnyTransformerFactory();
        strictFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <result>
                            <doc><xsl:value-of select="doc('urn:dagny:registered.xml')/root"/></doc>
                            <text avail="{unparsed-text-available('urn:dagny:registered.txt')}"><xsl:value-of select="unparsed-text('urn:dagny:registered.txt')"/></text>
                            <stream avail="{stream-available('urn:dagny:registered.xml')}">
                                <xsl:source-document href="urn:dagny:registered.xml" streamable="yes">
                                    <xsl:value-of select="/root"/>
                                </xsl:source-document>
                            </stream>
                        </result>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Templates tpl = strictFactory.newTemplates(new StreamSource(new StringReader(xslt)));
        DagnyTransformer dt = (DagnyTransformer) tpl.newTransformer();
        dt.getController().registerResource("urn:dagny:registered.xml", docFile, "UTF-8", "application/xml");
        dt.getController().registerResource("urn:dagny:registered.txt", txtFile, "UTF-8", "text/plain");

        StringWriter out = new StringWriter();
        dt.transform(new StreamSource(new StringReader("<seed/>")), new StreamResult(out));
        assertThat(out.toString())
                .contains("<doc>ALLOWED_REGISTERED_XML</doc>")
                .contains("<text avail=\"true\">ALLOWED_REGISTERED_TEXT</text>")
                .contains("<stream avail=\"true\">ALLOWED_REGISTERED_XML</stream>");
    }

    @Test
    void testParseXmlFragmentEnforcesPolicyMaxAttributeSize() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:param name="frag" as="xs:string" xmlns:xs="http://www.w3.org/2001/XMLSchema"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="string-length(parse-xml-fragment($frag)/item/@a)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory smallLimitFactory = new DagnyTransformerFactory();
        smallLimitFactory.setSecurityPolicy(new XmlSecurityPolicy(
                true, java.util.Set.of(), java.util.Set.of(), java.util.Set.of(),
                XmlSecurityPolicy.SECURE_MAX_ENTITY_COUNT, XmlSecurityPolicy.SECURE_MAX_ENTITY_DEPTH, 64));
        Templates smallTpl = smallLimitFactory.newTemplates(new StreamSource(new StringReader(xslt)));

        Transformer okTr = smallTpl.newTransformer();
        okTr.setParameter("frag", "<item a='" + "x".repeat(32) + "'/>");
        StringWriter okOut = new StringWriter();
        okTr.transform(new StreamSource(new StringReader("<seed/>")), new StreamResult(okOut));
        assertThat(okOut.toString()).contains("<out>32</out>");

        Transformer failTr = smallTpl.newTransformer();
        failTr.setParameter("frag", "<item a='" + "x".repeat(128) + "'/>");
        assertThatThrownBy(() -> failTr.transform(new StreamSource(new StringReader("<seed/>")), new StreamResult(new StringWriter())))
                .isInstanceOf(TransformerException.class);

        DagnyTransformerFactory strictFactory = new DagnyTransformerFactory();
        strictFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        Templates strictTpl = strictFactory.newTemplates(new StreamSource(new StringReader(xslt)));
        Transformer strictFailTr = strictTpl.newTransformer();
        strictFailTr.setParameter("frag", "<item a='" + "x".repeat(XmlSecurityPolicy.SECURE_MAX_ATTRIBUTE_SIZE + 1024) + "'/>");
        assertThatThrownBy(() -> strictFailTr.transform(new StreamSource(new StringReader("<seed/>")), new StreamResult(new StringWriter())))
                .isInstanceOf(TransformerException.class);
    }

    @Test
    void testXPathFactorySecureProcessingBlocksXxe(@TempDir Path tempDir) throws Exception {
        Path secretFile = tempDir.resolve("xpath-secret.txt");
        String secret = "XPATH_SECRET_777";
        Files.writeString(secretFile, secret, StandardCharsets.UTF_8);

        String xxeXml = """
                <!DOCTYPE root [ <!ENTITY xxe SYSTEM "%s"> ]>
                <root>&xxe;</root>
                """.formatted(secretFile.toUri());

        DagnyXPathFactory xpathFactory = new DagnyXPathFactory();
        xpathFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        XPath xpath = xpathFactory.newXPath();

        assertThatThrownBy(() -> xpath.evaluate("/root", new InputSource(new StringReader(xxeXml))))
                .isInstanceOf(XPathExpressionException.class);

        xpath.setXPathVariableResolver(q -> "xml".equals(q.getLocalPart()) ? xxeXml : null);
        assertThatThrownBy(() -> xpath.evaluate("parse-xml($xml)/root", (Object) null))
                .isInstanceOf(XPathExpressionException.class);
    }
}
