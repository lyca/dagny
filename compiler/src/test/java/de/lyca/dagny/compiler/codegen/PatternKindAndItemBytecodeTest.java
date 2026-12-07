// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeModel;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PatternKindAndItemBytecodeTest {

    private static final Map<String, String> NS = Map.of(
            "ns", "urn:test:ns",
            "xs", "http://www.w3.org/2001/XMLSchema",
            "map", "http://www.w3.org/2005/xpath-functions/map",
            "array", "http://www.w3.org/2005/xpath-functions/array"
    );

    private static XPathNode parse(String pattern) {
        return XPathParser.parse(pattern, null, NS);
    }

    private static void assertNoMatchesPatternCalls(byte[] bytes) {
        ClassModel model = ClassFile.of().parse(bytes);
        for (MethodModel method : model.methods()) {
            String name = method.methodName().stringValue();
            if (name.startsWith("applyTemplates_")) {
                method.findAttribute(Attributes.code()).ifPresent((CodeModel code) -> {
                    for (var element : code) {
                        if (element instanceof InvokeInstruction inv
                                && "matchesPattern".equals(inv.name().stringValue())) {
                            throw new AssertionError("Unexpected fallback call to matchesPattern in " + name);
                        }
                    }
                });
            }
        }
    }

    @Test
    void testPrefixedDefaultNsDocumentAndTypedKindTestPatterns() throws Exception {
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("element(ns:foo)"), NodeKind.ELEMENT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("attribute(ns:bar)"), NodeKind.ATTRIBUTE)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse("document-node(element(ns:root))"), false)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse("element(ns:foo, xs:untyped)"), false)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse("element(ns:foo, xs:integer)"), false)).isTrue();

        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:ns="urn:test:ns"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    exclude-result-prefixes="ns xs">
                    <xsl:template match="document-node(element(ns:root))">
                        <doc-ns><xsl:apply-templates select="*/* | */@*"/></doc-ns>
                    </xsl:template>
                    <xsl:template match="element(ns:foo, xs:untyped)" priority="2">
                        <foo-untyped><xsl:apply-templates select="@*"/></foo-untyped>
                    </xsl:template>
                    <xsl:template match="element(ns:foo, xs:integer)" priority="3">
                        <foo-int/>
                    </xsl:template>
                    <xsl:template match="element(ns:foo)" priority="1">
                        <foo-fallback/>
                    </xsl:template>
                    <xsl:template match="element(defEl)" xpath-default-namespace="urn:test:def" priority="2">
                        <def-hit/>
                    </xsl:template>
                    <xsl:template match="element(bareEl)" priority="2">
                        <bare-hit/>
                    </xsl:template>
                    <xsl:template match="attribute(ns:bar)">
                        <bar-attr><xsl:value-of select="."/></bar-attr>
                    </xsl:template>
                    <xsl:template match="*" priority="-1">
                        <other name="{local-name()}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] bytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.TestKindPatterns");
        assertNoMatchesPatternCalls(bytes);

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        String xml = """
                <ns:root xmlns:ns="urn:test:ns">
                    <ns:foo ns:bar="val"/>
                    <defEl xmlns="urn:test:def"/>
                    <defEl/>
                    <bareEl xmlns="urn:test:def"/>
                    <bareEl/>
                </ns:root>
                """;
        StringWriter writer = new StringWriter();
        compiled.transform(new XmlTreeLoader().load(new StringReader(xml)), new XmlSerializer(writer));
        assertThat(writer.toString()).endsWith(
                "<doc-ns>"
                + "<foo-untyped><bar-attr>val</bar-attr></foo-untyped>"
                + "<def-hit></def-hit>"
                + "<other name=\"defEl\"></other>"
                + "<other name=\"bareEl\"></other>"
                + "<bare-hit></bare-hit>"
                + "</doc-ns>");
    }

    @Test
    void testSiblingAxisPredicatesAndDirectSiblingPatternAstSupport() throws Exception {
        XPathNode follAst = parse("a/following-sibling::b");
        XPathNode precAst = parse("c/preceding-sibling::d");
        XPathNode keyedFollAst = parse("key('k', 'v')/following-sibling::b");
        XPathNode keyedPrecAst = parse("key('k', 'v')/preceding-sibling::d");

        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(follAst, true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(precAst, true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(keyedFollAst, true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(keyedPrecAst, true)).isTrue();

        ClassDesc cdNodeStore = ClassDesc.of("de.lyca.dagny.runtime.nodestore.NodeStore");
        MethodTypeDesc mtd = MethodTypeDesc.of(ConstantDescs.CD_boolean,
                ClassDesc.of("de.lyca.dagny.runtime.transform.Controller"), cdNodeStore, ConstantDescs.CD_int);
        StylesheetConstantPool pool = new StylesheetConstantPool();
        byte[] emitted = ClassFile.of().build(ClassDesc.of("de.lyca.dagny.runtime.transform.TestDirectSiblingEmit"), clb ->
                clb.withMethod("matchSibling", mtd, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, mb -> mb.withCode(cob -> {
                    Label fail = cob.newLabel();
                    assertThat(PatternBytecodeCompiler.tryEmitDirectPatternMatch(
                            cob, follAst, NodeKind.ELEMENT, false, fail, cdNodeStore, pool)).isTrue();
                    assertThat(PatternBytecodeCompiler.tryEmitDirectPatternMatch(
                            cob, precAst, NodeKind.ELEMENT, false, fail, cdNodeStore, pool)).isTrue();
                    assertThat(PatternBytecodeCompiler.tryEmitDirectPatternMatch(
                            cob, keyedFollAst, NodeKind.ELEMENT, false, fail, cdNodeStore, pool)).isTrue();
                    assertThat(PatternBytecodeCompiler.tryEmitDirectPatternMatch(
                            cob, keyedPrecAst, NodeKind.ELEMENT, false, fail, cdNodeStore, pool)).isTrue();
                    cob.iconst_1();
                    cob.ireturn();
                    cob.labelBinding(fail);
                    cob.iconst_0();
                    cob.ireturn();
                })));
        assertThat(ClassFile.of().parse(emitted).methods()).isNotEmpty();

        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:ns="urn:test:ns"
                    exclude-result-prefixes="ns">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/*"/></out>
                    </xsl:template>
                    <xsl:template match="item[preceding-sibling::ns:header]" priority="2">
                        <after-hdr><xsl:value-of select="."/></after-hdr>
                    </xsl:template>
                    <xsl:template match="para[following-sibling::*[1][self::note]]" priority="2">
                        <before-note><xsl:value-of select="."/></before-note>
                    </xsl:template>
                    <xsl:template match="ns:header | note | item | para" priority="-1">
                        <plain><xsl:value-of select="local-name()"/></plain>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] bytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.TestSiblingPreds");
        assertNoMatchesPatternCalls(bytes);

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        String xml = "<root xmlns:ns='urn:test:ns'><item>0</item><ns:header/><item>1</item><para>P1</para><note/><para>P2</para></root>";
        StringWriter writer = new StringWriter();
        compiled.transform(new XmlTreeLoader().load(new StringReader(xml)), new XmlSerializer(writer));
        assertThat(writer.toString()).endsWith(
                "<out><plain>item</plain><plain>header</plain><after-hdr>1</after-hdr><before-note>P1</before-note><plain>note</plain><plain>para</plain></out>");
    }

    @Test
    void testMapArrayLookupAndSingletonPositionalDotPatternsCompileDirectly() throws Exception {
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse(".[?k = 1]"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse(".[?active]"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse(".[?*]"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse(".[?1 = 'a']"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse(".[map:contains(., 'tag')]"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse(".[array:size(.) = 2]"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse(".[.('k') = 'v']"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse(".[1]"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse(".[position() = 1]"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse(".[last()]"), true)).isTrue();

        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:map="http://www.w3.org/2005/xpath-functions/map"
                    xmlns:array="http://www.w3.org/2005/xpath-functions/array"
                    exclude-result-prefixes="map array">
                    <xsl:template match="/">
                        <out>
                            <m><xsl:apply-templates select="(map {'k': 1, 'v': 'one'}, map {'active': true()}, map {'tag': 't'}, map {'k': 'v'}, ['a', 'b'], ['x', 'y', 'z'], root/el)" mode="m1"/></m>
                            <pos><xsl:apply-templates select="(root/el, 'atom')" mode="m2"/></pos>
                        </out>
                    </xsl:template>
                    <xsl:template match=".[?k = 1]" mode="m1" priority="4">[K1:<xsl:value-of select="?v"/>]</xsl:template>
                    <xsl:template match=".[?active]" mode="m1" priority="3">[ACT]</xsl:template>
                    <xsl:template match=".[map:contains(., 'tag')]" mode="m1" priority="2">[TAG:<xsl:value-of select="?tag"/>]</xsl:template>
                    <xsl:template match=".[.('k') = 'v']" mode="m1" priority="2">[DYN]</xsl:template>
                    <xsl:template match=".[?1 = 'a']" mode="m1" priority="3">[ARR-A]</xsl:template>
                    <xsl:template match=".[array:size(.) = 3]" mode="m1" priority="2">[ARR-3]</xsl:template>
                    <xsl:template match="el" mode="m1" priority="1">[EL:<xsl:value-of select="."/>]</xsl:template>
                    <xsl:template match=".[last()]" mode="m2" priority="1">[LAST:<xsl:value-of select="."/>]</xsl:template>
                    <xsl:template match=".[position() = 1]" mode="m2" priority="2">[POS1:<xsl:value-of select="."/>]</xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] bytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.TestNonNodePatterns");
        assertNoMatchesPatternCalls(bytes);

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        StringWriter writer = new StringWriter();
        compiled.transform(new XmlTreeLoader().load(new StringReader("<root><el>E</el></root>")), new XmlSerializer(writer));
        assertThat(writer.toString()).endsWith(
                "<out>"
                + "<m>[K1:one][ACT][TAG:t][DYN][ARR-A][ARR-3][EL:E]</m>"
                + "<pos>[POS1:E][POS1:atom]</pos>"
                + "</out>");
    }
}
