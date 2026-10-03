package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CopyInstructionTest {

    @Test
    void testCopyShallowDoesNotCopyAttributesAutomatically() throws Exception {
        String xml = "<item id=\"123\" code=\"abc\">Content</item>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <xsl:copy>
                            <extra/>
                        </xsl:copy>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<item><extra></extra></item>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testCopyPreservesElementAttributesWithCopyOf() throws Exception {
        String xml = "<item id=\"123\" code=\"abc\">Content</item>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <xsl:copy>
                            <xsl:copy-of select="@*"/>
                            <extra/>
                        </xsl:copy>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<item id=\"123\" code=\"abc\"><extra></extra></item>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testCopyNonElementIgnoresBody() throws Exception {
        String xml = "<doc>Some text<!--comment--></doc>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="text()|comment()">
                        <xsl:copy>
                            <ignored/>
                        </xsl:copy>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThat(transformCompiled(xml, xslt)).doesNotContain("<ignored");
        assertThat(transformInterpreted(xml, xslt)).doesNotContain("<ignored");
    }

    @Test
    void testCopyOfDeepCopyPreservesSubtreeAndAttributes() throws Exception {
        String xml = "<library><book isbn=\"978-3\"><title>Advanced Compilers</title><author>Aho</author></book></library>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <result>
                            <xsl:copy-of select="library/book"/>
                        </result>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<result><book isbn=\"978-3\"><title>Advanced Compilers</title><author>Aho</author></book></result>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testCopyOfWithoutSelectThrowsXTSE0010() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:copy-of/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0010");
    }

    @Test
    void testCopyOfNonEmptyThrowsXTSE0260() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:copy-of select=".">
                            <child/>
                        </xsl:copy-of>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0260");
    }

    @Test
    void testInvalidCopyNamespacesThrowsXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:copy copy-namespaces="maybe"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testInvalidAttributeOnCopyThrowsXTSE0090() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:copy unknown="invalid"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0090");
    }

    @Test
    void testInvalidValidationAttributeThrowsXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:copy-of select="." validation="invalid"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testSchemaValidationStrictThrowsXTSE1660() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:copy validation="strict"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE1660");
    }

    @Test
    void testBothTypeAndValidationThrowsXTSE1505() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:copy type="myType" validation="preserve"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE1505");
    }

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
}
