// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.dispatch.DispatchResult;
import de.lyca.dagny.compiler.xslt.dispatch.TemplateDispatcher;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import java.io.StringReader;
import java.util.concurrent.TimeUnit;

/**
 * JMH Microbenchmark for indexed template dispatch in stylesheets with varying rule counts
 * (10, 50, 200 rules) on deeply nested XML trees.
 * Verifies O(1) runtime scaling for name-specific element matches and zero allocations.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class TemplateDispatchBenchmark {

    @Param({"10", "50", "200"})
    private int ruleCount = 50;

    private FlatNodeStore dagnyStore;
    private TemplateDispatcher dispatcher;
    private CompiledStylesheet compiledStylesheet;
    private StringBuilder outputBuffer;
    private int targetNodeId;
    private int[] targetNodeIds;

    public void setRuleCount(int ruleCount) {
        this.ruleCount = ruleCount;
    }

    public int ruleCount() {
        return ruleCount;
    }

    public TemplateDispatcher dispatcher() {
        return dispatcher;
    }

    public FlatNodeStore dagnyStore() {
        return dagnyStore;
    }

    public int targetNodeId() {
        return targetNodeId;
    }

    public int[] targetNodeIds() {
        return targetNodeIds;
    }

    public CompiledStylesheet compiledStylesheet() {
        return compiledStylesheet;
    }

    @Setup
    public void setup() throws Exception {
        // Construct a deeply nested XML tree (depth 20) with ruleCount specific leaf elements
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<root>\n");

        int depth = 20;
        for (int d = 0; d < depth; d++) {
            xml.append("  <level_").append(d).append(">\n");
        }
        xml.append("    <container>\n");
        for (int i = 0; i < ruleCount; i++) {
            xml.append("      <node_").append(i).append(" id=\"").append(i).append("\">Value ").append(i).append("</node_").append(i).append(">\n");
        }
        xml.append("    </container>\n");
        for (int d = depth - 1; d >= 0; d--) {
            xml.append("  </level_").append(d).append(">\n");
        }
        xml.append("</root>");

        XmlTreeLoader loader = new XmlTreeLoader();
        dagnyStore = loader.load(new StringReader(xml.toString()));

        // Build Stylesheet with ruleCount name-specific template rules
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:template match="/">
                    <output>
                      <xsl:apply-templates select="//container/*"/>
                    </output>
                  </xsl:template>
                """);

        for (int i = 0; i < ruleCount; i++) {
            xslt.append("  <xsl:template match=\"node_").append(i).append("\" name=\"rule_").append(i).append("\">\n")
                .append("    <out-").append(i).append("><xsl:value-of select=\".\"/></out-").append(i).append(">\n")
                .append("  </xsl:template>\n");
        }
        xslt.append("</xsl:stylesheet>\n");

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt.toString()));

        dispatcher = new TemplateDispatcher(stylesheet);
        BytecodeCompiler compiler = new BytecodeCompiler();
        compiledStylesheet = compiler.compile(stylesheet);
        outputBuffer = new StringBuilder(Math.max(2048, ruleCount * 48 + 64));

        // Find target node IDs in the store
        targetNodeIds = new int[ruleCount];
        int targetIdx = ruleCount / 2;
        int docId = dagnyStore.getDocumentNode();

        // Collect node_0 .. node_{R-1}
        for (int i = 0; i < dagnyStore.nodeCount(); i++) {
            String local = dagnyStore.getLocalName(i);
            if (local != null && local.startsWith("node_")) {
                try {
                    int num = Integer.parseInt(local.substring("node_".length()));
                    if (num < ruleCount) {
                        targetNodeIds[num] = i;
                    }
                } catch (NumberFormatException ignored) {}
            }
        }
        targetNodeId = targetNodeIds[targetIdx];
    }

    /**
     * Microbenchmark for O(1) indexed template dispatch on a specific element node.
     */
    @Benchmark
    public DispatchResult dispatchNameSpecificElement() {
        return dispatcher.dispatch(dagnyStore, targetNodeId, null);
    }

    /**
     * Benchmark dispatching all element rules in a batch.
     */
    @Benchmark
    public void dispatchDeepBatch(Blackhole bh) {
        int[] ids = targetNodeIds;
        for (int id : ids) {
            bh.consume(dispatcher.dispatch(dagnyStore, id, null));
        }
    }

    /**
     * Benchmark compiled bytecode transformation end-to-end using a pre-sized reusable
     * {@link StringBuilder} to avoid {@link java.io.StringWriter} resizing and synchronization noise.
     */
    @Benchmark
    public String compiledBytecodeTransform() {
        outputBuffer.setLength(0);
        XmlSerializer serializer = new XmlSerializer(outputBuffer);
        compiledStylesheet.transform(dagnyStore, serializer);
        return outputBuffer.toString();
    }
}
