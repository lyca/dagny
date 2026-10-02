package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FunctionTypeValidationTest {

    private static final String DUMMY_XML = "<doc><val>42</val><text>hello</text></doc>";

    private Stylesheet loadStylesheet(String xslt) throws Exception {
        return new XsltLoader().load(new StringReader(xslt));
    }

    private String runCompiled(String xml, String xslt) throws Exception {
        Stylesheet stylesheet = loadStylesheet(xslt);
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(store, serializer);
        return writer.toString();
    }

    private String runInterpreted(String xml, String xslt) throws Exception {
        Stylesheet stylesheet = loadStylesheet(xslt);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        return new XsltTransformer().transform(stylesheet, store);
    }

    // --- XTSE0760: xsl:param in xsl:function must not specify default value or tunnel='yes' ---

    @Test
    void testParamWithSelectAttributeFailsStaticCheck() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="http://example.com/fn">
                    <xsl:function name="f:foo">
                        <xsl:param name="p" select="10"/>
                        <xsl:sequence select="$p"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0760");
    }

    @Test
    void testParamWithContentFailsStaticCheck() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="http://example.com/fn">
                    <xsl:function name="f:foo">
                        <xsl:param name="p">default</xsl:param>
                        <xsl:sequence select="$p"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0760");
    }

    @Test
    void testParamWithTunnelAttributeFailsStaticCheck() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="http://example.com/fn">
                    <xsl:function name="f:foo">
                        <xsl:param name="p" tunnel="yes"/>
                        <xsl:sequence select="$p"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0760");
    }

    // --- XTSE0770: duplicate parameter names in xsl:function or duplicate functions ---

    @Test
    void testDuplicateParamNamesFailsStaticCheck() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="http://example.com/fn">
                    <xsl:function name="f:foo">
                        <xsl:param name="x"/>
                        <xsl:param name="x"/>
                        <xsl:sequence select="$x"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0770");
    }

    @Test
    void testDuplicateFunctionDeclarationsFailsStaticCheck() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="http://example.com/fn">
                    <xsl:function name="f:foo">
                        <xsl:param name="x"/>
                        <xsl:sequence select="$x"/>
                    </xsl:function>
                    <xsl:function name="f:foo">
                        <xsl:param name="y"/>
                        <xsl:sequence select="$y"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0770");
    }

    // --- XTSE0740 & XTSE0080: function name namespace constraints ---

    @Test
    void testFunctionWithoutPrefixFailsStaticCheck() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:function name="noPrefix">
                        <xsl:sequence select="1"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0740");
    }

    @Test
    void testFunctionInReservedNamespaceFailsStaticCheck() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:fn="http://www.w3.org/2005/xpath-functions">
                    <xsl:function name="fn:myFunc">
                        <xsl:sequence select="1"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0080");
    }

    // --- XTTE0790: function argument type validation ---

    @Test
    void testFunctionArgumentTypeMismatchThrowsXTTE0790() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    xmlns:f="http://example.com/fn">
                    <xsl:function name="f:calc" as="xs:integer">
                        <xsl:param name="num" as="xs:integer"/>
                        <xsl:sequence select="$num * 2"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <out><xsl:value-of select="f:calc('not-a-number')"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> runCompiled(DUMMY_XML, xslt))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XTTE0790");
    }

    // --- XTTE0780: function return type validation ---

    @Test
    void testFunctionReturnTypeMismatchThrowsXTTE0780() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    xmlns:f="http://example.com/fn">
                    <xsl:function name="f:badReturn" as="xs:integer">
                        <xsl:param name="x"/>
                        <xsl:sequence select="'not-an-integer'"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <out><xsl:value-of select="f:badReturn(1)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> runCompiled(DUMMY_XML, xslt))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XTTE0780");
    }

    @Test
    void testFunctionReturnEmptySequenceWhenItemRequiredThrowsXTTE0780() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    xmlns:f="http://example.com/fn">
                    <xsl:function name="f:emptyReturn" as="xs:integer">
                        <xsl:param name="x"/>
                        <!-- empty body returns () -->
                    </xsl:function>
                    <xsl:template match="/">
                        <out><xsl:value-of select="f:emptyReturn(1)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> runCompiled(DUMMY_XML, xslt))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XTTE0780");
    }

    // --- Valid execution with type matching and numeric promotion ---

    @Test
    void testValidFunctionTypesWithPromotion() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    xmlns:f="http://example.com/fn">
                    <xsl:function name="f:to-double" as="xs:double">
                        <xsl:param name="val" as="xs:double"/>
                        <xsl:sequence select="$val * 1.5"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <out><xsl:value-of select="f:to-double(10)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String resCompiled = runCompiled(DUMMY_XML, xslt);
        assertThat(resCompiled).contains("<out>15</out>");

        String resInterpreted = runInterpreted(DUMMY_XML, xslt);
        assertThat(resInterpreted).contains("<out>15</out>");
    }

    @Test
    void testFunctionAcceptsEmptySequenceForOptionalOrZeroOrMore() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    xmlns:f="http://example.com/fn">
                    <xsl:variable name="v" as="xs:integer*" select="()"/>
                    <xsl:function name="f:emptyOk" as="xs:integer?">
                        <xsl:param name="x" as="xs:string*"/>
                        <xsl:sequence select="()"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <out><xsl:value-of select="count(f:emptyOk($v))"/>-<xsl:value-of select="count($v)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String res = runCompiled(DUMMY_XML, xslt);
        assertThat(res).contains("<out>0-0</out>");
    }

    @Test
    void testFunctionWithEQNameDeclarationAndCall() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:function name="Q{http://example.com/math}double" as="xs:integer">
                        <xsl:param name="x" as="xs:integer"/>
                        <xsl:sequence select="$x * 2"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <out><xsl:value-of select="Q{http://example.com/math}double(21)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String resCompiled = runCompiled(DUMMY_XML, xslt);
        assertThat(resCompiled).contains("<out>42</out>");

        String resInterpreted = runInterpreted(DUMMY_XML, xslt);
        assertThat(resInterpreted).contains("<out>42</out>");
    }

    @Test
    void testFunctionWithoutNameAttributeThrowsXTSE0010() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:function>
                        <xsl:param name="x"/>
                        <xsl:sequence select="$x"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0010");
    }

    @Test
    void testFunctionWithEmptyNamespaceEQNameThrowsXTSE0740() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:function name="Q{}myFunc">
                        <xsl:param name="x"/>
                        <xsl:sequence select="$x"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0740");
    }

    @Test
    void testFunctionWithReservedNamespaceEQNameThrowsXTSE0080() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:function name="Q{http://www.w3.org/1999/XSL/Transform}custom">
                        <xsl:sequence select="1"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0080");
    }
}
