package de.lyca.dagny.runtime.serializer;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringWriter;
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
}
