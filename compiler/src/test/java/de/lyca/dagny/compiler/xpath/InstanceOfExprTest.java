package de.lyca.dagny.compiler.xpath;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class InstanceOfExprTest {

    private Sequence eval(String expr) {
        return XPathEvaluator.eval(XPathParser.parse(expr), null, -1, Map.of());
    }

    @Test
    void testAtomicTypeMatching() {
        assertThat(eval("5 instance of xs:integer")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("5 instance of xs:decimal")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("5 instance of xs:double")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("'hello' instance of xs:string")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("'hello' instance of xs:integer")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("true() instance of xs:boolean")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("true() instance of xs:string")).isEqualTo(BooleanValue.FALSE);
    }

    @Test
    void testOccurrenceMatching() {
        assertThat(eval("() instance of empty-sequence()")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("5 instance of empty-sequence()")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("() instance of xs:integer?")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("5 instance of xs:integer?")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("() instance of xs:integer*")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("(1, 2, 3) instance of xs:integer*")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("(1, 2, 3) instance of xs:integer+")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("() instance of xs:integer+")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("(1, 2, 3) instance of xs:integer")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("(1, 'text') instance of xs:integer*")).isEqualTo(BooleanValue.FALSE);
    }

    @Test
    void testMapAndArrayMatching() {
        assertThat(eval("[1, 2, 3] instance of array(*)")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("map { 'a': 1 } instance of map(*)")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("[1, 2] instance of map(*)")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("map { 'a': 1 } instance of array(*)")).isEqualTo(BooleanValue.FALSE);
    }

    @Test
    void testInStylesheetCompiledAndInterpreted() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <out>
                            <a><xsl:value-of select="5 instance of xs:integer"/></a>
                            <b><xsl:value-of select="'foo' instance of xs:integer"/></b>
                            <c><xsl:if test="42 instance of xs:decimal">yes</xsl:if></c>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<dummy/>"));

        // Compiled
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        StringWriter sw = new StringWriter();
        compiled.transform(store, new XmlSerializer(sw));
        String compiledOut = sw.toString();
        assertThat(compiledOut).contains("<a>true</a>");
        assertThat(compiledOut).contains("<b>false</b>");
        assertThat(compiledOut).contains("<c>yes</c>");

        // Interpreted
        String interpOut = new XsltTransformer().transform(stylesheet, store);
        assertThat(interpOut).contains("<a>true</a>");
        assertThat(interpOut).contains("<b>false</b>");
        assertThat(interpOut).contains("<c>yes</c>");
    }
}
