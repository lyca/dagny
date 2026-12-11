// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.loader;

import com.sun.net.httpserver.HttpServer;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.xml.stream.XMLStreamException;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XmlSecurityPolicyTest {

    @Test
    @DisplayName("Preset policies enforce expected defaults and strict bounds")
    void testPresetsAndProtocolParsing() {
        assertThat(XmlSecurityPolicy.DEFAULT.secureProcessing()).isFalse();
        assertThat(XmlSecurityPolicy.DEFAULT.allowsExternalDtd("file")).isTrue();
        assertThat(XmlSecurityPolicy.DEFAULT.allowsExternalDtd("FILE")).isTrue();
        assertThat(XmlSecurityPolicy.DEFAULT.allowsExternalDtd("http")).isFalse();
        assertThat(XmlSecurityPolicy.DEFAULT.allowsExternalDtd("https")).isFalse();
        assertThat(XmlSecurityPolicy.DEFAULT.allowsExternalStylesheet("file")).isTrue();
        assertThat(XmlSecurityPolicy.DEFAULT.allowsExternalStylesheet("http")).isTrue();
        assertThat(XmlSecurityPolicy.DEFAULT.allowsAnyExternalResource()).isTrue();
        assertThat(XmlSecurityPolicy.DEFAULT.allowsExternalResource("file")).isTrue();
        assertThat(XmlSecurityPolicy.DEFAULT.allowsExternalResource("http")).isTrue();
        assertThat(XmlSecurityPolicy.DEFAULT.accessExternalResources()).isEqualTo("all");
        assertThat(XmlSecurityPolicy.DEFAULT.maxEntityCount()).isEqualTo(10_000);
        assertThat(XmlSecurityPolicy.DEFAULT.maxEntityDepth()).isEqualTo(64);

        assertThat(XmlSecurityPolicy.STRICT_SECURE.secureProcessing()).isTrue();
        assertThat(XmlSecurityPolicy.STRICT_SECURE.allowsAnyExternalDtd()).isFalse();
        assertThat(XmlSecurityPolicy.STRICT_SECURE.allowsExternalDtd("file")).isFalse();
        assertThat(XmlSecurityPolicy.STRICT_SECURE.allowsExternalDtd("http")).isFalse();
        assertThat(XmlSecurityPolicy.STRICT_SECURE.allowsAnyExternalStylesheet()).isFalse();
        assertThat(XmlSecurityPolicy.STRICT_SECURE.allowsExternalStylesheet("file")).isFalse();
        assertThat(XmlSecurityPolicy.STRICT_SECURE.allowsAnyExternalResource()).isFalse();
        assertThat(XmlSecurityPolicy.STRICT_SECURE.allowsExternalResource("file")).isFalse();
        assertThat(XmlSecurityPolicy.STRICT_SECURE.allowsExternalResource("http")).isFalse();
        assertThat(XmlSecurityPolicy.STRICT_SECURE.accessExternalResources()).isEmpty();
        assertThat(XmlSecurityPolicy.STRICT_SECURE.maxEntityCount()).isEqualTo(1_000);
        assertThat(XmlSecurityPolicy.STRICT_SECURE.maxEntityDepth()).isEqualTo(16);

        XmlSecurityPolicy customRes = XmlSecurityPolicy.STRICT_SECURE.withAllowedExternalResources("file");
        assertThat(customRes.allowsExternalResource("file")).isTrue();
        assertThat(customRes.allowsExternalResource("http")).isFalse();
        assertThat(customRes.accessExternalResources()).isEqualTo("file");

        assertThat(XmlSecurityPolicy.parseProtocolList("")).isEmpty();
        assertThat(XmlSecurityPolicy.parseProtocolList(null)).isEmpty();
        assertThat(XmlSecurityPolicy.parseProtocolList("  file , HTTPS ")).containsExactlyInAnyOrder("file", "https");
        assertThat(XmlSecurityPolicy.parseProtocolList("file, all")).isEqualTo(Set.of("all"));
        assertThat(XmlSecurityPolicy.formatProtocolList(Set.of("https", "file"))).isEqualTo("file,https");
        assertThat(XmlSecurityPolicy.formatProtocolList(Set.of())).isEmpty();
    }

    @Test
    @DisplayName("STRICT_SECURE blocks local file:// and relative external XXE")
    void testStrictSecureBlocksLocalFileXxe(@TempDir Path tempDir) throws Exception {
        Path secretFile = tempDir.resolve("secret.txt");
        Files.writeString(secretFile, "TOP_SECRET_DATA_12345");

        String xxeFileUri = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE root [
                    <!ENTITY xxe SYSTEM "%s">
                ]>
                <root>&xxe;</root>
                """.formatted(secretFile.toUri().toASCIIString());

        XmlTreeLoader strictLoader = new XmlTreeLoader(XmlSecurityPolicy.STRICT_SECURE);
        assertThatThrownBy(() -> strictLoader.load(new StringReader(xxeFileUri)))
                .isInstanceOf(XMLStreamException.class);

        String xxeRelative = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE root [
                    <!ENTITY xxe SYSTEM "secret.txt">
                ]>
                <root>&xxe;</root>
                """;
        assertThatThrownBy(() -> strictLoader.load(new StringReader(xxeRelative), null, tempDir.resolve("doc.xml").toUri().toASCIIString()))
                .isInstanceOf(XMLStreamException.class);

        // External parameter entity / DTD over file:// must not define entities in STRICT_SECURE
        Path externalDtd = tempDir.resolve("ext.dtd");
        Files.writeString(externalDtd, "<!ENTITY extSecret \"LEAKED_FROM_DTD\">");
        String extDtdDoc = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE root SYSTEM "%s">
                <root>&extSecret;</root>
                """.formatted(externalDtd.toUri().toASCIIString());
        assertThatThrownBy(() -> strictLoader.load(new StringReader(extDtdDoc)))
                .isInstanceOf(XMLStreamException.class);

        // DEFAULT permits local file DTDs/entities needed by W3C DTD tests
        XmlTreeLoader defaultLoader = new XmlTreeLoader(XmlSecurityPolicy.DEFAULT);
        FlatNodeStore localAllowed = defaultLoader.load(new StringReader(xxeFileUri));
        int root = localAllowed.getFirstChild(localAllowed.getDocumentNode());
        assertThat(localAllowed.getStringValue(root)).isEqualTo("TOP_SECRET_DATA_12345");
    }

    @Test
    @DisplayName("DEFAULT and STRICT_SECURE block HTTP SSRF XXE without making any network request")
    void testSsrfXxeBlockedInDefaultAndStrictSecure() throws Exception {
        AtomicBoolean serverContacted = new AtomicBoolean(false);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/secret", exchange -> {
                serverContacted.set(true);
                byte[] body = "SSRF_LEAKED".getBytes();
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            int port = server.getAddress().getPort();

            String ssrfEntityXml = """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <!DOCTYPE root [
                        <!ENTITY xxe SYSTEM "http://127.0.0.1:%d/secret">
                    ]>
                    <root>&xxe;</root>
                    """.formatted(port);

            XmlTreeLoader defaultLoader = new XmlTreeLoader(XmlSecurityPolicy.DEFAULT);
            assertThatThrownBy(() -> defaultLoader.load(new StringReader(ssrfEntityXml)))
                    .isInstanceOf(XMLStreamException.class);
            assertThat(serverContacted.get()).isFalse();

            XmlTreeLoader strictLoader = new XmlTreeLoader(XmlSecurityPolicy.STRICT_SECURE);
            assertThatThrownBy(() -> strictLoader.load(new StringReader(ssrfEntityXml)))
                    .isInstanceOf(XMLStreamException.class);
            assertThat(serverContacted.get()).isFalse();

            String ssrfDtdXml = """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <!DOCTYPE root SYSTEM "http://127.0.0.1:%d/secret">
                    <root>hello</root>
                    """.formatted(port);
            assertThatThrownBy(() -> defaultLoader.load(new StringReader(ssrfDtdXml)))
                    .isInstanceOf(XMLStreamException.class);
            assertThat(serverContacted.get()).isFalse();
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("Non-file schemes such as jar: and malformed external URIs fail closed")
    void testNonFileSchemesAndMalformedUrisBlocked() {
        String jarXxe = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE root [
                    <!ENTITY xxe SYSTEM "jar:file:///nonexistent.jar!/secret.txt">
                ]>
                <root>&xxe;</root>
                """;
        XmlTreeLoader defaultLoader = new XmlTreeLoader(XmlSecurityPolicy.DEFAULT);
        assertThatThrownBy(() -> defaultLoader.load(new StringReader(jarXxe)))
                .isInstanceOf(XMLStreamException.class);

        String malformedXxe = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE root [
                    <!ENTITY xxe SYSTEM "http://[::1">
                ]>
                <root>&xxe;</root>
                """;
        assertThatThrownBy(() -> defaultLoader.load(new StringReader(malformedXxe)))
                .isInstanceOf(XMLStreamException.class);
    }

    @Test
    @DisplayName("Billion Laughs exponential entity expansion aborts fast in both DEFAULT and STRICT_SECURE")
    void testBillionLaughsBlocked() {
        String billionLaughs = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE lolz [
                    <!ENTITY lol "lol">
                    <!ENTITY lol1 "&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;">
                    <!ENTITY lol2 "&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;">
                    <!ENTITY lol3 "&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;">
                    <!ENTITY lol4 "&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;">
                    <!ENTITY lol5 "&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;">
                    <!ENTITY lol6 "&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;">
                    <!ENTITY lol7 "&lol6;&lol6;&lol6;&lol6;&lol6;&lol6;&lol6;&lol6;&lol6;&lol6;">
                    <!ENTITY lol8 "&lol7;&lol7;&lol7;&lol7;&lol7;&lol7;&lol7;&lol7;&lol7;&lol7;">
                    <!ENTITY lol9 "&lol8;&lol8;&lol8;&lol8;&lol8;&lol8;&lol8;&lol8;&lol8;&lol8;">
                ]>
                <lolz>&lol9;</lolz>
                """;

        XmlTreeLoader defaultLoader = new XmlTreeLoader(XmlSecurityPolicy.DEFAULT);
        assertThatThrownBy(() -> defaultLoader.load(new StringReader(billionLaughs)))
                .isInstanceOf(XMLStreamException.class);

        XmlTreeLoader strictLoader = new XmlTreeLoader(XmlSecurityPolicy.STRICT_SECURE);
        assertThatThrownBy(() -> strictLoader.load(new StringReader(billionLaughs)))
                .isInstanceOf(XMLStreamException.class);
    }

    @Test
    @DisplayName("Internal entities within limits remain functional in STRICT_SECURE")
    void testBenignInternalEntitiesAllowedInStrictSecure() throws Exception {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE root [
                    <!ENTITY greeting "Hello Dagny">
                ]>
                <root>&greeting;</root>
                """;
        XmlTreeLoader strictLoader = new XmlTreeLoader(XmlSecurityPolicy.STRICT_SECURE);
        FlatNodeStore store = strictLoader.load(new StringReader(xml));
        int root = store.getFirstChild(store.getDocumentNode());
        assertThat(root).isNotEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getStringValue(root)).isEqualTo("Hello Dagny");
    }

    @Test
    @DisplayName("SafeHttpLoader enforces policy, bounded redirects, and scheme validation on redirects")
    void testSafeHttpLoaderPolicyAndRedirects() throws Exception {
        AtomicBoolean contacted = new AtomicBoolean(false);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/ok", exchange -> {
                contacted.set(true);
                byte[] body = "<ok/>".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/xml; charset=UTF-8");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.createContext("/redir-ok", exchange -> {
                exchange.getResponseHeaders().add("Location", "/ok");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            });
            server.createContext("/redir-file", exchange -> {
                exchange.getResponseHeaders().add("Location", "file:///etc/passwd");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            });
            server.createContext("/redir-loop", exchange -> {
                exchange.getResponseHeaders().add("Location", "/redir-loop");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            });
            server.start();
            int port = server.getAddress().getPort();

            URI okUri = URI.create("http://127.0.0.1:" + port + "/ok");
            assertThatThrownBy(() -> SafeHttpLoader.openStream(okUri, XmlSecurityPolicy.STRICT_SECURE))
                    .isInstanceOf(IOException.class);
            assertThat(contacted.get()).isFalse();

            try (InputStream in = SafeHttpLoader.openStream(
                    URI.create("http://127.0.0.1:" + port + "/redir-ok"), XmlSecurityPolicy.DEFAULT)) {
                assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("<ok/>");
            }
            assertThat(contacted.get()).isTrue();

            SafeHttpLoader.HttpResponse resp = SafeHttpLoader.readAllBytes(okUri, XmlSecurityPolicy.DEFAULT);
            assertThat(new String(resp.bytes(), StandardCharsets.UTF_8)).isEqualTo("<ok/>");
            assertThat(resp.contentType()).contains("UTF-8");

            assertThatThrownBy(() -> SafeHttpLoader.readAllBytes(
                    URI.create("http://127.0.0.1:" + port + "/redir-file"), XmlSecurityPolicy.DEFAULT))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("scheme");

            assertThatThrownBy(() -> SafeHttpLoader.readAllBytes(
                    URI.create("http://127.0.0.1:" + port + "/redir-loop"), XmlSecurityPolicy.DEFAULT))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("redirects");
        } finally {
            server.stop(0);
        }
    }
}
