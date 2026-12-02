// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import java.io.StringReader;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;

public class SequenceTypeValidationTest {

    @Test
    void testStaticTypeMismatchOnVariableSelect() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:variable name="x" as="xs:integer" select="'hello'"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="$x"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> {
                    XsltTypeError te = (XsltTypeError) e;
                    assertThat(te.errorCode()).isEqualTo("XTTE0570");
                });
    }

    @Test
    void testStaticTypeMismatchOnVariableEmptyDefault() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:variable name="x" as="xs:integer"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="$x"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> {
                    XsltTypeError te = (XsltTypeError) e;
                    assertThat(te.errorCode()).isEqualTo("XTTE0570");
                });
    }

    @Test
    void testStaticTypeAllowedOnVariableOptionalEmptyDefault() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:variable name="x" as="xs:integer?"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="$x"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        assertThat(stylesheet.globalVariables()).hasSize(1);
    }

    @Test
    void testStaticTypeMismatchOnVariableCardinality() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:variable name="x" as="xs:integer" select="1, 2, 3"/>
                    <xsl:template match="/">
                        <out/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> {
                    XsltTypeError te = (XsltTypeError) e;
                    assertThat(te.errorCode()).isEqualTo("XTTE0570");
                });
    }

    @Test
    void testStaticTypeMismatchOnWithParam() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <xsl:call-template name="test">
                            <xsl:with-param name="p" as="xs:integer" select="'not-int'"/>
                        </xsl:call-template>
                    </xsl:template>
                    <xsl:template name="test">
                        <xsl:param name="p" as="xs:integer"/>
                        <out><xsl:value-of select="$p"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> {
                    XsltTypeError te = (XsltTypeError) e;
                    assertThat(te.errorCode()).isEqualTo("XTTE0590");
                });
    }

    

    @Test
    void testStaticTypeMismatchOnCallTemplateArgAgainstTargetParamTypeThrowsXTTE0590() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <xsl:call-template name="ntmp1">
                            <xsl:with-param name="pvar1" select="3"/>
                        </xsl:call-template>
                    </xsl:template>
                    <xsl:template name="ntmp1">
                        <xsl:param name="pvar1" as="xs:date"/>
                        <xsl:value-of select="$pvar1"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> {
                    XsltTypeError te = (XsltTypeError) e;
                    assertThat(te.errorCode()).isEqualTo("XTTE0590");
                });
    }

    @Test
    void testTemplateParamAllowsEmptyDefaultStatically() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template name="my-template">
                        <xsl:param name="p" as="xs:integer"/>
                        <out><xsl:value-of select="$p"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        assertThat(stylesheet).isNotNull();
    }

    @Test
    void testDynamicTypeMismatchWhenParamDefaultEvaluated() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <xsl:call-template name="test"/>
                    </xsl:template>
                    <xsl:template name="test">
                        <xsl:param name="p" as="xs:integer"/>
                        <out><xsl:value-of select="$p"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        assertThatThrownBy(() -> compiled.transform(store, serializer))
                .isInstanceOf(XsltDynamicError.class)
                .satisfies(e -> {
                    XsltDynamicError de = (XsltDynamicError) e;
                    assertThat(de.errorCode()).isEqualTo("XTDE0700");
                });
    }

    @Test
    void testDynamicParamPassedSuccessfully() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="#all">
                    <xsl:template match="/">
                        <xsl:call-template name="test">
                            <xsl:with-param name="p" as="xs:integer" select="42"/>
                        </xsl:call-template>
                    </xsl:template>
                    <xsl:template name="test">
                        <xsl:param name="p" as="xs:integer"/>
                        <out><xsl:value-of select="$p"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        compiled.transform(store, serializer);

        assertThat(writer.toString()).contains("<out>42</out>");
    }

    @Test
    void testNumericPromotionDoubleAcceptsInteger() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:variable name="d" as="xs:double" select="42"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="$d"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        compiled.transform(store, serializer);

        assertThat(writer.toString()).contains("42");
    }

    @Test
    void testVariableAcceptsEmptySequenceWhenOptionalOrStar() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:variable name="v1" as="xs:integer?" select="()"/>
                    <xsl:variable name="v2" as="xs:string*" select="()"/>
                    <xsl:variable name="v3" as="node()*" select="()"/>
                    <xsl:template match="/">
                        <out>
                            <a count="{count($v1)}"/>
                            <b count="{count($v2)}"/>
                            <c count="{count($v3)}"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        compiled.transform(store, serializer);

        assertThat(writer.toString()).contains("<a count=\"0\">");
    }

    @Test
    void testVariableRejectsEmptySequenceWhenRequiredThrowsXTTE0570() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:variable name="v" as="xs:integer" select="()"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="$v"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).errorCode()).isEqualTo("XTTE0570"));
    }

    @Test
    void testWithParamAcceptsEmptySequenceWhenOptionalOrStar() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="#all">
                    <xsl:template match="/">
                        <xsl:call-template name="sub">
                            <xsl:with-param name="p" as="xs:integer?" select="()"/>
                        </xsl:call-template>
                    </xsl:template>
                    <xsl:template name="sub">
                        <xsl:param name="p" as="xs:integer?"/>
                        <out><xsl:value-of select="count($p)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        compiled.transform(store, serializer);

        assertThat(writer.toString()).contains("<out>0</out>");
    }

    @Test
    void testWithParamRejectsEmptySequenceWhenRequiredThrowsXTTE0590() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <xsl:call-template name="sub">
                            <xsl:with-param name="p" as="xs:integer" select="()"/>
                        </xsl:call-template>
                    </xsl:template>
                    <xsl:template name="sub">
                        <xsl:param name="p" as="xs:integer"/>
                        <out><xsl:value-of select="$p"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).errorCode()).isEqualTo("XTTE0590"));
    }
}
