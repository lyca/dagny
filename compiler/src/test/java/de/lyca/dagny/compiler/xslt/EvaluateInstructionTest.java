// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EvaluateInstructionTest {

    @Test
    void testBasicEvaluate() throws Exception {
        String xml = "<root><item>Hello</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:evaluate xpath="'1 + 2'"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out>3</out>");
    }

    @Test
    void testEvaluateWithVariableExpression() throws Exception {
        String xml = "<root><expr>10 * 5</expr></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="dyn" select="root/expr"/>
                        <out><xsl:evaluate xpath="$dyn"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out>50</out>");
    }

    @Test
    void testEvaluateWithParams() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:evaluate xpath="'$a * $b + $c'">
                                <xsl:with-param name="a" select="6"/>
                                <xsl:with-param name="b" select="7"/>
                                <xsl:with-param name="c" select="2"/>
                            </xsl:evaluate>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out>44</out>");
    }

    @Test
    void testEvaluateWithContextItem() throws Exception {
        String xml = "<root><child name='testChild'/></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:evaluate xpath="'@name'" context-item="root/child"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out name=\"testChild\">");
    }

    @Test
    void testEvaluateWithMultipleParameters() throws Exception {
        String xml = "<root><a val='10'/><b val='20'/></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:evaluate xpath="'$x + $y'">
                                <xsl:with-param name="x" select="root/a/@val"/>
                                <xsl:with-param name="y" select="root/b/@val"/>
                            </xsl:evaluate>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<out>30</out>");
    }

    @Test
    void testInvalidStaticSchemaAwareRaisesXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:evaluate xpath="'1 + 1'" schema-aware="TRUE"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testInvalidDynamicSchemaAwareRaisesXTDE0030() {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="sa" select="'invalid'"/>
                        <out><xsl:evaluate xpath="'1 + 1'" schema-aware="{$sa}"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> transform(xml, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0030");
    }

    @Test
    void testNumericSchemaAwareValuesZeroAndOne() throws Exception {
        String xml = "<root/>";
        String xsltZero = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:evaluate xpath="'20 + 22'" schema-aware="0"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(transform(xml, xsltZero)).contains("<out>42</out>");

        String xsltOne = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:evaluate xpath="'20 + 22'" schema-aware="1"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(transform(xml, xsltOne)).contains("<out>42</out>");
    }

    @Test
    void testDisabledDynamicEvaluationRaisesXTDE3175() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:evaluate xpath="'1 + 2'"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);

        Controller controller = new Controller();
        controller.setDynamicEvaluationEnabled(false);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);

        assertThatThrownBy(() -> ScopedValue.where(Controller.CURRENT, controller)
                .run(() -> compiled.transform(xmlStore, serializer)))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE3175");
    }

    @Test
    void testDisallowedXsltFunctionsInEvaluateRaiseXTDE3160() {
        String xml = "<root><item k='v'>A</item></root>";
        String[] disallowedExprs = {
                "current-group()",
                "current-grouping-key()",
                "regex-group(1)",
                "element-available('xsl:if')",
                "function-available('fn:concat')",
                "type-available('xs:integer')",
                "key('k', 'v')"
        };

        for (String expr : disallowedExprs) {
            String xslt = """
                    <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                        <xsl:key name="k" match="item" use="@k"/>
                        <xsl:template match="/root">
                            <xsl:variable name="dyn">%s</xsl:variable>
                            <out><xsl:evaluate xpath="$dyn" context-item="item"/></out>
                        </xsl:template>
                    </xsl:stylesheet>
                    """.formatted(expr);
            assertThatThrownBy(() -> transform(xml, xslt))
                    .as("Expected XTDE3160 for expression: " + expr)
                    .isInstanceOf(XsltDynamicError.class)
                    .hasMessageContaining("XTDE3160");
        }
    }

    @Test
    void testEvaluateInsideStylesheetFunctionWithCrossDocumentContextItem() throws Exception {
        String xml = "<root><val>primary</val></root>";
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    xmlns:f="http://example.com/fn"
                    exclude-result-prefixes="xs f">
                    <xsl:function name="f:evalNode" as="xs:string">
                        <xsl:param name="ctx" as="node()"/>
                        <xsl:param name="xp" as="xs:string"/>
                        <xsl:evaluate xpath="$xp" context-item="$ctx" as="xs:string"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <xsl:variable name="tempDoc">
                            <sec><entry code="SEC-99"/></sec>
                        </xsl:variable>
                        <out><xsl:value-of select="f:evalNode($tempDoc/sec/entry, 'string(@code)')"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String result = transform(xml, xslt);
        assertThat(result).contains("<out>SEC-99</out>");
    }

    @Test
    void testEvaluateCallingStylesheetFunctionWithTypeMismatchRaisesXPTY0004() {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    xmlns:f="http://example.com/fn">
                    <xsl:function name="f:doubleIt" visibility="public" as="xs:integer">
                        <xsl:param name="n" as="xs:integer"/>
                        <xsl:sequence select="$n * 2"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <out><xsl:evaluate xpath="'f:doubleIt(true())'"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> transform(xml, xslt))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XPTY0004");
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
