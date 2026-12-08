// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.runtime.error.XPathException;
import de.lyca.dagny.compiler.xslt.model.ApplyTemplatesInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.CallTemplateInstruction;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import org.junit.jupiter.api.Test;

import java.io.StringReader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
        // * -> Wildcard -> -0.5
        assertThat(stylesheet.templates().get(1).priority()).isEqualTo(-0.5);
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

    @Test
    void testParamAndWithParam() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:apply-templates select="catalog/item">
                            <xsl:with-param name="taxRate" select="0.19"/>
                        </xsl:apply-templates>
                    </xsl:template>

                    <xsl:template match="item">
                        <xsl:param name="taxRate" select="0.0"/>
                        <price><xsl:value-of select="price * (1 + $taxRate)"/></price>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        assertThat(stylesheet.templates()).hasSize(2);

        TemplateRule root = stylesheet.templates().get(0);
        assertThat(root.body().get(0)).isInstanceOf(ApplyTemplatesInstruction.class);
        ApplyTemplatesInstruction apply = (ApplyTemplatesInstruction) root.body().get(0);
        assertThat(apply.withParams()).hasSize(1);
        assertThat(apply.withParams().get(0).name()).isEqualTo("taxRate");
        assertThat(apply.withParams().get(0).select()).isEqualTo("0.19");

        TemplateRule itemRule = stylesheet.templates().get(1);
        assertThat(itemRule.body().get(0)).isInstanceOf(ParamInstruction.class);
        ParamInstruction param = (ParamInstruction) itemRule.body().get(0);
        assertThat(param.name()).isEqualTo("taxRate");
        assertThat(param.select()).isEqualTo("0.0");
    }

    @Test
    void testNamedTemplateAndCallTemplateAndSequence() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:call-template name="renderHeader">
                            <xsl:with-param name="title" select="'My Document'"/>
                        </xsl:call-template>
                    </xsl:template>

                    <xsl:template name="renderHeader">
                        <xsl:param name="title" select="'Default Title'"/>
                        <header>
                            <h1><xsl:sequence select="$title"/></h1>
                        </header>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        assertThat(stylesheet.templates()).hasSize(2);

        TemplateRule root = stylesheet.templates().get(0);
        assertThat(root.body().get(0)).isInstanceOf(CallTemplateInstruction.class);
        CallTemplateInstruction call = (CallTemplateInstruction) root.body().get(0);
        assertThat(call.name()).isEqualTo("renderHeader");
        assertThat(call.withParams()).hasSize(1);
        assertThat(call.withParams().get(0).name()).isEqualTo("title");
        assertThat(call.withParams().get(0).select()).isEqualTo("'My Document'");

        TemplateRule named = stylesheet.templates().get(1);
        assertThat(named.name()).isEqualTo("renderHeader");
        assertThat(named.matchPattern()).isNull();
        assertThat(named.body()).hasSize(2);
        assertThat(named.body().get(0)).isInstanceOf(ParamInstruction.class);
        assertThat(named.body().get(1)).isInstanceOf(LiteralResultElement.class);

        LiteralResultElement header = (LiteralResultElement) named.body().get(1);
        LiteralResultElement h1 = (LiteralResultElement) header.children().get(0);
        assertThat(h1.children().get(0)).isInstanceOf(SequenceInstruction.class);
        SequenceInstruction seq = (SequenceInstruction) h1.children().get(0);
        assertThat(seq.select()).isEqualTo("$title");
    }

    @Test
    void testLoadFunctionDefinition() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="http://example.com/functions">

                    <xsl:function name="f:double" as="xs:integer" visibility="public">
                        <xsl:param name="x" as="xs:integer"/>
                        <xsl:sequence select="$x * 2"/>
                    </xsl:function>

                    <xsl:template match="/">
                        <out><xsl:value-of select="f:double(21)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        assertThat(stylesheet.functions()).hasSize(1);
        FunctionDefinition func = stylesheet.functions().get(0);
        assertThat(func.name()).isEqualTo("f:double");
        assertThat(func.asType()).isEqualTo("xs:integer");
        assertThat(func.visibility()).isEqualTo("public");
        assertThat(func.arity()).isEqualTo(1);
        assertThat(func.params()).hasSize(1);
        assertThat(func.params().get(0).name()).isEqualTo("x");
        assertThat(func.body()).hasSize(1);
        assertThat(func.body().get(0)).isInstanceOf(SequenceInstruction.class);
    }

    @Test
    void testFunctionWithoutPrefixThrowsError() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">

                    <xsl:function name="double">
                        <xsl:param name="x"/>
                        <xsl:sequence select="$x * 2"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining("must have a namespace prefix");
    }
}
