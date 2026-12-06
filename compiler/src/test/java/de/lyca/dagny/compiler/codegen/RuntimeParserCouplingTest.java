// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.jaxp.DagnyTemplates;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.jaxp.DagnyXPathExpression;
import de.lyca.dagny.jaxp.DagnyXPathFactory;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.CompilerServices;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.RuntimeTemplateHelper;
import de.lyca.dagny.runtime.transform.TypeValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.xml.sax.InputSource;

import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import javax.xml.xpath.XPathConstants;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RuntimeParserCouplingTest {

    @Test
    @DisplayName("TransformRuntime has no COMPILED_XPATHS, COMPILED_PATTERNS or string-based pattern methods")
    void testNoCompiledCachesOrStringOverloads() {
        Class<?> helperClass = TransformRuntime.class;

        // Verify fields: COMPILED_XPATHS and COMPILED_PATTERNS must not exist
        for (Field f : helperClass.getDeclaredFields()) {
            assertThat(f.getName())
                    .as("Field %s should not exist in TransformRuntime", f.getName())
                    .isNotEqualTo("COMPILED_XPATHS")
                    .isNotEqualTo("COMPILED_PATTERNS");
        }

        // Verify methods: no getCompiledXPath or string-based matchesPattern overloads
        Method[] methods = helperClass.getDeclaredMethods();
        boolean hasGetCompiledXPath = Arrays.stream(methods)
                .anyMatch(m -> m.getName().equals("getCompiledXPath") || m.getName().equals("getCompiledPattern"));
        assertThat(hasGetCompiledXPath)
                .as("Neither getCompiledXPath nor getCompiledPattern should exist")
                .isFalse();

        boolean hasStringMatchesPattern = Arrays.stream(methods)
                .anyMatch(m -> m.getName().equals("matchesPattern") && Arrays.stream(m.getParameterTypes()).anyMatch(p -> p == String.class));
        assertThat(hasStringMatchesPattern)
                .as("matchesPattern with String parameter should not exist")
                .isFalse();
    }

    @Test
    @DisplayName("SequenceType caches are removed and TransformRuntime binds SequenceType objects instead of asTypeStr")
    void testNoSequenceTypeCachesOrAsTypeStringOverloads() {
        assertThat(Arrays.stream(TypeValidator.class.getDeclaredFields()).map(Field::getName))
                .doesNotContain("SEQUENCE_TYPE_CACHE");
        assertThat(Arrays.stream(RuntimeTemplateHelper.class.getDeclaredFields()).map(Field::getName))
                .doesNotContain("SEQUENCE_TYPE_CACHE");

        for (Method m : TransformRuntime.class.getDeclaredMethods()) {
            String name = m.getName();
            Class<?>[] params = m.getParameterTypes();
            long stringCount = Arrays.stream(params).filter(p -> p == String.class).count();
            if (name.equals("enterTemplate")) {
                assertThat(stringCount)
                        .as("TransformRuntime.%s(%s) must not accept String asTypeStr", name, Arrays.toString(params))
                        .isZero();
            } else if (name.equals("validateContextItem") || name.equals("validateGlobalContextItem")
                    || name.equals("bindParam") || name.equals("passParam") || name.equals("passParamValue") || name.equals("passParamBody")
                    || name.equals("bindTunnelParam") || name.equals("passTunnelParam") || name.equals("passTunnelParamValue") || name.equals("passTunnelParamBody")
                    || name.equals("bindCapturedParam") || name.equals("passCapturedParam")
                    || name.equals("bindCapturedTunnelParam") || name.equals("passCapturedTunnelParam")
                    || name.equals("bindCapturedVariable") || name.equals("bindEvaluatedVariable")
                    || name.equals("bindIterateParam") || name.equals("setNextIterateParam") || name.equals("setNextIterateParamCaptured")) {
                assertThat(stringCount)
                        .as("TransformRuntime.%s(%s) must have at most 1 String (name/use), never asTypeStr", name, Arrays.toString(params))
                        .isLessThanOrEqualTo(1);
            } else if (name.endsWith("ParamLiteral") || name.endsWith("IterateParamLiteral")) {
                assertThat(stringCount)
                        .as("TransformRuntime.%s(%s) must have at most 2 Strings (name, literal), never asTypeStr", name, Arrays.toString(params))
                        .isLessThanOrEqualTo(2);
            }
        }
    }

    @Test
    @DisplayName("Compiled transformation with xsl:number count and from patterns runs without runtime parser caching")
    void testCompiledNumberWithPatterns() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="//item"/></out>
                    </xsl:template>
                    <xsl:template match="item">
                        <num><xsl:number count="item" from="section" level="any"/></num>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <doc>
                    <section id="s1">
                        <item>A</item>
                        <item>B</item>
                    </section>
                    <section id="s2">
                        <item>C</item>
                    </section>
                </doc>
                """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore store = xmlLoader.load(new StringReader(xml));
        StringWriter sw = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(sw);

        compiled.transform(store, serializer);
        String result = sw.toString();

        assertThat(result).contains("<num>1</num>");
        assertThat(result).contains("<num>2</num>");
    }

    @Test
    @DisplayName("Pre-bound SequenceType preserves namespace-prefixed element() tests across templates, params, variables, and iterate")
    void testPreBoundSequenceTypePreservesNamespaceContext() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:ns="urn:test">
                    <xsl:global-context-item as="document-node(element(ns:root))" use="required"/>
                    <xsl:variable name="v" as="element(ns:foo)" select="/ns:root/ns:foo[1]"/>
                    <xsl:template match="/" as="element(ns:out)">
                        <xsl:context-item as="document-node(element(ns:root))" use="required"/>
                        <xsl:call-template name="emit">
                            <xsl:with-param name="p" as="element(ns:foo)" select="$v"/>
                        </xsl:call-template>
                    </xsl:template>
                    <xsl:template name="emit" as="element(ns:out)">
                        <xsl:param name="p" as="element(ns:foo)" required="yes"/>
                        <ns:out>
                            <xsl:iterate select="/ns:root/ns:foo">
                                <xsl:param name="acc" as="element(ns:foo)?" select="$p"/>
                                <xsl:on-completion>
                                    <xsl:value-of select="$acc"/>
                                </xsl:on-completion>
                                <xsl:next-iteration>
                                    <xsl:with-param name="acc" as="element(ns:foo)?" select="."/>
                                </xsl:next-iteration>
                            </xsl:iterate>
                        </ns:out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);

        String matchingXml = "<ns:root xmlns:ns=\"urn:test\"><ns:foo>first</ns:foo><ns:foo>second</ns:foo></ns:root>";
        FlatNodeStore matchingStore = new XmlTreeLoader().load(new StringReader(matchingXml));
        StringWriter sw = new StringWriter();
        compiled.transform(matchingStore, new XmlSerializer(sw));
        assertThat(sw.toString()).contains("<ns:out xmlns:ns=\"urn:test\">second</ns:out>");

        String wrongNsXml = "<other:root xmlns:other=\"urn:other\"><other:foo>bad</other:foo></other:root>";
        FlatNodeStore wrongNsStore = new XmlTreeLoader().load(new StringReader(wrongNsXml));
        assertThatThrownBy(() -> compiled.transform(wrongNsStore, new XmlSerializer(new StringWriter())))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTTE0590");
    }

    @Test
    @DisplayName("Dead TransformRuntime stubs and static Controller bridge setters are removed")
    void testDeadStubsAndStaticBridgeSettersRemoved() {
        Set<String> removedMethods = Set.of(
                "registerStylesheet", "unregisterStylesheet", "clearAllStylesheetRegistrations",
                "registerStylesheetFunctions", "registerStylesheetKeys", "registerStylesheetAccumulators",
                "registerStylesheetAttributeSets", "registerWhitespaceFilter", "registerStylesheetModes",
                "initStylesheetModes", "registerElementContext", "registerAttributeContext",
                "registerDocumentInstruction", "registerStylesheetInitializer", "initStylesheet",
                "registerTemplatePackages", "registerFunctionPackages", "emitDocument", "setupControllerHooks"
        );
        for (Method m : TransformRuntime.class.getDeclaredMethods()) {
            assertThat(removedMethods).doesNotContain(m.getName());
        }
        for (Class<?> nested : TransformRuntime.class.getDeclaredClasses()) {
            assertThat(nested.getSimpleName()).isNotEqualTo("StylesheetInitializer");
        }
        for (Field f : Controller.class.getDeclaredFields()) {
            if (!f.isSynthetic() && Modifier.isStatic(f.getModifiers())) {
                assertThat(Modifier.isFinal(f.getModifiers())).isTrue();
            }
        }
        for (Field f : CompilerRuntimeBridge.class.getDeclaredFields()) {
            if (!f.isSynthetic() && Modifier.isStatic(f.getModifiers())) {
                assertThat(Modifier.isFinal(f.getModifiers())).isTrue();
            }
        }
        assertThat(Arrays.stream(CompilerRuntimeBridge.class.getDeclaredMethods()).map(Method::getName))
                .doesNotContain("initialize");
    }

    @Test
    @DisplayName("CompilerServices is bound via Executable, DagnyTemplates, DagnyXPathExpression, and ServiceLoader for fn:transform")
    void testCompilerServicesInjectionAndFnTransform() throws Exception {
        assertThat(CompilerServices.defaults()).isSameAs(CompilerRuntimeBridge.SERVICES);
        assertThat(CompilerServices.defaults().isEmpty()).isFalse();

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="res" select="transform(map {
                            'stylesheet-text': '&lt;xsl:stylesheet version=&quot;3.0&quot; xmlns:xsl=&quot;http://www.w3.org/1999/XSL/Transform&quot;&gt;&lt;xsl:template match=&quot;/&quot;&gt;&lt;inner&gt;&lt;xsl:value-of select=&quot;/msg&quot;/&gt;&lt;/inner&gt;&lt;/xsl:template&gt;&lt;/xsl:stylesheet&gt;',
                            'source-node': parse-xml('&lt;msg&gt;hello&lt;/msg&gt;')
                        })"/>
                        <out><xsl:sequence select="$res?output"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTemplates templates = (DagnyTemplates) new DagnyTransformerFactory()
                .newTemplates(new StreamSource(new StringReader(xslt)));
        assertThat(templates.compilerServices()).isSameAs(CompilerRuntimeBridge.SERVICES);

        StringWriter sw = new StringWriter();
        templates.newTransformer().transform(new StreamSource(new StringReader("<root/>")), new StreamResult(sw));
        assertThat(sw.toString()).contains("<inner>hello</inner>");

        DagnyXPathExpression expr = (DagnyXPathExpression) new DagnyXPathFactory()
                .newXPath().compile("count(/root/item) + 2");
        assertThat(expr.compilerServices()).isSameAs(CompilerRuntimeBridge.SERVICES);
        assertThat(expr.evaluate(new InputSource(new StringReader("<root><item/></root>")), XPathConstants.NUMBER))
                .isEqualTo(3.0);
    }
}
