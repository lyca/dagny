package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ForwardsCompatibleTest {

    private static String transformCompiled(String xml, String xslt) throws Exception {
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

    private static String transformInterpreted(String xml, String xslt) throws Exception {
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        XsltTransformer transformer = new XsltTransformer();
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        transformer.transform(stylesheet, xmlStore, serializer);

        return writer.toString();
    }

    @Test
    void testMissingVersionThrowsStaticError() {
        String xslt = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>test</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> {
            new XsltLoader().load(new StringReader(xslt));
        });
        assertEquals("XTSE0010", err.getErrorCode());
    }

    @Test
    void testSimplifiedStylesheetMissingXslVersionThrowsXTSE0150() {
        String xslt = """
                <out xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    test
                </out>
                """;
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> {
            new XsltLoader().load(new StringReader(xslt));
        });
        assertEquals("XTSE0150", err.getErrorCode());
    }

    @Test
    void testUnknownInstructionThrowsStaticErrorInVersion30() {
        String xslt = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="3.0">
                    <xsl:template match="/">
                        <out>
                            <xsl:future-instruction>
                                <xsl:fallback>Fallback content</xsl:fallback>
                            </xsl:future-instruction>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> {
            new XsltLoader().load(new StringReader(xslt));
        });
        assertEquals("XTSE0010", err.getErrorCode());
    }

    @Test
    void testUnknownTopLevelElementThrowsStaticErrorInVersion30() {
        String xslt = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="3.0">
                    <xsl:future-declaration match="*"/>
                    <xsl:template match="/">
                        <out>test</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> {
            new XsltLoader().load(new StringReader(xslt));
        });
        assertEquals("XTSE0010", err.getErrorCode());
    }

    @Test
    void testUnknownTopLevelIgnoredInForwardsCompatibleMode() throws Exception {
        String xslt = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="4.0">
                    <xsl:future-declaration match="*">
                        <child>ignore me</child>
                    </xsl:future-declaration>
                    <xsl:template match="/">
                        <out>success</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root/>";
        assertThat(transformCompiled(xml, xslt)).contains("<out>success</out>");
        assertThat(transformInterpreted(xml, xslt)).contains("<out>success</out>");
    }

    @Test
    void testFallbackExecutesInForwardsCompatibleMode() throws Exception {
        String xslt = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="4.0">
                    <xsl:template match="/">
                        <out>
                            <xsl:super-advanced-feature arg="abc">
                                <ignore-this-element/>
                                <xsl:fallback>Fallback Part 1 </xsl:fallback>
                                <xsl:fallback>Fallback Part 2</xsl:fallback>
                            </xsl:super-advanced-feature>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root/>";
        assertThat(transformCompiled(xml, xslt)).contains("<out>Fallback Part 1 Fallback Part 2</out>");
        assertThat(transformInterpreted(xml, xslt)).contains("<out>Fallback Part 1 Fallback Part 2</out>");
    }

    @Test
    void testUnsupportedInstructionWithoutFallbackThrowsStaticError() {
        String xslt = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="5.0">
                    <xsl:template match="/">
                        <out>
                            <xsl:unsupported-no-fallback opt="x"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> {
            new XsltLoader().load(new StringReader(xslt));
        });
        assertEquals("XTSE0010", err.getErrorCode());
    }

    @Test
    void testFallbackIgnoredInRecognizedInstruction() throws Exception {
        String xslt = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="4.0">
                    <xsl:template match="/">
                        <out>
                            <xsl:attribute name="attr">
                                <xsl:text>value</xsl:text>
                                <xsl:fallback>Must not appear</xsl:fallback>
                            </xsl:attribute>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root/>";
        assertThat(transformCompiled(xml, xslt)).contains("<out attr=\"value\"></out>");
        assertThat(transformInterpreted(xml, xslt)).contains("<out attr=\"value\"></out>");
    }

    @Test
    void testExtensionElementFallback() throws Exception {
        String xslt = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:ext="http://example.com/ext"
                                extension-element-prefixes="ext"
                                version="3.0">
                    <xsl:template match="/">
                        <out>
                            <ext:do-something param="123">
                                <xsl:fallback>Extension fallback executed</xsl:fallback>
                            </ext:do-something>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root/>";
        assertThat(transformCompiled(xml, xslt)).contains("<out>Extension fallback executed</out>");
        assertThat(transformInterpreted(xml, xslt)).contains("<out>Extension fallback executed</out>");
    }
}
