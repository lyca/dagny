package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageTest {

    @Test
    void testMessageNonTerminating() throws Exception {
        String xml = "<root><item>Hello</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:message select="concat('Diagnostic message: ', root/item)"/>
                            <result><xsl:value-of select="root/item"/></result>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        PrintStream originalErr = System.err;
        ByteArrayOutputStream errCapture = new ByteArrayOutputStream();
        try {
            System.setErr(new PrintStream(errCapture));
            String result = transform(xml, xslt);
            assertThat(result).contains("<out><result>Hello</result></out>");
            assertThat(errCapture.toString()).contains("[xsl:message] Diagnostic message: Hello");
        } finally {
            System.setErr(originalErr);
        }
    }

    @Test
    void testMessageWithBody() throws Exception {
        String xml = "<root><item id=\"42\">World</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:message>
                                <xsl:text>Item ID is </xsl:text>
                                <xsl:value-of select="root/item/@id"/>
                            </xsl:message>
                            <done/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        PrintStream originalErr = System.err;
        ByteArrayOutputStream errCapture = new ByteArrayOutputStream();
        try {
            System.setErr(new PrintStream(errCapture));
            String result = transform(xml, xslt);
            assertThat(result).contains("<out><done></done></out>");
            assertThat(errCapture.toString()).contains("[xsl:message] Item ID is 42");
        } finally {
            System.setErr(originalErr);
        }
    }

    @Test
    void testMessageTerminatingDefaultErrorCode() {
        String xml = "<root><status>invalid</status></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:message terminate="yes" select="concat('Critical failure: ', root/status)"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transform(xml, xslt))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("XTMM9000")
                .hasMessageContaining("Critical failure: invalid");
    }

    @Test
    void testMessageTerminatingCustomErrorCode() {
        String xml = "<root><code value=\"999\"/></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:message terminate="yes" error-code="ERR999" select="'Custom error occurred'"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transform(xml, xslt))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("ERR999")
                .hasMessageContaining("Custom error occurred");
    }

    @Test
    void testMessageInsideConditional() throws Exception {
        String xml = "<root><flag>false</flag></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:if test="root/flag = 'true'">
                                <xsl:message terminate="yes" select="'Should not terminate'"/>
                            </xsl:if>
                            <ok/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><ok></ok></out>");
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
