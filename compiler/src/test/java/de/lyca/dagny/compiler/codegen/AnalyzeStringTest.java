// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class AnalyzeStringTest {

    @Test
    void testBasicAnalyzeString() throws Exception {
        String xml = "<doc>banana</doc>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:analyze-string select="'banana'" regex="an">
                                <xsl:matching-substring>
                                    <m>[<xsl:value-of select="."/>]</m>
                                </xsl:matching-substring>
                                <xsl:non-matching-substring>
                                    <n><xsl:value-of select="."/></n>
                                </xsl:non-matching-substring>
                            </xsl:analyze-string>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        
        
compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        System.out.println("Result: " + result);
        assertThat(result).contains("<n>b</n><m>[an]</m><m>[an]</m><n>a</n>");
    }

    @Test
    void testRegexGroup() throws Exception {
        String xml = "<doc>2026-09-06</doc>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:fn="http://www.w3.org/2005/xpath-functions">
                    <xsl:template match="/">
                        <out>
                            <xsl:analyze-string select="'2026-09-06'" regex="([0-9]{{4}})-([0-9]{{2}})-([0-9]{{2}})">
                                <xsl:matching-substring>
                                    <year><xsl:value-of select="fn:regex-group(1)"/></year>
                                    <month><xsl:value-of select="regex-group(2)"/></month>
                                    <day><xsl:value-of select="regex-group(3)"/></day>
                                </xsl:matching-substring>
                            </xsl:analyze-string>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<year>2026</year><month>09</month><day>06</day>");
    }

    private static String runTransform(String xml, String xslt) throws Exception {
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader(xml));
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        StringWriter writer = new StringWriter();
        compiled.transform(xmlStore, new XmlSerializer(writer));
        return writer.toString();
    }

    @Test
    void testZeroLengthPatternStaticAndDynamicAllowedInXslt30() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="dyn" select="'(foo)?'"/>
                        <out>
                            <empty-rx><xsl:analyze-string select="'abc'" regex="">
                                <xsl:non-matching-substring><n><xsl:value-of select="."/></n></xsl:non-matching-substring>
                            </xsl:analyze-string></empty-rx>
                            <star-rx><xsl:analyze-string select="'aab'" regex="a*">
                                <xsl:matching-substring><m><xsl:value-of select="."/></m></xsl:matching-substring>
                                <xsl:non-matching-substring><n><xsl:value-of select="."/></n></xsl:non-matching-substring>
                            </xsl:analyze-string></star-rx>
                            <dyn-rx><xsl:analyze-string select="'foob'" regex="{$dyn}">
                                <xsl:matching-substring><m><xsl:value-of select="."/></m></xsl:matching-substring>
                                <xsl:non-matching-substring><n><xsl:value-of select="."/></n></xsl:non-matching-substring>
                            </xsl:analyze-string></dyn-rx>
                            <empty-in><xsl:analyze-string select="''" regex="a*">
                                <xsl:matching-substring><m/></xsl:matching-substring>
                                <xsl:non-matching-substring><n/></xsl:non-matching-substring>
                            </xsl:analyze-string></empty-in>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = runTransform("<doc/>", xslt);
        assertThat(result).contains("<empty-rx><n>a</n><n>b</n><n>c</n></empty-rx>");
        assertThat(result).contains("<star-rx><m>aa</m><m></m><n>b</n><m></m></star-rx>");
        assertThat(result).contains("<dyn-rx><m>foo</m><m></m><n>b</n><m></m></dyn-rx>");
        assertThat(result).contains("<empty-in></empty-in>");
    }

    @Test
    void testRepeatedFlagsAllowedPerXslt30() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:analyze-string select="'Hello WORLD'" regex="hello [ ] world" flags="iixx">
                                <xsl:matching-substring><m><xsl:value-of select="."/></m></xsl:matching-substring>
                            </xsl:analyze-string>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = runTransform("<doc/>", xslt);
        assertThat(result).contains("<m>Hello WORLD</m>");
    }

    @Test
    void testInvalidFlagsThrowXtde1145() {
        String staticBadFlags = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:analyze-string select="'abc'" regex="a" flags="iz">
                                <xsl:matching-substring><m/></xsl:matching-substring>
                            </xsl:analyze-string>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> runTransform("<doc/>", staticBadFlags))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("XTDE1145");

        String dynamicBadFlagsOnEmptyInput = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="f" select="' '"/>
                        <out>
                            <xsl:analyze-string select="''" regex="a" flags="{$f}">
                                <xsl:matching-substring><m/></xsl:matching-substring>
                            </xsl:analyze-string>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> runTransform("<doc/>", dynamicBadFlagsOnEmptyInput))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("XTDE1145");
    }

    @Test
    void testInvalidRegexThrowsXtde1140IncludingXPathTranslatorErrors() {
        String javaSyntaxError = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:analyze-string select="'abc'" regex="[unclosed">
                                <xsl:matching-substring><m/></xsl:matching-substring>
                            </xsl:analyze-string>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> runTransform("<doc/>", javaSyntaxError))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("XTDE1140");

        String xpathTranslatorError = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="r" select="'[a--b]'"/>
                        <out>
                            <xsl:analyze-string select="'abc'" regex="{$r}">
                                <xsl:matching-substring><m/></xsl:matching-substring>
                            </xsl:analyze-string>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> runTransform("<doc/>", xpathTranslatorError))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("XTDE1140");
    }
}
