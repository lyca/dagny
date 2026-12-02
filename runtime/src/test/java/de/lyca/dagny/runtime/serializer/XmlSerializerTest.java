// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringWriter;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

public class XmlSerializerTest {

    @Test
    void testHtmlHrefUriEscaping() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "html", false, null, null, null, "UTF-8", false, null, true, null, "1.0", null, true, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);
        serializer.startElement("a");
        serializer.attribute("href", "http://example.org/\u00e5rsrapport");
        serializer.endElement();
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo("<a href=\"http://example.org/%C3%A5rsrapport\"></a>");
    }

    @Test
    void testXhtmlSrcUriEscapingWithNfcNormalization() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "xhtml", false, null, null, null, "UTF-8", false, null, true, null, "1.0", null, true, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);
        serializer.startElement("img");
        // 'a' followed by combining ring above U+030A -> normalized to '\u00e5' (%C3%A5)
        serializer.attribute("src", "http://example.org/a\u030Ar");
        serializer.endElement();
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo("<img src=\"http://example.org/%C3%A5r\" />");
    }

    @Test
    void testEscapeUriAttributesDisabled() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "html", false, null, null, null, "UTF-8", false, null, true, null, "1.0", null, false, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);
        serializer.startElement("a");
        serializer.attribute("href", "http://example.org/\u00e5rsrapport");
        serializer.endElement();
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo("<a href=\"http://example.org/\u00e5rsrapport\"></a>");
    }

    @Test
    void testNonUriAttributeNotEscaped() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "html", false, null, null, null, "UTF-8", false, null, true, null, "1.0", null, true, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);
        serializer.startElement("a");
        serializer.attribute("title", "\u00e5rsrapport");
        serializer.endElement();
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo("<a title=\"\u00e5rsrapport\"></a>");
    }

    @Test
    void testQuoteEscapingInHtmlAttributes() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "html", false, null, null, null, "UTF-8", false, null, true, null, "1.0", null, true, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);
        serializer.startElement("a");
        serializer.attribute("href", "test?a=\"b\"");
        serializer.endElement();
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo("<a href=\"test?a=&#34;b&#34;\"></a>");
    }

    @Test
    void testHtmlDoctypeAndSelfClosingTags() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "html", false, null, null, null, "UTF-8", false, null, true, null, "1.0", null, true, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);
        serializer.startElement("html");
        serializer.startElement("head");
        serializer.startElement("title");
        serializer.characters("Test Title");
        serializer.endElement("title");
        serializer.endElement("head");
        serializer.startElement("body");
        serializer.startElement("br");
        serializer.endElement("br");
        serializer.startElement("hr");
        serializer.endElement("hr");
        serializer.startElement("input");
        serializer.attribute("type", "text");
        serializer.endElement("input");
        serializer.endElement("body");
        serializer.endElement("html");
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo(
                "<html><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=UTF-8\"><title>Test Title</title></head>" +
                "<body><br><hr><input type=\"text\"></body></html>"
        );
    }

    @Test
    void testHtmlMetaNotDuplicatedWhenAlreadySpecified() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "html", false, null, null, null, "UTF-8", false, null, true, null, "1.0", null, true, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);
        serializer.startElement("html");
        serializer.startElement("head");
        serializer.startElement("meta");
        serializer.attribute("http-equiv", "Content-Type");
        serializer.attribute("content", "text/html; charset=ISO-8859-1");
        serializer.endElement("meta");
        serializer.startElement("title");
        serializer.characters("Test");
        serializer.endElement("title");
        serializer.endElement("head");
        serializer.endElement("html");
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo(
                "<html><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=ISO-8859-1\"><title>Test</title></head></html>"
        );
    }

    @Test
    void testHtmlIncludeContentTypeFalse() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "html", false, null, null, null, "UTF-8", false, null, true, null, "1.0", null, true, true, false
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);
        serializer.startElement("html");
        serializer.startElement("head");
        serializer.startElement("title");
        serializer.characters("Test");
        serializer.endElement("title");
        serializer.endElement("head");
        serializer.endElement("html");
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo(
                "<html><head><title>Test</title></head></html>"
        );
    }

    @Test
    void testCdataAdjacentTextMerged() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "xml", false, Set.of("code"), null, null, "UTF-8", false, null, true, null, "1.0", null, true, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);
        serializer.startElement("code");
        serializer.characters("part1");
        serializer.characters("part2");
        serializer.endElement("code");
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo("<code><![CDATA[part1part2]]></code>");
    }

    @Test
    void testCdataSplitClosingMarker() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "xml", false, Set.of("code"), null, null, "UTF-8", false, null, true, null, "1.0", null, true, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);
        serializer.startElement("code");
        serializer.characters("foo]]");
        serializer.characters(">bar");
        serializer.endElement("code");
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo("<code><![CDATA[foo]]]]><![CDATA[>bar]]></code>");
    }

    @Test
    void testCdataDisableOutputEscapingInterruption() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "xml", false, Set.of("code"), null, null, "UTF-8", false, null, true, null, "1.0", null, true, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);
        serializer.startElement("code");
        serializer.characters("hello");
        serializer.characters("&", true);
        serializer.characters("world");
        serializer.endElement("code");
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo("<code><![CDATA[hello]]>&<![CDATA[world]]></code>");
    }

    @Test
    void testCdataUnencodableCharAscii() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "xml", false, Set.of("code"), null, null, "US-ASCII", false, null, true, null, "1.0", null, true, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);
        serializer.startElement("code");
        serializer.characters("foo ª bar");
        serializer.endElement("code");
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo("<code><![CDATA[foo ]]>&#xaa;<![CDATA[ bar]]></code>");
    }

    @Test
    void testCdataCharacterMapNotAppliedInCdata() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "xml", false, Set.of("code"), null, null, "UTF-8", false, null, true, null, "1.0", Map.of("&", "[AND]"), true, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);
        serializer.startElement("code");
        serializer.characters("a & b");
        serializer.endElement("code");
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo("<code><![CDATA[a & b]]></code>");
    }

    @Test
    void testCdataExpandedQNameMatching() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "xml", false, Set.of("Q{http://example.com}item"), null, null, "UTF-8", false, null, true, null, "1.0", null, true, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);

        // Matching namespace and localName -> CDATA
        serializer.startElement("ns", "item", "http://example.com");
        serializer.characters("in-cdata");
        serializer.endElement("ns", "item");

        // Same local name but no namespace -> regular text
        serializer.startElement("item");
        serializer.characters("no-cdata");
        serializer.endElement("item");

        // Same local name but different namespace -> regular text
        serializer.startElement("other", "item", "http://other.com");
        serializer.characters("no-cdata-2");
        serializer.endElement("other", "item");

        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo(
                "<ns:item xmlns:ns=\"http://example.com\"><![CDATA[in-cdata]]></ns:item><item>no-cdata</item><other:item xmlns:other=\"http://other.com\">no-cdata-2</other:item>"
        );
    }

    @Test
    void testCdataDefaultNamespaceMatching() {
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "xml", false, Set.of("Q{http://example.com}item"), null, null, "UTF-8", false, null, true, null, "1.0", null, true, true
        );
        XmlSerializer serializer = new XmlSerializer(sw, props);

        // Unprefixed element in default namespace -> matches Q{http://example.com}item
        serializer.startElement("", "item", "http://example.com");
        serializer.characters("default-ns-cdata");
        serializer.endElement("", "item");
        serializer.ensureDocumentEnded();

        assertThat(sw.toString()).isEqualTo("<item xmlns=\"http://example.com\"><![CDATA[default-ns-cdata]]></item>");
    }
}
