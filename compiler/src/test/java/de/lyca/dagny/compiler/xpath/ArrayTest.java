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

public class ArrayTest {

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
    void testSquareAndCurlyArrayConstructors() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:array="http://www.w3.org/2005/xpath-functions/array">
                    <xsl:template match="/">
                        <xsl:variable name="sq" select="['first', 'second', 'third']"/>
                        <xsl:variable name="curly" select="array { 1 to 3 }"/>
                        <out>
                            <sq-first><xsl:value-of select="$sq?1"/></sq-first>
                            <sq-second><xsl:value-of select="$sq(2)"/></sq-second>
                            <curly-size><xsl:value-of select="array:size($curly)"/></curly-size>
                            <curly-third><xsl:value-of select="$curly?3"/></curly-third>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<sq-first>first</sq-first>");
        assertThat(res1).contains("<sq-second>second</sq-second>");
        assertThat(res1).contains("<curly-size>3</curly-size>");
        assertThat(res1).contains("<curly-third>3</curly-third>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<sq-first>first</sq-first>");
        assertThat(res2).contains("<sq-second>second</sq-second>");
        assertThat(res2).contains("<curly-size>3</curly-size>");
        assertThat(res2).contains("<curly-third>3</curly-third>");
    }

    @Test
    void testArrayFunctions() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:array="http://www.w3.org/2005/xpath-functions/array">
                    <xsl:template match="/">
                        <xsl:variable name="a1" select="['a', 'b', 'c']"/>
                        <xsl:variable name="a2" select="array:append($a1, 'd')"/>
                        <xsl:variable name="a3" select="array:subarray($a2, 2, 2)"/>
                        <xsl:variable name="a4" select="array:reverse($a2)"/>
                        <out>
                            <size><xsl:value-of select="array:size($a2)"/></size>
                            <head><xsl:value-of select="array:head($a2)"/></head>
                            <sub-first><xsl:value-of select="$a3?1"/></sub-first>
                            <rev-first><xsl:value-of select="$a4?1"/></rev-first>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<size>4</size>");
        assertThat(res1).contains("<head>a</head>");
        assertThat(res1).contains("<sub-first>b</sub-first>");
        assertThat(res1).contains("<rev-first>d</rev-first>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<size>4</size>");
        assertThat(res2).contains("<head>a</head>");
        assertThat(res2).contains("<sub-first>b</sub-first>");
        assertThat(res2).contains("<rev-first>d</rev-first>");
    }

    @Test
    void testArrayFlattenAndJoin() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:array="http://www.w3.org/2005/xpath-functions/array">
                    <xsl:template match="/">
                        <xsl:variable name="nested" select="[ [10, 20], [30, [40, 50]] ]"/>
                        <xsl:variable name="joined" select="array:join((['x', 'y'], ['z']))"/>
                        <out>
                            <flat><xsl:value-of select="array:flatten($nested)"/></flat>
                            <join-size><xsl:value-of select="array:size($joined)"/></join-size>
                            <join-all><xsl:value-of select="$joined?*"/></join-all>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<flat>10 20 30 40 50</flat>");
        assertThat(res1).contains("<join-size>3</join-size>");
        assertThat(res1).contains("<join-all>x y z</join-all>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<flat>10 20 30 40 50</flat>");
        assertThat(res2).contains("<join-size>3</join-size>");
        assertThat(res2).contains("<join-all>x y z</join-all>");
    }
}
