// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FunctionCacheIsolationTest {

    @Test
    void testDifferentCachedFunctionsWithIdenticalArgumentsDoNotCollide() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="http://example.com/fn1"
                    xmlns:g="http://example.com/fn2"
                    exclude-result-prefixes="f g">
                    <xsl:function name="f:compute" cache="yes">
                        <xsl:param name="x"/>
                        <xsl:sequence select="concat('f:', $x)"/>
                    </xsl:function>
                    <xsl:function name="g:compute" cache="yes">
                        <xsl:param name="x"/>
                        <xsl:sequence select="concat('g:', $x)"/>
                    </xsl:function>
                    <xsl:function name="f:other" cache="yes">
                        <xsl:param name="x"/>
                        <xsl:sequence select="concat('other:', $x)"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <out>
                            <xsl:value-of select="string-join((f:compute(1), g:compute(1), f:other(1), f:compute(1), g:compute(1)), '|')"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<doc/>"));
        StringWriter writer = new StringWriter();
        compiled.transform(store, new XmlSerializer(writer));

        assertThat(writer.toString()).contains("<out>f:1|g:1|other:1|f:1|g:1</out>");
    }

    @Test
    void testCachedFunctionDoesNotLeakAcrossSequentialTransformsOnSameThread() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="http://example.com/fn"
                    exclude-result-prefixes="f">
                    <xsl:param name="seed" select="'default'"/>
                    <xsl:function name="f:tagged" cache="yes">
                        <xsl:param name="x"/>
                        <xsl:sequence select="concat($seed, ':', $x)"/>
                    </xsl:function>
                    <xsl:function name="f:makeNode" cache="yes">
                        <xsl:param name="x"/>
                        <node><xsl:value-of select="$x"/></node>
                    </xsl:function>
                    <xsl:template match="/">
                        <out same-within-transform="{generate-id(f:makeNode(1)) = generate-id(f:makeNode(1))}"
                             id="{generate-id(f:makeNode(1))}">
                            <xsl:value-of select="f:tagged(1)"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<doc/>"));

        StringWriter w1 = new StringWriter();
        Controller ctrl1 = new Controller();
        ctrl1.setSuppliedParameters(Map.of("seed", StringValue.of("run1")));
        ctrl1.run(() -> compiled.transform(ctrl1, store, new XmlSerializer(w1)));

        StringWriter w2 = new StringWriter();
        Controller ctrl2 = new Controller();
        ctrl2.setSuppliedParameters(Map.of("seed", StringValue.of("run2")));
        ctrl2.run(() -> compiled.transform(ctrl2, store, new XmlSerializer(w2)));

        assertThat(w1.toString()).contains("same-within-transform=\"true\"").contains(">run1:1</out>");
        assertThat(w2.toString()).contains("same-within-transform=\"true\"").contains(">run2:1</out>");
    }
}
