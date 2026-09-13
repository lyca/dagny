package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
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

class EvaluateInstructionTest {

    @Test
    void testBasicEvaluate() throws Exception {
        String xml = "<root><item>Hello</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:evaluate xpath="'1 + 2'"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out>3</out>");
    }

    @Test
    void testEvaluateWithVariableExpression() throws Exception {
        String xml = "<root><expr>10 * 5</expr></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="dyn" select="root/expr"/>
                        <out><xsl:evaluate xpath="$dyn"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out>50</out>");
    }

    @Test
    void testEvaluateWithParams() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:evaluate xpath="'$a * $b + $c'">
                                <xsl:with-param name="a" select="6"/>
                                <xsl:with-param name="b" select="7"/>
                                <xsl:with-param name="c" select="2"/>
                            </xsl:evaluate>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out>44</out>");
    }

    @Test
    void testEvaluateWithContextItem() throws Exception {
        String xml = "<root><child name='testChild'/></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:evaluate xpath="'@name'" context-item="root/child"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out name=\"testChild\">");
    }

    @Test
    void testEvaluateInterpretedMode() throws Exception {
        String xml = "<root><a val='10'/><b val='20'/></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:evaluate xpath="'$x + $y'">
                                <xsl:with-param name="x" select="root/a/@val"/>
                                <xsl:with-param name="y" select="root/b/@val"/>
                            </xsl:evaluate>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        XsltTransformer transformer = new XsltTransformer();
        String result = transformer.transform(stylesheet, xmlStore);
        assertThat(result).contains("<out>30.0</out>");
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
