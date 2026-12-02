// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AvtBytecodeCompilerTest {

    private static final MethodTypeDesc EVAL_SIGNATURE = MethodTypeDesc.of(
            ConstantDescs.CD_String,
            XPathBytecodeCompiler.CD_CONTROLLER,
            XPathBytecodeCompiler.CD_NODE_STORE,
            ConstantDescs.CD_int
    );

    private record CompiledAvt(String value, List<String> invokedMethods, boolean allocatesStringBuilder) {}

    private CompiledAvt compileAndRunDirect(AttributeValueTemplate avt, String rawFallback) throws Throwable {
        ClassDesc owner = ClassDesc.of("de.lyca.dagny.compiler.codegen.AvtDirectTest_" + System.nanoTime());
        byte[] bytes = ClassFile.of().build(owner, clb -> {
            clb.withMethod("eval", EVAL_SIGNATURE, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, mb ->
                    mb.withCode(cob -> {
                        AvtBytecodeCompiler.emitAvtEvaluation(cob, avt, rawFallback, null, 0, 1, 2);
                        cob.areturn();
                    }));
        });

        ClassModel model = ClassFile.of().parse(bytes);
        MethodModel method = model.methods().stream()
                .filter(m -> m.methodName().equalsString("eval"))
                .findFirst()
                .orElseThrow();
        CodeModel code = method.code().orElseThrow();

        List<String> invoked = new ArrayList<>();
        boolean[] usesSb = {false};
        code.forEach(el -> {
            if (el instanceof InvokeInstruction inv) {
                invoked.add(inv.owner().asInternalName() + "." + inv.name().stringValue());
            } else if (el instanceof NewObjectInstruction neo) {
                if ("java/lang/StringBuilder".equals(neo.className().asInternalName())) {
                    usesSb[0] = true;
                }
            }
        });

        Class<?> hidden = MethodHandles.lookup().defineHiddenClass(bytes, true).lookupClass();
        Controller ctrl = new Controller();
        String result = (String) hidden.getMethod("eval", Controller.class, NodeStore.class, int.class)
                .invoke(null, ctrl, null, -1);
        return new CompiledAvt(result, invoked, usesSb[0]);
    }

    private String transform(String xslt, String xml) throws Exception {
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter sw = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(sw));
        return sw.toString();
    }

    @Test
    @DisplayName("Case 1: Static AVTs and fallbacks emit constant strings without StringBuilder or runtime calls")
    void testStaticAvtAndFallbackBytecode() throws Throwable {
        CompiledAvt staticAvt = compileAndRunDirect(AttributeValueTemplate.parse("btn {{primary}}"), null);
        assertThat(staticAvt.value()).isEqualTo("btn {primary}");
        assertThat(staticAvt.allocatesStringBuilder()).isFalse();
        assertThat(staticAvt.invokedMethods()).isEmpty();

        CompiledAvt nullFallback = compileAndRunDirect(null, null);
        assertThat(nullFallback.value()).isEmpty();
        assertThat(nullFallback.allocatesStringBuilder()).isFalse();

        CompiledAvt rawLiteralFallback = compileAndRunDirect(null, "plain-literal");
        assertThat(rawLiteralFallback.value()).isEqualTo("plain-literal");
        assertThat(rawLiteralFallback.allocatesStringBuilder()).isFalse();

        CompiledAvt rawExprFallback = compileAndRunDirect(null, "{1 + 2}");
        assertThat(rawExprFallback.value()).isEqualTo("3");
        assertThat(rawExprFallback.allocatesStringBuilder()).isFalse();
    }

    @Test
    @DisplayName("Case 2: Single-expression AVT delegates directly to avtPartToString without StringBuilder")
    void testSingleExpressionAvtUsesAvtPartToStringWithoutStringBuilder() throws Throwable {
        CompiledAvt res = compileAndRunDirect(AttributeValueTemplate.parse("{1 + 2}"), null);
        assertThat(res.value()).isEqualTo("3");
        assertThat(res.allocatesStringBuilder()).isFalse();
        assertThat(res.invokedMethods()).contains("de/lyca/dagny/runtime/transform/TransformRuntime.avtPartToString");
        assertThat(res.invokedMethods()).doesNotContain("de/lyca/dagny/runtime/transform/TransformRuntime.appendAvtPart");

        CompiledAvt commentOnly = compileAndRunDirect(AttributeValueTemplate.parse("{(: comment :)}"), null);
        assertThat(commentOnly.value()).isEmpty();
        assertThat(commentOnly.allocatesStringBuilder()).isFalse();
    }

    @Test
    @DisplayName("Case 3: Mixed literal/expression AVT uses StringBuilder and appendAvtPart")
    void testMixedAvtUsesStringBuilderAndAppendAvtPart() throws Throwable {
        CompiledAvt res = compileAndRunDirect(AttributeValueTemplate.parse("item-{1 + 2}-{concat('a', 'b')}"), null);
        assertThat(res.value()).isEqualTo("item-3-ab");
        assertThat(res.allocatesStringBuilder()).isTrue();
        assertThat(res.invokedMethods()).contains("de/lyca/dagny/runtime/transform/TransformRuntime.appendAvtPart");
    }

    @Test
    @DisplayName("LRE dynamic attributes support variables, @id, position(), and current() without StackMap errors")
    void testLiteralResultElementDynamicAttributesEndToEnd() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/items">
                        <out>
                            <xsl:for-each select="item">
                                <xsl:variable name="cls" select="'row'"/>
                                <div class="{$cls}" data-id="item-{@id}-{position()}" match-count="{count(//other[. = current()/@id])}" empty="{(:none:)}"/>
                            </xsl:for-each>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <items>
                    <item id="a">A</item>
                    <item id="b">B</item>
                    <other>a</other>
                    <other>a</other>
                </items>
                """;

        String result = transform(xslt, xml);
        assertThat(result).contains("<div class=\"row\" data-id=\"item-a-1\" match-count=\"2\" empty=\"\"></div>");
        assertThat(result).contains("<div class=\"row\" data-id=\"item-b-2\" match-count=\"0\" empty=\"\"></div>");
    }

    @Test
    @DisplayName("LRE AVT merges adjacent text nodes and respects XSLT 1.0 backwards-compatible mode")
    void testLreAvtTextNodeMergingAndBackwardsCompatibleMode() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="nodes" as="node()*">
                            <xsl:text>foo</xsl:text>
                            <xsl:text>bar</xsl:text>
                            <x>baz</x>
                        </xsl:variable>
                        <out>
                            <res3 v3="{$nodes}" mixed="pre-{$nodes}-post"/>
                            <res1 v1="{$nodes}" xsl:version="1.0"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String result = transform(xslt, "<root/>");
        assertThat(result).contains("v3=\"foobar baz\"");
        assertThat(result).contains("mixed=\"pre-foobar baz-post\"");
        assertThat(result).contains("v1=\"foobar\"");
    }

    @Test
    @DisplayName("LRE AVT raises FOTY0013 when expression evaluates to a map/function item")
    void testLreAvtFunctionItemThrowsFoty0013() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out bad="{map {'k': 1}}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> transform(xslt, "<root/>"))
                .satisfies(ex -> {
                    Throwable cur = ex;
                    boolean foundFoty0013 = false;
                    while (cur != null) {
                        if (cur instanceof XsltTypeError te && "FOTY0013".equals(te.getErrorCode())) {
                            foundFoty0013 = true;
                            break;
                        }
                        if (cur.getMessage() != null && cur.getMessage().contains("FOTY0013")) {
                            foundFoty0013 = true;
                            break;
                        }
                        cur = (cur instanceof TransformerException te2 && te2.getException() != null)
                                ? te2.getException() : cur.getCause();
                    }
                    assertThat(foundFoty0013).as("Expected FOTY0013 in exception chain: " + ex).isTrue();
                });
    }

    @Test
    @DisplayName("Step 7.3: Dynamic instruction AVTs compile and execute accurately")
    void testDynamicInstructionAvtsEndToEnd() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="el" select="'card'"/>
                        <xsl:variable name="ns" select="'urn:example:cards'"/>
                        <xsl:variable name="attr" select="'data-tags'"/>
                        <xsl:variable name="sep" select="'|'"/>
                        <xsl:variable name="pfx" select="'ex'"/>
                        <xsl:variable name="piName" select="'target-pi'"/>
                        <xsl:variable name="fmt" select="'000'"/>
                        <xsl:variable name="gsep" select="'_'"/>
                        <xsl:variable name="gsize" select="'2'"/>
                        <xsl:variable name="rx" select="'[a-z]+'"/>
                        <xsl:variable name="fl" select="'i'"/>
                        <out>
                            <xsl:element name="{$el}" namespace="{$ns}">
                                <xsl:namespace name="{$pfx}" select="'urn:ex'"/>
                                <xsl:attribute name="{$attr}" select="('a', 'b')" separator="{$sep}"/>
                                <xsl:attribute name="body-attr" separator="{concat('-', ':')}">
                                    <xsl:sequence select="'x'"/>
                                    <xsl:sequence select="'y'"/>
                                </xsl:attribute>
                                <xsl:processing-instruction name="{$piName}">hello</xsl:processing-instruction>
                                <vo select="{1 + 1}">
                                    <xsl:value-of select="(10, 20, 30)" separator="{$sep}"/>
                                    <xsl:text>/</xsl:text>
                                    <xsl:value-of separator=":"><xsl:sequence select="'p'"/><xsl:sequence select="'q'"/></xsl:value-of>
                                </vo>
                                <num><xsl:number value="1234" format="{$fmt}" grouping-separator="{$gsep}" grouping-size="{$gsize}"/></num>
                                <txt xsl:expand-text="yes">T-{2 + 3}</txt>
                                <an>
                                    <xsl:analyze-string select="'A1B'" regex="{$rx}" flags="{$fl}">
                                        <xsl:matching-substring>[<xsl:value-of select="."/>]</xsl:matching-substring>
                                        <xsl:non-matching-substring>(<xsl:value-of select="."/>)</xsl:non-matching-substring>
                                    </xsl:analyze-string>
                                </an>
                            </xsl:element>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String result = transform(xslt, "<root/>");
        assertThat(result).contains("<card ");
        assertThat(result).contains("xmlns=\"urn:example:cards\"");
        assertThat(result).contains("xmlns:ex=\"urn:ex\"");
        assertThat(result).contains("data-tags=\"a|b\"");
        assertThat(result).contains("body-attr=\"x-:y\"");
        assertThat(result).contains("<?target-pi hello?>");
        assertThat(result).contains("10|20|30/p:q");
        assertThat(result).contains("12_34</num>");
        assertThat(result).contains("T-5</txt>");
        assertThat(result).contains("[A](1)[B]</an>");
    }

    @Test
    @DisplayName("Step 7.3: Sort and for-each-group AVTs compile cleanly including current()")
    void testSortAndForEachGroupAvtsEndToEnd() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/root">
                        <xsl:variable name="dt" select="'number'"/>
                        <xsl:variable name="col" select="'http://www.w3.org/2005/xpath-functions/collation/codepoint'"/>
                        <out>
                            <fe>
                                <xsl:for-each select="n">
                                    <xsl:sort select="@v" order="{current()/@dir}" data-type="{$dt}"/>
                                    <xsl:value-of select="@v"/>
                                </xsl:for-each>
                            </fe>
                            <at>
                                <xsl:apply-templates select="n">
                                    <xsl:sort select="@v" order="{@dir}" data-type="{$dt}"/>
                                </xsl:apply-templates>
                            </at>
                            <feg>
                                <xsl:for-each-group select="n" group-by="@g" collation="{$col}">
                                    <xsl:sort select="current-grouping-key()" order="{current()/@dir}"/>
                                    <g k="{current-grouping-key()}"/>
                                </xsl:for-each-group>
                            </feg>
                        </out>
                    </xsl:template>
                    <xsl:template match="n">[<xsl:value-of select="@v"/>]</xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root dir=\"descending\"><n v=\"2\" g=\"b\"/><n v=\"10\" g=\"a\"/><n v=\"1\" g=\"c\"/></root>";
        String result = transform(xslt, xml);
        assertThat(result).contains("<fe>1021</fe>");
        assertThat(result).contains("<at>[10][2][1]</at>");
        assertThat(result).contains("<feg><g k=\"c\"></g><g k=\"b\"></g><g k=\"a\"></g></feg>");
    }

    @Test
    @DisplayName("Step 7.3: result-document, message, and assert evaluate AVTs without double evaluation")
    void testResultDocumentMessageAssertAndNoDoubleEval() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="subUri" select="'sub.xml'"/>
                        <xsl:variable name="sep" select="','"/>
                        <xsl:result-document href="{$subUri}" method="{'xml'}" item-separator="{$sep}">
                            <sub/>
                        </xsl:result-document>
                        <xsl:variable name="braces" select="'{1+1}'"/>
                        <xsl:variable name="quant" select="'a{1,2}'"/>
                        <out>
                            <vo><xsl:value-of select="('a', 'b')" separator="{$braces}"/></vo>
                            <vo2><xsl:value-of select="('a', 'b')" separator="{{1+1}}"/></vo2>
                            <ns><xsl:element name="item" namespace="{concat('urn:', $braces)}"/></ns>
                            <ns2><xsl:element name="item2" namespace="urn:{{1+1}}"/></ns2>
                            <tx xsl:expand-text="yes"><xsl:text>{{1+1}}/{$braces}</xsl:text></tx>
                            <txno xsl:expand-text="no"><xsl:text>{1+1}</xsl:text></txno>
                            <rx><xsl:analyze-string select="'baa'" regex="{$quant}"><xsl:matching-substring>[<xsl:value-of select="."/>]</xsl:matching-substring><xsl:non-matching-substring><xsl:value-of select="."/></xsl:non-matching-substring></xsl:analyze-string></rx>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String result = transform(xslt, "<root/>");
        assertThat(result).contains("<vo>a{1+1}b</vo>");
        assertThat(result).contains("<vo2>a{1+1}b</vo2>");
        assertThat(result).contains("xmlns=\"urn:{1+1}\"");
        assertThat(result).contains("<tx>{1+1}/{1+1}</tx>");
        assertThat(result).contains("<txno>{1+1}</txno>");
        assertThat(result).contains("<rx>b[aa]</rx>");
    }

    @Test
    @DisplayName("Step 7.3: xsl:message and xsl:assert evaluate terminate and error-code AVTs")
    void testMessageAndAssertErrorCodeAvts() {
        String msgXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="term" select="'yes'"/>
                        <xsl:variable name="code" select="'MYERR01'"/>
                        <xsl:message terminate="{$term}" error-code="{$code}">boom</xsl:message>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> transform(msgXslt, "<root/>"))
                .satisfies(ex -> assertThat(hasErrorCode(ex, "MYERR01")).isTrue());

        String assertXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="code" select="'ASSERT42'"/>
                        <xsl:assert test="false()" error-code="{$code}">failed</xsl:assert>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> transform(assertXslt, "<root/>"))
                .satisfies(ex -> assertThat(hasErrorCode(ex, "ASSERT42")).isTrue());
    }

    @Test
    @DisplayName("Step 7.3: xsl:source-document evaluates href AVT cleanly")
    void testSourceDocumentHrefAvt() throws Exception {
        Path tmp = Files.createTempFile("dagny-avt-src-", ".xml");
        try {
            Files.writeString(tmp, "<doc val=\"ok\"/>");
            String uri = tmp.toUri().toString();
            String xslt = """
                    <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                        <xsl:template match="/">
                            <xsl:variable name="u" select="'%s'"/>
                            <out><xsl:source-document href="{$u}"><xsl:value-of select="/doc/@val"/></xsl:source-document></out>
                        </xsl:template>
                    </xsl:stylesheet>
                    """.formatted(uri);
            assertThat(transform(xslt, "<root/>")).contains("<out>ok</out>");
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static boolean hasErrorCode(Throwable ex, String code) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof XsltDynamicError de && code.equals(de.getErrorCode())) return true;
            if (cur instanceof XsltTypeError te && code.equals(te.getErrorCode())) return true;
            if (cur.getMessage() != null && cur.getMessage().contains(code)) return true;
            cur = (cur instanceof TransformerException te2 && te2.getException() != null)
                    ? te2.getException() : cur.getCause();
        }
        return false;
    }
}
