package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LargeStylesheetMethodLimitTest {

    @Test
    void testMegaTemplateWidthChunking() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <catalog>
                """);
        for (int i = 0; i < 1500; i++) {
            xslt.append("<section id=\"s_").append(i).append("\" title=\"title_").append(i).append("\">");
            xslt.append("<xsl:value-of select=\"'val_").append(i).append("'\"/>");
            xslt.append("</section>\n");
        }
        xslt.append("""
                        </catalog>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestMegaTemplateWidth");

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();

        // Verify chunk methods were synthesized to keep methods under 64 KB
        List<String> chunkMethods = methodNames.stream().filter(n -> n.startsWith("chunk_")).toList();
        assertThat(chunkMethods).hasSizeGreaterThanOrEqualTo(5);

        // Verify execution
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<input/>"));
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<section id=\"s_0\" title=\"title_0\">val_0</section>");
        assertThat(result).contains("<section id=\"s_750\" title=\"title_750\">val_750</section>");
        assertThat(result).contains("<section id=\"s_1499\" title=\"title_1499\">val_1499</section>");
    }

    @Test
    void testDeepNestingWithCrossChunkVariables() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="v_shared" select="'shared_cross_chunk_data'"/>
                        <result>
                """);
        for (int i = 0; i < 100; i++) {
            xslt.append("<block id=\"b_").append(i).append("\">\n");
            xslt.append("  <xsl:variable name=\"local_").append(i).append("\" select=\"concat('val_', '").append(i).append("')\"/>\n");
            xslt.append("  <xsl:choose>\n");
            xslt.append("    <xsl:when test=\"").append(i).append(" mod 2 = 0\">\n");
            for (int k = 0; k < 10; k++) {
                xslt.append("      <even idx=\"").append(k).append("\"><xsl:value-of select=\"$v_shared\"/> - <xsl:value-of select=\"$local_").append(i).append("\"/></even>\n");
            }
            xslt.append("    </xsl:when>\n");
            xslt.append("    <xsl:otherwise>\n");
            for (int k = 0; k < 10; k++) {
                xslt.append("      <odd idx=\"").append(k).append("\"><xsl:value-of select=\"$v_shared\"/> - <xsl:value-of select=\"$local_").append(i).append("\"/></odd>\n");
            }
            xslt.append("    </xsl:otherwise>\n");
            xslt.append("  </xsl:choose>\n");
            xslt.append("</block>\n");
        }
        xslt.append("""
                        </result>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestDeepNestingVariables");

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();
        List<String> chunkMethods = methodNames.stream().filter(n -> n.startsWith("chunk_")).toList();
        assertThat(chunkMethods).isNotEmpty();

        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<input/>"));
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<even idx=\"0\">shared_cross_chunk_data - val_0</even>");
        assertThat(result).contains("<odd idx=\"9\">shared_cross_chunk_data - val_99</odd>");
    }

    @Test
    void testHundredsOfGlobalVariablesAndNamedTemplates() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                """);
        // 420 global variables (> 10 batches of 40)
        for (int i = 0; i < 420; i++) {
            xslt.append("<xsl:variable name=\"g_").append(i).append("\" select=\"'gval_").append(i).append("'\"/>\n");
        }
        // 320 named templates (> 6 batches of 50)
        for (int i = 0; i < 320; i++) {
            xslt.append("<xsl:template name=\"tmpl_").append(i).append("\">");
            xslt.append("<entry id=\"").append(i).append("\"><xsl:value-of select=\"$g_").append(i).append("\"/></entry>");
            xslt.append("</xsl:template>\n");
        }
        xslt.append("""
                    <xsl:template match="/">
                        <root><xsl:value-of select="$g_419"/></root>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestHundredsOfGlobalsAndTemplates");

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();

        // 420 / 40 -> 11 batches: 0..10
        assertThat(methodNames).contains("initGlobalVariables_batch_0", "initGlobalVariables_batch_10");

        // 320 / 50 -> 7 batches: 0..6
        assertThat(methodNames).contains("dispatchInitialTemplate_batch_0", "dispatchInitialTemplate_batch_6");

        // Execute transform directly targeting tmpl_295
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<input/>"));
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, "#default", "tmpl_295", serializer);

        assertThat(writer.toString()).contains("<entry id=\"295\">gval_295</entry>");
    }

    @Test
    void testLargeTemplateRuleBookDispatch() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                """);
        // 520 match templates with priority & next-match (> 6 batches of 80 for nextMatch)
        for (int i = 0; i < 520; i++) {
            xslt.append("<xsl:template match=\"item_").append(i).append("\" priority=\"").append(i).append("\">");
            xslt.append("<matched id=\"").append(i).append("\"><xsl:next-match/></matched>");
            xslt.append("</xsl:template>\n");
        }
        // General fallback template
        xslt.append("""
                    <xsl:template match="*" priority="-1.0">
                        <fallback><xsl:value-of select="local-name()"/></fallback>
                    </xsl:template>
                    <xsl:template match="/">
                        <wrapper><xsl:apply-templates select="*"/></wrapper>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestLargeRuleBookDispatch");

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();

        // 520 element rules -> 6 parts of 100 fingerprints (part_0 .. part_5)
        assertThat(methodNames).contains("applyTemplates_element_mode_default_elem_part_0", "applyTemplates_element_mode_default_elem_part_5");

        // 522 total rules -> 7 batches of 80 for nextMatch (batch_0 .. batch_6)
        assertThat(methodNames).contains("nextMatch_batch_0", "nextMatch_batch_6");

        // Execute transform matching item_450
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<item_450/>"));
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        assertThat(writer.toString()).contains("<matched id=\"450\"><fallback>item_450</fallback></matched>");
    }


    @Test
    void testMassiveChooseInstructionChunking() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/*">
                        <result>
                            <xsl:choose>
                """);
        for (int i = 0; i < 200; i++) {
            xslt.append("    <xsl:when test=\"@val = '").append(i).append("'\">");
            xslt.append("<matched>match_").append(i).append("</matched>");
            xslt.append("</xsl:when>\n");
        }
        xslt.append("""
                                <xsl:otherwise><matched>otherwise_match</matched></xsl:otherwise>
                            </xsl:choose>
                        </result>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestMassiveChooseChunking");

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();

        // Verify chunk methods were generated for choose blocks
        List<String> chunkMethods = methodNames.stream().filter(n -> n.startsWith("chunk_")).toList();
        // 200 clauses / 16 = ~13 chunk methods
        assertThat(chunkMethods).hasSizeGreaterThanOrEqualTo(10);

        CompiledStylesheet compiled = compiler.compile(stylesheet);

        // Test matching an early clause
        {
            FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<doc val=\"5\"/>"));
            StringWriter writer = new StringWriter();
            XmlSerializer serializer = new XmlSerializer(writer);
            compiled.transform(xmlStore, serializer);
            assertThat(writer.toString()).contains("<result><matched>match_5</matched></result>");
        }

        // Test matching a late clause (deep in chunk chain)
        {
            FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<doc val=\"185\"/>"));
            StringWriter writer = new StringWriter();
            XmlSerializer serializer = new XmlSerializer(writer);
            compiled.transform(xmlStore, serializer);
            assertThat(writer.toString()).contains("<result><matched>match_185</matched></result>");
        }

        // Test falling through to otherwise
        {
            FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<doc val=\"999\"/>"));
            StringWriter writer = new StringWriter();
            XmlSerializer serializer = new XmlSerializer(writer);
            compiled.transform(xmlStore, serializer);
            assertThat(writer.toString()).contains("<result><matched>otherwise_match</matched></result>");
        }
    }

    @Test
    void testMassiveChooseWithBreakInsideIterate() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:iterate select="1 to 50">
                                <xsl:choose>
                """);
        for (int i = 1; i <= 50; i++) {
            xslt.append("    <xsl:when test=\". = ").append(i).append("\">");
            if (i == 10) {
                xslt.append("<hit>").append(i).append("</hit><xsl:break/>");
            } else {
                xslt.append("<item>").append(i).append("</item>");
            }
            xslt.append("</xsl:when>\n");
        }
        xslt.append("""
                                </xsl:choose>
                            </xsl:iterate>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<root/>"));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<item>1</item>");
        assertThat(result).contains("<item>9</item>");
        assertThat(result).contains("<hit>10</hit>");
        assertThat(result).doesNotContain("<item>11</item>");
    }

    @Test
    void testDeeplyNestedContainerWithChooseChunking() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/*">
                        <level1>
                            <level2>
                                <level3>
                                    <xsl:choose>
                """);
        for (int i = 0; i < 100; i++) {
            xslt.append("    <xsl:when test=\"@idx = '").append(i).append("'\">");
            xslt.append("<value>val_").append(i).append("</value>");
            xslt.append("</xsl:when>\n");
        }
        xslt.append("""
                                        <xsl:otherwise><value>default_val</value></xsl:otherwise>
                                    </xsl:choose>
                                </level3>
                            </level2>
                        </level1>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestDeepNestedChooseChunking");

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();

        List<String> chunkMethods = methodNames.stream().filter(n -> n.startsWith("chunk_")).toList();
        assertThat(chunkMethods).isNotEmpty();

        CompiledStylesheet compiled = compiler.compile(stylesheet);

        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<doc idx=\"42\"/>"));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        assertThat(writer.toString()).contains("<level1><level2><level3><value>val_42</value></level3></level2></level1>");
    }
}
