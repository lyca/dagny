package de.lyca.dagny.runtime.fn.regex;

import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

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
    void testEscapedBackslashNotTreatedAsProperty() {
        String translated = XPathRegexTranslator.translate("\\\\p{IsBasicLatin}");
        assertThat(translated).isEqualTo("\\\\p{IsBasicLatin}");
    }
}
