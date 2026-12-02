// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.codegen.CompilerRuntimeBridge;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StreamingSourceDocumentCodegenTest {

    @BeforeAll
    static void initBridge() {
        CompilerRuntimeBridge.initialize();
    }

    @Test
    @DisplayName("Synthesizes sourceDocumentStreamingBody_i when streamable='yes'")
    void testStreamingMethodSynthesis() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:source-document streamable="yes" href="data.xml">
                            <out>streamed</out>
                        </xsl:source-document>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.StreamingTest_01");

        ClassModel model = ClassFile.of().parse(classBytes);
        assertThat(ClassFile.of().verify(model)).isEmpty();

        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();
        assertThat(methodNames).contains("sourceDocument_0", "sourceDocumentStreamingBody_0");
        assertThat(methodNames).doesNotContain("sourceDocumentBody_0");
    }

    @Test
    @DisplayName("Synthesizes standard sourceDocumentBody_i when streamable='no'")
    void testNonStreamingMethodSynthesis() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:source-document streamable="no" href="data.xml">
                            <out>buffered</out>
                        </xsl:source-document>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.NonStreamingTest_01");

        ClassModel model = ClassFile.of().parse(classBytes);
        assertThat(ClassFile.of().verify(model)).isEmpty();

        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();
        assertThat(methodNames).contains("sourceDocument_0", "sourceDocumentBody_0");
        assertThat(methodNames).doesNotContain("sourceDocumentStreamingBody_0");
    }

    @Test
    @DisplayName("Executes streamable source-document and safely closes StAX stream resources")
    void testExecuteStreamingSourceDocument(@TempDir Path tempDir) throws Exception {
        Path inputXml = tempDir.resolve("input.xml");
        Files.writeString(inputXml, "<source><record id=\"r1\"/></source>");

        String dummyXml = "<root/>";
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore dummyStore = xmlLoader.load(new StringReader(dummyXml));

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:source-document streamable="yes" href="%s">
                                <status>LOADED</status>
                            </xsl:source-document>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(inputXml.toUri().toString());

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(dummyStore, serializer);

        assertThat(writer.toString()).contains("<out><status>LOADED</status></out>");
    }

    @Test
    @DisplayName("Executes streamable source-document with xsl:copy-of select=\".\"")
    void testExecuteStreamingCopyOf(@TempDir Path tempDir) throws Exception {
        Path inputXml = tempDir.resolve("input.xml");
        Files.writeString(inputXml, "<source attr=\"val\"><record id=\"r1\">text</record></source>");

        String dummyXml = "<root/>";
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore dummyStore = xmlLoader.load(new StringReader(dummyXml));

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:source-document streamable="yes" href="%s">
                                <xsl:copy-of select="."/>
                            </xsl:source-document>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(inputXml.toUri().toString());

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(dummyStore, serializer);

        assertThat(writer.toString()).contains("<out><source attr=\"val\"><record id=\"r1\">text</record></source></out>");
    }

    @Test
    @DisplayName("Executes streamable source-document with fn:snapshot(/*)")
    void testExecuteStreamingSnapshot(@TempDir Path tempDir) throws Exception {
        Path inputXml = tempDir.resolve("input.xml");
        Files.writeString(inputXml, "<root doc=\"1\"><item id=\"i1\">data</item></root>");

        String dummyXml = "<root/>";
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore dummyStore = xmlLoader.load(new StringReader(dummyXml));

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:source-document streamable="yes" href="%s">
                                <xsl:variable name="s" select="snapshot(/*)"/>
                                <ans><xsl:value-of select="$s/@doc"/></ans>
                                <child><xsl:value-of select="$s/item/@id"/></child>
                            </xsl:source-document>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(inputXml.toUri().toString());

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(dummyStore, serializer);

        assertThat(writer.toString()).contains("<out><ans>1</ans><child>i1</child></out>");
    }

    @Test
    @DisplayName("Compiles and executes bodyless streamable source-document without empty try block error")
    void testBodylessStreamingSourceDocument(@TempDir Path tempDir) throws Exception {
        Path inputXml = tempDir.resolve("input.xml");
        Files.writeString(inputXml, "<root><item/></root>");

        String dummyXml = "<root/>";
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore dummyStore = xmlLoader.load(new StringReader(dummyXml));

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:source-document streamable="yes" href="%s"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(inputXml.toUri().toString());

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.BodylessStreamingTest");

        ClassModel model = ClassFile.of().parse(classBytes);
        assertThat(ClassFile.of().verify(model)).isEmpty();

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(dummyStore, serializer);

        assertThat(writer.toString()).contains("<out></out>");
    }

    @Test
    @DisplayName("Compiles and executes empty xsl:try without empty try block error")
    void testEmptyTryCatch() throws Exception {
        String dummyXml = "<root/>";
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore dummyStore = xmlLoader.load(new StringReader(dummyXml));

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:try>
                                <xsl:catch errors="*">
                                    <caught/>
                                </xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.EmptyTryTest");

        ClassModel model = ClassFile.of().parse(classBytes);
        assertThat(ClassFile.of().verify(model)).isEmpty();

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(dummyStore, serializer);

        assertThat(writer.toString()).contains("<out></out>");
    }
}
