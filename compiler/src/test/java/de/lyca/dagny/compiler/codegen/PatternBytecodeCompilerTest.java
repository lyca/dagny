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
}
