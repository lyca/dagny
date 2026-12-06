// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CastExprTest {

    private Sequence eval(String expr) {
        return XPathEvaluator.eval(XPathParser.parse(expr), null, -1, Map.of());
    }

    @Test
    void testCastAsValid() {
        assertThat(eval("'123' cast as xs:integer")).isEqualTo(IntegerValue.of(123));
        assertThat(eval("'123.45' cast as xs:decimal")).isEqualTo(DecimalValue.of("123.45"));
        assertThat(eval("'true' cast as xs:boolean")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("'false' cast as xs:boolean")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("() cast as xs:integer?")).isEqualTo(Sequence.empty());
    }

    @Test
    void testCastAsErrors() {
        // () cast as xs:integer without ? -> XPTY0004
        assertThatThrownBy(() -> eval("() cast as xs:integer"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XPTY0004");

        // Invalid lexical format -> FORG0001
        assertThatThrownBy(() -> eval("'abc' cast as xs:integer"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORG0001");

        // Sequence of > 1 items -> XPTY0004
        assertThatThrownBy(() -> eval("(1, 2) cast as xs:integer"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XPTY0004");
    }

    @Test
    void testCastableAs() {
        assertThat(eval("'123' castable as xs:integer")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("'abc' castable as xs:integer")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("() castable as xs:integer?")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("() castable as xs:integer")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("(1, 2) castable as xs:integer")).isEqualTo(BooleanValue.FALSE);
    }

    @Test
    void testCastDateTimeDuration() {
        assertThat(eval("'2002-09-24' castable as xs:date")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("'invalid-date' castable as xs:date")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("'2002-09-24T12:00' castable as xs:date")).isEqualTo(BooleanValue.FALSE);

        assertThat(eval("'2002-09-24T12:30:00' castable as xs:dateTime")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("'2002-09-24T12:30' castable as xs:dateTime")).isEqualTo(BooleanValue.FALSE);

        assertThat(eval("'PT1H' castable as xs:duration")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("'P1YT' castable as xs:duration")).isEqualTo(BooleanValue.FALSE);

        assertThatThrownBy(() -> eval("'invalid-date' cast as xs:date"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORG0001");

        assertThatThrownBy(() -> eval("'2002-09-24T12:30' cast as xs:dateTime"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORG0001");

        assertThatThrownBy(() -> eval("'P1YT' cast as xs:duration"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORG0001");
    }

    @Test
    void testTargetAnyAtomicTypeStaticallyRejected() {
        assertThatThrownBy(() -> eval("5 cast as xs:anyAtomicType"))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XPST0080");

        assertThatThrownBy(() -> eval("5 castable as xs:anyAtomicType"))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XPST0080");
    }

    @Test
    void testInStylesheetCompiled() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <out>
                            <a><xsl:value-of select="'42' cast as xs:integer"/></a>
                            <b><xsl:value-of select="'abc' castable as xs:integer"/></b>
                            <c><xsl:if test="'123' castable as xs:integer">valid</xsl:if></c>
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
        assertThat(compiledOut).contains("<b>false</b>");
        assertThat(compiledOut).contains("<c>valid</c>");
    }

    @Test
    void testXsNumericUnionCastingAndConstructor() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:function name="local:inc" as="xs:numeric" xmlns:local="urn:test">
                        <xsl:param name="n" as="xs:numeric"/>
                        <xsl:sequence select="$n + 1"/>
                    </xsl:function>
                    <xsl:template match="/" xmlns:local="urn:test">
                        <out
                            c1="{xs:numeric('12.5e2') instance of xs:double}"
                            c2="{('12.5' castable as xs:numeric)}"
                            c3="{('12.5.7' castable as xs:numeric)}"
                            c4="{(17 cast as xs:numeric) instance of xs:integer}"
                            c5="{(17.2 cast as xs:numeric) instance of xs:decimal}"
                            c6="{(xs:float(1e3) cast as xs:numeric) instance of xs:float}"
                            c7="{(true() cast as xs:numeric) instance of xs:double and (true() cast as xs:numeric) eq 1e0}"
                            c8="{local:inc(255) instance of xs:integer}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<dummy/>"));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        StringWriter sw = new StringWriter();
        compiled.transform(store, new XmlSerializer(sw));
        String out = sw.toString();
        assertThat(out).contains("c1=\"true\"", "c2=\"true\"", "c3=\"false\"", "c4=\"true\"", "c5=\"true\"", "c6=\"true\"", "c7=\"true\"", "c8=\"true\"");
    }

    @Test
    void testDerivedTypesNotationAndQName() throws Exception {
        // Integer & string subtypes
        assertThat(eval("'127' castable as xs:byte")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("'128' castable as xs:byte")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("'-1' castable as xs:unsignedByte")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("'0' castable as xs:positiveInteger")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("'a_b' castable as xs:NCName")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("'a:b' castable as xs:NCName")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("'en-US' castable as xs:language")).isEqualTo(BooleanValue.TRUE);
        assertThat(eval("'123' castable as xs:language")).isEqualTo(BooleanValue.FALSE);
        assertThat(eval("xs:normalizedString('a\tb\nc')")).isEqualTo(StringValue.of("a b c"));
        assertThat(eval("xs:token('  a   b  ')")).isEqualTo(StringValue.of("a b"));
        assertThat(eval("xs:NMTOKENS(' a  b ')").size()).isEqualTo(2);
        assertThatThrownBy(() -> eval("xs:IDREFS('   ')"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");

        // xs:NOTATION rejected as XPST0080 (cast) and XPST0017 (constructor)
        assertThatThrownBy(() -> eval("'foo' cast as xs:NOTATION"))
                .isInstanceOf(XsltStaticError.class).hasMessageContaining("XPST0080");
        assertThatThrownBy(() -> eval("'foo' castable as xs:NOTATION"))
                .isInstanceOf(XsltStaticError.class).hasMessageContaining("XPST0080");
        assertThatThrownBy(() -> eval("xs:NOTATION('foo')"))
                .isInstanceOf(XsltStaticError.class).hasMessageContaining("XPST0017");

        // xs:QName casting
        assertThat(eval("xs:QName('unprefixed')")).isEqualTo(QNameValue.of("", "", "unprefixed"));
        assertThatThrownBy(() -> eval("xs:QName('missing:local')"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FONS0004");
        assertThatThrownBy(() -> eval("xs:QName('123bad')"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");

        // Compiled stylesheet QName namespace resolution & base64Binary
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                xmlns:p="urn:example:ns">
                    <xsl:template match="/">
                        <out
                            qn="{namespace-uri-from-QName('p:item' cast as xs:QName)}"
                            b64="{xs:base64Binary(xs:hexBinary('4D616E'))}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<dummy/>"));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        StringWriter sw = new StringWriter();
        compiled.transform(store, new XmlSerializer(sw));
        assertThat(sw.toString()).contains("qn=\"urn:example:ns\"", "b64=\"TWFu\"");
    }

    @Test
    void testPreBoundCastPrimitiveDerivedAndSpecialTypesInCompiledStylesheet() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                xmlns:p="urn:cast:test">
                    <xsl:template match="/">
                        <out
                            intVal="{'-42' cast as xs:int}"
                            intOk="{'-42' castable as xs:int}"
                            ncOk="{'validName' castable as xs:NCName}"
                            ncBad="{'not:nc' castable as xs:NCName}"
                            ncVal="{'nc_ok' cast as xs:NCName}"
                            qnameUri="{namespace-uri-from-QName(xs:QName('p:node'))}"
                            errEmpty="{empty(() cast as xs:error?)}"
                            errCastable="{'x' castable as xs:error}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<dummy/>"));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        StringWriter sw = new StringWriter();
        compiled.transform(store, new XmlSerializer(sw));
        assertThat(sw.toString()).contains(
                "intVal=\"-42\"",
                "intOk=\"true\"",
                "ncOk=\"true\"",
                "ncBad=\"false\"",
                "ncVal=\"nc_ok\"",
                "qnameUri=\"urn:cast:test\"",
                "errEmpty=\"true\"",
                "errCastable=\"false\"");
    }
}
