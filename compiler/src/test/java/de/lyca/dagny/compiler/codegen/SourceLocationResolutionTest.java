// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XPathException;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.LineNumberInfo;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.instruction.InvokeInstruction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceLocationResolutionTest {

    @Test
    void testBytecodeUsesLineNumberTableAndSourceFileWithoutSetCurrentLocationCalls() throws Exception {
        String xslt = """
                <?xml version="1.0"?>
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="3.0"
                  xmlns:err="http://www.w3.org/2005/xqt-errors" exclude-result-prefixes="err">
                  <xsl:template name="main">
                    <xsl:try>
                      <xsl:for-each select="1 to 2">
                        <xsl:result-document href="dup.out">
                          <output><xsl:value-of select="'ok'"/></output>
                        </xsl:result-document>
                      </xsl:for-each>
                      <xsl:catch errors="*">
                        <err:error code="{$err:code}" module="{tokenize($err:module, '/')[last()]}" line="{$err:line-number}"/>
                      </xsl:catch>
                    </xsl:try>
                  </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt), "file:///tmp/sample-module.xsl");
        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] bytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.GeneratedStylesheet_TestLoc");
        assertThat(ClassFile.of().verify(bytes)).isEmpty();

        ClassModel cm = ClassFile.of().parse(bytes);
        String sourceFile = cm.findAttribute(Attributes.sourceFile())
                .map(sfa -> sfa.sourceFile().stringValue())
                .orElse(null);
        assertThat(sourceFile).isEqualTo("sample-module.xsl");

        List<Integer> lines = new ArrayList<>();
        for (MethodModel mm : cm.methods()) {
            mm.code().ifPresent(code -> {
                code.findAttribute(Attributes.lineNumberTable()).ifPresent(lnt -> {
                    for (LineNumberInfo lni : lnt.lineNumbers()) {
                        lines.add(lni.lineNumber());
                    }
                });
                for (var ce : code) {
                    if (ce instanceof InvokeInstruction inv) {
                        assertThat(inv.name().stringValue()).isNotEqualTo("setCurrentLocation");
                    }
                }
            });
        }
        assertThat(lines).contains(5, 7);
    }

    @Test
    void testCaughtXsltExceptionPopulatesErrModuleAndLineNumberFromHiddenFrame() throws Exception {
        String xslt = """
                <?xml version="1.0"?>
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="3.0"
                  xmlns:err="http://www.w3.org/2005/xqt-errors" exclude-result-prefixes="err">
                  <xsl:template name="main">
                    <xsl:try>
                      <xsl:for-each select="1 to 2">
                        <xsl:result-document href="try022x.out" validation="strip">
                          <output><xsl:value-of select="'ok'"/></output>
                        </xsl:result-document>
                      </xsl:for-each>
                      <xsl:catch errors="*">
                        <err:error code="{$err:code}" module="{tokenize($err:module, '/')[last()]}" line="{$err:line-number}"/>
                      </xsl:catch>
                    </xsl:try>
                  </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt), "file:///tmp/try-021-like.xsl");
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());
        Controller ctrl = new Controller();
        ctrl.setResultDocumentHandler(new InMemoryResultDocumentHandler());
        ctrl.run(() -> compiled.transform(ctrl, store, null, "main", serializer));

        String out = writer.toString();
        assertThat(out).contains("code=\"err:XTDE1490\"");
        assertThat(out).contains("module=\"try-021-like.xsl\"");
        assertThat(out).contains("line=\"7\"");
    }

    @Test
    void testUnhandledXsltExceptionResolvesLocationViaStackWalker() throws Exception {
        String xslt = """
                <?xml version="1.0"?>
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="3.0">
                  <xsl:template name="main">
                    <xsl:for-each select="1 to 2">
                      <xsl:result-document href="dup-unhandled.out">
                        <output>ok</output>
                      </xsl:result-document>
                    </xsl:for-each>
                  </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt), "file:///tmp/unhandled-err.xsl");
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());
        Controller ctrl = new Controller();
        ctrl.setResultDocumentHandler(new InMemoryResultDocumentHandler());

        assertThatThrownBy(() -> ctrl.run(() -> compiled.transform(ctrl, store, null, "main", serializer)))
                .isInstanceOf(XPathException.class)
                .satisfies(ex -> {
                    XPathException xe = (XPathException) ex;
                    assertThat(xe.errorCode()).isEqualTo("XTDE1490");
                    assertThat(xe.location()).isNotNull();
                    assertThat(xe.location().moduleUri()).isEqualTo("file:///tmp/unhandled-err.xsl");
                    assertThat(xe.location().line()).isEqualTo(5);
                });
    }

    @Test
    void testImportedModuleErrorReportsImportedUriLineAndColumn(@TempDir Path tempDir) throws Exception {
        Path subDir = tempDir.resolve("sub");
        Files.createDirectories(subDir);
        Path importedFile = subDir.resolve("imported.xsl");
        Path mainFile = tempDir.resolve("main.xsl");

        String importedXslt = """
                <?xml version="1.0"?>
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="3.0"
                  xmlns:xs="http://www.w3.org/2001/XMLSchema"
                  xmlns:f="http://example.com/fn">
                  <xsl:function name="f:divide" as="xs:decimal">
                    <xsl:param name="x" as="xs:integer"/>
                    <xsl:param name="y" as="xs:integer"/>
                        <xsl:sequence select="$x div $y"/>
                  </xsl:function>
                  <xsl:template name="imp-dup">
                    <xsl:for-each select="1 to 2">
                          <xsl:result-document href="imp-dup.out"><out/></xsl:result-document>
                    </xsl:for-each>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        Files.writeString(importedFile, importedXslt);

        String mainXslt = """
                <?xml version="1.0"?>
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="3.0"
                  xmlns:err="http://www.w3.org/2005/xqt-errors"
                  xmlns:f="http://example.com/fn" exclude-result-prefixes="err f">
                  <xsl:import href="sub/imported.xsl"/>
                  <xsl:template name="caught">
                    <xsl:try>
                      <xsl:value-of select="f:divide(10, 0)"/>
                      <xsl:catch errors="*">
                        <err:error code="{$err:code}" module="{$err:module}" line="{$err:line-number}" col="{$err:column-number}"/>
                      </xsl:catch>
                    </xsl:try>
                  </xsl:template>
                  <xsl:template name="uncaught-fn">
                    <xsl:value-of select="f:divide(10, 0)"/>
                  </xsl:template>
                  <xsl:template name="uncaught-rd">
                    <xsl:call-template name="imp-dup"/>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        Files.writeString(mainFile, mainXslt);

        String expectedImportedUri = mainFile.toUri().resolve("sub/imported.xsl").toString();
        Stylesheet stylesheet = new XsltLoader().load(new InputSource(mainFile.toUri().toString()));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));

        // 1. Caught FOAR0001 from imported function
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());
        Controller ctrlCaught = new Controller();
        ctrlCaught.run(() -> compiled.transform(ctrlCaught, store, null, "caught", serializer));
        String out = writer.toString();
        assertThat(out).contains("code=\"err:FOAR0001\"");
        assertThat(out).contains("module=\"" + expectedImportedUri + "\"");
        assertThat(out).contains("line=\"8\"");
        assertThat(out).contains("col=\"9\"");

        // 2. Uncaught FOAR0001 from imported function
        Controller ctrlUncaughtFn = new Controller();
        assertThatThrownBy(() -> ctrlUncaughtFn.run(() -> compiled.transform(ctrlUncaughtFn, store, null, "uncaught-fn", new XmlSerializer(new StringWriter()))))
                .isInstanceOf(XPathException.class)
                .satisfies(ex -> {
                    XPathException xe = (XPathException) ex;
                    assertThat(xe.errorCode()).isEqualTo("FOAR0001");
                    assertThat(xe.location().moduleUri()).isEqualTo(expectedImportedUri);
                    assertThat(xe.location().line()).isEqualTo(8);
                    assertThat(xe.location().column()).isEqualTo(9);
                });

        // 3. Uncaught XTDE1490 from imported template
        Controller ctrlUncaughtRd = new Controller();
        ctrlUncaughtRd.setResultDocumentHandler(new InMemoryResultDocumentHandler());
        assertThatThrownBy(() -> ctrlUncaughtRd.run(() -> compiled.transform(ctrlUncaughtRd, store, null, "uncaught-rd", new XmlSerializer(new StringWriter()))))
                .isInstanceOf(XPathException.class)
                .satisfies(ex -> {
                    XPathException xe = (XPathException) ex;
                    assertThat(xe.errorCode()).isEqualTo("XTDE1490");
                    assertThat(xe.location().moduleUri()).isEqualTo(expectedImportedUri);
                    assertThat(xe.location().line()).isEqualTo(12);
                    assertThat(xe.location().column()).isEqualTo(11);
                });
    }

    @Test
    void testIncludedModuleErrorReportsIncludedUriLineAndColumn(@TempDir Path tempDir) throws Exception {
        Path includedFile = tempDir.resolve("included.xsl");
        Path mainFile = tempDir.resolve("main-inc.xsl");

        String includedXslt = """
                <?xml version="1.0"?>
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="3.0"
                  xmlns:err="http://www.w3.org/2005/xqt-errors" exclude-result-prefixes="err">
                  <xsl:template name="inc-caught">
                    <xsl:try>
                      <xsl:for-each select="1 to 2">
                            <xsl:result-document href="inc-dup.out"><out/></xsl:result-document>
                      </xsl:for-each>
                      <xsl:catch errors="*">
                        <err:error code="{$err:code}" module="{$err:module}" line="{$err:line-number}" col="{$err:column-number}"/>
                      </xsl:catch>
                    </xsl:try>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        Files.writeString(includedFile, includedXslt);

        String mainXslt = """
                <?xml version="1.0"?>
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="3.0">
                  <xsl:include href="included.xsl"/>
                  <xsl:template name="main">
                    <xsl:call-template name="inc-caught"/>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        Files.writeString(mainFile, mainXslt);

        String expectedIncludedUri = mainFile.toUri().resolve("included.xsl").toString();
        Stylesheet stylesheet = new XsltLoader().load(new InputSource(mainFile.toUri().toString()));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());
        Controller ctrl = new Controller();
        ctrl.setResultDocumentHandler(new InMemoryResultDocumentHandler());
        ctrl.run(() -> compiled.transform(ctrl, store, null, "main", serializer));

        String out = writer.toString();
        assertThat(out).contains("code=\"err:XTDE1490\"");
        assertThat(out).contains("module=\"" + expectedIncludedUri + "\"");
        assertThat(out).contains("line=\"7\"");
        assertThat(out).contains("col=\"13\"");
    }

    @Test
    void testLineNumbersAbove65535ResolveExactLineAndColumnWithoutHappyPathOverhead() throws Exception {
        int paddingNewlines = 65_540;
        StringBuilder sb = new StringBuilder(paddingNewlines + 512);
        sb.append("<?xml version=\"1.0\"?>\n");
        sb.append("<xsl:stylesheet xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\" version=\"3.0\">\n");
        sb.append("  <xsl:template name=\"main\">\n");
        sb.append("    <xsl:for-each select=\"1 to 2\">\n");
        sb.append("\n".repeat(paddingNewlines));
        sb.append("        <xsl:result-document href=\"overflow.out\"><out/></xsl:result-document>\n");
        sb.append("    </xsl:for-each>\n");
        sb.append("  </xsl:template>\n");
        sb.append("</xsl:stylesheet>\n");
        int expectedLine = 5 + paddingNewlines;
        String moduleUri = "file:///tmp/overflow-lines.xsl";

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(sb.toString()), moduleUri);
        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] bytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.GeneratedStylesheet_OverflowTest");
        assertThat(ClassFile.of().verify(bytes)).isEmpty();

        ClassModel cm = ClassFile.of().parse(bytes);
        assertThat(cm.fields()).isEmpty();
        assertThat(cm.methods()).noneMatch(mm -> mm.methodName().equalsString("<clinit>"));
        assertThat(cm.methods()).anyMatch(mm -> mm.methodName().equalsString("__locationTable"));
        for (MethodModel mm : cm.methods()) {
            if (!mm.methodName().equalsString("__locationTable")) {
                mm.code().ifPresent(code -> {
                    for (var ce : code) {
                        assertThat(ce).isNotInstanceOf(FieldRefEntry.class);
                        if (ce instanceof InvokeInstruction inv) {
                            assertThat(inv.name().stringValue()).isNotEqualTo("setCurrentLocation");
                        }
                    }
                });
            }
        }

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        Controller ctrl = new Controller();
        ctrl.setResultDocumentHandler(new InMemoryResultDocumentHandler());
        assertThatThrownBy(() -> ctrl.run(() -> compiled.transform(ctrl, store, null, "main", new XmlSerializer(new StringWriter()))))
                .isInstanceOf(XPathException.class)
                .satisfies(ex -> {
                    XPathException xe = (XPathException) ex;
                    assertThat(xe.errorCode()).isEqualTo("XTDE1490");
                    assertThat(xe.location().moduleUri()).isEqualTo(moduleUri);
                    assertThat(xe.location().line()).isEqualTo(expectedLine);
                    assertThat(xe.location().column()).isEqualTo(9);
                });
    }

    @Test
    void testManyLocationsAndSameLineCollisionsProduceSortedExactLocationTable() throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\"?>\n");
        sb.append("<xsl:stylesheet xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\" version=\"3.0\">\n");
        sb.append("  <xsl:template name=\"main\">\n");
        // Emit >40 instructions including multiple instructions on the same line (triggering synthetic lines,
        // hash-table transition > 16, and large-array sorting > 32).
        for (int i = 0; i < 20; i++) {
            sb.append("    <a id=\"").append(i).append("\"><xsl:value-of select=\"'v").append(i).append("'\"/></a>\n");
        }
        sb.append("    <xsl:for-each select=\"1 to 2\">\n");
        sb.append("      <b/><xsl:result-document href=\"many-loc.out\"><out/></xsl:result-document>\n");
        sb.append("    </xsl:for-each>\n");
        sb.append("  </xsl:template>\n");
        sb.append("</xsl:stylesheet>\n");

        String moduleUri = "file:///tmp/many-locations.xsl";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(sb.toString()), moduleUri);
        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] bytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.GeneratedStylesheet_ManyLoc");
        assertThat(ClassFile.of().verify(bytes)).isEmpty();

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        Controller ctrl = new Controller();
        ctrl.setResultDocumentHandler(new InMemoryResultDocumentHandler());
        assertThatThrownBy(() -> ctrl.run(() -> compiled.transform(ctrl, store, null, "main", new XmlSerializer(new StringWriter()))))
                .isInstanceOf(XPathException.class)
                .satisfies(ex -> {
                    XPathException xe = (XPathException) ex;
                    assertThat(xe.errorCode()).isEqualTo("XTDE1490");
                    assertThat(xe.location().moduleUri()).isEqualTo(moduleUri);
                    assertThat(xe.location().line()).isEqualTo(25);
                    assertThat(xe.location().column()).isEqualTo(11);
                });
    }

    @Test
    void testCodegenPoolCacheIsStrictlyPerClassWhenConstantPoolReused() throws Exception {
        String xslt = """
                <?xml version="1.0"?>
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="3.0">
                  <xsl:template match="item">
                    <div class="card"><xsl:value-of select="title"/></div>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt), "file:///tmp/pool-iso.xsl");
        BytecodeCompiler compiler = new BytecodeCompiler();
        StylesheetConstantPool sharedPool = new StylesheetConstantPool();
        byte[] class1 = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.GeneratedStylesheet_PoolIso1", sharedPool);
        byte[] class2 = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.GeneratedStylesheet_PoolIso2", sharedPool);
        assertThat(ClassFile.of().verify(class1)).isEmpty();
        assertThat(ClassFile.of().verify(class2)).isEmpty();
        assertThat(sharedPool.poolCache()).isNull();
    }
}
