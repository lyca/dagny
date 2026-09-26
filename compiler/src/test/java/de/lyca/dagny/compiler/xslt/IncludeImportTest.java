package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.runtime.error.XsltStaticError;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import org.junit.jupiter.api.Test;

import javax.xml.transform.Source;
import javax.xml.transform.Transformer;
import javax.xml.transform.URIResolver;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class IncludeImportTest {

    private static final String XML = "<root><item id='1'>Hello</item><item id='2'>World</item></root>";

    private static String stripXmlDecl(String s) {
        return s != null && s.startsWith("<?xml") && s.contains("?>") ? s.substring(s.indexOf("?>") + 2) : s;
    }

    private String runTransform(Stylesheet stylesheet, String xml) throws Exception {
        NodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        compiled.transform(store, serializer);
        return stripXmlDecl(writer.toString());
    }

    private String runInterpreted(Stylesheet stylesheet, String xml) throws Exception {
        NodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);

        XsltTransformer transformer = new XsltTransformer();
        transformer.transform(stylesheet, store, serializer);
        return stripXmlDecl(writer.toString());
    }

    @Test
    public void testIncludeWithURIResolver() throws Exception {
        Map<String, String> moduleMap = new HashMap<>();
        moduleMap.put("inc.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <included>[<xsl:value-of select="."/>]</included>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:include href="inc.xsl"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String content = moduleMap.get(href);
            return content != null ? new StreamSource(new StringReader(content), href) : null;
        });

        Stylesheet stylesheet = loader.load(new StringReader(mainXslt));
        String resultBytecode = runTransform(stylesheet, XML);
        String resultInterpreted = runInterpreted(stylesheet, XML);

        String expected = "<out><included>[Hello]</included><included>[World]</included></out>";
        assertEquals(expected, resultBytecode);
        assertEquals(expected, resultInterpreted);
    }

    @Test
    public void testImportPrecedenceOverridingPriority() throws Exception {
        // Base stylesheet has priority="10.0", but importing stylesheet has default priority (0.0)
        // Importing stylesheet MUST take precedence over imported stylesheet!
        Map<String, String> moduleMap = new HashMap<>();
        moduleMap.put("base.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item" priority="10.0">
                        <base-item><xsl:value-of select="."/></base-item>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="base.xsl"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match="item" priority="0.0">
                        <overridden-item><xsl:value-of select="."/></overridden-item>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String content = moduleMap.get(href);
            return content != null ? new StreamSource(new StringReader(content), href) : null;
        });

        Stylesheet stylesheet = loader.load(new StringReader(mainXslt));
        String resultBytecode = runTransform(stylesheet, XML);
        String resultInterpreted = runInterpreted(stylesheet, XML);

        String expected = "<out><overridden-item>Hello</overridden-item><overridden-item>World</overridden-item></out>";
        assertEquals(expected, resultBytecode);
        assertEquals(expected, resultInterpreted);
    }

    @Test
    public void testApplyImports() throws Exception {
        Map<String, String> moduleMap = new HashMap<>();
        moduleMap.put("imported.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <original-value><xsl:value-of select="."/></original-value>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="imported.xsl"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match="item">
                        <wrapper><xsl:apply-imports/></wrapper>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String content = moduleMap.get(href);
            return content != null ? new StreamSource(new StringReader(content), href) : null;
        });

        Stylesheet stylesheet = loader.load(new StringReader(mainXslt));
        String resultBytecode = runTransform(stylesheet, XML);
        String resultInterpreted = runInterpreted(stylesheet, XML);

        String expected = "<out><wrapper><original-value>Hello</original-value></wrapper><wrapper><original-value>World</original-value></wrapper></out>";
        assertEquals(expected, resultBytecode);
        assertEquals(expected, resultInterpreted);
    }

    @Test
    public void testMultiLevelTransitiveImports() throws Exception {
        Map<String, String> moduleMap = new HashMap<>();
        moduleMap.put("level1.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <level1><xsl:value-of select="."/></level1>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        moduleMap.put("level2.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="level1.xsl"/>
                    <xsl:template match="item">
                        <level2><xsl:apply-imports/></level2>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="level2.xsl"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match="item">
                        <level3><xsl:apply-imports/></level3>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String content = moduleMap.get(href);
            return content != null ? new StreamSource(new StringReader(content), href) : null;
        });

        Stylesheet stylesheet = loader.load(new StringReader(mainXslt));
        String resultBytecode = runTransform(stylesheet, XML);
        String resultInterpreted = runInterpreted(stylesheet, XML);

        String expected = "<out><level3><level2><level1>Hello</level1></level2></level3><level3><level2><level1>World</level1></level2></level3></out>";
        assertEquals(expected, resultBytecode);
        assertEquals(expected, resultInterpreted);
    }

    @Test
    public void testImportOrderValidationXTSE0190() {
        String invalidXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:import href="other.xsl"/>
                        <root/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        Exception ex = assertThrows(IllegalArgumentException.class, () -> loader.load(new StringReader(invalidXslt)));
        assertTrue(ex.getMessage().contains("XTSE0190"));
    }

    @Test
    public void testCircularIncludeDetectionXTSE0180() {
        Map<String, String> moduleMap = new HashMap<>();
        moduleMap.put("a.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:include href="b.xsl"/>
                </xsl:stylesheet>
                """);
        moduleMap.put("b.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:include href="a.xsl"/>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String content = moduleMap.get(href);
            return content != null ? new StreamSource(new StringReader(content), href) : null;
        });

        Exception ex = assertThrows(IllegalArgumentException.class, () -> loader.load(new StringReader(moduleMap.get("a.xsl")), "a.xsl"));
        assertTrue(ex.getMessage().contains("XTSE0180") || ex.getMessage().contains("XTSE0210"));
    }

    @Test
    public void testJaxpTransformerWithInclude() throws Exception {
        Map<String, String> moduleMap = new HashMap<>();
        moduleMap.put("module.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <jaxp-item><xsl:value-of select="."/></jaxp-item>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:include href="module.xsl"/>
                    <xsl:template match="/">
                        <jaxp-out><xsl:apply-templates select="root/item"/></jaxp-out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        factory.setURIResolver((href, base) -> {
            String content = moduleMap.get(href);
            return content != null ? new StreamSource(new StringReader(content), href) : null;
        });

        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(mainXslt)));
        StringWriter sw = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(XML)), new StreamResult(sw));

        assertTrue(sw.toString().contains("<jaxp-out><jaxp-item>Hello</jaxp-item><jaxp-item>World</jaxp-item></jaxp-out>"));
    }

    @Test
    void testApplyImportsWithParamsAndTunnel() throws Exception {
        Map<String, String> moduleMap = new HashMap<>();
        moduleMap.put("base.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <xsl:param name="p" select="'default-p'"/>
                        <xsl:param name="t" tunnel="yes" select="'default-t'"/>
                        <base-item p="{$p}" t="{$t}"><xsl:value-of select="."/></base-item>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="base.xsl"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match="item">
                        <override>
                            <xsl:apply-imports>
                                <xsl:with-param name="p" select="'passed-p'"/>
                                <xsl:with-param name="t" tunnel="yes" select="'passed-t'"/>
                            </xsl:apply-imports>
                        </override>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        factory.setURIResolver((href, base) -> {
            String c = moduleMap.get(href);
            return c != null ? new StreamSource(new StringReader(c), href) : null;
        });

        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(mainXslt)));
        StringWriter sw = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(XML)), new StreamResult(sw));

        assertTrue(sw.toString().contains("<out><override><base-item p=\"passed-p\" t=\"passed-t\">Hello</base-item></override><override><base-item p=\"passed-p\" t=\"passed-t\">World</base-item></override></out>"));
    }

    @Test
    void testApplyImportsOutsideTemplateThrowsXTSE0010() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:my="http://example.com/my">
                    <xsl:function name="my:func">
                        <xsl:apply-imports/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE0010", err.getErrorCode());
    }

    @Test
    void testApplyImportsWithSelectOrModeThrowsXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <xsl:apply-imports select="."/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE0020", err.getErrorCode());
    }

    @Test
    void testApplyImportsIllegalChildThrowsXTSE0010() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <xsl:apply-imports>
                            <xsl:value-of select="'illegal'"/>
                        </xsl:apply-imports>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE0010", err.getErrorCode());
    }

    @Test
    void testNextMatchOutsideTemplateThrowsXTSE0010() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:my="http://example.com/my">
                    <xsl:function name="my:func">
                        <xsl:next-match/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE0010", err.getErrorCode());
    }

    @Test
    void testImportAfterVariableThrowsXTSE0210() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="x" select="1"/>
                    <xsl:import href="sub.xsl"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE0210", err.getErrorCode());
    }

    @Test
    void testImportAfterIncludeThrowsXTSE0210() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:include href="sub.xsl"/>
                    <xsl:import href="sub2.xsl"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> new javax.xml.transform.stream.StreamSource(
                new java.io.StringReader("<xsl:stylesheet version=\"3.0\" xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\"/>"), href));
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE0210", err.getErrorCode());
    }

    @Test
    void testImportAfterTemplateThrowsXTSE0210() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"/>
                    <xsl:import href="sub.xsl"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE0210", err.getErrorCode());
    }

    @Test
    void testImportAfterDeclarationInIncludedFileThrowsXTSE0210() {
        Map<String, String> moduleMap = new HashMap<>();
        moduleMap.put("inc.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="y" select="2"/>
                    <xsl:import href="sub.xsl"/>
                </xsl:stylesheet>
                """);
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:include href="inc.xsl"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String c = moduleMap.get(href);
            return c != null ? new javax.xml.transform.stream.StreamSource(new java.io.StringReader(c), href) : null;
        });
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE0210", err.getErrorCode());
    }

    @Test
    void testIncludedModuleWithValidImportRetainsTemplatesAndPrecedence() throws Exception {
        Map<String, String> moduleMap = new HashMap<>();
        moduleMap.put("imported.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <imported>[<xsl:value-of select="."/>]</imported>
                    </xsl:template>
                    <xsl:template match="extra">
                        <extra-imported><xsl:value-of select="."/></extra-imported>
                    </xsl:template>
                </xsl:stylesheet>
                """);
        moduleMap.put("included.xsl", """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="imported.xsl"/>
                    <xsl:template match="item">
                        <included>[<xsl:value-of select="."/>]</included>
                    </xsl:template>
                </xsl:stylesheet>
                """);
        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:include href="included.xsl"/>
                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="root/item"/>
                            <xsl:apply-templates select="root/extra"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root><item>A</item><extra>B</extra></root>";
        XsltLoader loader = new XsltLoader();
        loader.setURIResolver((href, base) -> {
            String c = moduleMap.get(href);
            return c != null ? new javax.xml.transform.stream.StreamSource(new java.io.StringReader(c), href) : null;
        });
        Stylesheet stylesheet = loader.load(new StringReader(mainXslt));

        String expected = "<out><included>[A]</included><extra-imported>B</extra-imported></out>";

        String bytecodeRes = runTransform(stylesheet, xml);
        String interpretedRes = runInterpreted(stylesheet, xml);

        assertEquals(expected, bytecodeRes);
        assertEquals(expected, interpretedRes);
    }
}
