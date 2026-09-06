package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.error.XsltStaticError;
import org.junit.jupiter.api.Test;
import org.xml.sax.InputSource;

import javax.xml.transform.Transformer;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StripSpaceTest {

    @Test
    void stripSpaceAllElements() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:strip-space elements="*" />
                    <xsl:template match="/doc">
                        <out><xsl:value-of select="count(text())" /></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <doc>
                    <elem>1</elem>
                    <elem>2</elem>
                </doc>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(out));

        assertThat(out.toString()).contains("<out>0</out>");
    }

    @Test
    void preserveSpaceOverridesStripSpace() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:strip-space elements="*" />
                    <xsl:preserve-space elements="doc" />
                    <xsl:template match="/doc">
                        <out><xsl:value-of select="count(text())" /></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <doc>
                    <elem>1</elem>
                    <elem>2</elem>
                </doc>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(out));

        // doc has preserve-space, so whitespace text nodes are preserved (count > 0)
        assertThat(out.toString()).contains("<out>3</out>");
    }

    @Test
    void xmlSpacePreserveOverridesStripSpace() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:strip-space elements="*" />
                    <xsl:template match="/doc">
                        <out><xsl:value-of select="count(text())" /></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <doc xml:space="preserve">
                    <elem>1</elem>
                </doc>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(out));

        assertThat(out.toString()).contains("<out>2</out>");
    }

    @Test
    void staticErrorOnUndeclaredPrefix() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:strip-space elements="foo:elem" />
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new InputSource(new StringReader(xslt)), null))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0280");
    }

    @Test
    void staticErrorOnConflictingDeclarationsAtSamePrecedence() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:strip-space elements="item" />
                    <xsl:preserve-space elements="item" />
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new InputSource(new StringReader(xslt)), null))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0270");
    }
}
