package de.lyca.dagny.compiler.codegen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import java.io.StringReader;
import java.io.StringWriter;
import javax.xml.transform.Transformer;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import org.junit.jupiter.api.Test;

class PackageVersionTest {

    @Test
    void testValidPackageWithoutVersion() throws Exception {
        String xsl = """
                <xsl:package xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    name="urn:simple" declared-modes="no" version="3.0">
                    <xsl:template match="/">
                        <out>Package without version</out>
                    </xsl:template>
                </xsl:package>
                """;
        Transformer transformer = new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out));
        assertThat(out.toString()).contains("<out>Package without version</out>");
    }

    @Test
    void testValidPackageWithVersion() throws Exception {
        String xsl = """
                <xsl:package xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    name="urn:simple" package-version="1.0.4-beta" declared-modes="no" version="3.0">
                    <xsl:template match="/">
                        <out>Package with version</out>
                    </xsl:template>
                </xsl:package>
                """;
        Transformer transformer = new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out));
        assertThat(out.toString()).contains("<out>Package with version</out>");
    }

    @Test
    void testPackageVersionNotAllowedOnStylesheet() {
        String xsl = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    package-version="1.0" version="3.0">
                    <xsl:template match="/"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl))))
                .isInstanceOf(Exception.class)
                .hasMessageContaining("XTSE0090");
    }

    @Test
    void testInvalidPackageVersionFormat() {
        String xsl = """
                <xsl:package xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    name="urn:simple" package-version="1..0" version="3.0">
                    <xsl:template match="/"/>
                </xsl:package>
                """;
        assertThatThrownBy(() -> new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl))))
                .isInstanceOf(Exception.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testPackageBackwardsCompatibilityMode() throws Exception {
        String xsl = """
                <xsl:package xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    name="urn:simple" package-version="1.0" version="2.0" declared-modes="no">
                    <xsl:template match="/">
                        <out>Backwards compat</out>
                    </xsl:template>
                </xsl:package>
                """;
        Transformer transformer = new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out));
        assertThat(out.toString()).contains("<out>Backwards compat</out>");
    }

    @Test
    void testPackageDisallowedXslAttribute() {
        String xsl = """
                <xsl:package xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    name="urn:simple" xsl:package-version="1.0" version="3.0">
                    <xsl:template match="/"/>
                </xsl:package>
                """;
        assertThatThrownBy(() -> new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl))))
                .isInstanceOf(Exception.class)
                .hasMessageContaining("XTSE0090");
    }
}
