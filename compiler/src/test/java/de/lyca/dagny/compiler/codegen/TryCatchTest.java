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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TryCatchTest {

    @Test
    void testTryCatchBasicFallback() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:try>
                                <xsl:message terminate="yes" select="'Boom!'"/>
                                <xsl:catch>
                                    <recovered>Handled gracefully</recovered>
                                </xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><recovered>Handled gracefully</recovered></out>");
    }

    @Test
    void testTryCatchAccessErrorVariables() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:err="http://www.w3.org/2005/xqt-errors">
                    <xsl:template match="/">
                        <out>
                            <xsl:try>
                                <xsl:message terminate="yes" error-code="MY_ERR" select="'Something broke'"/>
                                <xsl:catch>
                                    <error code="{$err:code}" desc="{$err:description}"/>
                                </xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><error code=\"MY_ERR\" desc=\"Something broke\"></error></out>");
    }

    @Test
    void testTryCatchSpecificErrorCodeRouting() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:try>
                                <xsl:message terminate="yes" error-code="CODE_B" select="'Specific Error'"/>
                                <xsl:catch errors="CODE_A">
                                    <branch-a/>
                                </xsl:catch>
                                <xsl:catch errors="CODE_B">
                                    <branch-b/>
                                </xsl:catch>
                                <xsl:catch errors="*">
                                    <branch-wildcard/>
                                </xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><branch-b></branch-b></out>");
    }

    @Test
    void testTryCatchRollbackOutput() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:try>
                                <partial>This should be rolled back</partial>
                                <xsl:message terminate="yes" select="'Error after partial'"/>
                                <xsl:catch>
                                    <clean-fallback/>
                                </xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><clean-fallback></clean-fallback></out>");
        assertThat(result).doesNotContain("partial");
    }

    @Test
    void testTryCatchSuccessNoException() throws Exception {
        String xml = "<root><data>42</data></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:try>
                                <result><xsl:value-of select="root/data"/></result>
                                <xsl:catch>
                                    <fallback/>
                                </xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><result>42</result></out>");
        assertThat(result).doesNotContain("fallback");
    }

    @Test
    void testTryCatchUnmatchedErrorRethrown() {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:try>
                            <xsl:message terminate="yes" error-code="UNMATCHED_CODE" select="'Uncaught'"/>
                            <xsl:catch errors="OTHER_CODE">
                                <handled/>
                            </xsl:catch>
                        </xsl:try>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transform(xml, xslt))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("UNMATCHED_CODE");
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
