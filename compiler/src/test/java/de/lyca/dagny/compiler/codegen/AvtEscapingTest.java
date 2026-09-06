package de.lyca.dagny.compiler.codegen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.error.XsltStaticError;
import java.io.StringReader;
import java.io.StringWriter;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import org.junit.jupiter.api.Test;

public class AvtEscapingTest {

    private String transform(String xslt, String xml) throws Exception {
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        var transformer = factory.newTransformer(new javax.xml.transform.stream.StreamSource(new StringReader(xslt)));
        StringWriter sw = new StringWriter();
        transformer.transform(new javax.xml.transform.stream.StreamSource(new StringReader(xml)), new javax.xml.transform.stream.StreamResult(sw));
        return sw.toString();
    }

    @Test
    void testEscapedDoubleBracesInAvt() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out test="{{hello}} {1+1} {{world}}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root/>";
        String res = transform(xslt, xml);
        assertTrue(res.contains("test=\"{hello} 2 {world}\""), "Expected escaped braces: " + res);
    }

    @Test
    void testMixedExpressionsAndEscapedBraces() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="subproj" select="'rarara'"/>
                    <xsl:variable name="script" select="'mymymy'"/>
                    <xsl:template match="/">
                        <ant antfile="${{project.{$subproj}}}/{$script}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root/>";
        String res = transform(xslt, xml);
        assertTrue(res.contains("antfile=\"${project.rarara}/mymymy\""), "Expected mixed AVT result: " + res);
    }

    @Test
    void testXPathCommentsInAvt() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out test="some{('exp', (: comments isn't }fun{ :) 23)}stuff" empty="{(:only comment:)}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root/>";
        String res = transform(xslt, xml);
        assertTrue(res.contains("test=\"someexp 23stuff\""), "Expected comment handling in AVT: " + res);
        assertTrue(res.contains("empty=\"\""), "Expected empty AVT for comment only: " + res);
    }

    @Test
    void testUnmatchedBracesInAvtThrowsXTSE0350() {
        assertThrows(XsltStaticError.class, () -> AttributeValueTemplate.parse("foo{bar"));
        assertThrows(XsltStaticError.class, () -> AttributeValueTemplate.parse("foo}bar"));
    }

    @Test
    void testUnquotedBracesInMatchPatternThrowsXTSE0340() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="{xs:string('foo')}">
                        <out/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE0340", err.getErrorCode());
    }
}
