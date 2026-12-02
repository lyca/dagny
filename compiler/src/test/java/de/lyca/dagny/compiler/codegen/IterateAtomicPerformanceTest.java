// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class IterateAtomicPerformanceTest {

    record TransformOutput(String xml, Controller controller) {}

    private static TransformOutput transform(String xml, String xslt) throws Exception {
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        Controller controller = new Controller();

        ScopedValue.where(Controller.CURRENT, controller).run(() -> {
            compiled.transform(controller, xmlStore, serializer);
        });

        return new TransformOutput(writer.toString(), controller);
    }

    @Test
    void testIterateAtomicLargeSequenceAccumulationAndNoRegistryLeak() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:iterate select="1 to 100000">
                                <xsl:param name="total" select="0"/>
                                <xsl:next-iteration>
                                    <xsl:with-param name="total" select="$total + ."/>
                                </xsl:next-iteration>
                                <xsl:on-completion>
                                    <xsl:value-of select="$total"/>
                                </xsl:on-completion>
                            </xsl:iterate>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformOutput out = transform(xml, xslt);
        assertThat(out.xml()).contains("<out>5000050000</out>");
        assertThat(out.controller().transientNodes().size()).isEqualTo(0);
    }

    @Test
    @Timeout(value = 5, unit = TimeUnit.SECONDS)
    void testIterateAtomicBillionElementsShortCircuitBreak() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:iterate select="1 to 1000000000">
                                <xsl:choose>
                                    <xsl:when test=". = 5">
                                        <xsl:break select="concat('Stopped at ', .)"/>
                                    </xsl:when>
                                    <xsl:otherwise>
                                        <xsl:next-iteration/>
                                    </xsl:otherwise>
                                </xsl:choose>
                            </xsl:iterate>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformOutput out = transform(xml, xslt);
        assertThat(out.xml()).contains("<out>Stopped at 5</out>");
        assertThat(out.controller().transientNodes().size()).isEqualTo(0);
    }

    @Test
    void testNestedIterateAtomicWithOnCompletion() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="#all">
                    <xsl:template match="/">
                        <out>
                            <xsl:iterate select="1 to 3">
                                <xsl:param name="outerTotal" select="0"/>
                                <xsl:variable name="outerVal" select="."/>
                                <xsl:variable name="innerSum">
                                    <xsl:iterate select="10 to 12">
                                        <xsl:param name="innerTotal" select="0"/>
                                        <xsl:next-iteration>
                                            <xsl:with-param name="innerTotal" select="$innerTotal + ."/>
                                        </xsl:next-iteration>
                                        <xsl:on-completion>
                                            <xsl:value-of select="$innerTotal"/>
                                        </xsl:on-completion>
                                    </xsl:iterate>
                                </xsl:variable>
                                <xsl:next-iteration>
                                    <xsl:with-param name="outerTotal" select="$outerTotal + $outerVal + xs:integer($innerSum)"/>
                                </xsl:next-iteration>
                                <xsl:on-completion>
                                    <final-total><xsl:value-of select="$outerTotal"/></final-total>
                                </xsl:on-completion>
                            </xsl:iterate>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformOutput out = transform(xml, xslt);
        assertThat(out.xml()).contains("<out><final-total>105</final-total></out>");
        assertThat(out.controller().transientNodes().size()).isEqualTo(0);
    }

    @Test
    void testFunctionAstIterateAtomic() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:f="http://example.com/fn"
                                exclude-result-prefixes="#all">
                    <xsl:function name="f:sum-range">
                        <xsl:param name="n"/>
                        <xsl:iterate select="1 to $n">
                            <xsl:param name="acc" select="0"/>
                            <xsl:next-iteration>
                                <xsl:with-param name="acc" select="$acc + ."/>
                            </xsl:next-iteration>
                            <xsl:on-completion>
                                <xsl:value-of select="$acc"/>
                            </xsl:on-completion>
                        </xsl:iterate>
                    </xsl:function>
                    <xsl:template match="/">
                        <out><xsl:value-of select="f:sum-range(100)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformOutput out = transform(xml, xslt);
        assertThat(out.xml()).contains("<out>5050</out>");
        assertThat(out.controller().transientNodes().size()).isEqualTo(0);
    }
}
