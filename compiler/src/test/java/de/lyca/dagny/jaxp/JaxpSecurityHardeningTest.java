// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import com.sun.net.httpserver.HttpServer;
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

        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        assertThat(factory.getFeature(XMLConstants.FEATURE_SECURE_PROCESSING)).isTrue();
        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_DTD)).isEqualTo("");
        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET)).isEqualTo("");

        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "file");
        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_DTD)).isEqualTo("file");
        assertThat(factory.getSecurityPolicy().secureProcessing()).isTrue();

        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, false);
        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_DTD)).isEqualTo("file");
        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET)).isEqualTo("all");

        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, null);
        assertThat(factory.getAttribute(XMLConstants.ACCESS_EXTERNAL_DTD)).isEqualTo("file");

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
