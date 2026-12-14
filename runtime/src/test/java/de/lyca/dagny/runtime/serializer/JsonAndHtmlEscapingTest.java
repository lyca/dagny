// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import static org.assertj.core.api.Assertions.assertThat;

import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringWriter;
import java.util.Map;
import java.util.Set;

public class JsonAndHtmlEscapingTest {

    private static OutputProperties jsonProps(String encoding, Map<String, String> charMaps) {
        return new OutputProperties(
                "json", false, Set.of(), null, null, encoding, false, null, true, null,
                "1.0", charMaps, true, true, false, null, false, false, null
        );
    }

    private static OutputProperties htmlProps(Map<String, String> charMaps) {
        return new OutputProperties(
                "html", false, Set.of(), null, null, "UTF-8", false, null, true, null,
                "5.0", charMaps, true, true, false, "5.0", false, false, null
        );
    }

    @Test
    void testJsonEscapingControlCharsAndSlashes() {
        StringBuilder sb = new StringBuilder();
        JsonSerializationSupport.escapeJsonString("a\"b\\c/d\b\f\n\r\t\u0000\u0001\u001F", sb);
        assertThat(sb.toString()).isEqualTo("\"a\\\"b\\\\c\\/d\\b\\f\\n\\r\\t\\u0000\\u0001\\u001f\"");

        // serializeJson(Sequence, props) does not escape '/'
        String seqJson = JsonSerializationSupport.serializeJson(
                Sequence.of(new StringValue("http://example.org/a/b")), jsonProps("UTF-8", Map.of()));
        assertThat(seqJson).isEqualTo("\"http://example.org/a/b\"");

        // serializeJson(Item, props) escapes '/'
        String itemJson = JsonSerializationSupport.serializeJson(
                new StringValue("http://example.org/a/b"), jsonProps("UTF-8", Map.of()));
        assertThat(itemJson).isEqualTo("\"http:\\/\\/example.org\\/a\\/b\"");
    }

    @Test
    void testJsonEscapingWithCharacterMapsAndSupplementaryCodepoints() {
        Map<String, String> charMaps = Map.of(
                "\uD83D\uDE00", ":smile:",
                "/", "SLASH",
                "\u00A0", " "
        );

        StringBuilder sb = new StringBuilder();
        JsonSerializationSupport.escapeJsonString("hi \uD83D\uDE00 a/b\u00A0\"ok\"", sb, charMaps);
        assertThat(sb.toString()).isEqualTo("\"hi :smile: aSLASHb \\\"ok\\\"\"");

        // Via full JSON serialization path
        String json = JsonSerializationSupport.serializeJson(
                new StringValue("emoji=\uD83D\uDE00"), jsonProps("UTF-8", charMaps));
        assertThat(json).isEqualTo("\"emoji=:smile:\"");
    }

    @Test
    void testJsonEscapingWithAsciiAndCustomEncodings() {
        // US-ASCII: non-ASCII BMP and supplementary codepoints escaped as lowercase backslash-u hex (surrogate pair for >FFFF)
        String ascii = JsonSerializationSupport.serializeJson(
                new StringValue("caf\u00E9 \u20AC \uD83D\uDE00"), jsonProps("US-ASCII", Map.of()));
        assertThat(ascii).isEqualTo("\"caf\\u00e9 \\u20ac \\ud83d\\ude00\"");

        // ISO-8859-1: Latin-1 stays unescaped, Euro and Emoji are escaped
        String latin1 = JsonSerializationSupport.serializeJson(
                new StringValue("caf\u00E9 \u20AC \uD83D\uDE00"), jsonProps("ISO-8859-1", Map.of()));
        assertThat(latin1).isEqualTo("\"caf\u00E9 \\u20ac \\ud83d\\ude00\"");

        // Custom CharsetEncoder (ISO-8859-2): 'š' (U+0161) stays unescaped, Emoji escaped
        String latin2 = JsonSerializationSupport.serializeJson(
                new StringValue("a\u0161\uD83D\uDE00b"), jsonProps("ISO-8859-2", Map.of()));
        assertThat(latin2).isEqualTo("\"a\u0161\\ud83d\\ude00b\"");
    }

    @Test
    void testHtmlUriAttributeAsciiFastPathAndBulkWrite() throws IOException {
        CountingAppendable sink = new CountingAppendable();
        HtmlSerializationSupport.writeEscapedUriAttribute(sink, htmlProps(Map.of()), "https://example.org/path?x=1");
        assertThat(sink.toString()).isEqualTo("https://example.org/path?x=1");
        assertThat(sink.charAppends).isZero();
        assertThat(sink.sliceAppends).isEqualTo(1);
    }

    @Test
    void testHtmlUriAttributeUtf8PercentEncodingAndNfc() throws IOException {
        StringBuilder out = new StringBuilder();
        // 2-byte (U+00E5), 3-byte (U+20AC), 4-byte supplementary (U+1F600), decomposed NFC (a + U+030A -> U+00E5)
        HtmlSerializationSupport.writeEscapedUriAttribute(
                out, htmlProps(Map.of()),
                "http://example.org/\u00E5/\u20AC/\uD83D\uDE00/a\u030A?a=1&b=\"2\"<3>\r\n\t\u0001");
        assertThat(out.toString()).isEqualTo(
                "http://example.org/%C3%A5/%E2%82%AC/%F0%9F%98%80/%C3%A5?a=1&amp;b=&#34;2&#34;&lt;3&gt;&#xD;&#xA;&#x9;&#1;");
    }

    @Test
    void testHtmlUriAttributeSupplementaryCharacterMap() {
        Map<String, String> charMaps = Map.of(
                "\uD83D\uDE00", "SMILE",
                "\u00E5", "aa"
        );
        StringWriter sw = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(sw, htmlProps(charMaps));
        serializer.startElement("a");
        serializer.attribute("href", "http://example.org/\uD83D\uDE00/\u00E5/\u20AC");
        serializer.endElement();
        serializer.ensureDocumentEnded();

        // Supplementary U+1F600 and BMP U+00E5 replaced via char-map; unmapped U+20AC percent-encoded
        assertThat(sw.toString()).isEqualTo("<a href=\"http://example.org/SMILE/aa/%E2%82%AC\"></a>");
    }

    private static final class CountingAppendable implements Appendable {
        final StringBuilder sb = new StringBuilder();
        int charAppends = 0;
        int sliceAppends = 0;

        @Override
        public Appendable append(CharSequence csq) {
            sb.append(csq);
            return this;
        }

        @Override
        public Appendable append(CharSequence csq, int start, int end) {
            sliceAppends++;
            sb.append(csq, start, end);
            return this;
        }

        @Override
        public Appendable append(char c) {
            charAppends++;
            sb.append(c);
            return this;
        }

        @Override
        public String toString() {
            return sb.toString();
        }
    }
}
