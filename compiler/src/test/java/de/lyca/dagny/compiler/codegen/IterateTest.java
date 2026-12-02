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

class IterateTest {

    @Test
    void testIterateSimpleAccumulator() throws Exception {
        String xml = """
                <items>
                    <item>10</item>
                    <item>20</item>
                    <item>30</item>
                </items>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:iterate select="items/item">
                                <xsl:param name="sum" select="0"/>
                                <item-sum index="{position()}" running="{$sum + .}"/>
                                <xsl:next-iteration>
                                    <xsl:with-param name="sum" select="$sum + ."/>
                                </xsl:next-iteration>
                            </xsl:iterate>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<item-sum index=\"1\" running=\"10\"></item-sum>");
        assertThat(result).contains("<item-sum index=\"2\" running=\"30\"></item-sum>");
        assertThat(result).contains("<item-sum index=\"3\" running=\"60\"></item-sum>");
    }

    @Test
    void testIterateOnCompletion() throws Exception {
        String xml = """
                <items>
                    <item>5</item>
                    <item>15</item>
                    <item>25</item>
                </items>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:iterate select="items/item">
                                <xsl:param name="total" select="0"/>
                                <xsl:next-iteration>
                                    <xsl:with-param name="total" select="$total + ."/>
                                </xsl:next-iteration>
                                <xsl:on-completion>
                                    <grand-total><xsl:value-of select="$total"/></grand-total>
                                </xsl:on-completion>
                            </xsl:iterate>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out><grand-total>45</grand-total></out>");
    }

    @Test
    void testIterateBreakCondition() throws Exception {
        String xml = """
                <items>
                    <item>10</item>
                    <item>20</item>
                    <item>30</item>
                    <item>40</item>
                    <item>50</item>
                </items>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:iterate select="items/item">
                                <xsl:param name="count" select="0"/>
                                <xsl:choose>
                                    <xsl:when test=". > 25">
                                        <stopped-at value="{.}"/>
                                        <xsl:break/>
                                    </xsl:when>
                                    <xsl:otherwise>
                                        <processed value="{.}"/>
                                        <xsl:next-iteration>
                                            <xsl:with-param name="count" select="$count + 1"/>
                                        </xsl:next-iteration>
                                    </xsl:otherwise>
                                </xsl:choose>
                                <xsl:on-completion>
                                    <should-not-run/>
                                </xsl:on-completion>
                            </xsl:iterate>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<processed value=\"10\"></processed>");
        assertThat(result).contains("<processed value=\"20\"></processed>");
        assertThat(result).contains("<stopped-at value=\"30\"></stopped-at>");
        assertThat(result).doesNotContain("40");
        assertThat(result).doesNotContain("50");
        assertThat(result).doesNotContain("should-not-run");
    }

    @Test
    void testIterateBreakWithSelectAndBody() throws Exception {
        String xml = """
                <items>
                    <item id="1">Alpha</item>
                    <item id="2">Beta</item>
                    <item id="3">Target</item>
                    <item id="4">Delta</item>
                </items>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:iterate select="items/item">
                                <xsl:choose>
                                    <xsl:when test=". = 'Target'">
                                        <xsl:break select="concat('Found target with ID: ', @id)"/>
                                    </xsl:when>
                                    <xsl:otherwise>
                                        <seen><xsl:value-of select="."/></seen>
                                    </xsl:otherwise>
                                </xsl:choose>
                            </xsl:iterate>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<seen>Alpha</seen>");
        assertThat(result).contains("<seen>Beta</seen>");
        assertThat(result).contains("Found target with ID: 3");
        assertThat(result).doesNotContain("Delta");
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
