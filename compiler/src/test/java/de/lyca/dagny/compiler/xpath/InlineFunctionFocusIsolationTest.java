package de.lyca.dagny.compiler.xpath;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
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

class InlineFunctionFocusIsolationTest {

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

    @Test
    @DisplayName("Test 1: Inline function accessing '.' with outer context node raises XPDY0002")
    void test1_inlineFunctionAccessingContextItemThrowsXPDY0002() {
        String xml = "<root><item>Hello</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/root">
                        <xsl:variable name="f" select="function() { . }"/>
                        <out><xsl:value-of select="$f()"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transform(xml, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XPDY0002");
    }

    @Test
    @DisplayName("Test 2: Inline function accessing position() inside xsl:for-each raises XPDY0002")
    void test2_inlineFunctionAccessingPositionThrowsXPDY0002() {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:for-each select="1 to 5">
                            <xsl:variable name="f" select="function() { position() }"/>
                            <out><xsl:value-of select="$f()"/></out>
                        </xsl:for-each>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transform(xml, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XPDY0002");
    }

    @Test
    @DisplayName("Test 3: Inline function accessing current() raises XPDY0002")
    void test3_inlineFunctionAccessingCurrentThrowsXPDY0002() {
        String xml = "<root><item>Test</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/root">
                        <xsl:variable name="f" select="function() { current() }"/>
                        <out><xsl:value-of select="$f()"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transform(xml, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageMatching(".*(XPDY0002|XTDE1360).*");
    }

    @Test
    @DisplayName("Test 4: Inline function with relative path child::item raises XPDY0002")
    void test4_inlineFunctionRelativePathThrowsXPDY0002() {
        String xml = "<root><item>Test</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/root">
                        <xsl:variable name="f" select="function() { child::item }"/>
                        <out><xsl:value-of select="$f()"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transform(xml, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XPDY0002");
    }

    @Test
    @DisplayName("Test 5: Inline function establishing new inner focus evaluates correctly")
    void test5_inlineFunctionWithInnerFocusSucceeds() throws Exception {
        String xml = "<root><item id='1'>A</item><item id='2'>B</item><item id='3'>C</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/root">
                        <xsl:variable name="calc" select="function($seq) { $seq ! (. * position()) }"/>
                        <xsl:variable name="pick" select="function($node) { $node/item[position() = 2] }"/>
                        <out>
                            <res1><xsl:value-of select="$calc((10, 20, 30))"/></res1>
                            <res2><xsl:value-of select="$pick(.)"/></res2>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<res1>10 40 90</res1>");
        assertThat(result).contains("<res2>B</res2>");
    }

    @Test
    @DisplayName("Test 6: Nested inline functions capturing let, for, and xsl:variable bindings")
    void test6_nestedInlineFunctionsCapturingVariables() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="base" select="100"/>
                        <xsl:variable name="outer" select="function($x) {
                            let $y := $x + $base
                            return function($z) {
                                (for $i in (1 to $z) return $i * $y)
                            }
                        }"/>
                        <xsl:variable name="inner" select="$outer(5)"/>
                        <out><xsl:value-of select="$inner(3)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out>105 210 315</out>");
    }

    @Test
    @DisplayName("Test 7: NamedFunctionRef name#0 with focus vs called inside inline function without focus")
    void test7_namedFunctionRefCallSiteFocusVsInlineFunction() throws Exception {
        String xml = "<root><a/><b/><c/></root>";
        String xsltSuccess = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/root">
                        <xsl:variable name="fnRef" select="name#0"/>
                        <out><xsl:value-of select="* ! $fnRef()"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xsltSuccess);
        assertThat(result).contains("<out>a b c</out>");

        String xsltFailure = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/root">
                        <xsl:variable name="fnRef" select="name#0"/>
                        <xsl:variable name="inline" select="function() { $fnRef() }"/>
                        <out><xsl:value-of select="$inline()"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transform(xml, xsltFailure))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XPDY0002");
    }

    @Test
    @DisplayName("Test 8: fn:function-lookup captures focus at lookup time")
    void test8_functionLookupFreezesContextAtLookupTime() throws Exception {
        String xml = "<root/>";
        String xsltLookupOutside = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema" xmlns:fn="http://www.w3.org/2005/xpath-functions" exclude-result-prefixes="xs fn">
                    <xsl:template match="/">
                        <xsl:for-each select="10 to 12">
                            <xsl:if test="position() = 2">
                                <xsl:variable name="lookupFn" select="function-lookup(xs:QName('fn:position'), 0)"/>
                                <xsl:variable name="inlineCall" select="function() { $lookupFn() }"/>
                                <out><xsl:value-of select="$inlineCall()"/></out>
                            </xsl:if>
                        </xsl:for-each>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xsltLookupOutside);
        assertThat(result).contains("<out>2</out>");

        String xsltLookupInside = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema" xmlns:fn="http://www.w3.org/2005/xpath-functions" exclude-result-prefixes="xs fn">
                    <xsl:template match="/">
                        <xsl:for-each select="10 to 12">
                            <xsl:variable name="inlineCall" select="function() {
                                let $lookupFn := function-lookup(xs:QName('fn:position'), 0)
                                return $lookupFn()
                            }"/>
                            <out><xsl:value-of select="$inlineCall()"/></out>
                        </xsl:for-each>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transform(xml, xsltLookupInside))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XPDY0002");
    }

    @Test
    @DisplayName("Test 8: Function called from inside inline function can access global variable")
    void testFunctionInsideInlineAccessesGlobalVariable() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    xmlns:my="http://example.com/fn">
                    <xsl:variable name="globalMsg" select="'hello from global'"/>
                    <xsl:function name="my:readGlobal" as="xs:string" visibility="public">
                        <xsl:sequence select="$globalMsg"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <xsl:variable name="inlineFn" select="function() { my:readGlobal() }"/>
                        <out><xsl:value-of select="$inlineFn()"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains(">hello from global</out>");
    }
}
