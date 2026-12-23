// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.text.Normalizer;
import java.util.BitSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UnicodeNormalizerTest {

    private static OutputProperties fullyNormalizedProps(String method, Set<String> cdataElements) {
        return new OutputProperties(
                method, false, cdataElements, null, null, "UTF-8", false, null, true, "omit",
                "1.0", Map.of(), false, true, false, null, false, false, "fully-normalized", null, Set.of()
        );
    }

    private static OutputProperties fullyNormalizedXml() {
        return fullyNormalizedProps("xml", Set.of());
    }

    @Test
    void normalizeFullyNormalizedHandlesAsciiEmptyAndStarters() {
        assertThat(UnicodeNormalizer.normalizeFullyNormalized("")).isEmpty();
        assertThat(UnicodeNormalizer.normalizeFullyNormalized(null)).isEmpty();
        assertThat(UnicodeNormalizer.normalizeFullyNormalized("hello")).isEqualTo("hello");
        assertThat(UnicodeNormalizer.normalizeFullyNormalized("\u00E9")).isEqualTo("\u00E9");
        assertThat(UnicodeNormalizer.normalizeFullyNormalized("e\u0301")).isEqualTo("\u00E9");
        assertThat(UnicodeNormalizer.normalizeFullyNormalized("\u09C7\u09BE")).isEqualTo("\u09CB");
        assertThat(UnicodeNormalizer.normalizeFullyNormalized("\u1100\u1161")).isEqualTo("\uAC00");
        assertThat(UnicodeNormalizer.normalizeFullyNormalized("\u1100")).isEqualTo("\u1100");
    }

    @Test
    void normalizeFullyNormalizedPrependsSpaceForAllComposingCategories() {
        // Non-zero Canonical_Combining_Class (ccc = 230)
        assertThat(UnicodeNormalizer.isComposingCharacter(0x0301)).isTrue();
        assertThat(UnicodeNormalizer.normalizeFullyNormalized("\u0301hello")).isEqualTo(" \u0301hello");

        // Starter (ccc == 0) that is a canonical composition second character (QT3 cbcl-fn-normalize-unicode-006)
        assertThat(UnicodeNormalizer.isComposingCharacter(0x09BE)).isTrue();
        assertThat(UnicodeNormalizer.isComposingCharacter(0x09D7)).isTrue();
        assertThat(UnicodeNormalizer.normalizeFullyNormalized("\u09BE")).isEqualTo(" \u09BE");
        assertThat(UnicodeNormalizer.normalizeFullyNormalized("\u09D7")).isEqualTo(" \u09D7");

        // Hangul V-Jamo and T-Jamo (ccc == 0, canonical composition second characters)
        assertThat(UnicodeNormalizer.isComposingCharacter(0x1161)).isTrue();
        assertThat(UnicodeNormalizer.isComposingCharacter(0x11A8)).isTrue();
        assertThat(UnicodeNormalizer.isComposingCharacter(0x1100)).isFalse();
        assertThat(UnicodeNormalizer.normalizeFullyNormalized("\u1161")).isEqualTo(" \u1161");
        assertThat(UnicodeNormalizer.normalizeFullyNormalized("\u11A8")).isEqualTo(" \u11A8");

        // Decomposing character whose NFC starts with a combining mark (U+0F73 -> U+0F71 U+0F72)
        assertThat(UnicodeNormalizer.normalizeFullyNormalized("\u0F73")).isEqualTo(" \u0F71\u0F72");

        // Regular ASCII / Latin / Bengali starters
        assertThat(UnicodeNormalizer.isComposingCharacter('a')).isFalse();
        assertThat(UnicodeNormalizer.isComposingCharacter(0x00E9)).isFalse();
        assertThat(UnicodeNormalizer.isComposingCharacter(0x09C7)).isFalse();
    }

    @Test
    void fnNormalizeUnicodeSupportsFullyNormalizedAndRejectsUnknownForms() {
        assertThat(UriCollectionAndMiscFunctions.normalizeUnicode(
                StringValue.of("blah"), StringValue.of("FULLY-NORMALIZED")).head().stringValue())
                .isEqualTo("blah");
        assertThat(UriCollectionAndMiscFunctions.normalizeUnicode(
                StringValue.of("\u09BE"), StringValue.of(" fully-normalized ")).head().stringValue())
                .isEqualTo(" \u09BE");
        assertThat(UriCollectionAndMiscFunctions.normalizeUnicode(
                Sequence.empty(), StringValue.of("FULLY-NORMALIZED")).head().stringValue())
                .isEmpty();
        assertThatThrownBy(() -> UriCollectionAndMiscFunctions.normalizeUnicode(
                StringValue.of("abc"), StringValue.of("INVALID-FORM")))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FOCH0003");
    }

    @Test
    void composingCharacterTableMatchesJdkNormalizerExhaustively() {
        BitSet expected = new BitSet(0x110000);
        for (int cp = 0; cp <= 0x10FFFF; cp++) {
            if (cp >= 0xD800 && cp <= 0xDFFF || !Character.isDefined(cp)) {
                continue;
            }
            String s = Character.toString(cp);
            if (Normalizer.isNormalized(s, Normalizer.Form.NFD)) {
                if (!Normalizer.isNormalized(s + "\u0334", Normalizer.Form.NFD)
                        || !Normalizer.isNormalized("\u0345" + s, Normalizer.Form.NFD)) {
                    expected.set(cp);
                }
            } else {
                String nfd = Normalizer.normalize(s, Normalizer.Form.NFD);
                if (Normalizer.normalize(nfd, Normalizer.Form.NFC).equals(s)) {
                    int[] cps = nfd.codePoints().toArray();
                    if (cps.length >= 2) {
                        expected.set(cps[cps.length - 1]);
                    }
                }
            }
        }
        // The 4 Unicode code points with canonical decomposition that themselves have ccc = 230
        expected.set(0x0340);
        expected.set(0x0341);
        expected.set(0x0343);
        expected.set(0x0344);

        for (int cp = 0; cp <= 0x10FFFF; cp++) {
            assertThat(UnicodeNormalizer.isComposingCharacter(cp))
                    .as("U+%04X", cp)
                    .isEqualTo(expected.get(cp));
        }
    }

    @Test
    void serializerFullyNormalizedSucceedsForValidConstructsAndChunkedText() {
        StringBuilder out = new StringBuilder();
        XmlSerializer ser = new XmlSerializer(out, fullyNormalizedXml());
        ser.startDocument();
        ser.startElement(null, "doc", null);
        ser.attribute("a", "cafe\u0301");
        ser.characters("e");
        ser.characters("\u0301"); // continuation chunk, not start of construct
        ser.comment("ok e\u0301");
        ser.processingInstruction("pi", "data e\u0301");
        ser.endElement(null, "doc");
        ser.endDocument();
        assertThat(out.toString())
                .isEqualTo("<doc a=\"caf\u00E9\">e\u0301<!--ok \u00E9--><?pi data \u00E9?></doc>");
    }

    @Test
    void serializerFullyNormalizedRaisesSere0012OnLeadingComposingText() {
        // Matches W3C output-0193: <doc>&#x0301;hello</doc>
        assertThatThrownBy(() -> {
            XmlSerializer ser = new XmlSerializer(new StringBuilder(), fullyNormalizedXml());
            ser.startElement(null, "doc", null);
            ser.characters("\u0301hello");
        }).isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("SERE0012");

        // Composition-second starter U+09BE in text
        assertThatThrownBy(() -> {
            XmlSerializer ser = new XmlSerializer(new StringBuilder(), fullyNormalizedXml());
            ser.startElement(null, "doc", null);
            ser.characters("\u09BE");
        }).isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("SERE0012");

        // New text construct immediately after child element
        assertThatThrownBy(() -> {
            XmlSerializer ser = new XmlSerializer(new StringBuilder(), fullyNormalizedXml());
            ser.startElement(null, "doc", null);
            ser.startElement(null, "child", null);
            ser.endElement(null, "child");
            ser.characters("\u0301after");
        }).isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("SERE0012");

        // Text output method and CDATA section
        assertThatThrownBy(() -> {
            XmlSerializer ser = new XmlSerializer(new StringBuilder(), fullyNormalizedProps("text", Set.of()));
            ser.characters("\u0301text");
        }).isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("SERE0012");

        assertThatThrownBy(() -> {
            XmlSerializer ser = new XmlSerializer(new StringBuilder(), fullyNormalizedProps("xml", Set.of("doc")));
            ser.startElement(null, "doc", null);
            ser.characters("\u0301cdata");
        }).isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("SERE0012");
    }

    @Test
    void serializerFullyNormalizedRaisesSere0012OnAttributesCommentsPisAndNames() {
        // Attribute value
        assertThatThrownBy(() -> {
            XmlSerializer ser = new XmlSerializer(new StringBuilder(), fullyNormalizedXml());
            ser.startElement(null, "doc", null);
            ser.attribute("a", "\u0301bad");
            ser.endElement(null, "doc");
        }).isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("SERE0012");

        // Comment content
        assertThatThrownBy(() -> {
            XmlSerializer ser = new XmlSerializer(new StringBuilder(), fullyNormalizedXml());
            ser.startElement(null, "doc", null);
            ser.comment("\u0301bad");
        }).isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("SERE0012");

        // PI data
        assertThatThrownBy(() -> {
            XmlSerializer ser = new XmlSerializer(new StringBuilder(), fullyNormalizedXml());
            ser.startElement(null, "doc", null);
            ser.processingInstruction("pi", "\u0301bad");
        }).isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("SERE0012");

        // Element name starting with Hangul V-Jamo (valid XML NameStartChar, composing character)
        assertThatThrownBy(() -> {
            XmlSerializer ser = new XmlSerializer(new StringBuilder(), fullyNormalizedXml());
            ser.startElement(null, "\u1161elem", null);
        }).isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("SERE0012");

        // Attribute name starting with Hangul V-Jamo
        assertThatThrownBy(() -> {
            XmlSerializer ser = new XmlSerializer(new StringBuilder(), fullyNormalizedXml());
            ser.startElement(null, "doc", null);
            ser.attribute("\u1161attr", "ok");
            ser.endElement(null, "doc");
        }).isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("SERE0012");

        // PI target starting with Hangul V-Jamo
        assertThatThrownBy(() -> {
            XmlSerializer ser = new XmlSerializer(new StringBuilder(), fullyNormalizedXml());
            ser.startElement(null, "doc", null);
            ser.processingInstruction("\u1161pi", "ok");
        }).isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("SERE0012");

        // OutputProperties validation accepts fully-normalized and rejects unknown form
        fullyNormalizedXml().validate();
        assertThatThrownBy(() -> new OutputProperties(
                "xml", false, Set.of(), null, null, "UTF-8", false, null, true, "omit",
                "1.0", Map.of(), false, true, false, null, false, false, "BOGUS", null, Set.of()
        ).validate())
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("SESU0011");
    }
}
