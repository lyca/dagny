package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PatternBytecodeCompilerTest {

    private static final Map<String, String> NS = Map.of("ns", "urn:test:ns");

    private static XPathNode parse(String pattern) {
        return XPathParser.parse(pattern, null, NS);
    }

    @Test
    void testIsGuaranteedByFingerprintBucketPositiveAndNegative() {
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("book"), NodeKind.ELEMENT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("ns:item"), NodeKind.ELEMENT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("self::book"), NodeKind.ELEMENT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("element(book)"), NodeKind.ELEMENT)).isTrue();

        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("@id"), NodeKind.ATTRIBUTE)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("@ns:href"), NodeKind.ATTRIBUTE)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("attribute(id)"), NodeKind.ATTRIBUTE)).isTrue();

        // Cross-kind must be false
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("book"), NodeKind.ATTRIBUTE)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("@id"), NodeKind.ELEMENT)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("book"), NodeKind.TEXT)).isFalse();

        // Multi-step, absolute, predicates, wildcards, schema/type tests must be false
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("catalog/book"), NodeKind.ELEMENT)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("/book"), NodeKind.ELEMENT)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("book[1]"), NodeKind.ELEMENT)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("book[@id]"), NodeKind.ELEMENT)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("*"), NodeKind.ELEMENT)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("ns:*"), NodeKind.ELEMENT)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("element(book, xs:string)"), NodeKind.ELEMENT)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(parse("schema-element(book)"), NodeKind.ELEMENT)).isFalse();
    }

    @Test
    void testIsGuaranteedByNodeKindPositiveAndNegative() {
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("text()"), NodeKind.TEXT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("comment()"), NodeKind.COMMENT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("/"), NodeKind.DOCUMENT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("document-node()"), NodeKind.DOCUMENT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("*"), NodeKind.ELEMENT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("element()"), NodeKind.ELEMENT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("element(*)"), NodeKind.ELEMENT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("@*"), NodeKind.ATTRIBUTE)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("attribute()"), NodeKind.ATTRIBUTE)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("node()"), NodeKind.TEXT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("node()"), NodeKind.COMMENT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("node()"), NodeKind.ELEMENT)).isTrue();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("processing-instruction()"), NodeKind.PROCESSING_INSTRUCTION)).isTrue();

        // node() does NOT match attributes!
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("node()"), NodeKind.ATTRIBUTE)).isFalse();
        // Specific document element test or PI target or ns:* or predicates must be false
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("document-node(element(root))"), NodeKind.DOCUMENT)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("processing-instruction(target)"), NodeKind.PROCESSING_INSTRUCTION)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("ns:*"), NodeKind.ELEMENT)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("*:foo"), NodeKind.ELEMENT)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("text()[1]"), NodeKind.TEXT)).isFalse();
        assertThat(PatternBytecodeCompiler.isGuaranteedByNodeKind(parse("*/@*"), NodeKind.ATTRIBUTE)).isFalse();
    }

    @Test
    void testDispatchMethodsSkipMatchesPatternForGuaranteedRules() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:ns="urn:test:ns"
                    exclude-result-prefixes="ns">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="*"/></out>
                    </xsl:template>
                    <xsl:template match="book">
                        <b id="{@id}"><xsl:apply-templates select="@* | node()"/></b>
                    </xsl:template>
                    <xsl:template match="ns:item">
                        <i/>
                    </xsl:template>
                    <xsl:template match="@id">
                        <attr><xsl:value-of select="."/></attr>
                    </xsl:template>
                    <xsl:template match="text()">
                        <txt><xsl:value-of select="."/></txt>
                    </xsl:template>
                    <xsl:template match="comment()">
                        <cmt/>
                    </xsl:template>
                    <xsl:template match="*">
                        <any><xsl:apply-templates/></any>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] bytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.TestZeroCallDispatch");
        ClassModel model = ClassFile.of().parse(bytes);

        int dispatchMethodsChecked = 0;
        for (MethodModel method : model.methods()) {
            String name = method.methodName().stringValue();
            if (name.startsWith("applyTemplates_")) {
                dispatchMethodsChecked++;
                method.findAttribute(java.lang.classfile.Attributes.code()).ifPresent((CodeModel code) -> {
                    for (var element : code) {
                        if (element instanceof InvokeInstruction inv
                                && "matchesPattern".equals(inv.name().stringValue())) {
                            throw new AssertionError("Unexpected call to matchesPattern in guaranteed dispatch method " + name);
                        }
                    }
                });
            }
        }
        assertThat(dispatchMethodsChecked).isGreaterThanOrEqualTo(8);

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        String xml = "<book xmlns:ns='urn:test:ns' id='42'>Hello<!-- note --><ns:item/><other/></book>";
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        compiled.transform(store, new XmlSerializer(writer));
        assertThat(writer.toString()).endsWith("<out><b id=\"42\"><attr>42</attr><txt>Hello</txt><cmt></cmt><i></i><any></any></b></out>");
    }

    @Test
    void testGuaranteedDispatchPreservesConflictDetectionAndNodeExclusionOnAttributes() throws Exception {
        String conflictXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>
                    <xsl:template match="book" priority="1"><first/></xsl:template>
                    <xsl:template match="*" priority="1"><second/></xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet conflictSheet = new XsltLoader().load(new StringReader(conflictXslt));
        CompiledStylesheet conflictCompiled = new BytecodeCompiler().compile(conflictSheet);
        FlatNodeStore bookStore = new XmlTreeLoader().load(new StringReader("<book/>"));
        assertThatThrownBy(() -> conflictCompiled.transform(bookStore, new XmlSerializer(new StringWriter())))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0540");

        String nodeXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="doc/@a | doc/child"/></out>
                    </xsl:template>
                    <xsl:template match="node()">
                        <n><xsl:value-of select="local-name()"/></n>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet nodeSheet = new XsltLoader().load(new StringReader(nodeXslt));
        CompiledStylesheet nodeCompiled = new BytecodeCompiler().compile(nodeSheet);
        FlatNodeStore attrStore = new XmlTreeLoader().load(new StringReader("<doc a='1'><child/></doc>"));
        StringWriter writer = new StringWriter();
        nodeCompiled.transform(attrStore, new XmlSerializer(writer));
        // attribute @a falls back to built-in text rule ("1"), only <child> matches node()
        assertThat(writer.toString()).endsWith("<out>1<n>child</n></out>");
    }

    @Test
    void testMultiStepParentAndAncestorPatternsCompileWithoutMatchesPattern() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:ns="urn:test:ns"
                    exclude-result-prefixes="ns">
                    <xsl:template match="/book">
                        <root><xsl:apply-templates/></root>
                    </xsl:template>
                    <xsl:template match="a/b">
                        <ab><xsl:apply-templates/></ab>
                    </xsl:template>
                    <xsl:template match="/a/b">
                        <doc-ab><xsl:apply-templates/></doc-ab>
                    </xsl:template>
                    <xsl:template match="a/b/c">
                        <abc/>
                    </xsl:template>
                    <xsl:template match="a//b//c">
                        <a-b-c><xsl:apply-templates/></a-b-c>
                    </xsl:template>
                    <xsl:template match="x/y//b">
                        <xy-b><xsl:apply-templates/></xy-b>
                    </xsl:template>
                    <xsl:template match="//b" priority="-1">
                        <any-b><xsl:apply-templates/></any-b>
                    </xsl:template>
                    <xsl:template match="ns:a/@ns:id">
                        <nsid><xsl:value-of select="."/></nsid>
                    </xsl:template>
                    <xsl:template match="a/text()">
                        <atxt><xsl:value-of select="."/></atxt>
                    </xsl:template>
                    <xsl:template match="*/*" priority="-2">
                        <star2><xsl:apply-templates/></star2>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] bytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.TestMultiStepDispatch");
        ClassModel model = ClassFile.of().parse(bytes);

        for (MethodModel method : model.methods()) {
            String name = method.methodName().stringValue();
            if (name.startsWith("applyTemplates_")) {
                method.findAttribute(java.lang.classfile.Attributes.code()).ifPresent((CodeModel code) -> {
                    for (var element : code) {
                        if (element instanceof InvokeInstruction inv
                                && "matchesPattern".equals(inv.name().stringValue())) {
                            throw new AssertionError("Unexpected call to matchesPattern in direct-compiled method " + name);
                        }
                    }
                });
            }
        }

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        String xml = "<book xmlns:ns='urn:test:ns'><a>hi<b><x><b><c/></b></x></b></a><ns:a ns:id='9'/></book>";
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        compiled.transform(store, new XmlSerializer(writer));
        // Under <book>: <a> hits */*, "hi" hits a/text(), first <b> hits a/b, <x> hits */*, second <b> hits //b, <c/> hits a//b//c, <ns:a> hits */*
        assertThat(writer.toString()).endsWith("<root><star2><atxt>hi</atxt><ab><star2><any-b><a-b-c></a-b-c></any-b></star2></ab></star2><star2></star2></root>");

        // Verify attribute ns:a/@ns:id when attributes are applied
        String attrXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:ns="urn:test:ns" exclude-result-prefixes="ns">
                    <xsl:template match="/"><out><xsl:apply-templates select="//@*"/></out></xsl:template>
                    <xsl:template match="ns:a/@ns:id"><hit><xsl:value-of select="."/></hit></xsl:template>
                </xsl:stylesheet>
                """;
        CompiledStylesheet attrCompiled = compiler.compile(new XsltLoader().load(new StringReader(attrXslt)));
        StringWriter attrOut = new StringWriter();
        attrCompiled.transform(new XmlTreeLoader().load(new StringReader("<root xmlns:ns='urn:test:ns'><ns:a ns:id='v1'/><other ns:id='v2'/></root>")), new XmlSerializer(attrOut));
        assertThat(attrOut.toString()).endsWith("<out><hit>v1</hit>v2</out>");
    }

    @Test
    void testDetachedFragmentAndBacktrackingAndStreamableMode() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/a"><doc-a><xsl:apply-templates/></doc-a></xsl:template>
                    <xsl:template match="//b" priority="2"><doc-b/></xsl:template>
                    <xsl:template match="a/b" priority="1"><parent-ab/></xsl:template>
                    <xsl:template match="a//b/c" priority="3"><backtrack-abc/></xsl:template>
                    <xsl:template match="/test">
                        <xsl:variable name="frag" as="element(a)">
                            <a><b><x><b><c/></b></x></b></a>
                        </xsl:variable>
                        <out>
                            <d1><xsl:apply-templates select="$frag/b"/></d1>
                            <d2><xsl:apply-templates select="$frag//c"/></d2>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        CompiledStylesheet compiled = new BytecodeCompiler().compile(new XsltLoader().load(new StringReader(xslt)));

        // Detached fragment (no DOCUMENT root): /a and //b MUST NOT match, only a/b and a//b/c match
        StringWriter w1 = new StringWriter();
        compiled.transform(new XmlTreeLoader().load(new StringReader("<test/>")), new XmlSerializer(w1));
        assertThat(w1.toString()).endsWith("<out><d1><parent-ab></parent-ab></d1><d2><backtrack-abc></backtrack-abc></d2></out>");

        // Document-rooted tree: //b (priority 2) MUST match
        FlatNodeStore docStore = new XmlTreeLoader().load(new StringReader("<a><b/></a>"));
        StringWriter w3 = new StringWriter();
        compiled.transform(docStore, new XmlSerializer(w3));
        assertThat(w3.toString()).endsWith("<doc-a><doc-b></doc-b></doc-a>");
    }

    @Test
    void testStreamableModeFallsBackSafelyWithoutNpe(@TempDir Path tempDir) throws Exception {
        Path data = tempDir.resolve("data.xml");
        Files.writeString(data, "<root><a><b/></a></root>");
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode streamable="yes"/>
                    <xsl:template match="/">
                        <xsl:source-document streamable="yes" href="%s">
                            <out><xsl:apply-templates select="root/a/b"/></out>
                        </xsl:source-document>
                    </xsl:template>
                    <xsl:template match="a/b"><matched/></xsl:template>
                </xsl:stylesheet>
                """.formatted(data.toUri().toString());
        CompiledStylesheet compiled = new BytecodeCompiler().compile(new XsltLoader().load(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        compiled.transform(new XmlTreeLoader().load(new StringReader("<dummy/>")), new XmlSerializer(out));
        assertThat(out.toString()).endsWith("<out><matched></matched></out>");
    }
}
