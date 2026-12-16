// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.Serializer;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.XsltExecutable;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.concurrent.TimeUnit;

/**
 * Benchmark comparing Dagný against Saxon-HE 12.5 for:
 * <ul>
 *     <li>Complex template match dispatch: attribute/child predicates
 *         ({@code book[@lang='de' and price &gt; 20]}), positional predicates ({@code book[1]}),
 *         union patterns ({@code a | b | c}), multiple {@code xsl:mode}s, and {@code xsl:next-match}.</li>
 *     <li>{@code xsl:key} / {@code key(...)} indexed lookups over 5,000 elements (including an
 *         unreferenced key to exercise lazy key-index construction).</li>
 * </ul>
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
public class PatternAndKeyDispatchBenchmark {

    private static final int BOOK_COUNT = 800;
    private static final int KEY_ELEMENT_COUNT = 5000;
    private static final int KEY_QUERY_COUNT = 500;

    private record Scenario(
            CompiledStylesheet dagnyCompiled,
            FlatNodeStore dagnyStore,
            XsltExecutable saxonExecutable,
            XdmNode saxonDoc
    ) {
    }

    private Processor saxonProcessor;
    private Scenario complexPatterns;
    private Scenario keyLookups;

    @Setup
    public void setup() throws Exception {
        saxonProcessor = new Processor(false);
        complexPatterns = compileScenario(buildComplexPatternXslt(), buildComplexPatternXml(BOOK_COUNT));
        keyLookups = compileScenario(buildKeyLookupXslt(), buildKeyLookupXml(KEY_ELEMENT_COUNT, KEY_QUERY_COUNT));
    }

    private Scenario compileScenario(String xslt, String xml) throws Exception {
        NamePool compilePool = NamePool.getDefault().createChildPool();
        XsltLoader xsltLoader = new XsltLoader(compilePool);
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler(compilePool);
        CompiledStylesheet dagnyCompiled = compiler.compile(stylesheet, compilePool);
        NamePool basePool = dagnyCompiled.getExecutable().namePool();
        FlatNodeStore dagnyStore = new XmlTreeLoader(basePool.createTransformOverlay())
                .load(new StringReader(xml), dagnyCompiled.getWhitespaceFilter());

        XsltExecutable saxonExec = saxonProcessor.newXsltCompiler()
                .compile(new StreamSource(new StringReader(xslt)));
        XdmNode saxonDoc = saxonProcessor.newDocumentBuilder()
                .build(new StreamSource(new StringReader(xml)));
        return new Scenario(dagnyCompiled, dagnyStore, saxonExec, saxonDoc);
    }

    private String runDagny(Scenario scenario, int initialCapacity) {
        StringWriter writer = new StringWriter(initialCapacity);
        XmlSerializer serializer = new XmlSerializer(writer);
        scenario.dagnyCompiled().transform(scenario.dagnyStore(), serializer);
        return writer.toString();
    }

    private String runSaxon(Scenario scenario, int initialCapacity) throws Exception {
        Xslt30Transformer transformer = scenario.saxonExecutable().load30();
        StringWriter writer = new StringWriter(initialCapacity);
        Serializer out = saxonProcessor.newSerializer(writer);
        transformer.applyTemplates(scenario.saxonDoc(), out);
        return writer.toString();
    }

    @Benchmark
    public String dagnyComplexPatternDispatch() {
        return runDagny(complexPatterns, 65536);
    }

    @Benchmark
    public String saxonComplexPatternDispatch() throws Exception {
        return runSaxon(complexPatterns, 65536);
    }

    @Benchmark
    public String dagnyKeyLookup() {
        return runDagny(keyLookups, 32768);
    }

    @Benchmark
    public String saxonKeyLookup() throws Exception {
        return runSaxon(keyLookups, 32768);
    }

    private static String buildComplexPatternXml(int bookCount) {
        String[] langs = {"de", "en", "fr"};
        StringBuilder sb = new StringBuilder(bookCount * 110 + 1024);
        sb.append("<library>");
        int sections = 20;
        int perSection = bookCount / sections;
        for (int s = 0; s < sections; s++) {
            sb.append("<section id=\"s").append(s).append("\">");
            for (int j = 0; j < perSection; j++) {
                int idx = s * perSection + j;
                sb.append("<book id=\"b").append(idx)
                  .append("\" lang=\"").append(langs[idx % langs.length])
                  .append("\" featured=\"").append(idx % 5 == 0 ? "yes" : "no").append("\">")
                  .append("<title>Title ").append(idx).append("</title>")
                  .append("<price>").append(10 + (idx % 35)).append("</price>")
                  .append("</book>");
            }
            sb.append("<a>A").append(s).append("</a>")
              .append("<b>B").append(s).append("</b>")
              .append("<c>C").append(s).append("</c>")
              .append("</section>");
        }
        sb.append("</library>");
        return sb.toString();
    }

    private static String buildComplexPatternXslt() {
        return """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="xml" omit-xml-declaration="yes"/>
                    <xsl:mode name="meta" on-no-match="shallow-skip"/>
                    <xsl:mode name="summary" on-no-match="shallow-skip"/>

                    <xsl:template match="/">
                        <catalog-view>
                            <items><xsl:apply-templates select="library/section/book"/></items>
                            <meta><xsl:apply-templates select="library/section/*" mode="meta"/></meta>
                            <summary><xsl:apply-templates select="library/section/book" mode="summary"/></summary>
                        </catalog-view>
                    </xsl:template>

                    <xsl:template match="book[1]" priority="4">
                        <lead><xsl:next-match/></lead>
                    </xsl:template>

                    <xsl:template match="book[@lang='de' and price &gt; 20]" priority="3">
                        <de-premium><xsl:next-match/></de-premium>
                    </xsl:template>

                    <xsl:template match="book[@featured='yes']" priority="2">
                        <featured><xsl:next-match/></featured>
                    </xsl:template>

                    <xsl:template match="book" priority="1">
                        <entry id="{@id}" lang="{@lang}"><xsl:value-of select="price"/></entry>
                    </xsl:template>

                    <xsl:template match="a | b | c" mode="meta">
                        <tag name="{local-name()}"><xsl:value-of select="."/></tag>
                    </xsl:template>

                    <xsl:template match="book[@lang='de' and price &gt; 30]" mode="summary" priority="2">
                        <high-de id="{@id}"><xsl:value-of select="title"/></high-de>
                    </xsl:template>

                    <xsl:template match="book[last()]" mode="summary" priority="1">
                        <tail id="{@id}"><xsl:value-of select="title"/></tail>
                    </xsl:template>
                </xsl:stylesheet>
                """;
    }

    private static String buildKeyLookupXml(int productCount, int queryCount) {
        StringBuilder sb = new StringBuilder(productCount * 72 + queryCount * 48 + 64);
        sb.append("<inventory><products>");
        for (int i = 0; i < productCount; i++) {
            sb.append("<product sku=\"SKU-").append(String.format("%04d", i))
              .append("\" cat=\"cat-").append(i % 100)
              .append("\" vendor=\"v-").append(i % 40)
              .append("\">").append(10 + (i % 90)).append("</product>");
        }
        sb.append("</products><queries>");
        for (int q = 0; q < queryCount; q++) {
            int target = (q * 197) % productCount;
            sb.append("<q sku=\"SKU-").append(String.format("%04d", target))
              .append("\" cat=\"cat-").append(target % 100).append("\"/>");
        }
        sb.append("</queries></inventory>");
        return sb.toString();
    }

    private static String buildKeyLookupXslt() {
        return """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="xml" omit-xml-declaration="yes"/>
                    <xsl:key name="by-sku" match="product" use="@sku"/>
                    <xsl:key name="by-cat" match="product" use="@cat"/>
                    <xsl:key name="unused-by-vendor" match="product" use="@vendor"/>

                    <xsl:template match="/">
                        <lookups>
                            <xsl:for-each select="inventory/queries/q">
                                <xsl:variable name="hit" select="key('by-sku', @sku)"/>
                                <xsl:variable name="peers" select="key('by-cat', @cat)"/>
                                <hit sku="{@sku}" peers="{count($peers)}" sum="{sum($peers)}">
                                    <xsl:value-of select="$hit"/>
                                </hit>
                            </xsl:for-each>
                        </lookups>
                    </xsl:template>
                </xsl:stylesheet>
                """;
    }
}
