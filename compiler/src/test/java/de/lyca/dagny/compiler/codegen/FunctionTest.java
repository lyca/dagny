// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;

class FunctionTest {

    @Test
    void testBasicFunctionCall() throws Exception {
        String xml = "<root><num>21</num></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" exclude-result-prefixes="#all"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="http://example.com/functions">

                    <xsl:function name="f:double" as="xs:integer">
                        <xsl:param name="x"/>
                        <xsl:sequence select="$x * 2"/>
                    </xsl:function>

                    <xsl:template match="root">
                        <out><xsl:value-of select="f:double(num)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out>42</out>");
    }

    @Test
    void testMultiParamFunction() throws Exception {
        String xml = "<root><a val=\"15\"/><b val=\"27\"/></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" exclude-result-prefixes="#all"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="http://example.com/math">

                    <xsl:function name="f:add" as="xs:integer">
                        <xsl:param name="x"/>
                        <xsl:param name="y"/>
                        <xsl:sequence select="$x + $y"/>
                    </xsl:function>

                    <xsl:template match="root">
                        <res><xsl:value-of select="f:add(a/@val, b/@val)"/></res>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<res>42</res>");
    }

    @Test
    void testRecursiveFunctionFactorial() throws Exception {
        String xml = "<root><val>5</val></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" exclude-result-prefixes="#all"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="http://example.com/functions">

                    <xsl:function name="f:factorial" as="xs:integer">
                        <xsl:param name="n"/>
                        <xsl:choose>
                            <xsl:when test="$n &lt;= 1">
                                <xsl:sequence select="1"/>
                            </xsl:when>
                            <xsl:otherwise>
                                <xsl:sequence select="$n * f:factorial($n - 1)"/>
                            </xsl:otherwise>
                        </xsl:choose>
                    </xsl:function>

                    <xsl:template match="root">
                        <fact><xsl:value-of select="f:factorial(val)"/></fact>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<fact>120</fact>");
    }

    @Test
    void testFunctionWithInternalVariable() throws Exception {
        String xml = "<data><val>7</val></data>";
        String xslt = """
                <xsl:stylesheet version="3.0" exclude-result-prefixes="#all"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:my="http://example.com/ns">

                    <xsl:function name="my:compute" as="xs:integer">
                        <xsl:param name="x"/>
                        <xsl:variable name="doubled" select="$x * 2"/>
                        <xsl:sequence select="$doubled + 3"/>
                    </xsl:function>

                    <xsl:template match="data">
                        <result><xsl:value-of select="my:compute(val)"/></result>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<result>17</result>");
    }

    @Test
    void testFunctionReturningElement() throws Exception {
        String xml = "<data><val>hello</val></data>";
        String xslt = """
                <xsl:stylesheet version="3.0" exclude-result-prefixes="#all"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:my="http://example.com/ns">

                    <xsl:function name="my:wrap" as="element()">
                        <xsl:param name="text"/>
                        <wrapped><xsl:value-of select="$text"/></wrapped>
                    </xsl:function>

                    <xsl:template match="data">
                        <out><xsl:sequence select="my:wrap(val)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><wrapped>hello</wrapped></out>");
    }

    private static String transform(String xml, String xslt) throws Exception {
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        return writer.toString();
    }
}
