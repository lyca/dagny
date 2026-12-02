// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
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

class NumberTest {

    @Test
    void testNumberValueBasic() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:number value="42" format="1"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out));

        assertThat(out.toString()).contains("<out>42</out>");
    }

    @Test
    void testNumberValueRomanAndAlphabetic() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <r><xsl:number value="14" format="i"/></r>
                            <R><xsl:number value="14" format="I"/></R>
                            <a><xsl:number value="3" format="a"/></a>
                            <A><xsl:number value="3" format="A"/></A>
                            <z><xsl:number value="5" format="001"/></z>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out));

        assertThat(out.toString())
                .contains("<r>xiv</r>")
                .contains("<R>XIV</R>")
                .contains("<a>c</a>")
                .contains("<A>C</A>")
                .contains("<z>005</z>");
    }

    @Test
    void testNumberSingleLevel() throws Exception {
        String xml = "<doc><item>first</item><item>second</item><item>third</item></doc>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <i><xsl:number/></i>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(out));

        assertThat(out.toString()).contains("<i>1</i><i>2</i><i>3</i>");
    }

    @Test
    void testNumberStaticValidations() {
        XsltLoader loader = new XsltLoader();

        // Disallowed attributes: XTSE0090
        String xslt1 = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><xsl:number foo="bar"/></xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new InputSource(new StringReader(xslt1)), null))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0090");

        // Value with level: XTSE0975
        String xslt2 = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><xsl:number value="1" level="any"/></xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new InputSource(new StringReader(xslt2)), null))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0975");

        // Children inside xsl:number: XTSE0010
        String xslt3 = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><xsl:number value="1">text</xsl:number></xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loader.load(new InputSource(new StringReader(xslt3)), null))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0010");
    }
}
