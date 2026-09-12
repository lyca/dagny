package de.lyca.dagny.compiler.xslt;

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

public class PatternMatchTest {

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
    void testPositionalPatternMatch() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match="item[1]" priority="2">
                        <first><xsl:value-of select="."/></first>
                    </xsl:template>
                    <xsl:template match="item" priority="1">
                        <other><xsl:value-of select="."/></other>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root><item>A</item><item>B</item><item>C</item></root>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<out><first>A</first><other>B</other><other>C</other></out>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<out><first>A</first><other>B</other><other>C</other></out>");
    }

    @Test
    void testUnionAndPredicatePatternMatch() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/*"/></out>
                    </xsl:template>
                    <xsl:template match="a | b">
                        <ab><xsl:value-of select="."/></ab>
                    </xsl:template>
                    <xsl:template match="c[@flag='yes']">
                        <cyes><xsl:value-of select="."/></cyes>
                    </xsl:template>
                    <xsl:template match="*">
                        <fallback><xsl:value-of select="."/></fallback>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root><a>1</a><c flag='yes'>2</c><b>3</b><d>4</d></root>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<out><ab>1</ab><cyes>2</cyes><ab>3</ab><fallback>4</fallback></out>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<out><ab>1</ab><cyes>2</cyes><ab>3</ab><fallback>4</fallback></out>");
    }

    @Test
    void testDescendantPathPattern() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="//p"/></out>
                    </xsl:template>
                    <xsl:template match="doc//section/p">
                        <sec-p><xsl:value-of select="."/></sec-p>
                    </xsl:template>
                    <xsl:template match="p">
                        <plain-p><xsl:value-of select="."/></plain-p>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<doc><p>top</p><chapter><section><p>nested</p></section></chapter></doc>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<out><plain-p>top</plain-p><sec-p>nested</sec-p></out>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<out><plain-p>top</plain-p><sec-p>nested</sec-p></out>");
    }

    @Test
    void testMultiplePredicatesPatternMatch() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match="item[@type='special'][2]" priority="3">
                        <second-special><xsl:value-of select="."/></second-special>
                    </xsl:template>
                    <xsl:template match="item[@type='special']" priority="2">
                        <special><xsl:value-of select="."/></special>
                    </xsl:template>
                    <xsl:template match="item" priority="1">
                        <normal><xsl:value-of select="."/></normal>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <root>
                    <item type="normal">1</item>
                    <item type="special">2</item>
                    <item type="normal">3</item>
                    <item type="special">4</item>
                    <item type="special">5</item>
                </root>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<out><normal>1</normal><special>2</special><normal>3</normal><second-special>4</second-special><special>5</special></out>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<out><normal>1</normal><special>2</special><normal>3</normal><second-special>4</second-special><special>5</special></out>");
    }

    @Test
    void testAbsoluteRootPatternWithPredicate() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="/*"/></out>
                    </xsl:template>
                    <xsl:template match="/root">
                        <got-root><xsl:apply-templates select="entry"/></got-root>
                    </xsl:template>
                    <xsl:template match="/root/entry[1]">
                        <first-entry><xsl:value-of select="."/></first-entry>
                    </xsl:template>
                    <xsl:template match="entry">
                        <other-entry><xsl:value-of select="."/></other-entry>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root><entry>X</entry><entry>Y</entry></root>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<out><got-root><first-entry>X</first-entry><other-entry>Y</other-entry></got-root></out>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<out><got-root><first-entry>X</first-entry><other-entry>Y</other-entry></got-root></out>");
    }
}
