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
                    xmlns:err="http://www.w3.org/2005/xqt-errors"
                    exclude-result-prefixes="#all">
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


    @Test
    void testNestedTryCatchWithVariablesAndAttributes() throws Exception {
        String xml = "<root><item val=\"1\"/><item val=\"2\"/><item val=\"3\"/></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="v1">
                            <nested-v1>val1</nested-v1>
                        </xsl:variable>
                        <xsl:variable name="v2">
                            <nested-v2>val2</nested-v2>
                        </xsl:variable>
                        <xsl:variable name="v3">
                            <nested-v3>val3</nested-v3>
                        </xsl:variable>
                        <out>
                            <xsl:attribute name="attr1">
                                <xsl:value-of select="concat('prefix-', $v1)"/>
                            </xsl:attribute>
                            <xsl:try>
                                <level1-start/>
                                <xsl:variable name="v_l1">
                                    <l1-var>in-l1</l1-var>
                                </xsl:variable>
                                <xsl:try>
                                    <level2-start/>
                                    <xsl:variable name="v_l2">
                                        <l2-var>in-l2</l2-var>
                                    </xsl:variable>
                                    <xsl:try>
                                        <level3-start/>
                                        <xsl:message terminate="yes" select="'Level 3 explosion'"/>
                                        <level3-end/>
                                        <xsl:catch>
                                            <level3-catch>
                                                <xsl:value-of select="concat('caught3:', $v1, ':', $v_l1, ':', $v_l2)"/>
                                            </level3-catch>
                                        </xsl:catch>
                                    </xsl:try>
                                    <level2-end/>
                                    <xsl:catch>
                                        <level2-catch/>
                                    </xsl:catch>
                                </xsl:try>
                                <level1-end/>
                                <xsl:catch>
                                    <level1-catch/>
                                </xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out attr1=\"prefix-val1\">");
        assertThat(result).contains("<level1-start></level1-start>");
        assertThat(result).contains("<level2-start></level2-start>");
        assertThat(result).contains("<level3-catch>caught3:val1:in-l1:in-l2</level3-catch>");
        assertThat(result).contains("<level2-end></level2-end>");
        assertThat(result).contains("<level1-end></level1-end>");
        assertThat(result).doesNotContain("level3-start");
        assertThat(result).doesNotContain("level3-end");
        assertThat(result).doesNotContain("level2-catch");
        assertThat(result).doesNotContain("level1-catch");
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
