package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.nodestore.NamePool;
import org.junit.jupiter.api.Test;

import java.io.StringReader;

import static org.assertj.core.api.Assertions.assertThat;

class RuleBookTest {

    @Test
    void testRuleBookBucketsAndSorting() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="book" priority="1.0" name="bookLow"/>
                    <xsl:template match="book" priority="3.0" name="bookHigh"/>
                    <xsl:template match="book" priority="2.0" name="bookMid"/>
                    <xsl:template match="*" priority="0.5" name="elemWildcard"/>
                    <xsl:template match="@id" priority="1.0" name="attrId"/>
                    <xsl:template match="@*" priority="0.0" name="attrWildcard"/>
                    <xsl:template match="text()" name="textTpl"/>
                    <xsl:template match="/" name="rootTpl"/>
                    <xsl:template match="comment()" name="commentTpl"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        NamePool pool = NamePool.getDefault();
        RuleBook ruleBook = RuleBook.fromStylesheet(stylesheet, pool);

        ModeRuleSet defaultSet = ruleBook.defaultModeRuleSet();
        assertThat(defaultSet).isNotNull();

        // Specific element bucket for "book"
        int bookFp = pool.getFingerprint("", "book");
        RuleChain bookChain = defaultSet.getElementRules(bookFp);
        assertThat(bookChain.size()).isEqualTo(3);
        // Pre-sorted by priority descending
        assertThat(bookChain.get(0).rule().name()).isEqualTo("bookHigh");
        assertThat(bookChain.get(1).rule().name()).isEqualTo("bookMid");
        assertThat(bookChain.get(2).rule().name()).isEqualTo("bookLow");

        // Element wildcards
        assertThat(defaultSet.elementWildcards().size()).isEqualTo(1);
        assertThat(defaultSet.elementWildcards().get(0).rule().name()).isEqualTo("elemWildcard");

        // Attribute buckets
        int attrFp = pool.getFingerprint("", "id");
        RuleChain attrChain = defaultSet.getAttributeRules(attrFp);
        assertThat(attrChain.size()).isEqualTo(1);
        assertThat(attrChain.get(0).rule().name()).isEqualTo("attrId");
        assertThat(defaultSet.attributeWildcards().size()).isEqualTo(1);
        assertThat(defaultSet.attributeWildcards().get(0).rule().name()).isEqualTo("attrWildcard");

        // NodeKind-specific buckets
        assertThat(defaultSet.textRules().size()).isEqualTo(1);
        assertThat(defaultSet.textRules().get(0).rule().name()).isEqualTo("textTpl");

        assertThat(defaultSet.documentRules().size()).isEqualTo(1);
        assertThat(defaultSet.documentRules().get(0).rule().name()).isEqualTo("rootTpl");

        assertThat(defaultSet.commentRules().size()).isEqualTo(1);
        assertThat(defaultSet.commentRules().get(0).rule().name()).isEqualTo("commentTpl");
    }

    @Test
    void testAllModeMerging() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="book" mode="#default" name="defaultBook"/>
                    <xsl:template match="book" mode="toc" name="tocBook"/>
                    <xsl:template match="section" mode="#all" name="allSection"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        NamePool pool = NamePool.getDefault();
        RuleBook ruleBook = RuleBook.fromStylesheet(stylesheet, pool);

        int sectionFp = pool.getFingerprint("", "section");
        int bookFp = pool.getFingerprint("", "book");

        // 1. In #default mode:
        ModeRuleSet defaultSet = ruleBook.getModeRuleSet("#default");
        assertThat(defaultSet.getElementRules(bookFp).size()).isEqualTo(1);
        assertThat(defaultSet.getElementRules(bookFp).get(0).rule().name()).isEqualTo("defaultBook");
        // Merged #all rule is present!
        assertThat(defaultSet.getElementRules(sectionFp).size()).isEqualTo(1);
        assertThat(defaultSet.getElementRules(sectionFp).get(0).rule().name()).isEqualTo("allSection");

        // 2. In "toc" mode:
        ModeRuleSet tocSet = ruleBook.getModeRuleSet("toc");
        assertThat(tocSet.getElementRules(bookFp).size()).isEqualTo(1);
        assertThat(tocSet.getElementRules(bookFp).get(0).rule().name()).isEqualTo("tocBook");
        // Merged #all rule is present!
        assertThat(tocSet.getElementRules(sectionFp).size()).isEqualTo(1);
        assertThat(tocSet.getElementRules(sectionFp).get(0).rule().name()).isEqualTo("allSection");

        // 3. In unannounced/dynamic mode:
        ModeRuleSet dynamicSet = ruleBook.getModeRuleSet("unannouncedMode");
        // Merged #all rule is also present!
        assertThat(dynamicSet.getElementRules(sectionFp).size()).isEqualTo(1);
        assertThat(dynamicSet.getElementRules(sectionFp).get(0).rule().name()).isEqualTo("allSection");
        // But not "book"
        assertThat(dynamicSet.getElementRules(bookFp).isEmpty()).isTrue();
    }

    @Test
    void testRuleChainConcatAndIteration() {
        RuleEntry r1 = new RuleEntry(0, new de.lyca.dagny.compiler.xslt.model.TemplateRule("a", null, 1.0, null, "a", null), 0);
        RuleEntry r2 = new RuleEntry(1, new de.lyca.dagny.compiler.xslt.model.TemplateRule("b", null, 2.0, null, "b", null), 1);

        RuleChain c1 = RuleChain.of(r1);
        RuleChain c2 = RuleChain.of(r2);
        RuleChain combined = c1.concat(c2);

        assertThat(combined.size()).isEqualTo(2);
        assertThat(combined.get(0)).isEqualTo(r1);
        assertThat(combined.get(1)).isEqualTo(r2);

        int count = 0;
        for (RuleEntry entry : combined) {
            count++;
        }
        assertThat(count).isEqualTo(2);
    }
}
