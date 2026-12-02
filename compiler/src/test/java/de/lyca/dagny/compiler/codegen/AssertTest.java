// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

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

class AssertTest {

    @Test
    void testAssertSuccess() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:param name="p" select="2"/>
                    <xsl:template name="go">
                        <out>
                            <xsl:assert test="$p eq 2">Assertion failed message</xsl:assert>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        transformer.setParameter("initial-template", "go");
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out));

        assertThat(out.toString()).contains("<out");
    }

    @Test
    void testAssertFailure() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:param name="p" select="2"/>
                    <xsl:template name="go">
                        <out>
                            <xsl:assert test="$p eq 3">Failed condition</xsl:assert>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        transformer.setParameter("initial-template", "go");
        StringWriter out = new StringWriter();

        assertThatThrownBy(() -> transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out)))
                .hasRootCauseInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTMM9001");
    }

    @Test
    void testAssertMissingTestAttributeThrowsXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:assert>message</xsl:assert>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new InputSource(new StringReader(xslt)), null))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testAssertBothSelectAndChildrenThrowsXTSE0010() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:assert test="true()" select="'msg'">message</xsl:assert>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new InputSource(new StringReader(xslt)), null))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0010");
    }
}
