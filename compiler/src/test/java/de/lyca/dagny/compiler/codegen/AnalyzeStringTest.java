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
        System.out.println("Result: " + result);
        assertThat(result).contains("<year>2026</year><month>09</month><day>06</day>");
    }
}
