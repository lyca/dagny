// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn.regex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import de.lyca.dagny.runtime.error.XsltDynamicError;

class XPathRegexTranslatorTest {

    @Test
    void testBasicLatinBlock() {
        String translated = XPathRegexTranslator.translate("\\p{IsBasicLatin}+");
        assertThat(translated).isEqualTo("\\p{InBASIC_LATIN}+");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("Hello123").matches()).isTrue();
        assertThat(p.matcher("Hello\u00A0World").matches()).isFalse(); // non-breaking space
    }

    @Test
    void testNegatedBlock() {
        String translated = XPathRegexTranslator.translate("\\P{IsBasicLatin}+");
        assertThat(translated).isEqualTo("\\P{InBASIC_LATIN}+");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("\u00A0\u00A1\u00A2").matches()).isTrue();
        assertThat(p.matcher("A\u00A1").matches()).isFalse();
    }

    @Test
    void testPrivateUse() {
        String translated = XPathRegexTranslator.translate("\\p{IsPrivateUse}");
        assertThat(translated).isEqualTo("[\\uE000-\\uF8FF\\x{F0000}-\\x{FFFFD}\\x{100000}-\\x{10FFFD}]");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("\uE000").matches()).isTrue();
        assertThat(p.matcher(Character.toString(0xF0000)).matches()).isTrue();
        assertThat(p.matcher(Character.toString(0x100000)).matches()).isTrue();
        assertThat(p.matcher("A").matches()).isFalse();
    }

    @Test
    void testBlockWithHyphenAndSpaces() {
        String translated = XPathRegexTranslator.translate("\\p{IsLatin-1Supplement}");
        assertThat(translated).isEqualTo("\\p{InLATIN_1_SUPPLEMENT}");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("\u00E9").matches()).isTrue();
        assertThat(p.matcher("e").matches()).isFalse();
    }

    @Test
    void testStandardCategoryPassThrough() {
        String ccTranslated = XPathRegexTranslator.translate("\\p{Cc}+");
        assertThat(ccTranslated).isEqualTo("\\p{Cc}+");
        Pattern lu = Pattern.compile(XPathRegexTranslator.translate("\\p{Lu}+"));
        assertThat(lu.matcher("HELLO").matches()).isTrue();
        assertThat(lu.matcher("Hello").matches()).isFalse();
    }

    @Test
    void testUnicode6CategoryDifferencesFromJvm() {
        // U+180E MONGOLIAN VOWEL SEPARATOR: Zs in Unicode 6.0, Cf in Unicode 6.3+
        Pattern zs = Pattern.compile(XPathRegexTranslator.translate("\\p{Zs}"));
        Pattern cf = Pattern.compile(XPathRegexTranslator.translate("\\p{Cf}"));
        assertThat(zs.matcher("\u180E").matches()).isTrue();
        assertThat(cf.matcher("\u180E").matches()).isFalse();

        // U+2308 LEFT CEILING: Sm in Unicode 6.0 (matches \w), Ps in Unicode 7.0+
        Pattern sm = Pattern.compile(XPathRegexTranslator.translate("\\p{Sm}"));
        Pattern ps = Pattern.compile(XPathRegexTranslator.translate("\\p{Ps}"));
        Pattern word = Pattern.compile(XPathRegexTranslator.translate("[\\w]"));
        assertThat(sm.matcher("\u2308").matches()).isTrue();
        assertThat(ps.matcher("\u2308").matches()).isFalse();
        assertThat(word.matcher("\u2308").matches()).isTrue();

        // U+1ABE COMBINING PARENTHESES OVERLAY: added as Me in Unicode 7.0 (Cn in Unicode 6.0)
        Pattern me = Pattern.compile(XPathRegexTranslator.translate("\\p{Me}"));
        Pattern cn = Pattern.compile(XPathRegexTranslator.translate("\\p{Cn}"));
        assertThat(me.matcher("\u1ABE").matches()).isFalse();
        assertThat(cn.matcher("\u1ABE").matches()).isTrue();
    }

    @Test
    void testCharacterClassWithBlocks() {
        String translated = XPathRegexTranslator.translate("[\\p{IsBasicLatin}\\p{IsGreek}]+");
        assertThat(translated).isEqualTo("[\\p{InBASIC_LATIN}\\p{InGREEK}]+");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("abc\u03b1\u03b2\u03b3").matches()).isTrue();
    }

    @Test
    void testCharacterClassSubtraction() {
        String translated = XPathRegexTranslator.translate("^[a-d-[b-c]]$");
        assertThat(translated).isEqualTo("(?:\\A)[[a-d]&&[^b-c]](?:\\z)");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("a").matches()).isTrue();
        assertThat(p.matcher("b").matches()).isFalse();
        assertThat(p.matcher("c").matches()).isFalse();
        assertThat(p.matcher("d").matches()).isTrue();
    }

    @Test
    void testNegatedCharacterClassSubtraction() {
        String translated = XPathRegexTranslator.translate("^[a-z-[^a]]$");
        assertThat(translated).isEqualTo("(?:\\A)[[a-z]&&[a]](?:\\z)");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("a").matches()).isTrue();
        assertThat(p.matcher("b").matches()).isFalse();
    }

    @Test
    void testXsd11LiteralHyphenAfterRange() {
        Pattern p1 = Pattern.compile(XPathRegexTranslator.translate("^[0-9-.]+$"));
        assertThat(p1.matcher("1-2.3").matches()).isTrue();
        assertThat(p1.matcher("a").matches()).isFalse();

        Pattern p2 = Pattern.compile(XPathRegexTranslator.translate("^[a-a-x-x]+$"));
        assertThat(p2.matcher("a-x").matches()).isTrue();
        assertThat(p2.matcher("j").matches()).isFalse();
    }

    @Test
    void testXmlNameCharacters() {
        String translated = XPathRegexTranslator.translate("^(\\c[^\\d]\\c)$");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("a*a").matches()).isTrue();
        assertThat(p.matcher("aa").matches()).isFalse();

        // \I and \C inside character classes act as union with negated class
        Pattern pInClass = Pattern.compile(XPathRegexTranslator.translate("[\\I0]"));
        assertThat(pInClass.matcher("0").matches()).isTrue();
        assertThat(pInClass.matcher(" ").matches()).isTrue();
        assertThat(pInClass.matcher("a").matches()).isFalse();
    }

    @Test
    void testCommentsFlagPreservesClassWhitespaceAndHashes() {
        String translated = XPathRegexTranslator.translate("a [ b ] # c", Pattern.COMMENTS);
        assertThat(translated).isEqualTo("a[ b ]#c");
        Pattern p = Pattern.compile(translated, Pattern.UNIX_LINES);
        assertThat(p.matcher("a #c").matches()).isTrue();
        assertThat(p.matcher("ab#c").matches()).isTrue();
        assertThat(p.matcher("a # c").matches()).isFalse();
    }

    @Test
    void testDotMultilineAnchorsAndQuantifiers() {
        Pattern dotNoDotall = Pattern.compile(XPathRegexTranslator.translate("^.$", 0), Pattern.UNIX_LINES);
        assertThat(dotNoDotall.matcher("\r").matches()).isFalse();
        assertThat(dotNoDotall.matcher("\n").matches()).isFalse();

        Pattern multiAnchor = Pattern.compile(
                XPathRegexTranslator.translate("^+$?", Pattern.MULTILINE),
                Pattern.MULTILINE | Pattern.UNIX_LINES);
        assertThat(multiAnchor.matcher("").matches()).isTrue();
    }

    @Test
    void testCaseInsensitiveCategoryAndKelvinSignRange() {
        int flags = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        Pattern upper = Pattern.compile(XPathRegexTranslator.translate("\\p{Lu}", flags), flags | Pattern.UNIX_LINES);
        assertThat(upper.matcher("A").matches()).isTrue();
        assertThat(upper.matcher("a").matches()).isFalse();

        Pattern range = Pattern.compile(XPathRegexTranslator.translate("[A-Z]", flags), flags | Pattern.UNIX_LINES);
        assertThat(range.matcher("\u212A").matches()).isTrue();
    }

    @Test
    void testBackReferencePrefixResolution() {
        String t10 = XPathRegexTranslator.translate("((((((((((a))))))))))\\101");
        assertThat(t10).endsWith("\\10(?:)1");
        Pattern p10 = Pattern.compile(t10);
        assertThat(p10.matcher("aa1").matches()).isTrue();

        String t11 = XPathRegexTranslator.translate("((((((((((a))))))))))\\11");
        assertThat(t11).endsWith("\\1(?:)1");
        Pattern p11 = Pattern.compile(t11);
        assertThat(p11.matcher("aa1").matches()).isTrue();
    }

    @Test
    void testInvalidXPathRegexSyntax() {
        assertThatThrownBy(() -> XPathRegexTranslator.translate("?"))
            .isInstanceOf(XsltDynamicError.class)
            .hasMessageContaining("FORX0002");

        assertThatThrownBy(() -> XPathRegexTranslator.translate("{1}a"))
            .isInstanceOf(XsltDynamicError.class)
            .hasMessageContaining("FORX0002");

        assertThatThrownBy(() -> XPathRegexTranslator.translate("[^[a-b]]"))
            .isInstanceOf(XsltDynamicError.class)
            .hasMessageContaining("FORX0002");

        assertThatThrownBy(() -> XPathRegexTranslator.translate("(?c:foo)"))
            .isInstanceOf(XsltDynamicError.class)
            .hasMessageContaining("FORX0002");

        assertThatThrownBy(() -> XPathRegexTranslator.translate("\\u0041"))
            .isInstanceOf(XsltDynamicError.class)
            .hasMessageContaining("FORX0002");

        assertThatThrownBy(() -> XPathRegexTranslator.translate("\\x41"))
            .isInstanceOf(XsltDynamicError.class)
            .hasMessageContaining("FORX0002");

        assertThatThrownBy(() -> XPathRegexTranslator.translate("\\1(abc)"))
            .isInstanceOf(XsltDynamicError.class)
            .hasMessageContaining("FORX0002");

        assertThatThrownBy(() -> XPathRegexTranslator.translate("[a--b]"))
            .isInstanceOf(XsltDynamicError.class)
            .hasMessageContaining("FORX0002");

        assertThatThrownBy(() -> XPathRegexTranslator.translate("[]"))
            .isInstanceOf(XsltDynamicError.class)
            .hasMessageContaining("FORX0002");

        assertThatThrownBy(() -> XPathRegexTranslator.translate("\\p{InBasicLatin}"))
            .isInstanceOf(XsltDynamicError.class)
            .hasMessageContaining("FORX0002");

        assertThatThrownBy(() -> XPathRegexTranslator.translate("\\p{ IsBasicLatin}"))
            .isInstanceOf(XsltDynamicError.class)
            .hasMessageContaining("FORX0002");

        assertThatThrownBy(() -> XPathRegexTranslator.translate("((#)abc\\1)"))
            .isInstanceOf(XsltDynamicError.class)
            .hasMessageContaining("FORX0002");
    }
}
