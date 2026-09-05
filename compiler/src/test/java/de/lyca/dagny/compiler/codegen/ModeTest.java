package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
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
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("XTSE0550");

        // XTSE0550: empty mode attribute on xsl:template is illegal
        String xsltEmptyMode = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item" mode=""/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltEmptyMode)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("XTSE0550");

        // XTSE0550: duplicate token in mode attribute
        String xsltDuplicateMode = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item" mode="a b a"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltDuplicateMode)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("XTSE0550");

        // XTSE0550: #all combined with other tokens
        String xsltAllCombined = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item" mode="#all extra"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new StringReader(xsltAllCombined)))
                .isInstanceOf(IllegalArgumentException.class)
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
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("XTSE0020");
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
