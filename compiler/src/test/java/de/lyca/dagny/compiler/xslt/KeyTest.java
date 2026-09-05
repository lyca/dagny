package de.lyca.dagny.compiler.xslt;

import static org.assertj.core.api.Assertions.assertThat;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import java.io.StringReader;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;

public class KeyTest {

    private String runTransform(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(store, serializer);
        return writer.toString();
    }

    private String runInterpreted(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        XsltTransformer transformer = new XsltTransformer();
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        transformer.transform(stylesheet, store, serializer);
        return writer.toString();
    }

    @Test
    void testBasicKeyLookup() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="emp-by-dept" match="employee" use="@dept"/>
                    <xsl:template match="/">
                        <departments>
                            <sales>
                                <xsl:for-each select="key('emp-by-dept', 'sales')">
                                    <name><xsl:value-of select="@name"/></name>
                                </xsl:for-each>
                            </sales>
                            <it>
                                <xsl:for-each select="key('emp-by-dept', 'it')">
                                    <name><xsl:value-of select="@name"/></name>
                                </xsl:for-each>
                            </it>
                        </departments>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <company>
                    <employee name="Alice" dept="sales"/>
                    <employee name="Bob" dept="it"/>
                    <employee name="Charlie" dept="sales"/>
                    <employee name="Dave" dept="hr"/>
                </company>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<sales><name>Alice</name><name>Charlie</name></sales>");
        assertThat(res1).contains("<it><name>Bob</name></it>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<sales><name>Alice</name><name>Charlie</name></sales>");
        assertThat(res2).contains("<it><name>Bob</name></it>");
    }

    @Test
    void testKeyWithSequenceLookup() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="item-by-category" match="item" use="@category"/>
                    <xsl:template match="/">
                        <selected>
                            <xsl:for-each select="key('item-by-category', ('books', 'games'))">
                                <item id="{@id}"/>
                            </xsl:for-each>
                        </selected>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <store>
                    <item id="1" category="books"/>
                    <item id="2" category="food"/>
                    <item id="3" category="games"/>
                    <item id="4" category="books"/>
                </store>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<item id=\"1\"></item>");
        assertThat(res1).contains("<item id=\"3\"></item>");
        assertThat(res1).contains("<item id=\"4\"></item>");
        assertThat(res1).doesNotContain("<item id=\"2\"");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<item id=\"1\"></item>");
        assertThat(res2).contains("<item id=\"3\"></item>");
        assertThat(res2).contains("<item id=\"4\"></item>");
        assertThat(res2).doesNotContain("<item id=\"2\"");
    }

    @Test
    void testMergedKeysSameName() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="person-by-id" match="customer" use="@id"/>
                    <xsl:key name="person-by-id" match="supplier" use="@id"/>
                    <xsl:template match="/">
                        <result>
                            <p1><xsl:value-of select="key('person-by-id', 'P100')/@name"/></p1>
                            <p2><xsl:value-of select="key('person-by-id', 'P200')/@name"/></p2>
                        </result>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <directory>
                    <customer id="P100" name="CustA"/>
                    <supplier id="P200" name="SuppB"/>
                </directory>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<p1>CustA</p1>");
        assertThat(res1).contains("<p2>SuppB</p2>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<p1>CustA</p1>");
        assertThat(res2).contains("<p2>SuppB</p2>");
    }

    @Test
    void testFnIdLookup() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <first><xsl:value-of select="id('sec1')/title"/></first>
                            <second><xsl:value-of select="id('sec2 sec3')/title"/></second>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <doc>
                    <section id="sec1"><title>Section One</title></section>
                    <section id="sec2"><title>Section Two</title></section>
                    <section id="sec3"><title>Section Three</title></section>
                </doc>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<first>Section One</first>");
        assertThat(res1).contains("<second>Section Two Section Three</second>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<first>Section One</first>");
        assertThat(res2).contains("<second>Section Two Section Three</second>");
    }

    @Test
    void testKeyWithTopSubtree() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="emp-by-dept" match="employee" use="@dept"/>
                    <xsl:template match="/">
                        <out>
                            <b1>
                                <xsl:for-each select="key('emp-by-dept', 'sales', /company/branch[@id='b1'])">
                                    <name><xsl:value-of select="@name"/></name>
                                </xsl:for-each>
                            </b1>
                            <b2>
                                <xsl:for-each select="key('emp-by-dept', 'sales', /company/branch[@id='b2'])">
                                    <name><xsl:value-of select="@name"/></name>
                                </xsl:for-each>
                            </b2>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <company>
                    <branch id="b1">
                        <employee name="Alice" dept="sales"/>
                        <employee name="Bob" dept="it"/>
                    </branch>
                    <branch id="b2">
                        <employee name="Charlie" dept="sales"/>
                    </branch>
                </company>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<b1><name>Alice</name></b1>");
        assertThat(res1).contains("<b2><name>Charlie</name></b2>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<b1><name>Alice</name></b1>");
        assertThat(res2).contains("<b2><name>Charlie</name></b2>");
    }
}
