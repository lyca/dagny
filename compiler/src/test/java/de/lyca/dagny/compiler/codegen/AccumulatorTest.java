// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;

class AccumulatorTest {

    @Test
    void compiledAccumulatorHandlesDepth10000TreeWithoutStackOverflow() throws Exception {
        final int depth = 10_000;
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        for (int i = 0; i < depth; i++) {
            builder.startElement(i == depth - 1 ? "leaf" : "n");
        }
        for (int i = 0; i < depth; i++) {
            builder.endElement();
        }
        builder.endDocument();
        FlatNodeStore store = builder.build();

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode use-accumulators="#all"/>
                    <xsl:accumulator name="depthAcc" initial-value="0">
                        <xsl:accumulator-rule match="n | leaf" phase="start" select="$value + 1"/>
                        <xsl:accumulator-rule match="n | leaf" phase="end" select="$value + 100000"/>
                    </xsl:accumulator>
                    <xsl:template match="/">
                        <xsl:variable name="leaf" select="//leaf"/>
                        <xsl:variable name="root" select="/*"/>
                        <result>
                            <leaf-before><xsl:value-of select="$leaf/accumulator-before('depthAcc')"/></leaf-before>
                            <leaf-after><xsl:value-of select="$leaf/accumulator-after('depthAcc')"/></leaf-after>
                            <root-before><xsl:value-of select="$root/accumulator-before('depthAcc')"/></root-before>
                            <root-after><xsl:value-of select="$root/accumulator-after('depthAcc')"/></root-after>
                        </result>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String output = transformCompiled(store, xslt);
        long expectedRootAfter = depth + (long) depth * 100_000L;
        assertThat(output)
                .contains("<leaf-before>" + depth + "</leaf-before>")
                .contains("<leaf-after>" + (depth + 100_000L) + "</leaf-after>")
                .contains("<root-before>1</root-before>")
                .contains("<root-after>" + expectedRootAfter + "</root-after>");
    }

    @Test
    void accumulatorBeforeAndAfterWorkAfterCopyOfAndSnapshot() throws Exception {
        String xml = "<doc><item>a</item><item>b</item><item>c</item></doc>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode use-accumulators="#all"/>
                    <xsl:accumulator name="count" initial-value="0">
                        <xsl:accumulator-rule match="item" phase="start" select="$value + 1"/>
                        <xsl:accumulator-rule match="item" phase="end" select="$value + 10"/>
                    </xsl:accumulator>
                    <xsl:template match="/">
                        <xsl:variable name="copied" select="copy-of(/doc/item[2])"/>
                        <xsl:variable name="snapped" select="snapshot(/doc/item[2])"/>
                        <out>
                            <orig-before><xsl:value-of select="/doc/item[2]/accumulator-before('count')"/></orig-before>
                            <orig-after><xsl:value-of select="/doc/item[2]/accumulator-after('count')"/></orig-after>
                            <copy-before><xsl:value-of select="$copied/accumulator-before('count')"/></copy-before>
                            <copy-after><xsl:value-of select="$copied/accumulator-after('count')"/></copy-after>
                            <snap-before><xsl:value-of select="$snapped/accumulator-before('count')"/></snap-before>
                            <snap-after><xsl:value-of select="$snapped/accumulator-after('count')"/></snap-after>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore store = xmlLoader.load(new StringReader(xml));
        String output = transformCompiled(store, xslt);

        // item[1]: before=1, after=11; item[2]: before=12, after=22
        assertThat(output)
                .contains("<orig-before>12</orig-before>")
                .contains("<orig-after>22</orig-after>")
                .contains("<copy-before>12</copy-before>")
                .contains("<copy-after>22</copy-after>")
                .contains("<snap-before>12</snap-before>")
                .contains("<snap-after>22</snap-after>");
    }

    private static String transformCompiled(FlatNodeStore store, String xslt) throws Exception {
        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(store, serializer);
        return writer.toString();
    }
}
