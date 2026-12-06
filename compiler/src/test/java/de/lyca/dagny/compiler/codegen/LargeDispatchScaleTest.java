// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LargeDispatchScaleTest {

    @Test
    void testFiveThousandAuxXPathAndFunctionDispatch() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                xmlns:f="urn:test:fn"
                                exclude-result-prefixes="xs f">
                """);
        for (int i = 0; i < 5000; i++) {
            xslt.append("<xsl:attribute-set name=\"as_").append(i).append("\">")
                    .append("<xsl:attribute name=\"a_").append(i).append("\" select=\"'v_").append(i).append("'\"/>")
                    .append("</xsl:attribute-set>\n");
        }
        for (int i = 0; i < 400; i++) {
            xslt.append("<xsl:function name=\"f:fn_").append(i).append("\" as=\"xs:string\">")
                    .append("<xsl:sequence select=\"'fn_").append(i).append("'\"/>")
                    .append("</xsl:function>\n");
        }
        xslt.append("""
                    <xsl:template match="/">
                        <out xsl:use-attribute-sets="as_0 as_4999">
                            <f0><xsl:value-of select="f:fn_0()"/></f0>
                            <f399><xsl:value-of select="f:fn_399()"/></f399>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestFiveThousandAuxDispatch");
        assertThat(ClassFile.of().verify(classBytes)).isEmpty();

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();
        assertThat(methodNames).contains(
                "invokeCompiledXPath_part_0", "invokeCompiledXPath_part_19",
                "invokeFunction_part_0", "invokeFunction_part_1"
        );

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<root/>"));
        StringWriter writer = new StringWriter();
        compiled.transform(xmlStore, new XmlSerializer(writer));

        String result = writer.toString();
        assertThat(result).contains("a_0=\"v_0\"");
        assertThat(result).contains("a_4999=\"v_4999\"");
        assertThat(result).contains("<f0>fn_0</f0>");
        assertThat(result).contains("<f399>fn_399</f399>");

        Controller ctrl = new Controller(compiled.getExecutable());
        assertThat(compiled.invokeCompiledXPath(-1, ctrl, xmlStore, xmlStore.getDocumentNode()).isEmpty()).isTrue();
        assertThat(compiled.invokeCompiledXPath(5000, ctrl, xmlStore, xmlStore.getDocumentNode()).isEmpty()).isTrue();
        assertThat(compiled.invokeFunction(-1, ctrl, new Sequence[0]).isEmpty()).isTrue();
        assertThat(compiled.invokeFunction(400, ctrl, new Sequence[0]).isEmpty()).isTrue();
    }

    @Test
    void testLargePatternInlineFunctionAndAuxBodyDispatch() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                """);
        for (int i = 0; i < 300; i++) {
            xslt.append("<xsl:key name=\"k_").append(i).append("\" match=\"item_").append(i).append("\" use=\"@id\"/>\n");
        }
        for (int i = 0; i < 270; i++) {
            xslt.append("<xsl:attribute-set name=\"bas_").append(i).append("\">")
                    .append("<xsl:attribute name=\"b_").append(i).append("\">bv_").append(i).append("</xsl:attribute>")
                    .append("</xsl:attribute-set>\n");
        }
        xslt.append("<xsl:template match=\"/\"><out xsl:use-attribute-sets=\"bas_0 bas_269\">");
        xslt.append("<k0><xsl:value-of select=\"count(key('k_0', '1'))\"/></k0>");
        xslt.append("<k299><xsl:value-of select=\"count(key('k_299', '9'))\"/></k299>");
        xslt.append("<fns><xsl:value-of select=\"");
        for (int i = 0; i < 270; i++) {
            if (i > 0) {
                xslt.append(" + ");
            }
            if (i == 0 || i == 269) {
                xslt.append("(function() { ").append(i == 0 ? 10 : 20).append(" })()");
            } else {
                xslt.append("(function() { 0 })()");
            }
        }
        xslt.append("\"/></fns>");
        xslt.append("</out></xsl:template></xsl:stylesheet>");

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestLargePatternInlineBodyDispatch");
        assertThat(ClassFile.of().verify(classBytes)).isEmpty();

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();
        assertThat(methodNames).contains(
                "invokeCompiledPattern_part_0", "invokeCompiledPattern_part_1",
                "invokeCompiledBody_part_0", "invokeCompiledBody_part_1",
                "invokeInlineFunction_part_0", "invokeInlineFunction_part_1"
        );

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<root><item_0 id='1'/><item_299 id='9'/></root>"));
        StringWriter writer = new StringWriter();
        compiled.transform(xmlStore, new XmlSerializer(writer));

        String result = writer.toString();
        assertThat(result).contains("b_0=\"bv_0\"");
        assertThat(result).contains("b_269=\"bv_269\"");
        assertThat(result).contains("<k0>1</k0>");
        assertThat(result).contains("<k299>1</k299>");
        assertThat(result).contains("<fns>30</fns>");

        Controller ctrl = new Controller(compiled.getExecutable());
        assertThat(compiled.invokeCompiledPattern(-1, ctrl, xmlStore, xmlStore.getDocumentNode())).isFalse();
        assertThat(compiled.invokeCompiledPattern(300, ctrl, xmlStore, xmlStore.getDocumentNode())).isFalse();
        assertThat(compiled.invokeCompiledBody(-1, ctrl, xmlStore, xmlStore.getDocumentNode()).isEmpty()).isTrue();
        assertThat(compiled.invokeCompiledBody(270, ctrl, xmlStore, xmlStore.getDocumentNode()).isEmpty()).isTrue();
        assertThat(compiled.invokeInlineFunction(-1, ctrl).isEmpty()).isTrue();
        assertThat(compiled.invokeInlineFunction(270, ctrl).isEmpty()).isTrue();
    }

    @Test
    void testLargeIterateBodyChunkingWithBreak() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/" priority="-1">
                        <next-match-ok/>
                    </xsl:template>
                    <xsl:template match="/" priority="10">
                        <out>
                            <xsl:iterate select="1 to 10">
                """);
        for (int i = 0; i < 200; i++) {
            xslt.append("<pre idx=\"").append(i).append("\"><xsl:value-of select=\".\"/></pre>\n");
        }
        xslt.append("""
                                <xsl:choose>
                                    <xsl:when test=". = 3">
                                        <hit>3</hit>
                                        <xsl:break/>
                                    </xsl:when>
                                    <xsl:otherwise>
                """);
        for (int i = 0; i < 50; i++) {
            xslt.append("<post idx=\"").append(i).append("\"><xsl:value-of select=\".\"/></post>\n");
        }
        xslt.append("""
                                    </xsl:otherwise>
                                </xsl:choose>
                                <xsl:on-completion>
                                    <should-not-complete/>
                                </xsl:on-completion>
                            </xsl:iterate>
                            <after><xsl:next-match/></after>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        LiteralResultElement outElem = stylesheet.templates().get(1).body().stream()
                .filter(LiteralResultElement.class::isInstance)
                .map(LiteralResultElement.class::cast)
                .findFirst()
                .orElseThrow();
        IterateInstruction iterate = outElem.children().stream()
                .filter(IterateInstruction.class::isInstance)
                .map(IterateInstruction.class::cast)
                .findFirst()
                .orElseThrow();
        int estimatedBytes = new BytecodeSizeEstimator().estimate(iterate.body());
        assertThat(estimatedBytes).isGreaterThan(12_000);

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestLargeIterateChunkBreak");
        assertThat(ClassFile.of().verify(classBytes)).isEmpty();

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();
        assertThat(methodNames.stream().filter(n -> n.startsWith("chunk_")).toList()).hasSizeGreaterThanOrEqualTo(2);
        assertThat(methodNames).contains("iterateBodyRaw_0");

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<root/>"));
        StringWriter writer = new StringWriter();
        compiled.transform(xmlStore, new XmlSerializer(writer));

        String result = writer.toString();
        assertThat(result).contains("<pre idx=\"0\">1</pre>");
        assertThat(result).contains("<post idx=\"49\">1</post>");
        assertThat(result).contains("<post idx=\"49\">2</post>");
        assertThat(result).contains("<pre idx=\"0\">3</pre>");
        assertThat(result).contains("<hit>3</hit>");
        assertThat(result).doesNotContain("<post idx=\"0\">3</post>");
        assertThat(result).doesNotContain("<pre idx=\"0\">4</pre>");
        assertThat(result).doesNotContain("<should-not-complete/>");
        assertThat(result).contains("<after><next-match-ok></next-match-ok></after>");
    }
}
