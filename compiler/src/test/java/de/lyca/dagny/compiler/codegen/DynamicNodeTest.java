package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.error.XsltDynamicError;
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

class DynamicNodeTest {

    @Test
    void dynamicElementAndAttributeWithNamespace() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:element name="my-item" namespace="http://example.com/ns">
                            <xsl:attribute name="my-attr" namespace="http://example.com/attr">attr-val</xsl:attribute>
                            <xsl:text>hello</xsl:text>
                        </xsl:element>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out));

        assertThat(out.toString()).contains("<my-item");
        assertThat(out.toString()).contains("xmlns=\"http://example.com/ns\"");
        assertThat(out.toString()).contains("http://example.com/attr");
        assertThat(out.toString()).contains("attr-val");
        assertThat(out.toString()).contains("hello</my-item>");
    }

    @Test
    void dynamicElementInvalidQNameThrowsXTDE0820() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:element name="{'123-invalid'}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        assertThatThrownBy(() -> transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out)))
                .hasRootCauseInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0820");
    }

    @Test
    void dynamicAttributeInvalidQNameThrowsXTDE0850() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <elem>
                            <xsl:attribute name="{'not a qname'}">val</xsl:attribute>
                        </elem>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        assertThatThrownBy(() -> transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out)))
                .hasRootCauseInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0850");
    }

    @Test
    void attributeAfterChildrenThrowsXTDE0410() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <elem>
                            <child/>
                            <xsl:attribute name="too-late">val</xsl:attribute>
                        </elem>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        assertThatThrownBy(() -> transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out)))
                .hasRootCauseInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0410");
    }

    @Test
    void missingNameOnElementThrowsXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:element/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new InputSource(new StringReader(xslt)), null))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }
}
