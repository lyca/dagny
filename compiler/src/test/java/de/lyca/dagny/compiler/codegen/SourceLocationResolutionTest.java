// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltException;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.LineNumberInfo;
import java.lang.classfile.instruction.InvokeInstruction;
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
                .isInstanceOf(XsltException.class)
                .satisfies(ex -> {
                    XsltException xe = (XsltException) ex;
                    assertThat(xe.errorCode()).isEqualTo("XTDE1490");
                    assertThat(xe.location()).isNotNull();
                    assertThat(xe.location().moduleUri()).isEqualTo("file:///tmp/unhandled-err.xsl");
                    assertThat(xe.location().line()).isEqualTo(5);
                });
    }
}
