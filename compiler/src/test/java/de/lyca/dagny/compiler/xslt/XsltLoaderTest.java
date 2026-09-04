package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.*;
import org.junit.jupiter.api.Test;

import java.io.StringReader;

import static org.assertj.core.api.Assertions.assertThat;

class XsltLoaderTest {

    @Test
    void testLoadBasicStylesheet() throws Exception {
        String xslt = """
                <?xml version="1.0" encoding="UTF-8"?>
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    
                    <xsl:template match="/">
                        <html>
                            <body>
                                <xsl:apply-templates select="book"/>
                            </body>
                        </html>
                    </xsl:template>

                    <xsl:template match="book" priority="2.5">
                        <div class="book-card">
                            <h1><xsl:value-of select="title"/></h1>
                        </div>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        assertThat(stylesheet.version()).isEqualTo("3.0");
        assertThat(stylesheet.templates()).hasSize(2);

        TemplateRule rootTemplate = stylesheet.templates().get(0);
        assertThat(rootTemplate.matchPattern()).isEqualTo("/");
        assertThat(rootTemplate.priority()).isEqualTo(-0.5); // Default priority for / is -0.5
        assertThat(rootTemplate.body()).hasSize(1);
        assertThat(rootTemplate.body().get(0)).isInstanceOf(LiteralResultElement.class);

        TemplateRule bookTemplate = stylesheet.templates().get(1);
        assertThat(bookTemplate.matchPattern()).isEqualTo("book");
        assertThat(bookTemplate.priority()).isEqualTo(2.5); // Explicit priority
    }

    @Test
    void testDefaultPriorityCalculation() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="title"/>
                    <xsl:template match="*"/>
                    <xsl:template match="node()"/>
                    <xsl:template match="text()"/>
                    <xsl:template match="book[price > 10]"/>
                    <xsl:template match="chapter/section"/>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        // title -> NameTest -> 0.0
        assertThat(stylesheet.templates().get(0).priority()).isEqualTo(0.0);
        // * -> Wildcard -> -0.25
        assertThat(stylesheet.templates().get(1).priority()).isEqualTo(-0.25);
        // node() -> KindTest -> -0.5
        assertThat(stylesheet.templates().get(2).priority()).isEqualTo(-0.5);
        // text() -> KindTest -> -0.5
        assertThat(stylesheet.templates().get(3).priority()).isEqualTo(-0.5);
        // book[price > 10] -> with predicate -> 0.5
        assertThat(stylesheet.templates().get(4).priority()).isEqualTo(0.5);
        // chapter/section -> path with multiple steps -> 0.5
        assertThat(stylesheet.templates().get(5).priority()).isEqualTo(0.5);
    }

    @Test
    void testControlFlowAndVariables() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="catalog">
                        <xsl:variable name="currency" select="'EUR'"/>
                        <xsl:for-each select="item">
                            <xsl:if test="@active = 'true'">
                                <xsl:choose>
                                    <xsl:when test="price > 100">
                                        <span>Expensive</span>
                                    </xsl:when>
                                    <xsl:otherwise>
                                        <span>Affordable</span>
                                    </xsl:otherwise>
                                </xsl:choose>
                            </xsl:if>
                        </xsl:for-each>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        TemplateRule template = stylesheet.templates().get(0);
        assertThat(template.body()).hasSize(2);

        assertThat(template.body().get(0)).isInstanceOf(VariableInstruction.class);
        VariableInstruction var = (VariableInstruction) template.body().get(0);
        assertThat(var.name()).isEqualTo("currency");

        assertThat(template.body().get(1)).isInstanceOf(ForEachInstruction.class);
        ForEachInstruction forEach = (ForEachInstruction) template.body().get(1);
        assertThat(forEach.select()).isEqualTo("item");
        assertThat(forEach.body()).hasSize(1);

        assertThat(forEach.body().get(0)).isInstanceOf(IfInstruction.class);
        IfInstruction ifInst = (IfInstruction) forEach.body().get(0);
        assertThat(ifInst.test()).isEqualTo("@active = 'true'");
        assertThat(ifInst.body()).hasSize(1);

        assertThat(ifInst.body().get(0)).isInstanceOf(ChooseInstruction.class);
        ChooseInstruction choose = (ChooseInstruction) ifInst.body().get(0);
        assertThat(choose.whenClauses()).hasSize(1);
        assertThat(choose.whenClauses().get(0).test()).isEqualTo("price > 100");
        assertThat(choose.otherwise()).hasSize(1);
    }

    @Test
    void testAttributeValueTemplateParsing() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="book">
                        <div class="card card-{@type}" data-id="{id}">Text</div>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        TemplateRule template = stylesheet.templates().get(0);
        LiteralResultElement div = (LiteralResultElement) template.body().get(0);
        assertThat(div.attributes()).containsKey("class");
        assertThat(div.attributes()).containsKey("data-id");

        AttributeValueTemplate avtClass = div.attributes().get("class");
        assertThat(avtClass.hasExpressions()).isTrue();
        assertThat(avtClass.parts()).hasSize(2); // "card card-" and expression "@type"

        AttributeValueTemplate avtId = div.attributes().get("data-id");
        assertThat(avtId.hasExpressions()).isTrue();
        assertThat(avtId.parts()).hasSize(1); // expression "id"
    }
}
