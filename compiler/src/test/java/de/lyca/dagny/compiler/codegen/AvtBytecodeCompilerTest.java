package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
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
}
