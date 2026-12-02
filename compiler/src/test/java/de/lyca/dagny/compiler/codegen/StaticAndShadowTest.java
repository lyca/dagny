// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class StaticAndShadowTest {

    private String runTransform(String xslt, String xml, Map<String, Object> params, Map<String, de.lyca.dagny.runtime.xdm.Sequence> staticParams) throws Exception {
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        if (staticParams != null) {
            factory.setStaticParameters(staticParams);
        }
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        if (params != null) {
            params.forEach(transformer::setParameter);
        }
        StringWriter writer = new StringWriter();
        transformer.transform(
                new StreamSource(new StringReader(xml != null ? xml : "<dummy/>")),
                new StreamResult(writer)
        );
        return writer.toString();
    }

    @Test
    public void testStaticVariableUsage() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="x" static="yes" select="42"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="$x * 2"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String res = runTransform(xslt, "<root/>", null, null);
        assertTrue(res.contains("<out>84</out>"));
    }

    @Test
    public void testStaticParamOverridden() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:param name="p" static="yes" select="'default'"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="$p"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String resDefault = runTransform(xslt, "<root/>", null, null);
        assertTrue(resDefault.contains("<out>default</out>"));

        String resSupplied = runTransform(xslt, "<root/>", null, Map.of("p", StringValue.of("custom")));
        assertTrue(resSupplied.contains("<out>custom</out>"));
    }

    @Test
    public void testShadowAttributeOnXsltElement() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="modeName" static="yes" select="'fast'"/>
                    <xsl:template match="/">
                        <out>
                            <xsl:value-of _select="concat('result-', '{$modeName}')"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String res = runTransform(xslt, "<root/>", null, null);
        assertTrue(res.contains("<out>result-fast</out>"));
    }

    @Test
    public void testShadowUseWhen() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="cond" static="yes" select="42"/>
                    <xsl:template match="/">
                        <out>
                            <xsl:text _use-when="{$cond} = 42">active</xsl:text>
                            <xsl:text _use-when="{$cond} != 42">inactive</xsl:text>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String res = runTransform(xslt, "<root/>", null, null);
        assertTrue(res.contains("<out>active</out>"));
    }

    @Test
    public void testShadowEmptyExpression() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="x" static="yes" select="'bar'"/>
                    <xsl:template match="/">
                        <out>
                            <xsl:value-of _select="'foo{}{$x}'"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String res = runTransform(xslt, "<root/>", null, null);
        assertTrue(res.contains("<out>foobar</out>"));
    }

    @Test
    public void testShadowOnLiteralResultElementXTSE0805() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <div xsl:_class="active"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Exception ex = assertThrows(TransformerConfigurationException.class, () -> runTransform(xslt, "<root/>", null, null));
        assertTrue(ex.getMessage().contains("XTSE0805"));
    }

    @Test
    public void testUnprefixedUnderscoreOnLiteralResultElementAllowed() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <div _class="literal"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String res = runTransform(xslt, "<root/>", null, null);
        assertTrue(res.contains("_class=\"literal\""));
    }

    @Test
    public void testStaticParamNonTopLevelXTSE0010() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="local" static="yes" select="1"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Exception ex = assertThrows(TransformerConfigurationException.class, () -> runTransform(xslt, "<root/>", null, null));
        assertTrue(ex.getMessage().contains("XTSE0010"));
    }

    @Test
    public void testStaticParamWithContentXTSE0010() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="content" static="yes">invalid</xsl:variable>
                    <xsl:template match="/"/>
                </xsl:stylesheet>
                """;
        Exception ex = assertThrows(TransformerConfigurationException.class, () -> runTransform(xslt, "<root/>", null, null));
        assertTrue(ex.getMessage().contains("XTSE0010"));
    }

    @Test
    public void testStaticParamTunnelXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:param name="p" static="yes" tunnel="yes" select="1"/>
                    <xsl:template match="/"/>
                </xsl:stylesheet>
                """;
        Exception ex = assertThrows(TransformerConfigurationException.class, () -> runTransform(xslt, "<root/>", null, null));
        assertTrue(ex.getMessage().contains("XTSE0020"));
    }

    @Test
    public void testStaticParamVisibilityXTSE0090() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:param name="p" static="yes" visibility="public" select="1"/>
                    <xsl:template match="/"/>
                </xsl:stylesheet>
                """;
        Exception ex = assertThrows(TransformerConfigurationException.class, () -> runTransform(xslt, "<root/>", null, null));
        assertTrue(ex.getMessage().contains("XTSE0090"));
    }

    @Test
    public void testRequiredStaticParamMissingXTDE0050() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:param name="req" static="yes" required="yes"/>
                    <xsl:template match="/"/>
                </xsl:stylesheet>
                """;
        Exception ex = assertThrows(TransformerConfigurationException.class, () -> runTransform(xslt, "<root/>", null, null));
        assertTrue(ex.getMessage().contains("XTDE0050"));
    }

    @Test
    public void testImplicitlyMandatoryStaticParamXTDE0700() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:param name="num" static="yes" as="xs:integer"/>
                    <xsl:template match="/"/>
                </xsl:stylesheet>
                """;
        Exception ex = assertThrows(TransformerConfigurationException.class, () -> runTransform(xslt, "<root/>", null, null));
        assertTrue(ex.getMessage().contains("XTDE0700"));
    }

    @Test
    public void testInitialTemplateExecution() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="xsl:initial-template">
                        <result>started</result>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String res = runTransform(xslt, null, null, null);
        assertTrue(res.contains("<result>started</result>"));
    }

    @Test
    public void testExplicitInitialTemplateExecution() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="main">
                        <result>main-invoked</result>
                    </xsl:template>
                    <xsl:template name="other">
                        <result>other-invoked</result>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String res = runTransform(xslt, null, Map.of("initial-template", "main"), null);
        assertTrue(res.contains("<result>main-invoked</result>"));
    }

    @Test
    public void testMissingInitialTemplateXTDE0040() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="main">
                        <result>ok</result>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Exception ex = assertThrows(TransformerException.class, () -> runTransform(xslt, null, Map.of("initial-template", "nonexistent"), null));
        assertTrue(ex.getMessage().contains("XTDE0040"));
    }
}
