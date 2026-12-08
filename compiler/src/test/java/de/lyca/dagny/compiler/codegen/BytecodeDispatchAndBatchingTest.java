// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BytecodeDispatchAndBatchingTest {

    @Test
    void testIndexedDispatchMethodsExistOnGeneratedClass() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="a">Alpha</xsl:template>
                    <xsl:template match="@id">Id</xsl:template>
                    <xsl:template match="text()">Text</xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        Class<?> clazz = compiled.getClass();

        // Verify decomposed kind-specific sub-methods exist
        assertThat(clazz.getDeclaredMethod("applyTemplates_document",
                Controller.class, NodeStore.class, int.class, String.class, XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_element",
                Controller.class, NodeStore.class, int.class, String.class, XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_attribute",
                Controller.class, NodeStore.class, int.class, String.class, XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_text",
                Controller.class, NodeStore.class, int.class, String.class, XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_comment",
                Controller.class, NodeStore.class, int.class, String.class, XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_pi",
                Controller.class, NodeStore.class, int.class, String.class, XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_namespace",
                Controller.class, NodeStore.class, int.class, String.class, XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_item",
                Controller.class, NodeStore.class, int.class, String.class, XmlSerializer.class)).isNotNull();
    }

    @Test
    void testIndexedElementAndAttributeDispatch() throws Exception {
        String xml = """
                <catalog id="c1">
                    <book id="b1" isbn="123">Programming</book>
                    <pen id="p1" color="blue">Ink</pen>
                    <other code="x">Misc</other>
                </catalog>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="catalog/* | catalog/@*"/></out>
                    </xsl:template>

                    <!-- Element specific lookupswitch cases -->
                    <xsl:template match="book">
                        <got-book id="{@id}"><xsl:value-of select="."/></got-book>
                    </xsl:template>

                    <xsl:template match="pen">
                        <got-pen color="{@color}"><xsl:value-of select="."/></got-pen>
                    </xsl:template>

                    <!-- Element wildcard case -->
                    <xsl:template match="*">
                        <got-wildcard><xsl:value-of select="."/></got-wildcard>
                    </xsl:template>

                    <!-- Attribute specific lookupswitch case -->
                    <xsl:template match="@id">
                        <attr-id><xsl:value-of select="."/></attr-id>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<got-book id=\"b1\">Programming</got-book>");
        assertThat(result).contains("<got-pen color=\"blue\">Ink</got-pen>");
        assertThat(result).contains("<got-wildcard>Misc</got-wildcard>");
        assertThat(result).contains("<attr-id>c1</attr-id>");
    }

    @Test
    void testIndexedAllNodeKindsDispatch() throws Exception {
        String xml = """
                <doc>
                    <!-- a comment -->
                    <?my-pi info?>
                    <item id="1">TextContent</item>
                </doc>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <res><xsl:apply-templates select="doc/node()"/></res>
                    </xsl:template>

                    <xsl:template match="comment()">
                        <c><xsl:value-of select="."/></c>
                    </xsl:template>

                    <xsl:template match="processing-instruction()">
                        <pi><xsl:value-of select="."/></pi>
                    </xsl:template>

                    <xsl:template match="item">
                        <e><xsl:apply-templates select="text()"/></e>
                    </xsl:template>

                    <xsl:template match="text()">
                        <t><xsl:value-of select="."/></t>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<c> a comment </c>");
        assertThat(result).contains("<pi>info</pi>");
        assertThat(result).contains("<e><t>TextContent</t></e>");
    }

    @Test
    void testConstantFoldingAndBranchElimination() throws Exception {
        String xml = "<root/>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <!-- If with constant true: emitted -->
                            <xsl:if test="true()">
                                <true-branch>EMITTED_TRUE</true-branch>
                            </xsl:if>
                            <!-- If with constant false: dead branch eliminated completely -->
                            <xsl:if test="false()">
                                <false-branch>ELIMINATED_FALSE</false-branch>
                            </xsl:if>
                            <!-- Choose with constant expressions -->
                            <xsl:choose>
                                <xsl:when test="10 > 20">
                                    <dead-when>DEAD_WHEN_BRANCH</dead-when>
                                </xsl:when>
                                <xsl:when test="10 + 2 = 12">
                                    <live-when>LIVE_WHEN_BRANCH</live-when>
                                </xsl:when>
                                <xsl:otherwise>
                                    <dead-otherwise>DEAD_OTHERWISE_BRANCH</dead-otherwise>
                                </xsl:otherwise>
                            </xsl:choose>
                            <!-- Value-of with constant literal fast path -->
                            <folded-val><xsl:value-of select="100 + 23"/></folded-val>
                            <static-lit><xsl:value-of select="'constant-literal-text'"/></static-lit>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestConstantFolding");
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<true-branch>EMITTED_TRUE</true-branch>");
        assertThat(result).doesNotContain("ELIMINATED_FALSE");
        assertThat(result).contains("<live-when>LIVE_WHEN_BRANCH</live-when>");
        assertThat(result).doesNotContain("DEAD_WHEN_BRANCH");
        assertThat(result).doesNotContain("DEAD_OTHERWISE_BRANCH");
        assertThat(result).contains("<folded-val>123</folded-val>");
        assertThat(result).contains("<static-lit>constant-literal-text</static-lit>");

        // Verify ClassModel: ELIMINATED_FALSE and DEAD_WHEN_BRANCH should never appear in class bytes
        String classBytesString = new String(classBytes, StandardCharsets.ISO_8859_1);
        assertThat(classBytesString).doesNotContain("ELIMINATED_FALSE");
        assertThat(classBytesString).doesNotContain("DEAD_WHEN_BRANCH");
    }

    @Test
    void testChunkMethodsSynthesizedForLargeTemplate() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <root>
                """);
        for (int i = 0; i < 300; i++) {
            xslt.append("<item id=\"").append(i).append("\">value_").append(i).append("</item>\n");
        }
        xslt.append("""
                        </root>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestLargeTemplateChunking");

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();

        // Verify chunk methods were synthesized
        assertThat(methodNames).anyMatch(name -> name.startsWith("chunk_"));

        // Verify execution
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader("<input/>"));
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<item id=\"0\">value_0</item>");
        assertThat(result).contains("<item id=\"299\">value_299</item>");
    }

    @Test
    void testBatchedGlobalVariablesAndInitialDispatch() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                """);
        // 90 global variables
        for (int i = 0; i < 90; i++) {
            xslt.append("<xsl:variable name=\"g_").append(i).append("\" select=\"'val_").append(i).append("'\"/>\n");
        }
        // 60 modes
        for (int i = 0; i < 60; i++) {
            xslt.append("<xsl:mode name=\"mode_").append(i).append("\" on-no-match=\"shallow-copy\"/>\n");
        }
        // 110 named templates
        for (int i = 0; i < 110; i++) {
            xslt.append("<xsl:template name=\"tmpl_").append(i).append("\">");
            xslt.append("<res id=\"").append(i).append("\"><xsl:value-of select=\"$g_").append(i % 90).append("\"/></res>");
            xslt.append("</xsl:template>\n");
        }
        xslt.append("""
                    <xsl:template match="/">
                        <root><xsl:value-of select="$g_89"/></root>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestBatchedGlobalsAndDispatch");

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();

        // Verify batches for globals (90 / 40 -> 3 batches: 0, 1, 2)
        assertThat(methodNames).contains("initGlobalVariables_batch_0", "initGlobalVariables_batch_1", "initGlobalVariables_batch_2");

        // Verify batches for initial template dispatch (110 / 50 -> 3 batches: 0, 1, 2)
        assertThat(methodNames).contains("dispatchInitialTemplate_batch_0", "dispatchInitialTemplate_batch_1", "dispatchInitialTemplate_batch_2");

        // Verify batches for mode validation (60 / 50 -> 2 batches: 0, 1)
        assertThat(methodNames).contains("validateInitialMode_batch_0", "validateInitialMode_batch_1");

        // Execute transform with explicit initial template tmpl_105
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<input/>"));
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, "#default", "tmpl_105", serializer);

        assertThat(writer.toString()).contains("<res id=\"105\">val_15</res>");
    }

    @Test
    void testPartitionedModeAndTemplateDispatch() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                """);
        // 120 element match templates in default mode (to trigger fingerprint parts > 100)
        for (int i = 0; i < 120; i++) {
            xslt.append("<xsl:template match=\"elem_").append(i).append("\">");
            xslt.append("<out id=\"").append(i).append("\"><xsl:next-match/></out>");
            xslt.append("</xsl:template>\n");
        }
        // Fallback wildcard rule matching any element
        xslt.append("""
                    <xsl:template match="*">
                        <wildcard><xsl:value-of select="local-name()"/></wildcard>
                    </xsl:template>
                    <xsl:template match="/">
                        <root><xsl:apply-templates select="*"/></root>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestPartitionedDispatch");

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();

        // Verify fingerprint parts were synthesized (>100 element rules)
        assertThat(methodNames).anyMatch(name -> name.contains("part_0"));
        assertThat(methodNames).anyMatch(name -> name.contains("part_1"));

        // Verify nextMatch batches (>80 rules -> batch_0 and batch_1)
        assertThat(methodNames).contains("nextMatch_batch_0", "nextMatch_batch_1");

        // Verify execution
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<elem_105/>"));
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        assertThat(writer.toString()).contains("<out id=\"105\"><wildcard>elem_105</wildcard></out>");
    }
}
