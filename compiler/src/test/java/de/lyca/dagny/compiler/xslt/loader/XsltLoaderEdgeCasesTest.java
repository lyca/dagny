package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XsltLoaderEdgeCasesTest {

    private String runTransform(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        compiled.transform(store, serializer);
        String s = writer.toString();
        return s.startsWith("<?xml") && s.contains("?>") ? s.substring(s.indexOf("?>") + 2) : s;
    }

    // =========================================================================
    // 1. SIMPLIFIED STYLESHEET MODULES (§3.7)
    // =========================================================================

    @Test
    void testSimplifiedStylesheetExecution() throws Exception {
        String xslt = """
                <html xsl:version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <head>
                        <title>Report</title>
                    </head>
                    <body>
                        <h1><xsl:value-of select="/doc/title"/></h1>
                        <p data-author="{/doc/author}">Content</p>
                    </body>
                </html>
                """;
        String xml = "<doc><title>Hello World</title><author>Alice</author></doc>";

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        assertThat(stylesheet.templates()).hasSize(1);
        TemplateRule rootRule = stylesheet.templates().get(0);
        assertThat(rootRule.matchPattern()).isEqualTo("/");
        assertThat(rootRule.backwardsCompatible()).isFalse();

        String result = runTransform(stylesheet, xml);
        assertThat(result).contains("<h1>Hello World</h1>");
        assertThat(result).contains("data-author=\"Alice\"");
    }

    @Test
    void testSimplifiedStylesheetBackwardsCompatible() throws Exception {
        String xslt = """
                <html xsl:version="1.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <body/>
                </html>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        assertThat(stylesheet.templates()).hasSize(1);
        TemplateRule rootRule = stylesheet.templates().get(0);
        assertThat(rootRule.matchPattern()).isEqualTo("/");
        assertThat(rootRule.backwardsCompatible()).isTrue();
    }

    @Test
    void testSimplifiedStylesheetMissingVersionThrowsXTSE0150() {
        String xslt = """
                <html xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <body/>
                </html>
                """;
        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError err = (XsltStaticError) e;
                    assertThat(err.getErrorCode()).isEqualTo("XTSE0150");
                    assertThat(err.location().line()).isEqualTo(1);
                });
    }

    @Test
    void testImportingSimplifiedStylesheetAndMissingVersionThrowsXTSE0165() throws Exception {
        Map<String, String> modules = new HashMap<>();
        modules.put("simp.xsl", """
                <html xsl:version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <body/>
                </html>
                """);
        modules.put("invalid.xml", """
                <html><body/></html>
                """);

        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="simp.xsl"/>
                </xsl:stylesheet>
                """;
        String badXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="invalid.xml"/>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String c = modules.get(href);
            return c != null ? new StreamSource(new StringReader(c), href) : null;
        });

        Stylesheet stylesheet = loader.load(new StringReader(mainXslt));
        assertThat(runTransform(stylesheet, "<doc/>")).contains("<html>");

        assertThatThrownBy(() -> loader.load(new StringReader(badXslt)))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> assertThat(((XsltStaticError) e).getErrorCode()).isEqualTo("XTSE0165"));
    }

    @Test
    void testIncludingSimplifiedStylesheetAndMissingVersionThrowsXTSE0165() throws Exception {
        Map<String, String> modules = new HashMap<>();
        modules.put("simp.xsl", """
                <html xsl:version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <body/>
                </html>
                """);
        modules.put("invalid.xml", """
                <html><body/></html>
                """);

        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:include href="simp.xsl"/>
                </xsl:stylesheet>
                """;
        String badXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:include href="invalid.xml"/>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String c = modules.get(href);
            return c != null ? new StreamSource(new StringReader(c), href) : null;
        });

        Stylesheet stylesheet = loader.load(new StringReader(mainXslt));
        assertThat(runTransform(stylesheet, "<doc/>")).contains("<html>");

        assertThatThrownBy(() -> loader.load(new StringReader(badXslt)))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> assertThat(((XsltStaticError) e).getErrorCode()).isEqualTo("XTSE0165"));
    }

    @Test
    void testSimplifiedStylesheetWithInScopeNamespacesAndExpandText() throws Exception {
        String xslt = """
                <html xsl:version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                      xmlns:my="http://example.org/my" xsl:expand-text="yes">
                    <body>{count(/doc/*)}</body>
                </html>
                """;
        String xml = "<doc><a/><b/></doc>";
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        String result = runTransform(stylesheet, xml);
        assertThat(result).contains("<body>2</body>");
    }

    // =========================================================================
    // 2. USE-WHEN WITH O(1) SUBTREE SKIPPING
    // =========================================================================

    @Test
    void testUseWhenTrueRetainedFalseDropped() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <keep xsl:use-when="true()">Retained</keep>
                            <drop xsl:use-when="false()">Dropped</drop>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root/>";
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        String result = runTransform(stylesheet, xml);
        assertThat(result).contains("<keep>Retained</keep>");
        assertThat(result).doesNotContain("<drop>");
    }

    @Test
    void testUseWhenFalseDropsEntireSubtreeWithoutEvaluation() throws Exception {
        // If the subtree was not skipped in O(1), the invalid XSLT elements and broken syntax
        // inside the excluded element would throw static compilation errors!
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="v" use-when="false()">
                        <xsl:unknown-instruction-that-does-not-exist/>
                        <xsl:if test="---this is completely invalid xpath syntax !!!---"/>
                        <xsl:call-template name="non-existent-template-reference"/>
                    </xsl:variable>

                    <xsl:template match="/">
                        <out>OK</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        // Must compile successfully without errors because the entire subtree is dropped in O(1)!
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        assertThat(stylesheet.globalVariables()).isEmpty();
        String result = runTransform(stylesheet, "<root/>");
        assertThat(result).contains("<out>OK</out>");
    }

    @Test
    void testUseWhenWithSystemPropertyAndStaticVariables() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="env" static="yes" select="'production'"/>
                    <xsl:template match="/" use-when="$env = 'production' and system-property('xsl:version') = '3.0'">
                        <out>Prod 3.0</out>
                    </xsl:template>
                    <xsl:template match="/" use-when="$env = 'development'">
                        <out>Dev</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        assertThat(stylesheet.templates()).hasSize(1);
        String result = runTransform(stylesheet, "<root/>");
        assertThat(result).contains("<out>Prod 3.0</out>");
    }

    @Test
    void testForbiddenXslUseWhenOnXsltElementThrowsXTSE0090() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/" xsl:use-when="true()">
                        <out/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError err = (XsltStaticError) e;
                    assertThat(err.getErrorCode()).isEqualTo("XTSE0090");
                    assertThat(err.location().line()).isEqualTo(2);
                });
    }

    @Test
    void testInvalidUseWhenExpressionSyntaxThrowsXPST0003() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/" use-when="1 div 0 and ???syntax error???">
                        <out/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError err = (XsltStaticError) e;
                    assertThat(err.getErrorCode()).isEqualTo("XPST0003");
                    assertThat(err.location().line()).isEqualTo(2);
                });
    }

    @Test
    void testUseWhenDynamicEvaluationFailureThrowsXTSE0550() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/" use-when="xs:integer('not-a-number') = 1">
                        <out/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError err = (XsltStaticError) e;
                    assertThat(err.getErrorCode()).isEqualTo("XTSE0550");
                    assertThat(err.location().line()).isEqualTo(3);
                });
    }

    @Test
    void testUseWhenNestedHierarchies() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <root>
                            <xsl:if test="true()" use-when="true()">
                                <xsl:if test="true()" use-when="false()">
                                    <xsl:invalid-instruction use-when="false()"/>
                                </xsl:if>
                                <sibling xsl:use-when="true()">Valid</sibling>
                            </xsl:if>
                        </root>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        String result = runTransform(stylesheet, "<doc/>");
        assertThat(result).contains("<sibling>Valid</sibling>");
        assertThat(result).doesNotContain("invalid");
    }

    // =========================================================================
    // 3. SHADOW ATTRIBUTES
    // =========================================================================

    @Test
    void testShadowAttributeExpansion() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="modeName" static="yes" select="'special'"/>
                    <xsl:template match="/" _mode="{$modeName}">
                        <out>Special Mode</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        assertThat(stylesheet.templates()).hasSize(1);
        assertThat(stylesheet.templates().get(0).mode()).isEqualTo("special");
    }

    @Test
    void testShadowUseWhenExpansion() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="cond" static="yes" select="42"/>
                    <xsl:template match="/">
                        <out>
                            <xsl:text _use-when="{$cond} = 42">First</xsl:text>
                            <xsl:text _use-when="{$cond} != 42">Second</xsl:text>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        String result = runTransform(stylesheet, "<doc/>");
        assertThat(result).contains("<out>First</out>");
        assertThat(result).doesNotContain("Second");
    }

    @Test
    void testShadowAttributeOnLreInXsltNamespaceThrowsXTSE0805() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <div xsl:_class="active"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError err = (XsltStaticError) e;
                    assertThat(err.getErrorCode()).isEqualTo("XTSE0805");
                    assertThat(err.location().line()).isEqualTo(3);
                });
    }

    @Test
    void testDoubleUnderscoreNotTreatedAsShadowAttribute() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <div __custom_attr="preserved"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        String result = runTransform(stylesheet, "<doc/>");
        assertThat(result).contains("__custom_attr=\"preserved\"");
    }

    // =========================================================================
    // 4. XML-BASE
    // =========================================================================

    @Test
    void testXmlBaseOnRootElementResolvesRelativeInclude() throws Exception {
        Map<String, String> modules = new HashMap<>();
        modules.put("http://example.com/base/inc.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <included>[<xsl:value-of select="."/>]</included>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xml:base="http://example.com/base/style.xsl">
                    <xsl:include href="inc.xsl"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String fullUri = base != null ? FlatNodeStore.resolveUriString(base, href) : href;
            String c = modules.get(fullUri);
            if (c == null) c = modules.get(href);
            return c != null ? new StreamSource(new StringReader(c), fullUri) : null;
        });

        Stylesheet stylesheet = loader.load(new StringReader(mainXslt), "http://example.com/other/main.xsl");
        String result = runTransform(stylesheet, "<root><item>BaseTest</item></root>");
        assertThat(result).contains("<included>[BaseTest]</included>");
    }

    @Test
    void testXmlBaseOnIncludeElement() throws Exception {
        Map<String, String> modules = new HashMap<>();
        modules.put("http://sub.org/dir/inc2.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <inc2><xsl:value-of select="."/></inc2>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:include href="inc2.xsl" xml:base="http://sub.org/dir/dummy.xsl"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String fullUri = base != null ? FlatNodeStore.resolveUriString(base, href) : href;
            String c = modules.get(fullUri);
            if (c == null) c = modules.get(href);
            return c != null ? new StreamSource(new StringReader(c), fullUri) : null;
        });

        Stylesheet stylesheet = loader.load(new StringReader(mainXslt), "http://main.org/main.xsl");
        String result = runTransform(stylesheet, "<root><item>SubBaseTest</item></root>");
        assertThat(result).contains("<inc2>SubBaseTest</inc2>");
    }

    // =========================================================================
    // 5. CIRCULAR IMPORTS / INCLUDES & PRECEDENCE
    // =========================================================================

    @Test
    void testDirectCircularIncludeThrowsXTSE0180() {
        Map<String, String> modules = new HashMap<>();
        modules.put("cycle.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:include href="cycle.xsl"/>
                    <xsl:template match="/"/>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String c = modules.get(href);
            return c != null ? new StreamSource(new StringReader(c), href) : null;
        });

        assertThatThrownBy(() -> loader.load(new StringReader(modules.get("cycle.xsl")), "cycle.xsl"))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError err = (XsltStaticError) e;
                    assertThat(err.getErrorCode()).isIn("XTSE0180", "XTSE0210");
                });
    }

    @Test
    void testDirectCircularImportThrowsXTSE0210() {
        Map<String, String> modules = new HashMap<>();
        modules.put("cycle_import.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="cycle_import.xsl"/>
                    <xsl:template match="/"/>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String c = modules.get(href);
            return c != null ? new StreamSource(new StringReader(c), href) : null;
        });

        assertThatThrownBy(() -> loader.load(new StringReader(modules.get("cycle_import.xsl")), "cycle_import.xsl"))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError err = (XsltStaticError) e;
                    assertThat(err.getErrorCode()).isEqualTo("XTSE0210");
                });
    }

    @Test
    void testDuplicateImportWithStaticVariableThrowsXTSE3450() {
        Map<String, String> modules = new HashMap<>();
        modules.put("static_lib.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="shared" static="yes" select="42"/>
                </xsl:stylesheet>
                """);
        modules.put("mod1.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="static_lib.xsl"/>
                </xsl:stylesheet>
                """);
        modules.put("mod2.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="shared" static="yes" select="99"/>
                </xsl:stylesheet>
                """);

        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="mod1.xsl"/>
                    <xsl:import href="mod2.xsl"/>
                    <xsl:template match="/"/>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String c = modules.get(href);
            return c != null ? new StreamSource(new StringReader(c), href) : null;
        });

        assertThatThrownBy(() -> loader.load(new StringReader(mainXslt), "main.xsl"))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> assertThat(((XsltStaticError) e).getErrorCode()).isEqualTo("XTSE3450"));
    }

    // =========================================================================
    // 6. SOURCE LOCATIONS IN STATIC ERRORS
    // =========================================================================

    @Test
    void testStaticErrorContainsPreciseSourceLocationOnRoot() {
        String xslt = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt), "file:///test.xsl"))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError err = (XsltStaticError) e;
                    assertThat(err.getErrorCode()).isEqualTo("XTSE0010");
                    assertThat(err.location().isKnown()).isTrue();
                    assertThat(err.location().line()).isEqualTo(1);
                    assertThat(err.getMessage()).contains("1:");
                });
    }

    @Test
    void testStaticErrorContainsPreciseSourceLocationOnChildElement() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <!-- Comment line 3 -->
                    <!-- Comment line 4 -->
                    <!-- Comment line 5 -->
                    <xsl:template name="good"/>
                    <xsl:template name="bad" forbidden-attribute="val"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt), "file:///my_sheet.xsl"))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError err = (XsltStaticError) e;
                    assertThat(err.getErrorCode()).isEqualTo("XTSE0090");
                    assertThat(err.location().isKnown()).isTrue();
                    assertThat(err.location().line()).isEqualTo(7);
                    assertThat(err.getMessage()).contains("7:");
                    assertThat(err.getMessage()).contains("XTSE0090");
                });
    }

    @Test
    void testStaticErrorContainsPreciseSourceLocationOnShadowAttribute() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <!-- Line 4 -->
                        <div xsl:_foo="invalid"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt), "file:///shadow.xsl"))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError err = (XsltStaticError) e;
                    assertThat(err.getErrorCode()).isEqualTo("XTSE0805");
                    assertThat(err.location().isKnown()).isTrue();
                    assertThat(err.location().line()).isEqualTo(5);
                    assertThat(err.getMessage()).contains("5:");
                });
    }
}
