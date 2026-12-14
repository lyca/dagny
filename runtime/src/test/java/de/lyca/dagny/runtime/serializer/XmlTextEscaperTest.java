// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.runtime.error.DynamicError;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public class XmlTextEscaperTest {

    private static OutputProperties props(String method, String version, String encoding,
                                          Map<String, String> charMaps, String htmlVersion, String normalizationForm) {
        return new OutputProperties(
                method, false, Set.of(), null, null, encoding, false, null, true, null,
                version, charMaps, true, true, false, htmlVersion, false, false, normalizationForm
        );
    }

    @Test
    void testCharMapTableLookupAndSupplementaryCodepoints() {
        assertThat(CharMapTable.from(null)).isNull();
        assertThat(CharMapTable.from(Map.of())).isNull();
        assertThat(CharMapTable.from(Map.of("ab", "ignored"))).isNull();

        Map<String, String> map = new LinkedHashMap<>();
        map.put("\u0000", "[NUL]");
        map.put("&", "[AMP]");
        map.put("z", "");
        map.put("\u00A0", "&nbsp;");
        map.put("\uD83D\uDE00", ":smile:"); // U+1F600

        CharMapTable table = CharMapTable.from(map);
        assertThat(table).isNotNull();
        assertThat(table.get(0)).isEqualTo("[NUL]");
        assertThat(table.get('&')).isEqualTo("[AMP]");
        assertThat(table.get('z')).isEqualTo("");
        assertThat(table.get(0x00A0)).isEqualTo("&nbsp;");
        assertThat(table.get(0x1F600)).isEqualTo(":smile:");
        assertThat(table.get('a')).isNull();
        assertThat(table.get(0x1F601)).isNull();
    }

    @Test
    void testXml10EscapingAndSere0006() throws IOException {
        XmlTextEscaper escaper = new XmlTextEscaper();
        escaper.initCharsetEncoder("UTF-8");
        OutputProperties p = props("xml", "1.0", "UTF-8", Map.of(), null, null);

        StringBuilder out = new StringBuilder();
        escaper.writeEscapedText(out, p, "a < b & c > d\r\n\t");
        assertThat(out.toString()).isEqualTo("a &lt; b &amp; c &gt; d&#xD;\n\t");

        StringBuilder attrOut = new StringBuilder();
        escaper.writeEscapedAttribute(attrOut, p, "a < \"b\" & c\r\n\t\u007F");
        assertThat(attrOut.toString()).isEqualTo("a &lt; &quot;b&quot; &amp; c&#xD;&#xA;&#x9;&#127;");

        assertThatThrownBy(() -> escaper.writeEscapedText(new StringBuilder(), p, "bad\u0001char"))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("SERE0006");
    }

    @Test
    void testXml11ControlCharEscaping() throws IOException {
        XmlTextEscaper escaper = new XmlTextEscaper();
        escaper.initCharsetEncoder("UTF-8");
        OutputProperties p = props("xml", "1.1", "UTF-8", Map.of(), null, null);

        StringBuilder out = new StringBuilder();
        escaper.writeEscapedText(out, p, "x\u0001\u007F\u0085\u009F\u2028y");
        assertThat(out.toString()).isEqualTo("x&#1;&#127;&#133;&#159;&#8232;y");

        StringBuilder attrOut = new StringBuilder();
        escaper.writeEscapedAttribute(attrOut, p, "a\u0001\u0085\u2028b");
        assertThat(attrOut.toString()).isEqualTo("a&#1;&#133;&#8232;b");
    }

    @Test
    void testHtml4VsHtml5ControlChars0x7FTo0x9F() throws IOException {
        XmlTextEscaper escaper = new XmlTextEscaper();
        escaper.initCharsetEncoder("UTF-8");

        OutputProperties html4 = props("html", "4.0", "UTF-8", Map.of(), null, null);
        assertThatThrownBy(() -> escaper.writeEscapedText(new StringBuilder(), html4, "hi\u0080there"))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("SERE0014");

        OutputProperties html5 = props("html", "5.0", "UTF-8", Map.of(), "5.0", null);
        StringBuilder out = new StringBuilder();
        escaper.writeEscapedText(out, html5, "hi\u007F\u0080\u009Fthere");
        assertThat(out.toString()).isEqualTo("hi&#x7F;&#x80;&#x9F;there");
    }

    @Test
    void testCharacterMapsWithSupplementaryAndEncoding() throws IOException {
        XmlTextEscaper escaper = new XmlTextEscaper();
        escaper.initCharsetEncoder("US-ASCII");
        Map<String, String> maps = Map.of(
                "\uD83D\uDE00", "<emoji/>",
                "&", "[AND]",
                "§", "€"
        );
        OutputProperties p = props("xml", "1.0", "US-ASCII", maps, null, null);

        StringBuilder out = new StringBuilder();
        escaper.writeEscapedText(out, p, "Hi \uD83D\uDE00 & § \u00E9!");
        // Mapped chars bypass XML escaping; unencodable chars in replacement & text become hex char refs
        assertThat(out.toString()).isEqualTo("Hi <emoji/> [AND] &#x20AC; &#xE9;!");

        // Strict text method rejects unencodable chars in text and in replacements with SERE0008
        OutputProperties textProps = props("text", "1.0", "US-ASCII", maps, null, null);
        assertThatThrownBy(() -> escaper.writeTextMethod(new StringBuilder(), textProps, "§"))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("SERE0008");
        assertThatThrownBy(() -> escaper.writeTextMethod(new StringBuilder(), textProps, "caf\u00E9"))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("SERE0008");

        StringBuilder textOut = new StringBuilder();
        escaper.writeTextMethod(textOut, textProps, "ok \uD83D\uDE00 &");
        assertThat(textOut.toString()).isEqualTo("ok <emoji/> [AND]");
    }

    @Test
    void testNormalizationWithAndWithoutCharacterMaps() throws IOException {
        XmlTextEscaper escaper = new XmlTextEscaper();
        escaper.initCharsetEncoder("UTF-8");

        // Decomposed 'e' + combining acute accent U+0301 -> NFC '\u00E9'
        OutputProperties nfcProps = props("xml", "1.0", "UTF-8", Map.of(), null, "NFC");
        StringBuilder nfcOut = new StringBuilder();
        escaper.writeEscapedText(nfcOut, nfcProps, "cafe\u0301 & ASCII");
        assertThat(nfcOut.toString()).isEqualTo("caf\u00E9 &amp; ASCII");

        // NFD: precomposed '\u00E9' -> 'e' + U+0301
        OutputProperties nfdProps = props("xml", "1.0", "UTF-8", Map.of(), null, "NFD");
        StringBuilder nfdOut = new StringBuilder();
        escaper.writeEscapedText(nfdOut, nfdProps, "caf\u00E9");
        assertThat(nfdOut.toString()).isEqualTo("cafe\u0301");

        // With character-map: unmapped spans normalized to NFC, mapped replacement NOT normalized
        OutputProperties mappedNfc = props("xml", "1.0", "UTF-8", Map.of("X", "e\u0301"), null, "NFC");
        StringBuilder mappedOut = new StringBuilder();
        escaper.writeEscapedText(mappedOut, mappedNfc, "a\u030A X a\u030A");
        assertThat(mappedOut.toString()).isEqualTo("\u00E5 e\u0301 \u00E5");
    }

    @Test
    void testCustomCharsetEncoderSupplementary() throws IOException {
        XmlTextEscaper escaper = new XmlTextEscaper();
        escaper.initCharsetEncoder("ISO-8859-2");
        OutputProperties p = props("xml", "1.0", "ISO-8859-2", Map.of(), null, null);

        StringBuilder out = new StringBuilder();
        // 'š' (U+0161) is encodable in ISO-8859-2, emoji U+1F600 is not
        escaper.writeEscapedText(out, p, "a\u0161\uD83D\uDE00b");
        assertThat(out.toString()).isEqualTo("a\u0161&#x1F600;b");
    }

    @Test
    void testBulkSpanWriteCountWithoutPerCharAppends() throws IOException {
        XmlTextEscaper escaper = new XmlTextEscaper();
        escaper.initCharsetEncoder("UTF-8");
        OutputProperties p = props("xml", "1.0", "UTF-8", Map.of(), null, null);

        CountingAppendable sink = new CountingAppendable();
        escaper.writeEscapedText(sink, p, "Hello world 1234567890 UTF-8 \u00E9 \uD83D\uDE00 plain span");
        assertThat(sink.charAppends).isZero();
        assertThat(sink.sliceAppends).isEqualTo(1);
        assertThat(sink.toString()).isEqualTo("Hello world 1234567890 UTF-8 \u00E9 \uD83D\uDE00 plain span");

        // With a character map hit in the middle, still 0 per-char appends
        OutputProperties mapped = props("xml", "1.0", "UTF-8", Map.of("\uD83D\uDE00", ":smile:"), null, null);
        CountingAppendable mappedSink = new CountingAppendable();
        escaper.writeEscapedText(mappedSink, mapped, "prefix text \uD83D\uDE00 suffix text");
        assertThat(mappedSink.charAppends).isZero();
        assertThat(mappedSink.sliceAppends).isEqualTo(2);
        assertThat(mappedSink.toString()).isEqualTo("prefix text :smile: suffix text");
    }

    @Test
    void testLarge2MbTextSerializationWithAndWithoutCharMaps() throws IOException {
        XmlTextEscaper escaper = new XmlTextEscaper();
        escaper.initCharsetEncoder("UTF-8");

        String chunk = "The quick brown fox jumps over the lazy dog 0123456789 & <tag> \u00E9 ";
        int targetLen = 2 * 1024 * 1024;
        StringBuilder inputSb = new StringBuilder(targetLen + chunk.length());
        while (inputSb.length() < targetLen) {
            inputSb.append(chunk);
        }
        String largeText = inputSb.toString();

        OutputProperties plainProps = props("xml", "1.0", "UTF-8", Map.of(), null, null);
        StringBuilder outPlain = new StringBuilder(largeText.length() + 100_000);
        escaper.writeEscapedText(outPlain, plainProps, largeText);
        assertThat(outPlain.length()).isGreaterThan(largeText.length());
        assertThat(outPlain.substring(0, 80)).contains("&amp; &lt;tag&gt;");

        OutputProperties mappedProps = props("xml", "1.0", "UTF-8", Map.of("\u00E9", "[e]"), null, null);
        StringBuilder outMapped = new StringBuilder(largeText.length() + 200_000);
        escaper.writeEscapedText(outMapped, mappedProps, largeText);
        assertThat(outMapped.substring(0, 90)).contains("&amp; &lt;tag&gt; [e]");
    }

    private static final class CountingAppendable implements Appendable {
        final StringBuilder sb = new StringBuilder();
        int charAppends = 0;
        int sliceAppends = 0;
        int seqAppends = 0;

        @Override
        public Appendable append(CharSequence csq) {
            seqAppends++;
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
