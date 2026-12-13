// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TemplateParamTest {

    private static String transformCompiled(String xml, String xslt) throws Exception {
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader(xml));
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);
        return writer.toString();
    }

    @Test
    @DisplayName("Qualified with-param a:x does not overwrite unqualified param x in apply-templates")
    void testQualifiedWithParamDoesNotOverwriteUnqualifiedParam() throws Exception {
        String xml = "<doc/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:a="urn:a" exclude-result-prefixes="a">
                    <xsl:template match="/">
                        <xsl:apply-templates select="doc">
                            <xsl:with-param name="a:x" select="'from-a'"/>
                        </xsl:apply-templates>
                    </xsl:template>
                    <xsl:template match="doc">
                        <xsl:param name="x" select="'default'"/>
                        <out><xsl:value-of select="$x"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(transformCompiled(xml, xslt)).contains("<out>default</out>");
    }

    @Test
    @DisplayName("Qualified with-param a:x does not overwrite param b:x in a different namespace")
    void testQualifiedWithParamDoesNotOverwriteDifferentNamespaceParam() throws Exception {
        String xml = "<doc/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:a="urn:a" xmlns:b="urn:b" exclude-result-prefixes="a b">
                    <xsl:template match="/">
                        <xsl:apply-templates select="doc">
                            <xsl:with-param name="a:x" select="'from-a'"/>
                        </xsl:apply-templates>
                    </xsl:template>
                    <xsl:template match="doc">
                        <xsl:param name="b:x" select="'default-b'"/>
                        <out><xsl:value-of select="$b:x"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(transformCompiled(xml, xslt)).contains("<out>default-b</out>");
    }

    @Test
    @DisplayName("Qualified with-param a:x matches param p:x bound to the same namespace URI via different prefix")
    void testQualifiedWithParamMatchesSameNamespaceDifferentPrefix() throws Exception {
        String xml = "<doc/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:a="urn:a" exclude-result-prefixes="a">
                    <xsl:template match="/">
                        <out>
                            <apply>
                                <xsl:apply-templates select="doc">
                                    <xsl:with-param name="a:x" select="'from-a'"/>
                                </xsl:apply-templates>
                            </apply>
                            <call>
                                <xsl:call-template name="target">
                                    <xsl:with-param name="a:x" select="'from-a'"/>
                                </xsl:call-template>
                            </call>
                        </out>
                    </xsl:template>
                    <xsl:template match="doc" xmlns:p="urn:a" exclude-result-prefixes="p">
                        <xsl:param name="p:x" select="'default-p'"/>
                        <xsl:value-of select="$p:x"/>
                    </xsl:template>
                    <xsl:template name="target" xmlns:p="urn:a" exclude-result-prefixes="p">
                        <xsl:param name="p:x" select="'default-p'"/>
                        <xsl:value-of select="$p:x"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(transformCompiled(xml, xslt))
                .contains("<apply>from-a</apply>")
                .contains("<call>from-a</call>");
    }

    @Test
    @DisplayName("call-template keeps a:x, b:x, and unqualified x strictly isolated when declared together")
    void testCallTemplateStrictQNameIsolation() throws Exception {
        String xml = "<doc/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:a="urn:a" xmlns:b="urn:b" exclude-result-prefixes="a b">
                    <xsl:template match="/">
                        <xsl:call-template name="t">
                            <xsl:with-param name="a:x" select="'from-a'"/>
                        </xsl:call-template>
                    </xsl:template>
                    <xsl:template name="t">
                        <xsl:param name="a:x" select="'default-a'"/>
                        <xsl:param name="b:x" select="'default-b'"/>
                        <xsl:param name="x" select="'default'"/>
                        <out a="{$a:x}" b="{$b:x}" plain="{$x}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(transformCompiled(xml, xslt))
                .contains("a=\"from-a\"")
                .contains("b=\"default-b\"")
                .contains("plain=\"default\"");
    }

    @Test
    @DisplayName("call-template in XSLT 1.0 backwards-compatible mode does not leak a:x into unqualified x")
    void testCallTemplateBackwardsCompatibleModeQNameIsolation() throws Exception {
        String xml = "<doc/>";
        String xslt = """
                <xsl:stylesheet version="1.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:a="urn:a" exclude-result-prefixes="a">
                    <xsl:template match="/">
                        <xsl:call-template name="t">
                            <xsl:with-param name="a:x" select="'from-a'"/>
                        </xsl:call-template>
                    </xsl:template>
                    <xsl:template name="t">
                        <xsl:param name="x" select="'default'"/>
                        <out><xsl:value-of select="$x"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(transformCompiled(xml, xslt)).contains("<out>default</out>");
    }

    @Test
    @DisplayName("call-template in XSLT 3.0 raises XTSE0680 when a:x is passed for undeclared namespace")
    void testCallTemplateMismatchedNamespaceThrowsXTSE0680() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:a="urn-a" xmlns:b="urn-b">
                    <xsl:template match="/">
                        <xsl:call-template name="t">
                            <xsl:with-param name="a:x" select="'from-a'"/>
                        </xsl:call-template>
                    </xsl:template>
                    <xsl:template name="t">
                        <xsl:param name="x" select="'default'"/>
                        <out><xsl:value-of select="$x"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(StaticError.class)
                .hasMessageContaining("XTSE0680");
    }

    @Test
    @DisplayName("Tunnel parameters enforce strict QName isolation across namespaces and prefixes")
    void testTunnelParamQNameIsolation() throws Exception {
        String xml = "<root><child/></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:a="urn:a" xmlns:b="urn:b" exclude-result-prefixes="a b">
                    <xsl:template match="/">
                        <xsl:apply-templates select="root">
                            <xsl:with-param name="a:x" select="'from-a'" tunnel="yes"/>
                        </xsl:apply-templates>
                    </xsl:template>
                    <xsl:template match="root">
                        <xsl:apply-templates select="child"/>
                    </xsl:template>
                    <xsl:template match="child" xmlns:p="urn:a" exclude-result-prefixes="p">
                        <xsl:param name="x" select="'default'" tunnel="yes"/>
                        <xsl:param name="b:x" select="'default-b'" tunnel="yes"/>
                        <xsl:param name="p:x" select="'default-p'" tunnel="yes"/>
                        <out plain="{$x}" b="{$b:x}" p="{$p:x}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(transformCompiled(xml, xslt))
                .contains("plain=\"default\"")
                .contains("b=\"default-b\"")
                .contains("p=\"from-a\"");
    }
}
