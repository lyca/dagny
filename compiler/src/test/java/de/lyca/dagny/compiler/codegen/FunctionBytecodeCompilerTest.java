// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FunctionBytecodeCompilerTest {

    private static Stylesheet parseStylesheet(String xslt) throws Exception {
        return new XsltLoader().load(new StringReader(xslt));
    }

    private static String transform(String xml, String xslt) throws Exception {
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader(xml));
        Stylesheet stylesheet = parseStylesheet(xslt);
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        StringWriter writer = new StringWriter();
        compiled.transform(xmlStore, new XmlSerializer(writer));
        return writer.toString();
    }

    @Test
    @DisplayName("xsl:function compiles to (Controller, Sequence[])Sequence without StringWriter and emits direct invokevirtual calls")
    void testDirectSequenceSignatureAndNoStringWriter() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" exclude-result-prefixes="#all"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="http://example.com/fn">
                    <xsl:function name="f:inc" as="xs:integer">
                        <xsl:param name="x" as="xs:integer"/>
                        <xsl:sequence select="$x + 1"/>
                    </xsl:function>
                    <xsl:template match="root">
                        <out><xsl:value-of select="f:inc(41)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = parseStylesheet(xslt);
        byte[] classBytes = new BytecodeCompiler().generateClassBytes(stylesheet, "de.lyca.dagny.test.GenFnTest");
        ClassModel cm = ClassFile.of().parse(classBytes);

        MethodModel fnMethod = cm.methods().stream()
                .filter(m -> m.methodName().stringValue().equals("function_0"))
                .findFirst()
                .orElseThrow();
        assertThat(fnMethod.methodTypeSymbol()).isEqualTo(MethodDescriptors.MTD_FUNCTION);

        boolean hasFunctionBodyMethod = cm.methods().stream()
                .anyMatch(m -> m.methodName().stringValue().equals("functionBody_0"));
        assertThat(hasFunctionBodyMethod).isFalse();

        List<String> allocatedTypes = fnMethod.code().orElseThrow().elementList().stream()
                .filter(NewObjectInstruction.class::isInstance)
                .map(NewObjectInstruction.class::cast)
                .map(n -> n.className().name().stringValue())
                .toList();
        assertThat(allocatedTypes).noneMatch(t -> t.contains("StringWriter") || t.contains("CaptureSerializer"));

        boolean callsFunctionDirect = cm.methods().stream()
                .filter(m -> m.methodName().stringValue().startsWith("template_"))
                .flatMap(m -> m.code().orElseThrow().elementList().stream())
                .filter(InvokeInstruction.class::isInstance)
                .map(InvokeInstruction.class::cast)
                .anyMatch(inv -> inv.name().stringValue().equals("function_0")
                        && inv.typeSymbol().equals(MethodDescriptors.MTD_FUNCTION));
        assertThat(callsFunctionDirect).isTrue();
    }

    @Test
    @DisplayName("Single-select xsl:function preserves XDM types (map, array, node, multi-item sequence) without serialization")
    void testPreservesRichXdmTypes() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" exclude-result-prefixes="#all"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:map="http://www.w3.org/2005/xpath-functions/map"
                    xmlns:array="http://www.w3.org/2005/xpath-functions/array"
                    xmlns:f="http://example.com/fn">
                    <xsl:function name="f:make-map" as="map(*)">
                        <xsl:param name="k" as="xs:string"/>
                        <xsl:param name="v" as="xs:integer"/>
                        <xsl:sequence select="map { $k: $v * 10 }"/>
                    </xsl:function>
                    <xsl:function name="f:make-array" as="array(*)">
                        <xsl:param name="n" as="xs:integer"/>
                        <xsl:sequence select="[1, $n, $n + 1]"/>
                    </xsl:function>
                    <xsl:function name="f:range" as="xs:integer*">
                        <xsl:param name="n" as="xs:integer"/>
                        <xsl:sequence select="1 to $n"/>
                    </xsl:function>
                    <xsl:function name="f:pick-node" as="element(item)">
                        <xsl:param name="items" as="element(item)*"/>
                        <xsl:param name="idx" as="xs:integer"/>
                        <xsl:sequence select="$items[$idx]"/>
                    </xsl:function>
                    <xsl:template match="/root">
                        <out map="{f:make-map('score', 7)('score')}"
                             arr="{array:size(f:make-array(9))}"
                             sum="{sum(f:range(5))}"
                             picked="{f:pick-node(item, 2)/@code}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String out = transform("<root><item code='first'/><item code='second'/></root>", xslt);
        assertThat(out).contains("map=\"70\"");
        assertThat(out).contains("arr=\"3\"");
        assertThat(out).contains("sum=\"15\"");
        assertThat(out).contains("picked=\"second\"");
    }

    @Test
    @DisplayName("Parameter coercion (XPTY0004) and return coercion (XTTE0780) are enforced by compiled functions")
    void testTypeCheckingOnParamsAndReturn() {
        String badParamXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:f="urn:t">
                    <xsl:function name="f:need-int" as="xs:integer">
                        <xsl:param name="x" as="xs:integer"/>
                        <xsl:sequence select="$x"/>
                    </xsl:function>
                    <xsl:template match="/"><xsl:value-of select="f:need-int('abc')"/></xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> transform("<r/>", badParamXslt))
                .hasMessageContaining("XPTY0004");

        String badReturnXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:f="urn:t">
                    <xsl:function name="f:bad-ret" as="xs:integer">
                        <xsl:sequence select="'not-an-int'"/>
                    </xsl:function>
                    <xsl:template match="/"><xsl:value-of select="f:bad-ret()"/></xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> transform("<r/>", badReturnXslt))
                .hasMessageContaining("XTTE0780");
    }

    @Test
    @DisplayName("Multi-instruction xsl:function body captures constructed elements and sequence items without StringWriter")
    void testMultiInstructionSequenceCaptureBody() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" exclude-result-prefixes="#all"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="urn:t">
                    <xsl:function name="f:build-items" as="element(entry)*">
                        <xsl:param name="vals" as="xs:integer*"/>
                        <xsl:for-each select="$vals">
                            <xsl:if test=". mod 2 = 0">
                                <entry n="{position()}"><xsl:value-of select=". * 10"/></entry>
                            </xsl:if>
                        </xsl:for-each>
                    </xsl:function>
                    <xsl:template match="/">
                        <out count="{count(f:build-items(1 to 5))}"><xsl:sequence select="f:build-items(1 to 5)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String out = transform("<r/>", xslt);
        assertThat(out).contains("count=\"2\"");
        assertThat(out).contains("<entry n=\"2\">20</entry>");
        assertThat(out).contains("<entry n=\"4\">40</entry>");
    }

    @Test
    @DisplayName("cache='yes' memoizes recursive compiled function calls across empty and sequence arguments")
    void testCachedRecursiveFunction() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" exclude-result-prefixes="#all"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="urn:t">
                    <xsl:function name="f:fib" as="xs:integer" cache="yes">
                        <xsl:param name="n" as="xs:integer"/>
                        <xsl:sequence select="if ($n le 1) then $n else f:fib($n - 1) + f:fib($n - 2)"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <fib><xsl:value-of select="f:fib(30)"/></fib>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String out = transform("<r/>", xslt);
        assertThat(out).contains("<fib>832040</fib>");
    }

    @Test
    @DisplayName("Focus inside xsl:function is absent (XPDY0002) and caller focus is restored on exit")
    void testFunctionFocusIsolation() throws Exception {
        String focusLeakXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:f="urn:t">
                    <xsl:function name="f:read-dot">
                        <xsl:sequence select="."/>
                    </xsl:function>
                    <xsl:template match="/"><xsl:value-of select="f:read-dot()"/></xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> transform("<r/>", focusLeakXslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XPDY0002");

        String callerPreservedXslt = """
                <xsl:stylesheet version="3.0" exclude-result-prefixes="#all"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    xmlns:f="urn:t">
                    <xsl:function name="f:twice" as="xs:integer">
                        <xsl:param name="x" as="xs:integer"/>
                        <xsl:sequence select="$x * 2"/>
                    </xsl:function>
                    <xsl:template match="/root">
                        <out>
                            <xsl:for-each select="n">
                                <item pos="{position()}" cur="{current()}" doubled="{f:twice(xs:integer(.))}"/>
                            </xsl:for-each>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String out = transform("<root><n>3</n><n>7</n></root>", callerPreservedXslt);
        assertThat(out).contains("<item pos=\"1\" cur=\"3\" doubled=\"6\">");
        assertThat(out).contains("<item pos=\"2\" cur=\"7\" doubled=\"14\">");
    }

    @Test
    @DisplayName("Visibility rules (XTDE3160 in xsl:evaluate, XTDE3052 abstract) and function-lookup work with compiled functions")
    void testVisibilityAndDynamicLookup() throws Exception {
        String evalPrivateXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:f="urn:t">
                    <xsl:function name="f:secret">
                        <xsl:param name="x"/>
                        <xsl:sequence select="$x + 1"/>
                    </xsl:function>
                    <xsl:template match="/r">
                        <xsl:evaluate xpath="'f:secret(1)'" namespace-context="."/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> transform("<r xmlns:f='urn:t'/>", evalPrivateXslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE3160");

        String abstractXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:f="urn:t">
                    <xsl:function name="f:abs" visibility="abstract">
                        <xsl:param name="x"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <xsl:value-of select="f:abs(1)"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> transform("<r/>", abstractXslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE3052");

        String dynamicLookupXslt = """
                <xsl:stylesheet version="3.0" exclude-result-prefixes="#all"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="urn:t">
                    <xsl:function name="f:triple" visibility="public" as="xs:integer">
                        <xsl:param name="x" as="xs:integer"/>
                        <xsl:sequence select="$x * 3"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <xsl:variable name="fn" select="function-lookup(QName('urn:t', 'triple'), 1)"/>
                        <res><xsl:value-of select="$fn(14)"/></res>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(transform("<r/>", dynamicLookupXslt)).contains("<res>42</res>");
    }

    @Test
    @DisplayName("Compiled xsl:function returning inline closures preserves bytecode FLWOR slot bindings")
    void testInlineClosureCapturesFlworSlotsInCompiledFunction() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" exclude-result-prefixes="#all"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="urn:t">
                    <xsl:function name="f:make-adders" as="(function(xs:integer) as xs:integer)*">
                        <xsl:param name="base" as="xs:integer"/>
                        <xsl:sequence select="for $delta in (1, 10, 100) return function($y as xs:integer) as xs:integer { $base + $delta + $y }"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <out><xsl:value-of select="string-join(for $fn in f:make-adders(5) return string($fn(2)), ',')"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(transform("<r/>", xslt)).contains("<out>8,17,107</out>");
    }
}
