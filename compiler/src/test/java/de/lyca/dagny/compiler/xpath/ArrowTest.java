package de.lyca.dagny.compiler.xpath;

import static org.assertj.core.api.Assertions.assertThat;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import java.io.StringReader;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;

public class ArrowTest {

    private String runTransform(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        compiled.transform(store, serializer);
        return writer.toString();
    }

    private String runInterpreted(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());

        XsltTransformer transformer = new XsltTransformer();
        transformer.transform(stylesheet, store, serializer);
        return writer.toString();
    }

    @Test
    void testArrowOperatorChaining() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:fn="http://www.w3.org/2005/xpath-functions">
                    <xsl:template match="/">
                        <out>
                            <res><xsl:value-of select="' hello world ' => normalize-space() => upper-case()"/></res>
                            <sub><xsl:value-of select="'abcdef' => substring(2, 3)"/></sub>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<res>HELLO WORLD</res>");
        assertThat(res1).contains("<sub>bcd</sub>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<res>HELLO WORLD</res>");
        assertThat(res2).contains("<sub>bcd</sub>");
    }

    @Test
    void testStringConcatOperator() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <cat><xsl:value-of select="'Hello' || ', ' || 'World' || '!'"/></cat>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<cat>Hello, World!</cat>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<cat>Hello, World!</cat>");
    }

    @Test
    void testSimpleMapOperator() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <nums><xsl:value-of select="(1 to 3) ! (. * 2)"/></nums>
                            <strs><xsl:value-of select="('abc', 'def') ! upper-case(.)"/></strs>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<nums>2 4 6</nums>");
        assertThat(res1).contains("<strs>ABC DEF</strs>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<nums>2 4 6</nums>");
        assertThat(res2).contains("<strs>ABC DEF</strs>");
    }
}
