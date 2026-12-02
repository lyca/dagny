// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.runtime.transform.TransformRuntime;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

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
}
