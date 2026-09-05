package de.lyca.dagny.compiler.xpath;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TreatExprTest {

    private Sequence eval(String expr) {
        return XPathEvaluator.eval(XPathParser.parse(expr), null, -1, Map.of());
    }

    @Test
    void testTreatAsValid() {
        assertThat(eval("5 treat as xs:integer")).isEqualTo(IntegerValue.of(5));
        assertThat(eval("5 treat as xs:decimal")).isEqualTo(IntegerValue.of(5));
        assertThat(eval("() treat as xs:integer?")).isEqualTo(Sequence.empty());
        assertThat(eval("(1, 2) treat as xs:integer+").size()).isEqualTo(2);
    }

    @Test
    void testTreatAsTypeMismatchThrowsXPDY0050() {
        assertThatThrownBy(() -> eval("'abc' treat as xs:integer"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XPDY0050");

        assertThatThrownBy(() -> eval("() treat as xs:integer"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XPDY0050");

        assertThatThrownBy(() -> eval("(1, 2) treat as xs:integer"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XPDY0050");
    }

    @Test
    void testInStylesheetCompiledAndInterpreted() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <out>
                            <a><xsl:value-of select="42 treat as xs:integer"/></a>
                            <b><xsl:value-of select="() treat as xs:string?"/></b>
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
        assertThat(compiledOut).contains("<a>42</a>");

        // Interpreted
        String interpOut = new XsltTransformer().transform(stylesheet, store);
        assertThat(interpOut).contains("<a>42</a>");
    }
}
