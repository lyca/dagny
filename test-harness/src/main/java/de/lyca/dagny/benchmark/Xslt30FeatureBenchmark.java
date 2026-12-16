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
 * XSLT 3.0 &amp; XPath 3.1 feature benchmark suite comparing Dagný against Saxon-HE 12.5
 * across five realistic workloads on pre-parsed inputs:
 * <ul>
 *     <li>XDM 3.1 Maps, Arrays &amp; Higher-Order Functions ({@code map:merge}, {@code array:for-each},
 *         {@code fn:filter}, {@code fn:fold-left} over 1,000 records).</li>
 *     <li>JSON pipeline ({@code fn:parse-json} + {@code fn:json-to-xml} + XML transformation).</li>
 *     <li>Hash-indexed {@code xsl:for-each-group} (2,000 items / 250 groups) &amp; {@code xsl:iterate}.</li>
 *     <li>Regex &amp; text processing ({@code xsl:analyze-string} + {@code fn:tokenize} over 500 log lines).</li>
 *     <li>Deep subtree {@code xsl:copy-of} combined with UCA-collated {@code xsl:sort}.</li>
 * </ul>
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
public class Xslt30FeatureBenchmark {

    private static final int MAP_ARRAY_RECORDS = 1000;
    private static final int JSON_RECORDS = 400;
    private static final int GROUP_ITEMS = 2000;
    private static final int GROUP_COUNT = 250;
    private static final int LOG_LINES = 500;
    private static final int COPY_SORT_ITEMS = 200;

    private record Scenario(
            CompiledStylesheet dagnyCompiled,
            FlatNodeStore dagnyStore,
            XsltExecutable saxonExecutable,
            XdmNode saxonDoc
    ) {
    }

    private Processor saxonProcessor;
    private Scenario mapsArraysHof;
    private Scenario jsonPipeline;
    private Scenario groupingAndIterate;
    private Scenario regexAndText;
    private Scenario deepCopyAndUcaSort;

    @Setup
    public void setup() throws Exception {
        saxonProcessor = new Processor(false);
        mapsArraysHof = compileScenario(buildMapsArraysXslt(), buildMapsArraysXml(MAP_ARRAY_RECORDS));
        jsonPipeline = compileScenario(buildJsonPipelineXslt(), buildJsonPipelineXml(JSON_RECORDS));
        groupingAndIterate = compileScenario(
                buildGroupingAndIterateXslt(),
                buildGroupingXml(GROUP_ITEMS, GROUP_COUNT));
        regexAndText = compileScenario(buildRegexXslt(), buildLogLinesXml(LOG_LINES));
        deepCopyAndUcaSort = compileScenario(buildDeepCopyUcaSortXslt(), buildDeepCopyUcaXml(COPY_SORT_ITEMS));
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

    // --- 1. XDM 3.1 Maps / Arrays / HOF ---

    @Benchmark
    public String dagnyMapsArraysHof() {
        return runDagny(mapsArraysHof, 1024);
    }

    @Benchmark
    public String saxonMapsArraysHof() throws Exception {
        return runSaxon(mapsArraysHof, 1024);
    }

    // --- 2. JSON Pipeline (parse-json + json-to-xml + transform) ---

    @Benchmark
    public String dagnyJsonPipeline() {
        return runDagny(jsonPipeline, 16384);
    }

    @Benchmark
    public String saxonJsonPipeline() throws Exception {
        return runSaxon(jsonPipeline, 16384);
    }

    // --- 3. Hash Grouping (xsl:for-each-group) & xsl:iterate ---

    @Benchmark
    public String dagnyGroupingAndIterate() {
        return runDagny(groupingAndIterate, 16384);
    }

    @Benchmark
    public String saxonGroupingAndIterate() throws Exception {
        return runSaxon(groupingAndIterate, 16384);
    }

    // --- 4. Regex & Text (xsl:analyze-string + fn:tokenize) ---

    @Benchmark
    public String dagnyRegexAndText() {
        return runDagny(regexAndText, 32768);
    }

    @Benchmark
    public String saxonRegexAndText() throws Exception {
        return runSaxon(regexAndText, 32768);
    }

    // --- 5. Deep Copy (xsl:copy-of) & UCA Collation Sort ---

    @Benchmark
    public String dagnyDeepCopyAndUcaSort() {
        return runDagny(deepCopyAndUcaSort, 65536);
    }

    @Benchmark
    public String saxonDeepCopyAndUcaSort() throws Exception {
        return runSaxon(deepCopyAndUcaSort, 65536);
    }

    // --- Stylesheet & Input Builders ---

    private static String buildMapsArraysXml(int count) {
        StringBuilder sb = new StringBuilder(count * 52 + 32);
        sb.append("<records>");
        for (int i = 0; i < count; i++) {
            sb.append("<rec id=\"r").append(i)
              .append("\" dept=\"d").append(i % 25)
              .append("\" score=\"").append((i * 17) % 100)
              .append("\"/>");
        }
        sb.append("</records>");
        return sb.toString();
    }

    private static String buildMapsArraysXslt() {
        return """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    xmlns:map="http://www.w3.org/2005/xpath-functions/map"
                    xmlns:array="http://www.w3.org/2005/xpath-functions/array"
                    exclude-result-prefixes="xs map array">
                    <xsl:output method="xml" omit-xml-declaration="yes"/>
                    <xsl:template match="/">
                        <xsl:variable name="rawArr" select="array {
                            for $r in records/rec return map {
                                'id': string($r/@id),
                                'dept': string($r/@dept),
                                'score': xs:integer($r/@score)
                            }
                        }"/>
                        <xsl:variable name="scaled" select="array:for-each($rawArr, function($m) {
                            map:put($m, 'weighted', $m('score') * 2 + 1)
                        })"/>
                        <xsl:variable name="high" select="filter(array:flatten($scaled), function($m) {
                            $m('weighted') ge 100
                        })"/>
                        <xsl:variable name="index" select="map:merge(
                            for $m in $high return map:entry($m('id'), $m('weighted')),
                            map { 'duplicates': 'use-last' }
                        )"/>
                        <xsl:variable name="total" select="fold-left(
                            $high, 0, function($acc, $m) { $acc + $m('weighted') }
                        )"/>
                        <summary count="{map:size($index)}" total="{$total}">
                            <sample id="r3"><xsl:value-of select="$index('r3')"/></sample>
                            <sample id="r999"><xsl:value-of select="$index('r999')"/></sample>
                        </summary>
                    </xsl:template>
                </xsl:stylesheet>
                """;
    }

    private static String buildJsonPipelineXml(int count) {
        StringBuilder sb = new StringBuilder(count * 120 + 64);
        sb.append("<payload>[");
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"id\":\"ord-").append(i)
              .append("\",\"region\":\"reg-").append(i % 8)
              .append("\",\"amount\":").append((i % 97) + 10)
              .append(",\"priority\":").append(i % 3 == 0 ? "true" : "false")
              .append(",\"tags\":[\"t").append(i % 5).append("\",\"t").append((i + 1) % 5).append("\"]}");
        }
        sb.append("]</payload>");
        return sb.toString();
    }

    private static String buildJsonPipelineXslt() {
        return """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    xmlns:j="http://www.w3.org/2005/xpath-functions"
                    xmlns:array="http://www.w3.org/2005/xpath-functions/array"
                    exclude-result-prefixes="xs j array">
                    <xsl:output method="xml" omit-xml-declaration="yes"/>
                    <xsl:template match="/">
                        <xsl:variable name="raw" select="string(payload)"/>
                        <xsl:variable name="parsed" select="parse-json($raw)"/>
                        <xsl:variable name="xmlTree" select="json-to-xml($raw)"/>
                        <orders parsed-size="{array:size($parsed)}">
                            <xsl:for-each select="$xmlTree/j:array/j:map[j:boolean[@key='priority'] = 'true']">
                                <order id="{j:string[@key='id']}" region="{j:string[@key='region']}"
                                       tags="{count(j:array[@key='tags']/j:string)}">
                                    <xsl:value-of select="j:number[@key='amount']"/>
                                </order>
                            </xsl:for-each>
                        </orders>
                    </xsl:template>
                </xsl:stylesheet>
                """;
    }

    private static String buildGroupingXml(int itemCount, int groupCount) {
        StringBuilder sb = new StringBuilder(itemCount * 56 + 32);
        sb.append("<events>");
        for (int i = 0; i < itemCount; i++) {
            sb.append("<event id=\"").append(i)
              .append("\" grp=\"g").append(String.format("%03d", i % groupCount))
              .append("\" amount=\"").append(((i * 31) % 200) + 1)
              .append("\"/>");
        }
        sb.append("</events>");
        return sb.toString();
    }

    private static String buildGroupingAndIterateXslt() {
        return """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    exclude-result-prefixes="xs">
                    <xsl:output method="xml" omit-xml-declaration="yes"/>
                    <xsl:template match="/">
                        <report>
                            <groups>
                                <xsl:for-each-group select="events/event" group-by="@grp">
                                    <xsl:sort select="current-grouping-key()"/>
                                    <group key="{current-grouping-key()}" count="{count(current-group())}">
                                        <xsl:value-of select="sum(current-group()/@amount)"/>
                                    </group>
                                </xsl:for-each-group>
                            </groups>
                            <xsl:iterate select="events/event">
                                <xsl:param name="runningSum" as="xs:integer" select="0"/>
                                <xsl:param name="maxVal" as="xs:integer" select="0"/>
                                <xsl:param name="highCount" as="xs:integer" select="0"/>
                                <xsl:on-completion>
                                    <totals max="{$maxVal}" high="{$highCount}"><xsl:value-of select="$runningSum"/></totals>
                                </xsl:on-completion>
                                <xsl:variable name="v" select="xs:integer(@amount)"/>
                                <xsl:next-iteration>
                                    <xsl:with-param name="runningSum" select="$runningSum + $v"/>
                                    <xsl:with-param name="maxVal" select="if ($v gt $maxVal) then $v else $maxVal"/>
                                    <xsl:with-param name="highCount" select="$highCount + (if ($v ge 150) then 1 else 0)"/>
                                </xsl:next-iteration>
                            </xsl:iterate>
                        </report>
                    </xsl:template>
                </xsl:stylesheet>
                """;
    }

    private static String buildLogLinesXml(int lineCount) {
        String[] levels = {"INFO", "WARN", "ERROR", "DEBUG"};
        String[] services = {"auth", "billing", "catalog", "gateway", "search"};
        StringBuilder sb = new StringBuilder(lineCount * 100 + 32);
        sb.append("<logs>");
        for (int i = 0; i < lineCount; i++) {
            sb.append("<line>2026-12-16T10:")
              .append(String.format("%02d:%02d", (i / 60) % 60, i % 60))
              .append("Z [").append(levels[i % levels.length]).append("] svc=")
              .append(services[i % services.length])
              .append(" user=u").append(i % 90)
              .append(" ms=").append((i * 13) % 500)
              .append(" tags=alpha,beta").append(i % 7).append(",gamma</line>");
        }
        sb.append("</logs>");
        return sb.toString();
    }

    private static String buildRegexXslt() {
        return """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="xml" omit-xml-declaration="yes"/>
                    <xsl:template match="/">
                        <parsed>
                            <xsl:for-each select="logs/line">
                                <xsl:analyze-string select="."
                                    regex="^([0-9T:\\-]+Z) \\[([A-Z]+)\\] svc=([a-z]+) user=(u[0-9]+) ms=([0-9]+) tags=(.+)$">
                                    <xsl:matching-substring>
                                        <entry ts="{regex-group(1)}" level="{regex-group(2)}"
                                               svc="{regex-group(3)}" user="{regex-group(4)}"
                                               ms="{regex-group(5)}"
                                               tag-count="{count(tokenize(regex-group(6), ','))}">
                                            <xsl:value-of select="tokenize(regex-group(6), ',')[2]"/>
                                        </entry>
                                    </xsl:matching-substring>
                                </xsl:analyze-string>
                            </xsl:for-each>
                        </parsed>
                    </xsl:template>
                </xsl:stylesheet>
                """;
    }

    private static String buildDeepCopyUcaXml(int itemCount) {
        String[] prefixes = {
                "Äpfel", "Apfel", "Öl", "Ofen", "Übung", "Ufer", "Straße", "Strasse",
                "Bär", "Bar", "Chöre", "Chor", "Füße", "Fuss", "Mühle", "Mule"
        };
        StringBuilder sb = new StringBuilder(itemCount * 360 + 32);
        sb.append("<archive>");
        for (int i = 0; i < itemCount; i++) {
            String label = prefixes[i % prefixes.length] + "-" + String.format("%03d", itemCount - i);
            sb.append("<entry id=\"e").append(i).append("\">")
              .append("<label>").append(label).append("</label>")
              .append("<payload version=\"1\" owner=\"team-").append(i % 5).append("\">")
              .append("<l1 a=\"1\"><l2 b=\"2\"><l3 c=\"3\"><l4 d=\"4\">")
              .append("<l5 code=\"x").append(i).append("\">")
              .append("<meta key=\"k1\">v").append(i).append("</meta>")
              .append("<meta key=\"k2\">d").append(i % 11).append("</meta>")
              .append("</l5></l4></l3></l2></l1>")
              .append("</payload></entry>");
        }
        sb.append("</archive>");
        return sb.toString();
    }

    private static String buildDeepCopyUcaSortXslt() {
        return """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="xml" omit-xml-declaration="yes"/>
                    <xsl:template match="/">
                        <sorted-archive>
                            <xsl:for-each select="archive/entry">
                                <xsl:sort select="label"
                                          collation="http://www.w3.org/2013/collation/UCA?lang=de;strength=secondary"/>
                                <xsl:sort select="@id"/>
                                <item id="{@id}" label="{label}">
                                    <xsl:copy-of select="payload"/>
                                </item>
                            </xsl:for-each>
                        </sorted-archive>
                    </xsl:template>
                </xsl:stylesheet>
                """;
    }
}
