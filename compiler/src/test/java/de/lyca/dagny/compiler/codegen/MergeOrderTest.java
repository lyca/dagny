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
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.DynamicContext;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MergeOrderTest {

    @Test
    void testMergeHighPrecisionIntegersAndDecimalsDoNotCollide() throws Exception {
        String xml = """
                <root>
                  <s1>
                    <item id="a1" k="1000000000000000001"/>
                    <item id="a2" k="1000000000000000002"/>
                    <dec id="d1" k="1.000000000000000001"/>
                    <dec id="d2" k="1.000000000000000002"/>
                  </s1>
                  <s2>
                    <item id="b1" k="1000000000000000001"/>
                    <item id="b2" k="1000000000000000002"/>
                    <dec id="e1" k="1.000000000000000001"/>
                    <dec id="e2" k="1.000000000000000002"/>
                  </s2>
                </root>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <out>
                            <ints>
                                <xsl:merge>
                                    <xsl:merge-source name="s1" select="root/s1/item">
                                        <xsl:merge-key select="xs:integer(@k)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-source name="s2" select="root/s2/item">
                                        <xsl:merge-key select="xs:integer(@k)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-action>
                                        <g k="{current-merge-key()}" ids="{string-join(current-merge-group()/@id, ',')}"/>
                                    </xsl:merge-action>
                                </xsl:merge>
                            </ints>
                            <decs>
                                <xsl:merge>
                                    <xsl:merge-source name="s1" select="root/s1/dec">
                                        <xsl:merge-key select="xs:decimal(@k)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-source name="s2" select="root/s2/dec">
                                        <xsl:merge-key select="xs:decimal(@k)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-action>
                                        <g k="{current-merge-key()}" ids="{string-join(current-merge-group()/@id, ',')}"/>
                                    </xsl:merge-action>
                                </xsl:merge>
                            </decs>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = runTransform(xml, xslt, null);
        assertThat(result).contains("<g k=\"1000000000000000001\" ids=\"a1,b1\"></g><g k=\"1000000000000000002\" ids=\"a2,b2\"></g>");
        assertThat(result).contains("<g k=\"1.000000000000000001\" ids=\"d1,e1\"></g><g k=\"1.000000000000000002\" ids=\"d2,e2\"></g>");
    }

    @Test
    void testMergeDatesTimesDurationsAndHexBinary() throws Exception {
        String xml = """
                <root>
                  <s1>
                    <d id="d1" v="2025-05-01"/>
                    <t id="t1" v="18:15:00-05:00"/>
                    <dur id="u1" v="P100000000DT0.000000001S"/>
                    <dur id="u2" v="P100000000DT0.000000002S"/>
                    <ym id="y1" v="P200000000Y"/>
                    <ym id="y2" v="P200000000Y1M"/>
                    <bin id="h1" v="0FB7"/>
                    <bin id="h2" v="FF"/>
                  </s1>
                  <s2>
                    <d id="d2" v="2025-05-01Z"/>
                    <t id="t2" v="23:15:00Z"/>
                    <dur id="u3" v="P100000000DT0.000000001S"/>
                    <ym id="y3" v="P200000000Y1M"/>
                    <bin id="h3" v="0fb7"/>
                    <bin id="h4" v="80"/>
                  </s2>
                </root>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <out>
                            <dates>
                                <xsl:merge>
                                    <xsl:merge-source name="s1" select="root/s1/d">
                                        <xsl:merge-key select="xs:date(@v)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-source name="s2" select="root/s2/d">
                                        <xsl:merge-key select="xs:date(@v)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-action>
                                        <g ids="{string-join(current-merge-group()/@id, ',')}"/>
                                    </xsl:merge-action>
                                </xsl:merge>
                            </dates>
                            <times>
                                <xsl:merge>
                                    <xsl:merge-source name="s1" select="root/s1/t">
                                        <xsl:merge-key select="xs:time(@v)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-source name="s2" select="root/s2/t">
                                        <xsl:merge-key select="xs:time(@v)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-action>
                                        <g ids="{string-join(current-merge-group()/@id, ',')}"/>
                                    </xsl:merge-action>
                                </xsl:merge>
                            </times>
                            <durs>
                                <xsl:merge>
                                    <xsl:merge-source name="s1" select="root/s1/dur">
                                        <xsl:merge-key select="xs:dayTimeDuration(@v)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-source name="s2" select="root/s2/dur">
                                        <xsl:merge-key select="xs:dayTimeDuration(@v)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-action>
                                        <g ids="{string-join(current-merge-group()/@id, ',')}"/>
                                    </xsl:merge-action>
                                </xsl:merge>
                            </durs>
                            <yms>
                                <xsl:merge>
                                    <xsl:merge-source name="s1" select="root/s1/ym">
                                        <xsl:merge-key select="xs:yearMonthDuration(@v)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-source name="s2" select="root/s2/ym">
                                        <xsl:merge-key select="xs:yearMonthDuration(@v)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-action>
                                        <g ids="{string-join(current-merge-group()/@id, ',')}"/>
                                    </xsl:merge-action>
                                </xsl:merge>
                            </yms>
                            <bins>
                                <xsl:merge>
                                    <xsl:merge-source name="s1" select="root/s1/bin" sort-before-merge="yes">
                                        <xsl:merge-key select="xs:hexBinary(@v)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-source name="s2" select="root/s2/bin" sort-before-merge="yes">
                                        <xsl:merge-key select="xs:hexBinary(@v)"/>
                                    </xsl:merge-source>
                                    <xsl:merge-action>
                                        <g ids="{string-join(current-merge-group()/@id, ',')}"/>
                                    </xsl:merge-action>
                                </xsl:merge>
                            </bins>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        // With implicit timezone +02:00: 2025-05-01(+02:00) < 2025-05-01Z (separate groups); 18:15-05:00 == 23:15Z (merged)
        String result = runTransform(xml, xslt, ZoneOffset.ofHours(2));
        assertThat(result).contains("<dates><g ids=\"d1\"></g><g ids=\"d2\"></g></dates>");
        assertThat(result).contains("<times><g ids=\"t1,t2\"></g></times>");
        assertThat(result).contains("<durs><g ids=\"u1,u3\"></g><g ids=\"u2\"></g></durs>");
        assertThat(result).contains("<yms><g ids=\"y1\"></g><g ids=\"y2,y3\"></g></yms>");
        assertThat(result).contains("<bins><g ids=\"h1,h3\"></g><g ids=\"h4\"></g><g ids=\"h2\"></g></bins>");
    }

    @Test
    void testMergeIncompatibleBinaryTypesThrowsXTTE2230() {
        String xml = """
                <root>
                  <s1><b v="0FB7"/></s1>
                  <s2><b v="D7c="/></s2>
                </root>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <out>
                            <xsl:merge>
                                <xsl:merge-source name="s1" select="root/s1/b">
                                    <xsl:merge-key select="xs:hexBinary(@v)"/>
                                </xsl:merge-source>
                                <xsl:merge-source name="s2" select="root/s2/b">
                                    <xsl:merge-key select="xs:base64Binary(@v)"/>
                                </xsl:merge-source>
                                <xsl:merge-action>
                                    <g/>
                                </xsl:merge-action>
                            </xsl:merge>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> runTransform(xml, xslt, null))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).getErrorCode())
                .isEqualTo("XTTE2230");
    }

    private static String runTransform(String xml, String xslt, ZoneOffset implicitTimezone) throws Exception {
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));
        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        if (implicitTimezone != null) {
            Controller controller = new Controller(compiled.getExecutable());
            controller.setDynamicContext(DynamicContext.of(OffsetDateTime.now(implicitTimezone), implicitTimezone, null));
            controller.run(() -> compiled.transform(controller, xmlStore, serializer));
        } else {
            compiled.transform(xmlStore, serializer);
        }
        return writer.toString();
    }
}
