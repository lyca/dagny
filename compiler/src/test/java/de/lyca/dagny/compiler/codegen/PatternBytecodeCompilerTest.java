// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xpath.analyzer.StaticNameResolver;
import de.lyca.dagny.compiler.xpath.analyzer.StaticVariableScope;
import de.lyca.dagny.runtime.transform.StaticContext;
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

    @Test
    void testBooleanAndPositionalPatternPredicatesCompileDirectly() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    xmlns:ns="urn:test:ns"
                    exclude-result-prefixes="xs ns">
                    <xsl:template match="/"><out><xsl:apply-templates select="root/*/* | root/txt/text() | root/a//b | root/tail"/></out></xsl:template>
                    <xsl:template match="item[@type = 'a']"><type-a><xsl:value-of select="@id"/></type-a></xsl:template>
                    <xsl:template match="item[@id]" priority="-0.1"><has-id><xsl:value-of select="@id"/></has-id></xsl:template>
                    <xsl:template match="item[not(@hidden)]" priority="-0.2"><visible/></xsl:template>
                    <xsl:template match="item[contains(@cls, 'hot')]" priority="1"><hot/></xsl:template>
                    <xsl:template match="item[xs:integer(@num) gt 5]" priority="2"><gt5/></xsl:template>
                    <xsl:template match="section[@lang = 'en']/para[@active = 'yes']" priority="2"><en-active/></xsl:template>
                    <xsl:template match="a[@k = '1']//b[@m = '2']" priority="2"><anc-pred/></xsl:template>
                    <xsl:template match="para[1]"><first-para/></xsl:template>
                    <xsl:template match="para[last()]" priority="1"><last-para/></xsl:template>
                    <xsl:template match="section/para[2]" priority="2"><sec-para2/></xsl:template>
                    <xsl:template match="ns:row[1][@flag = 'y']" priority="1"><ns-row-1-y/></xsl:template>
                    <xsl:template match="text()[1]"><t1><xsl:value-of select="."/></t1></xsl:template>
                    <xsl:template match="*[last()]" priority="-2"><last-star/></xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] bytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.TestPredicatePatterns");
        ClassModel model = ClassFile.of().parse(bytes);

        for (MethodModel method : model.methods()) {
            String name = method.methodName().stringValue();
            if (name.startsWith("applyTemplates_")) {
                method.findAttribute(java.lang.classfile.Attributes.code()).ifPresent((CodeModel code) -> {
                    for (var element : code) {
                        if (element instanceof InvokeInstruction inv
                                && "matchesPattern".equals(inv.name().stringValue())) {
                            throw new AssertionError("Unexpected call to matchesPattern in predicate-compiled method " + name);
                        }
                    }
                });
            }
        }

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        String xml = "<root xmlns:ns='urn:test:ns'>"
                + "<group>"
                + "<item type='a' id='1'/>"
                + "<item id='2'/>"
                + "<item hidden='yes'/>"
                + "<item plain='1'/>"
                + "<item cls='super-hot'/>"
                + "<item num='10'/>"
                + "<item num='abc' hidden='yes'/>"
                + "<para/><other/><para/>"
                + "</group>"
                + "<section lang='en'>"
                + "<para/><para active='yes'/><para/>"
                + "</section>"
                + "<rows><ns:row flag='y'/><ns:row flag='y'/></rows>"
                + "<a k='1'><x><b m='2'/></x></a>"
                + "<txt>first</txt>"
                + "<tail>t1</tail>"
                + "</root>";
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        compiled.transform(store, new XmlSerializer(writer));
        String out = writer.toString();
        assertThat(out).contains("<type-a>1</type-a>");
        assertThat(out).contains("<has-id>2</has-id>");
        assertThat(out).contains("<visible></visible>");
        assertThat(out).contains("<hot></hot>");
        assertThat(out).contains("<gt5></gt5>"); // num='abc' must NOT throw FORG0001!
        assertThat(out).contains("<first-para></first-para><last-para></last-para>");
        assertThat(out).contains("<sec-para2></sec-para2>");
        assertThat(out).contains("<ns-row-1-y></ns-row-1-y><last-star></last-star>");
        assertThat(out).contains("<anc-pred></anc-pred>");
        assertThat(out).contains("<t1>first</t1>");
    }

    @Test
    void testPredicateFallbackPreservesPositionalAndDetachedSemantics() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="detached" as="element(p)">
                            <p>solo</p>
                        </xsl:variable>
                        <out>
                            <a><xsl:apply-templates select="root/item"/></a>
                            <b><xsl:apply-templates select="$detached"/></b>
                            <c><xsl:apply-templates select="root/box"/></c>
                        </out>
                    </xsl:template>
                    <!-- Boolean predicate BEFORE [1]: must fall back and pick first matching @flag='y' -->
                    <xsl:template match="item[@flag = 'y'][1]" priority="2">[Y1:<xsl:value-of select="@n"/>]</xsl:template>
                    <xsl:template match="item">[I:<xsl:value-of select="@n"/>]</xsl:template>
                    <!-- Detached parentless node: [1] and [last()] must match -->
                    <xsl:template match="p[last()]" priority="1">[P:<xsl:value-of select="."/>]</xsl:template>
                    <!-- Non-constant numeric predicate (count(*) + 1): must act as position, not boolean -->
                    <xsl:template match="box[count(*) + 1]">[B:<xsl:value-of select="@n"/>]</xsl:template>
                </xsl:stylesheet>
                """;
        CompiledStylesheet compiled = new BytecodeCompiler().compile(new XsltLoader().load(new StringReader(xslt)));
        String xml = """
                <root>
                    <item n='1'/>
                    <item n='2' flag='y'/>
                    <item n='3' flag='y'/>
                    <box n='1'><c/></box>
                    <box n='2'><c/></box>
                </root>
                """;
        StringWriter writer = new StringWriter();
        compiled.transform(new XmlTreeLoader().load(new StringReader(xml)), new XmlSerializer(writer));
        // box[1] has count(*)+1 == 2 != pos 1 -> no match -> text content ""
        // box[2] has count(*)+1 == 2 == pos 2 -> [B:2]
        assertThat(writer.toString()).endsWith("<out><a>[I:1][Y1:2][I:3]</a><b>[P:solo]</b><c>[B:2]</c></out>");
    }

    @Test
    void testManyEqualPriorityPredicateRulesRespectMethodLimitAndCompileDirectly() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>
                    <xsl:template match="/"><out><xsl:apply-templates select="root/*"/></out></xsl:template>
                """);
        for (int i = 0; i < 45; i++) {
            xslt.append("    <xsl:template match=\"*[contains(@cls, ' c_").append(i).append(" ')]\">[W:").append(i).append("]</xsl:template>\n");
        }
        for (int i = 0; i < 40; i++) {
            xslt.append("    <xsl:template match=\"e[@k = 'v_").append(i).append("']\">[E:").append(i).append("]</xsl:template>\n");
        }
        xslt.append("</xsl:stylesheet>");

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt.toString()));
        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] bytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.TestManyPredicateRules");
        ClassModel model = ClassFile.of().parse(bytes);

        for (MethodModel method : model.methods()) {
            String name = method.methodName().stringValue();
            if (name.startsWith("applyTemplates_")) {
                method.findAttribute(java.lang.classfile.Attributes.code()).ifPresent((CodeModel code) -> {
                    if (code instanceof java.lang.classfile.attribute.CodeAttribute ca) {
                        assertThat(ca.codeLength()).isLessThan(32_768);
                    }
                    for (var element : code) {
                        if (element instanceof InvokeInstruction inv
                                && "matchesPattern".equals(inv.name().stringValue())) {
                            throw new AssertionError("Unexpected call to matchesPattern in batched dispatch method " + name);
                        }
                    }
                });
            }
        }

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        String xml = "<root><x cls=' c_42 '/><e k='v_37'/></root>";
        StringWriter writer = new StringWriter();
        compiled.transform(new XmlTreeLoader().load(new StringReader(xml)), new XmlSerializer(writer));
        assertThat(writer.toString()).endsWith("<out>[W:42][E:37]</out>");

        FlatNodeStore conflictXml = new XmlTreeLoader().load(new StringReader("<root><e k='v_5' cls=' c_3 '/></root>"));
        assertThatThrownBy(() -> compiled.transform(conflictXml, new XmlSerializer(new StringWriter())))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0540");
    }

    @Test
    void testCompositeUnionIntersectExceptDotAndFilterPatternsCompileDirectly() throws Exception {
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse("a | b"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse("a/b | c/d"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse("* except (a | b)"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse("* intersect *[@flag]"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse("//div[@id='a']//* intersect //div[@id='b']//*"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse("div[@id='a']//* intersect div[@id='b']//*"), true)).isFalse();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse(".[@active = 'true']"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse("(a | b)[@flag = 'y']"), true)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(parse("(a | b)[1]"), true)).isFalse();

        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    exclude-result-prefixes="xs">
                    <xsl:template match="/">
                        <out>
                            <a><xsl:apply-templates select="root/g1/*"/></a>
                            <b><xsl:apply-templates select="root/g2/*" mode="m2"/></b>
                            <c><xsl:apply-templates select="root/g3/*, 42, 'hi'" mode="m3"/></c>
                            <d><xsl:apply-templates select="root/g4/*" mode="m4"/></d>
                        </out>
                    </xsl:template>
                    <!-- Unions & path unions inside parenthesized filter and except -->
                    <xsl:template match="p/a | q/b">[PQ:<xsl:value-of select="local-name()"/>]</xsl:template>
                    <xsl:template match="a | b" priority="-1">[AB:<xsl:value-of select="local-name()"/>]</xsl:template>
                    <xsl:template match="(x | y)[@flag = 'y']" priority="1">[XY-Y:<xsl:value-of select="local-name()"/>]</xsl:template>
                    <!-- Except & intersect -->
                    <xsl:template match="* except (header | footer)" mode="m2">[KEEP:<xsl:value-of select="local-name()"/>]</xsl:template>
                    <xsl:template match="header | footer" mode="m2" priority="-1">[DROP:<xsl:value-of select="local-name()"/>]</xsl:template>
                    <xsl:template match="* intersect *[@flag]" priority="2" mode="m2">[BOTH:<xsl:value-of select="local-name()"/>]</xsl:template>
                    <!-- Dot patterns on nodes and atomic items -->
                    <xsl:template match=".[@active = 'true']" mode="m3">[DOT-ACT:<xsl:value-of select="local-name()"/>]</xsl:template>
                    <xsl:template match=".[. instance of xs:integer]" mode="m3" priority="1">[INT:<xsl:value-of select="."/>]</xsl:template>
                    <xsl:template match="." mode="m3" priority="-2">[DOT:<xsl:value-of select="."/>]</xsl:template>
                    <!-- Parenthesized union with attributes -->
                    <xsl:template match="(a | b)[@flag]" mode="m4">[F:<xsl:value-of select="local-name()"/>]</xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] bytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.TestCompositePatterns");
        ClassModel model = ClassFile.of().parse(bytes);

        for (MethodModel method : model.methods()) {
            String name = method.methodName().stringValue();
            if (name.startsWith("applyTemplates_")) {
                method.findAttribute(java.lang.classfile.Attributes.code()).ifPresent((CodeModel code) -> {
                    for (var element : code) {
                        if (element instanceof InvokeInstruction inv
                                && "matchesPattern".equals(inv.name().stringValue())) {
                            throw new AssertionError("Unexpected call to matchesPattern in composite-compiled method " + name);
                        }
                    }
                });
            }
        }

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        String xml = """
                <root>
                    <g1><a/><b/><p><a/></p><q><b/></q><x flag='y'/><y flag='n'/></g1>
                    <g2><header/><body/><flaggy flag='1'/><footer flag='1'/></g2>
                    <g3><item active='true'>A</item><item>B</item></g3>
                    <g4><a flag='1'/><b/><c flag='1'/></g4>
                </root>
                """;
        StringWriter writer = new StringWriter();
        compiled.transform(new XmlTreeLoader().load(new StringReader(xml)), new XmlSerializer(writer));
        assertThat(writer.toString()).endsWith(
                "<out>"
                + "<a>[AB:a][AB:b][PQ:a][PQ:b][XY-Y:x]</a>"
                + "<b>[DROP:header][KEEP:body][BOTH:flaggy][BOTH:footer]</b>"
                + "<c>[DOT-ACT:item][DOT:B][INT:42][DOT:hi]</c>"
                + "<d>[F:a]</d>"
                + "</out>");
    }

    @Test
    void testPositionalUnionPatternFallsBackSafely() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><out><xsl:apply-templates select="root/*"/></out></xsl:template>
                    <xsl:template match="(a | b)[1]" priority="2">[FIRST:<xsl:value-of select="local-name()"/>:<xsl:value-of select="@n"/>]</xsl:template>
                    <xsl:template match="a | b">[OTHER:<xsl:value-of select="local-name()"/>:<xsl:value-of select="@n"/>]</xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        byte[] bytes = new BytecodeCompiler().generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.TestPosUnionFallback");
        ClassModel model = ClassFile.of().parse(bytes);
        boolean sawFallback = false;
        for (MethodModel method : model.methods()) {
            if (method.methodName().stringValue().startsWith("applyTemplates_")) {
                var codeOpt = method.findAttribute(java.lang.classfile.Attributes.code());
                if (codeOpt.isPresent()) {
                    for (var element : codeOpt.get()) {
                        if (element instanceof InvokeInstruction inv
                                && "matchesPattern".equals(inv.name().stringValue())) {
                            sawFallback = true;
                        }
                    }
                }
            }
        }
        assertThat(sawFallback).isTrue();
    }

    @Test
    void testKeyIdDocAndVariableRootedPatternsCompileDirectly(@TempDir Path tempDir) throws Exception {
        Path extDoc = tempDir.resolve("ext.xml");
        Files.writeString(extDoc, "<ext><item id='e1'>EXT</item></ext>");

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="k" match="entry" use="@code"/>
                    <xsl:variable name="globalNodes" select="/root/g"/>
                    <xsl:template match="/">
                        <out>
                            <k1><xsl:apply-templates select="root/entries/*"/></k1>
                            <k2><xsl:apply-templates select="root/entries/entry/sub/item" mode="mDesc"/></k2>
                            <id1><xsl:apply-templates select="root/refs/*/child" mode="mId"/></id1>
                            <id2><xsl:apply-templates select="root/refs/*" mode="mId2"/></id2>
                            <v1><xsl:apply-templates select="root/g | root/other" mode="mVar"/></v1>
                            <v2><xsl:apply-templates select="root/g/item | root/other/item" mode="mVarPath"/></v2>
                            <d1><xsl:apply-templates select="doc('%s')/ext/item" mode="mDoc"/></d1>
                        </out>
                    </xsl:template>
                    <xsl:template match="key('k', 'v')">[KEY:<xsl:value-of select="@n"/>]</xsl:template>
                    <xsl:template match="entry" priority="-1">[ENTRY:<xsl:value-of select="@n"/>]</xsl:template>
                    <xsl:template match="key('k', 'v')//item" mode="mDesc">[KEY-DESC:<xsl:value-of select="."/>]</xsl:template>
                    <xsl:template match="id('x')/child" mode="mId">[ID-CHILD:<xsl:value-of select="."/>]</xsl:template>
                    <xsl:template match="element-with-id('y')" mode="mId2">[EID:<xsl:value-of select="local-name()"/>]</xsl:template>
                    <xsl:template match="$globalNodes" mode="mVar">[VAR:<xsl:value-of select="@n"/>]</xsl:template>
                    <xsl:template match="$globalNodes/item" mode="mVarPath">[VAR-ITEM:<xsl:value-of select="."/>]</xsl:template>
                    <xsl:template match="doc('%s')/ext/item" mode="mDoc">[DOC:<xsl:value-of select="@id"/>]</xsl:template>
                </xsl:stylesheet>
                """.formatted(extDoc.toUri().toString(), extDoc.toUri().toString());

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] bytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.TestRootedPatterns");
        ClassModel model = ClassFile.of().parse(bytes);

        for (MethodModel method : model.methods()) {
            String name = method.methodName().stringValue();
            if (name.startsWith("applyTemplates_")) {
                method.findAttribute(java.lang.classfile.Attributes.code()).ifPresent((CodeModel code) -> {
                    for (var element : code) {
                        if (element instanceof InvokeInstruction inv
                                && "matchesPattern".equals(inv.name().stringValue())) {
                            throw new AssertionError("Unexpected call to matchesPattern in rooted-pattern method " + name);
                        }
                    }
                });
            }
        }

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        String xml = """
                <root>
                    <entries>
                        <entry code='v' n='1'><sub><item>I1</item></sub></entry>
                        <entry code='w' n='2'><sub><item>I2</item></sub></entry>
                    </entries>
                    <refs>
                        <box xml:id='x'><child>C1</child></box>
                        <box xml:id='y'><child>C2</child></box>
                    </refs>
                    <g n='G'><item>VG</item></g>
                    <other n='O'><item>VO</item></other>
                </root>
                """;
        StringWriter writer = new StringWriter();
        compiled.transform(new XmlTreeLoader().load(new StringReader(xml)), new XmlSerializer(writer));
        assertThat(writer.toString()).endsWith(
                "<out>"
                + "<k1>[KEY:1][ENTRY:2]</k1>"
                + "<k2>[KEY-DESC:I1]I2</k2>"
                + "<id1>[ID-CHILD:C1]C2</id1>"
                + "<id2>C1[EID:box]</id2>"
                + "<v1>[VAR:G]VO</v1>"
                + "<v2>[VAR-ITEM:VG]VO</v2>"
                + "<d1>[DOC:e1]</d1>"
                + "</out>");
    }

    @Test
    void testExpandedPredicateCoverageAndApplyImportsNextMatchDirectDispatch(@TempDir Path tempDir) throws Exception {
        Map<String, String> fnNs = Map.of("f", "http://www.w3.org/2005/xpath-functions");
        var resolver = new StaticNameResolver(StaticContext.empty());
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(
                XPathParser.parse("item[@id => starts-with('i')]", null, Map.of()), false)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(
                XPathParser.parse("item[@id ! contains(., 'i')]", null, Map.of()), false)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(
                XPathParser.parse("item[f:starts-with(@id, 'i')]", null, fnNs), false)).isTrue();
        assertThat(PatternBytecodeCompiler.canEmitDirectPatternMatch(
                resolver.resolve(XPathParser.parse("item[let $s := string(@id) return starts-with($s, 'i')]"), new StaticVariableScope()),
                false)).isTrue();

        Path imported = tempDir.resolve("base.xsl");
        Files.writeString(imported, """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">BASE(<xsl:value-of select="@id"/>)</xsl:template>
                </xsl:stylesheet>
                """);

        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:f="http://www.w3.org/2005/xpath-functions" exclude-result-prefixes="f">
                    <xsl:import href="%s"/>
                    <xsl:template match="/">
                        <out>
                            <imp><xsl:apply-templates select="root/imp/item"/></imp>
                            <nm><xsl:apply-templates select="root/nm/item" mode="mNext"/></nm>
                        </out>
                    </xsl:template>
                    <xsl:template match="item[@id => f:starts-with('a')]">
                        <xsl:text>[IMP:</xsl:text><xsl:apply-imports/><xsl:text>]</xsl:text>
                    </xsl:template>
                    <xsl:template match="item[let $k := string(@id) return f:starts-with($k, 'n')]" mode="mNext" priority="2">
                        <xsl:text>[HI:</xsl:text><xsl:next-match/><xsl:text>]</xsl:text>
                    </xsl:template>
                    <xsl:template match="item[@id ! contains(., '1')]" mode="mNext" priority="1">
                        <xsl:text>LO(</xsl:text><xsl:value-of select="@id"/><xsl:text>)</xsl:text>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(imported.toUri().toString());

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(mainXslt));
        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] bytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.runtime.transform.TestImportNextMatchDirect");
        ClassModel model = ClassFile.of().parse(bytes);
        for (MethodModel method : model.methods()) {
            String name = method.methodName().stringValue();
            if (name.startsWith("applyImports_batch_") || name.startsWith("nextMatch_batch_")) {
                method.findAttribute(java.lang.classfile.Attributes.code()).ifPresent((CodeModel code) -> {
                    for (var element : code) {
                        if (element instanceof InvokeInstruction inv && "matchesPattern".equals(inv.name().stringValue())) {
                            throw new AssertionError("Unexpected fallback matchesPattern in " + name);
                        }
                    }
                });
            }
        }

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        StringWriter writer = new StringWriter();
        compiled.transform(new XmlTreeLoader().load(new StringReader("<root><imp><item id='a1'/></imp><nm><item id='n1'/></nm></root>")),
                new XmlSerializer(writer));
        assertThat(writer.toString()).endsWith("<out><imp>[IMP:BASE(a1)]</imp><nm>[HI:LO(n1)]</nm></out>");
    }
}
