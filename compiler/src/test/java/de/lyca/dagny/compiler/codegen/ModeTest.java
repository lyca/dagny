// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.runtime.error.XsltException;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModeTest {

    @Test
    void testApplyTemplatesModeCurrentPreservesModeRecursively() throws Exception {
        String xml = """
                <tree>
                    <node name="A">
                        <node name="B">
                            <node name="C"/>
                        </node>
                    </node>
                </tree>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="tree/node" mode="traverse"/>
                        </out>
                    </xsl:template>

                    <xsl:template match="node" mode="traverse">
                        <step name="{@name}">
                            <xsl:apply-templates select="node" mode="#current"/>
                        </step>
                    </xsl:template>

                    <xsl:template match="node">
                        <fallback name="{@name}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><step name=\"A\"><step name=\"B\"><step name=\"C\"></step></step></step></out>");
    }

    @Test
    void testApplyTemplatesModeCurrentInsideNamedTemplate() throws Exception {
        String xml = """
                <doc>
                    <item id="1"/>
                    <item id="2"/>
                </doc>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <root>
                            <xsl:apply-templates select="doc" mode="custom"/>
                        </root>
                    </xsl:template>

                    <xsl:template match="doc" mode="custom">
                        <xsl:call-template name="dispatcher"/>
                    </xsl:template>

                    <xsl:template name="dispatcher">
                        <dispatched>
                            <xsl:apply-templates select="item" mode="#current"/>
                        </dispatched>
                    </xsl:template>

                    <xsl:template match="item" mode="custom">
                        <item-custom id="{@id}"/>
                    </xsl:template>

                    <xsl:template match="item">
                        <item-default id="{@id}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<root><dispatched><item-custom id=\"1\"></item-custom><item-custom id=\"2\"></item-custom></dispatched></root>");
    }

    @Test
    void testApplyTemplatesOmittedModeRevertsToDefault() throws Exception {
        String xml = """
                <doc>
                    <item id="1"/>
                </doc>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <root>
                            <xsl:apply-templates select="doc" mode="special"/>
                        </root>
                    </xsl:template>

                    <xsl:template match="doc" mode="special">
                        <special-doc>
                            <!-- mode omitted: must revert to default mode, not current mode -->
                            <xsl:apply-templates select="item"/>
                        </special-doc>
                    </xsl:template>

                    <xsl:template match="item" mode="special">
                        <item-special id="{@id}"/>
                    </xsl:template>

                    <xsl:template match="item">
                        <item-default id="{@id}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<root><special-doc><item-default id=\"1\"></item-default></special-doc></root>");
    }

    @Test
    void testModeAllWithModeCurrent() throws Exception {
        String xml = """
                <data>
                    <entry val="X">
                        <child val="Y"/>
                    </entry>
                </data>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="data/entry" mode="audit"/>
                        </out>
                    </xsl:template>

                    <!-- Template in #all matches mode="audit" and preserves "audit" as current mode -->
                    <xsl:template match="entry" mode="#all">
                        <entry-audited val="{@val}">
                            <xsl:apply-templates select="child" mode="#current"/>
                        </entry-audited>
                    </xsl:template>

                    <xsl:template match="child" mode="audit">
                        <child-audited val="{@val}"/>
                    </xsl:template>

                    <xsl:template match="child">
                        <child-default val="{@val}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><entry-audited val=\"X\"><child-audited val=\"Y\"></child-audited></entry-audited></out>");
    }

    @Test
    void testStylesheetDefaultModeAttribute() throws Exception {
        String xml = "<root><data>hello</data></root>";

        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    default-mode="myDefault">

                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="root/data"/>
                        </out>
                    </xsl:template>

                    <!-- Without mode attribute, this belongs to default-mode="myDefault" -->
                    <xsl:template match="data">
                        <result><xsl:value-of select="."/></result>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><result>hello</result></out>");
    }

    @Test
    void testModeValidationErrors() {
        XsltLoader loader = new XsltLoader();

        // XTSE0550: mode="#current" on xsl:template is illegal
        String xsltCurrentOnTemplate = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item" mode="#current"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltCurrentOnTemplate)))
                .isInstanceOf(XsltException.class)
                .hasMessageContaining("XTSE0550");

        // XTSE0550: empty mode attribute on xsl:template is illegal
        String xsltEmptyMode = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item" mode=""/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltEmptyMode)))
                .isInstanceOf(XsltException.class)
                .hasMessageContaining("XTSE0550");

        // XTSE0550: duplicate token in mode attribute
        String xsltDuplicateMode = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item" mode="a b a"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltDuplicateMode)))
                .isInstanceOf(XsltException.class)
                .hasMessageContaining("XTSE0550");

        // XTSE0550: #all combined with other tokens
        String xsltAllCombined = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item" mode="#all extra"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltAllCombined)))
                .isInstanceOf(XsltException.class)
                .hasMessageContaining("XTSE0550");

        // XTSE0020: empty mode attribute on xsl:apply-templates is illegal
        String xsltEmptyApplyMode = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:apply-templates mode=""/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltEmptyApplyMode)))
                .isInstanceOf(XsltException.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testModeUnnamedAndMultiMode() throws Exception {
        String xml = "<root><item>Hello</item></root>";

        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    default-mode="custom">

                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="root/item"/>
                            <xsl:apply-templates select="root/item" mode="#unnamed"/>
                        </out>
                    </xsl:template>

                    <xsl:template match="item" mode="#default m2">
                        <custom><xsl:value-of select="."/></custom>
                    </xsl:template>

                    <xsl:template match="item" mode="#unnamed">
                        <unnamed><xsl:value-of select="."/></unnamed>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><custom>Hello</custom><unnamed>Hello</unnamed></out>");
    }

    @Test
    void testModeShallowCopy() throws Exception {
        String xml = """
                <doc><item id="1">Text1</item><special id="2">SpecialText</special></doc>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-no-match="shallow-copy"/>

                    <xsl:template match="special">
                        <custom-special id="{@id}">MODIFIED</custom-special>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<doc><item id=\"1\">Text1</item><custom-special id=\"2\">MODIFIED</custom-special></doc>");
    }

    @Test
    void testModeDeepCopy() throws Exception {
        String xml = """
                <doc><item id="1"><subitem>Sub</subitem></item></doc>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="copyMode" on-no-match="deep-copy"/>

                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="doc/item" mode="copyMode"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><item id=\"1\"><subitem>Sub</subitem></item></out>");
    }

    @Test
    void testModeShallowSkip() throws Exception {
        String xml = """
                <doc><item id="1">Text1</item><item id="2">Text2</item></doc>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="skipMode" on-no-match="shallow-skip"/>

                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="doc/item" mode="skipMode"/>
                        </out>
                    </xsl:template>

                    <xsl:template match="item[@id='2']" mode="skipMode">
                        <matched-item>Found 2</matched-item>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        // item 1 has no match -> shallow-skip ignores text and attributes, so produces nothing for item 1
        assertThat(result).contains("<out><matched-item>Found 2</matched-item></out>");
        assertThat(result).doesNotContain("Text1");
    }

    @Test
    void testDeepSkipDoesNotSkipDocumentNode() throws Exception {
        String xml = "<book>My Book</book>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-no-match="deep-skip" />
                    <xsl:template match="book">
                        <matched><xsl:value-of select="."/></matched>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<matched>My Book</matched>");
    }

    @Test
    void testModeDeepSkip() throws Exception {
        String xml = """
                <doc><item id="1"><subitem>Sub1</subitem></item><item id="2"><subitem>Sub2</subitem></item></doc>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="deepSkipMode" on-no-match="deep-skip"/>

                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="doc" mode="deepSkipMode"/>
                        </out>
                    </xsl:template>

                    <xsl:template match="doc" mode="deepSkipMode">
                        <doc-matched>
                            <xsl:apply-templates select="item" mode="deepSkipMode"/>
                        </doc-matched>
                    </xsl:template>

                    <xsl:template match="item[@id='1']" mode="deepSkipMode">
                        <item1/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><doc-matched><item1></item1></doc-matched></out>");
        assertThat(result).doesNotContain("Sub2");
    }

    @Test
    void testModeFailRaisesError() throws Exception {
        String xml = "<doc><item>Unmatched</item></doc>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="strict" on-no-match="fail"/>

                    <xsl:template match="/">
                        <xsl:apply-templates select="doc/item" mode="strict"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transform(xml, xslt))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("XTDE0555");
    }

    @Test
    void testMultipleModesOnTemplate() throws Exception {
        String xml = """
                <root>
                    <item id="1"/>
                </root>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="root/item" mode="m1"/>
                            <xsl:apply-templates select="root/item" mode="m2"/>
                            <xsl:apply-templates select="root/item"/>
                        </out>
                    </xsl:template>

                    <!-- Single template with multiple modes -->
                    <xsl:template match="item" mode="m1 m2 #default">
                        <item-shared id="{@id}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><item-shared id=\"1\"></item-shared><item-shared id=\"1\"></item-shared><item-shared id=\"1\"></item-shared></out>");
    }

    @Test
    void testOnMultipleMatchUseLast() throws Exception {
        String xml = "<doc><item id=\"1\"/></doc>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="use-last"/>

                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="doc/item"/>
                        </out>
                    </xsl:template>

                    <!-- First rule with priority 1.0 -->
                    <xsl:template match="item" priority="1.0">
                        <first-rule/>
                    </xsl:template>

                    <!-- Second rule with same priority 1.0; use-last should pick this one -->
                    <xsl:template match="item" priority="1.0">
                        <second-rule/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><second-rule></second-rule></out>");
    }

    @Test
    void testOnMultipleMatchFail() throws Exception {
        String xml = "<doc><item id=\"1\"/></doc>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>

                    <xsl:template match="/">
                        <xsl:apply-templates select="doc/item"/>
                    </xsl:template>

                    <!-- First rule with priority 1.0 -->
                    <xsl:template match="item" priority="1.0">
                        <first-rule/>
                    </xsl:template>

                    <!-- Second rule with same priority 1.0; fail should raise error XTDE0540 -->
                    <xsl:template match="item" priority="1.0">
                        <second-rule/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transform(xml, xslt))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("XTDE0540");
    }

    @Test
    void testXslModeDeclarationValidationErrors() {
        XsltLoader loader = new XsltLoader();

        // XTSE0545: conflicting xsl:mode declarations
        String xsltConflict = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="m1" on-no-match="shallow-copy"/>
                    <xsl:mode name="m1" on-no-match="deep-copy"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltConflict)))
                .isInstanceOf(XsltException.class)
                .hasMessageContaining("XTSE0545");

        // XTSE0020: invalid on-no-match attribute value
        String xsltInvalidOnNoMatch = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-no-match="invalid-value"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltInvalidOnNoMatch)))
                .isInstanceOf(XsltException.class)
                .hasMessageContaining("XTSE0020");

        // XTSE0550: illegal mode name #current
        String xsltCurrentMode = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="#current"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltCurrentMode)))
                .isInstanceOf(XsltException.class)
                .hasMessageContaining("XTSE0550");

        // XTSE0550: illegal mode name #all
        String xsltAllMode = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="#all"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltAllMode)))
                .isInstanceOf(XsltException.class)
                .hasMessageContaining("XTSE0550");
    }

    @Test
    void testDefaultModeValidationErrors() {
        XsltLoader loader = new XsltLoader();

        // XTSE0020: empty default-mode
        String xsltEmpty = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" default-mode=""/>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltEmpty)))
                .isInstanceOf(de.lyca.dagny.runtime.error.XsltStaticError.class)
                .hasMessageContaining("XTSE0020");

        // XTSE0550: default-mode="#current"
        String xsltCurrent = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" default-mode="#current"/>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltCurrent)))
                .isInstanceOf(de.lyca.dagny.runtime.error.XsltStaticError.class)
                .hasMessageContaining("XTSE0550");

        // XTSE0550: default-mode="#all"
        String xsltAll = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" default-mode="#all"/>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltAll)))
                .isInstanceOf(de.lyca.dagny.runtime.error.XsltStaticError.class)
                .hasMessageContaining("XTSE0550");

        // XTSE0020: invalid streamable attribute value on xsl:mode
        String xsltInvalidStreamable = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode streamable="maybe"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltInvalidStreamable)))
                .isInstanceOf(de.lyca.dagny.runtime.error.XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testModeCompatiblePropertiesMerged() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="testMode" on-no-match="shallow-copy"/>
                    <xsl:mode name="testMode" on-multiple-match="use-last"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet sheet = loader.load(new StringReader(xslt));
        assertThat(sheet.modes()).hasSize(1);
        var mode = sheet.modes().get(0);
        assertThat(mode.name()).isEqualTo("testMode");
        assertThat(mode.onNoMatch()).isEqualTo("shallow-copy");
        assertThat(mode.onMultipleMatch()).isEqualTo("use-last");
    }

    @Test
    void testModeAttributeWhitespaceNormalization() throws Exception {
        String xml = "<item>Hello</item>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/" mode="m1&#x9;m2&#xa;m3&#xd;#unnamed">
                        <out><xsl:value-of select="item"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String result = transform(xml, xslt);
        assertThat(result).contains("<out>Hello</out>");
    }

    @Test
    void testModeEQNameInModeAndTemplate() throws Exception {
        String xml = "<item>Hello</item>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="Q{http://example.com/ns}customMode" on-no-match="deep-skip"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates mode="Q{http://example.com/ns}customMode"/></out>
                    </xsl:template>
                    <xsl:template match="item" mode="Q{http://example.com/ns}customMode">
                        <matched><xsl:value-of select="."/></matched>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String result = transform(xml, xslt);
        assertThat(result).contains("<out><matched>Hello</matched></out>");
    }

    @Test
    void testApplyTemplatesModeValidation() {
        XsltLoader loader = new XsltLoader();

        // XTSE0550: #all on xsl:apply-templates is illegal
        String xsltAll = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:apply-templates mode="#all"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltAll)))
                .isInstanceOf(de.lyca.dagny.runtime.error.XsltStaticError.class)
                .hasMessageContaining("XTSE0550");

        // XTSE0550: invalid mode token on xsl:apply-templates
        String xsltInvalid = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:apply-templates mode="invalid:name:"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltInvalid)))
                .isInstanceOf(de.lyca.dagny.runtime.error.XsltStaticError.class)
                .hasMessageContaining("XTSE0550");
    }

    @Test
    void testXslModeNonEmptyElementError() {
        XsltLoader loader = new XsltLoader();
        String xsltChild = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="m1">
                        <invalid-child/>
                    </xsl:mode>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltChild)))
                .isInstanceOf(de.lyca.dagny.runtime.error.XsltStaticError.class)
                .hasMessageContaining("XTSE0010");
    }

    private static String transform(String xml, String xslt) throws Exception {
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        return writer.toString();
    }
}
