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
        assertThat(translated).isEqualTo("[\\p{InPrivate_Use_Area}\\p{InSupplementary_Private_Use_Area_A}\\p{InSupplementary_Private_Use_Area_B}]");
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
        String translated = XPathRegexTranslator.translate("\\p{Lu}+");
        assertThat(translated).isEqualTo("\\p{Lu}+");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("HELLO").matches()).isTrue();
        assertThat(p.matcher("Hello").matches()).isFalse();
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
        assertThat(translated).isEqualTo("\\A[[a-d]&&[^b-c]]\\z");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("a").matches()).isTrue();
        assertThat(p.matcher("b").matches()).isFalse();
        assertThat(p.matcher("c").matches()).isFalse();
        assertThat(p.matcher("d").matches()).isTrue();
    }

    @Test
    void testNegatedCharacterClassSubtraction() {
        String translated = XPathRegexTranslator.translate("^[a-z-[^a]]$");
        assertThat(translated).isEqualTo("\\A[[a-z]&&[a]]\\z");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("a").matches()).isTrue();
        assertThat(p.matcher("b").matches()).isFalse();
    }

    @Test
    void testXmlNameCharacters() {
        String translated = XPathRegexTranslator.translate("^(\\c[^\\d]\\c)$");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("a*a").matches()).isTrue();
        assertThat(p.matcher("aa").matches()).isFalse();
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
    }
}
