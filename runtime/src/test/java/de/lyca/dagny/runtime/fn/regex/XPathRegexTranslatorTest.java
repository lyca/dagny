package de.lyca.dagny.runtime.fn.regex;

import org.junit.jupiter.api.Test;
import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XPathRegexTranslatorTest {

    @Test
    void testBasicLatinTranslation() {
        String translated = XPathRegexTranslator.translate("\\p{IsBasicLatin}+");
        assertThat(translated).isEqualTo("\\p{InBASIC_LATIN}+");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("Hello").matches()).isTrue();
        assertThat(p.matcher("Hëllö").matches()).isFalse();
    }

    @Test
    void testNegatedBlockTranslation() {
        String translated = XPathRegexTranslator.translate("\\P{IsBasicLatin}+");
        assertThat(translated).isEqualTo("\\P{InBASIC_LATIN}+");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("€").matches()).isTrue();
        assertThat(p.matcher("A").matches()).isFalse();
    }

    @Test
    void testPrivateUseTranslation() {
        String translated = XPathRegexTranslator.translate("\\p{IsPrivateUse}");
        assertThat(translated).isEqualTo("\\p{InPRIVATE_USE_AREA}");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("\uE000").matches()).isTrue();
    }

    @Test
    void testLatinSupplement() {
        String translated = XPathRegexTranslator.translate("\\p{IsLatin-1Supplement}");
        assertThat(translated).isEqualTo("\\p{InLATIN_1_SUPPLEMENT}");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("é").matches()).isTrue();
    }

    @Test
    void testGeneralCategoryPreserved() {
        String translated = XPathRegexTranslator.translate("\\p{Lu}+");
        assertThat(translated).isEqualTo("\\p{Lu}+");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("HELLO").matches()).isTrue();
    }

    @Test
    void testInsideCharacterClass() {
        String translated = XPathRegexTranslator.translate("[\\p{IsBasicLatin}\\p{IsGreek}]+");
        assertThat(translated).isEqualTo("[\\p{InBASIC_LATIN}\\p{InGREEK}]+");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("abcαβγ").matches()).isTrue();
    }

    @Test
    void testCharacterClassSubtraction() {
        String translated = XPathRegexTranslator.translate("^[a-d-[b-c]]$");
        assertThat(translated).isEqualTo("^[a-d&&[^b-c]]$");
        Pattern p = Pattern.compile(translated);
        assertThat(p.matcher("a").matches()).isTrue();
        assertThat(p.matcher("b").matches()).isFalse();
        assertThat(p.matcher("c").matches()).isFalse();
        assertThat(p.matcher("d").matches()).isTrue();
    }

    @Test
    void testNegatedCharacterClassSubtraction() {
        String translated = XPathRegexTranslator.translate("^[a-z-[^a]]$");
        assertThat(translated).isEqualTo("^[a-z&&[a]]$");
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
    }
}
