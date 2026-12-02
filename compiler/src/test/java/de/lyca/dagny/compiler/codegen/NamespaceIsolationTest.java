// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class NamespaceIsolationTest {

    private static final String SHARED_XML = """
            <root xmlns:alpha="http://example.com/ns-alpha" xmlns:beta="http://example.com/ns-beta">
                <alpha:elem id="a1">AlphaContent</alpha:elem>
                <beta:elem id="b1">BetaContent</beta:elem>
            </root>
            """;

    @Test
    @DisplayName("5.1 Compile-time XPath binding isolates identical expression strings with different namespace URIs")
    void testXPathSelectNamespaceIsolation() throws Exception {
        String xsltAlpha = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:a="http://example.com/ns-alpha"
                    exclude-result-prefixes="#all">
                    <xsl:template match="/">
                        <out><xsl:value-of select="//a:elem"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xsltBeta = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:a="http://example.com/ns-beta"
                    exclude-result-prefixes="#all">
                    <xsl:template match="/">
                        <out><xsl:value-of select="//a:elem"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        BytecodeCompiler compiler = new BytecodeCompiler();

        CompiledStylesheet compiledAlpha = compiler.compile(loader.load(new StringReader(xsltAlpha)));
        CompiledStylesheet compiledBeta = compiler.compile(loader.load(new StringReader(xsltBeta)));

        // Run Alpha -> must select AlphaContent
        assertThat(execute(compiledAlpha, SHARED_XML)).contains("<out>AlphaContent</out>");

        // Run Beta -> must select BetaContent (even though same XPath string "//a:elem" was compiled)
        assertThat(execute(compiledBeta, SHARED_XML)).contains("<out>BetaContent</out>");

        // Run Alpha again -> ensure no cache poisoning from Beta
        assertThat(execute(compiledAlpha, SHARED_XML)).contains("<out>AlphaContent</out>");
    }

    @Test
    @DisplayName("5.1 Template match pattern isolation with identical match strings but different namespace URIs")
    void testTemplateMatchPatternNamespaceIsolation() throws Exception {
        String xsltAlpha = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:a="http://example.com/ns-alpha"
                    exclude-result-prefixes="#all">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/*"/></out>
                    </xsl:template>
                    <xsl:template match="a:elem">
                        <matched-alpha><xsl:value-of select="."/></matched-alpha>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xsltBeta = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:a="http://example.com/ns-beta"
                    exclude-result-prefixes="#all">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/*"/></out>
                    </xsl:template>
                    <xsl:template match="a:elem">
                        <matched-beta><xsl:value-of select="."/></matched-beta>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        BytecodeCompiler compiler = new BytecodeCompiler();

        CompiledStylesheet compiledAlpha = compiler.compile(loader.load(new StringReader(xsltAlpha)));
        CompiledStylesheet compiledBeta = compiler.compile(loader.load(new StringReader(xsltBeta)));

        String resAlpha = execute(compiledAlpha, SHARED_XML);
        assertThat(resAlpha).contains("<matched-alpha>AlphaContent</matched-alpha>");
        assertThat(resAlpha).doesNotContain("<matched-alpha>BetaContent</matched-alpha>");

        String resBeta = execute(compiledBeta, SHARED_XML);
        assertThat(resBeta).contains("<matched-beta>BetaContent</matched-beta>");
        assertThat(resBeta).doesNotContain("<matched-beta>AlphaContent</matched-beta>");

        // Re-verify Alpha to detect any reverse pollution
        String resAlphaAgain = execute(compiledAlpha, SHARED_XML);
        assertThat(resAlphaAgain).contains("<matched-alpha>AlphaContent</matched-alpha>");
    }

    @Test
    @DisplayName("5.1 xpath-default-namespace isolation with identical unqualified expression strings")
    void testDefaultNamespaceIsolation() throws Exception {
        String xsltAlpha = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xpath-default-namespace="http://example.com/ns-alpha">
                    <xsl:template match="/">
                        <out><xsl:value-of select="//elem"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xsltBeta = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xpath-default-namespace="http://example.com/ns-beta">
                    <xsl:template match="/">
                        <out><xsl:value-of select="//elem"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        BytecodeCompiler compiler = new BytecodeCompiler();

        CompiledStylesheet compiledAlpha = compiler.compile(loader.load(new StringReader(xsltAlpha)));
        CompiledStylesheet compiledBeta = compiler.compile(loader.load(new StringReader(xsltBeta)));

        assertThat(execute(compiledAlpha, SHARED_XML)).contains("<out>AlphaContent</out>");
        assertThat(execute(compiledBeta, SHARED_XML)).contains("<out>BetaContent</out>");
        assertThat(execute(compiledAlpha, SHARED_XML)).contains("<out>AlphaContent</out>");
    }

    @Test
    @DisplayName("5.1 Predicate and AVT namespace isolation with identical expression syntax")
    void testPredicateAndAvtNamespaceIsolation() throws Exception {
        String xml = """
                <items xmlns:alpha="http://example.com/ns-alpha" xmlns:beta="http://example.com/ns-beta">
                    <item id="1"><alpha:flag val="alpha-val"/></item>
                    <item id="2"><beta:flag val="beta-val"/></item>
                </items>
                """;

        String xsltAlpha = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:x="http://example.com/ns-alpha"
                    exclude-result-prefixes="#all">
                    <xsl:template match="/">
                        <out val="{//item[x:flag]/x:flag/@val}">
                            <xsl:value-of select="//item[x:flag]/@id"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xsltBeta = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:x="http://example.com/ns-beta"
                    exclude-result-prefixes="#all">
                    <xsl:template match="/">
                        <out val="{//item[x:flag]/x:flag/@val}">
                            <xsl:value-of select="//item[x:flag]/@id"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        BytecodeCompiler compiler = new BytecodeCompiler();

        CompiledStylesheet compiledAlpha = compiler.compile(loader.load(new StringReader(xsltAlpha)));
        CompiledStylesheet compiledBeta = compiler.compile(loader.load(new StringReader(xsltBeta)));

        String resAlpha = execute(compiledAlpha, xml);
        assertThat(resAlpha).contains("<out val=\"alpha-val\">1</out>");

        String resBeta = execute(compiledBeta, xml);
        assertThat(resBeta).contains("<out val=\"beta-val\">2</out>");
    }

    @Test
    @DisplayName("5.1 Concurrent execution of differently namespaced stylesheets on Virtual Threads")
    void testConcurrentVirtualThreadNamespaceIsolation() throws Exception {
        final int THREADS = 64;
        XsltLoader loader = new XsltLoader();
        BytecodeCompiler compiler = new BytecodeCompiler();

        String xsltAlpha = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:a="http://example.com/ns-alpha"
                    exclude-result-prefixes="#all">
                    <xsl:template match="/">
                        <out><xsl:value-of select="//a:elem"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xsltBeta = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:a="http://example.com/ns-beta"
                    exclude-result-prefixes="#all">
                    <xsl:template match="/">
                        <out><xsl:value-of select="//a:elem"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        CompiledStylesheet compiledAlpha = compiler.compile(loader.load(new StringReader(xsltAlpha)));
        CompiledStylesheet compiledBeta = compiler.compile(loader.load(new StringReader(xsltBeta)));

        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        CountDownLatch startLatch = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();

        for (int i = 0; i < THREADS; i++) {
            final boolean isAlpha = (i % 2 == 0);
            futures.add(executor.submit(() -> {
                startLatch.await();
                CompiledStylesheet cs = isAlpha ? compiledAlpha : compiledBeta;
                return execute(cs, SHARED_XML);
            }));
        }

        startLatch.countDown();

        for (int i = 0; i < THREADS; i++) {
            String res = futures.get(i).get(10, TimeUnit.SECONDS);
            if (i % 2 == 0) {
                assertThat(res).contains("<out>AlphaContent</out>");
            } else {
                assertThat(res).contains("<out>BetaContent</out>");
            }
        }

        executor.shutdown();
    }

    private static String execute(CompiledStylesheet compiled, String xml) throws Exception {
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore store = xmlLoader.load(new StringReader(xml));
        StringWriter sw = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(sw);
        compiled.transform(store, serializer);
        return sw.toString();
    }
}
