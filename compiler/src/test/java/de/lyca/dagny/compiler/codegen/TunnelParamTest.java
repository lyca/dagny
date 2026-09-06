package de.lyca.dagny.compiler.codegen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import java.io.StringReader;
import java.io.StringWriter;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import org.junit.jupiter.api.Test;

public class TunnelParamTest {

    private String transform(String xslt, String xml) throws Exception {
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        var transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter sw = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(sw));
        return sw.toString();
    }

    @Test
    void testTunnelPropagationThroughIntermediateTemplate() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:apply-templates select="root">
                            <xsl:with-param name="tun" select="'hello'" tunnel="yes"/>
                        </xsl:apply-templates>
                    </xsl:template>

                    <!-- Intermediate template without tun param -->
                    <xsl:template match="root">
                        <out><xsl:apply-templates select="child"/></out>
                    </xsl:template>

                    <!-- Leaf template declaring tun param -->
                    <xsl:template match="child">
                        <xsl:param name="tun" tunnel="yes"/>
                        <res><xsl:value-of select="$tun"/></res>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root><child/></root>";
        String result = transform(xslt, xml);
        assertTrue(result.contains("<out><res>hello</res></out>"), "Expected tunnel param to propagate to leaf template: " + result);
    }

    @Test
    void testTunnelParameterStrictSeparation() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:apply-templates select="root">
                            <xsl:with-param name="p" select="'tunnel-val'" tunnel="yes"/>
                            <xsl:with-param name="p" select="'non-tunnel-val'" tunnel="no"/>
                        </xsl:apply-templates>
                    </xsl:template>

                    <xsl:template match="root">
                        <xsl:param name="p" tunnel="yes"/>
                        <tunnel><xsl:value-of select="$p"/></tunnel>
                        <xsl:apply-templates select="child"/>
                    </xsl:template>

                    <xsl:template match="child">
                        <xsl:param name="p" select="'default-non-tunnel'" tunnel="no"/>
                        <non-tunnel><xsl:value-of select="$p"/></non-tunnel>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root><child/></root>";
        String result = transform(xslt, xml);
        assertTrue(result.contains("<tunnel>tunnel-val</tunnel>"), "Expected tunnel param: " + result);
        assertTrue(result.contains("<non-tunnel>default-non-tunnel</non-tunnel>"), "Expected default non-tunnel: " + result);
    }

    @Test
    void testInvalidTunnelAttributeThrowsXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:apply-templates>
                            <xsl:with-param name="p" select="'val'" tunnel="invalid"/>
                        </xsl:apply-templates>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE0020", err.getErrorCode());
    }

    @Test
    void testCallTemplatePassingUndeclaredNonTunnelParamThrowsXTSE0680() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:call-template name="sub">
                            <xsl:with-param name="undeclared" select="'val'"/>
                        </xsl:call-template>
                    </xsl:template>
                    <xsl:template name="sub">
                        <xsl:param name="undeclared" tunnel="yes"/>
                        <out/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE0680", err.getErrorCode());
    }
}
