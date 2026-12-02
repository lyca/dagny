// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.jaxp.DagnyTransformer;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.junit.jupiter.api.Test;

import javax.xml.transform.TransformerException;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InitialFunctionTest {

    private DagnyTransformer createTransformer(String xslt) throws Exception {
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        return (DagnyTransformer) factory.newTemplates(new StreamSource(new StringReader(xslt))).newTransformer();
    }

    @Test
    void testBasicInitialFunction() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="urn:test"
                    exclude-result-prefixes="f">
                    <xsl:function name="f:compute" visibility="public">
                        <xsl:param name="a"/>
                        <xsl:param name="b"/>
                        <result><xsl:value-of select="$a + $b"/></result>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        DagnyTransformer transformer = createTransformer(xslt);
        transformer.setParameter("initial-function", "Q{urn:test}compute");
        transformer.setParameter("initial-function-params", List.of(IntegerValue.of(10), IntegerValue.of(32)));

        StringWriter writer = new StringWriter();
        transformer.transform(null, new StreamResult(writer));

        assertThat(writer.toString()).contains("<result>42</result>");
    }

    @Test
    void testInitialFunctionReturningSequence() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="urn:test">
                    <xsl:function name="f:pair" visibility="final" as="xs:integer*">
                        <xsl:param name="x" as="xs:integer"/>
                        <xsl:sequence select="$x, $x * 2"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        DagnyTransformer transformer = createTransformer(xslt);
        transformer.setParameter("initial-function", "Q{urn:test}pair");
        transformer.setParameter("initial-function-params", List.of(IntegerValue.of(5)));

        StringWriter writer = new StringWriter();
        transformer.transform(null, new StreamResult(writer));

        assertThat(writer.toString().trim()).isEqualTo("5 10");
        Sequence raw = transformer.getLastRawResult();
        assertThat(raw).isNotNull();
        assertThat(raw.size()).isEqualTo(2);
    }

    @Test
    void testInitialFunctionNotFoundXTDE0041() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="urn:test">
                    <xsl:function name="f:compute" visibility="public">
                        <xsl:param name="a"/>
                        <result><xsl:value-of select="$a"/></result>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        DagnyTransformer transformer = createTransformer(xslt);
        transformer.setParameter("initial-function", "Q{urn:test}nonExistent");
        transformer.setParameter("initial-function-params", List.of(IntegerValue.of(10)));

        StringWriter writer = new StringWriter();
        assertThatThrownBy(() -> transformer.transform(null, new StreamResult(writer)))
                .isInstanceOf(TransformerException.class)
                .hasMessageContaining("XTDE0041");
    }

    @Test
    void testInitialFunctionPrivateXTDE0041() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="urn:test">
                    <xsl:function name="f:internal">
                        <xsl:param name="a"/>
                        <result><xsl:value-of select="$a"/></result>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        DagnyTransformer transformer = createTransformer(xslt);
        transformer.setParameter("initial-function", "Q{urn:test}internal");
        transformer.setParameter("initial-function-params", List.of(IntegerValue.of(10)));

        StringWriter writer = new StringWriter();
        assertThatThrownBy(() -> transformer.transform(null, new StreamResult(writer)))
                .isInstanceOf(TransformerException.class)
                .hasMessageContaining("XTDE0041");
    }

    @Test
    void testInitialFunctionIncompatibleParamXPTY0004() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="urn:test">
                    <xsl:function name="f:square" visibility="public">
                        <xsl:param name="x" as="xs:integer"/>
                        <xsl:sequence select="$x * $x"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;
        DagnyTransformer transformer = createTransformer(xslt);
        transformer.setParameter("initial-function", "Q{urn:test}square");
        transformer.setParameter("initial-function-params", List.of("not-an-integer"));

        StringWriter writer = new StringWriter();
        assertThatThrownBy(() -> transformer.transform(null, new StreamResult(writer)))
                .isInstanceOf(TransformerException.class)
                .hasMessageContaining("XPTY0004");
    }
}
