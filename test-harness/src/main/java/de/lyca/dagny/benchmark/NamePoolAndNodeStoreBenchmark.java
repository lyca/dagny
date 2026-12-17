// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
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

import java.io.StringReader;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

/**
 * JMH Microbenchmark for NamePool and FlatNodeStore operations:
 * - Zero-boxing array-backed lookups (getLocalName, getUri, getPrefix) vs legacy Map-based lookups
 * - Bit-packed fingerprint generation with overflow guard
 * - Struct-of-Arrays (SoA) namespace iteration and in-scope resolution
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class NamePoolAndNodeStoreBenchmark {

    private NamePool namePool;
    private FlatNodeStore nodeStore;

    private int targetNameCode;
    private int targetLocalNameCode;
    private int targetUriCode;
    private int targetPrefixCode;
    private String targetUri;
    private String targetLocalName;
    private String targetPrefix;

    private int targetNodeId;

    // Legacy baseline for comparison: ConcurrentHashMap<Integer, String> with autoboxing
    private ConcurrentHashMap<Integer, String> legacyCodeToLocalName;

    // Reusable zero-allocation IntConsumer for namespace iteration benchmarks
    private static final class IntAccumulator implements IntConsumer {
        private int sum;

        void reset() {
            sum = 0;
        }

        int get() {
            return sum;
        }

        @Override
        public void accept(int value) {
            sum += value;
        }
    }

    private final IntAccumulator namespaceAccumulator = new IntAccumulator();

    public NamePool namePool() {
        return namePool;
    }

    public FlatNodeStore nodeStore() {
        return nodeStore;
    }

    public int targetNameCode() {
        return targetNameCode;
    }

    public int targetLocalNameCode() {
        return targetLocalNameCode;
    }

    public int targetUriCode() {
        return targetUriCode;
    }

    public int targetPrefixCode() {
        return targetPrefixCode;
    }

    public int targetNodeId() {
        return targetNodeId;
    }

    public String targetUri() {
        return targetUri;
    }

    public String targetLocalName() {
        return targetLocalName;
    }

    public String targetPrefix() {
        return targetPrefix;
    }

    @Setup
    public void setup() throws Exception {
        namePool = new NamePool();
        legacyCodeToLocalName = new ConcurrentHashMap<>();

        // Register 2,000 distinct QNames to populate the NamePool dynamic arrays
        for (int i = 0; i < 2000; i++) {
            String prefix = "p" + (i % 50);
            String uri = "http://example.org/ns" + (i % 50);
            String local = "element_" + i;
            int code = namePool.allocate(prefix, uri, local);
            legacyCodeToLocalName.put(code, local);
        }

        int targetIdx = 500;
        targetPrefix = "p" + (targetIdx % 50);
        targetUri = "http://example.org/ns" + (targetIdx % 50);
        targetLocalName = "element_" + targetIdx;

        targetNameCode = namePool.allocate(targetPrefix, targetUri, targetLocalName);
        targetLocalNameCode = namePool.getLocalNameCode(targetNameCode);
        targetUriCode = namePool.getUriCode(targetNameCode);
        targetPrefixCode = namePool.getPrefixCode(targetNameCode);

        // Build an XML tree with nested namespace scopes (root -> section -> item)
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<root xmlns:root=\"http://example.org/root\" xmlns:common=\"http://example.org/common\">\n");
        for (int i = 0; i < 50; i++) {
            xml.append("  <section xmlns:sec=\"http://example.org/sec/").append(i).append("\" id=\"").append(i).append("\">\n");
            for (int j = 0; j < 10; j++) {
                xml.append("    <item xmlns:item=\"http://example.org/item/").append(j).append("\">Value ").append(i).append(":").append(j).append("</item>\n");
            }
            xml.append("  </section>\n");
        }
        xml.append("</root>");

        XmlTreeLoader loader = new XmlTreeLoader(namePool);
        nodeStore = loader.load(new StringReader(xml.toString()));

        // Target an inner element node with multiple in-scope namespace declarations
        targetNodeId = -1;
        for (int i = 0; i < nodeStore.nodeCount(); i++) {
            if ("item".equals(nodeStore.getLocalName(i))) {
                targetNodeId = i;
                break;
            }
        }
        if (targetNodeId == -1) {
            targetNodeId = nodeStore.getDocumentNode();
        }
    }

    /**
     * Array-backed QNameEntry lookup (zero-boxing).
     */
    @Benchmark
    public String namePoolGetLocalName() {
        return namePool.getLocalName(targetNameCode);
    }

    /**
     * Direct localNameArray lookup (zero-boxing).
     */
    @Benchmark
    public String namePoolGetLocalNameByCode() {
        return namePool.getLocalNameByCode(targetLocalNameCode);
    }

    /**
     * Direct uriArray lookup (zero-boxing).
     */
    @Benchmark
    public String namePoolGetUriByCode() {
        return namePool.getUriByCode(targetUriCode);
    }

    /**
     * Array-backed URI lookup via QNameEntry (zero-boxing).
     */
    @Benchmark
    public String namePoolGetUri() {
        return namePool.getUri(targetNameCode);
    }

    /**
     * Direct prefixArray lookup (zero-boxing).
     */
    @Benchmark
    public String namePoolGetPrefixByCode() {
        return namePool.getPrefixByCode(targetPrefixCode);
    }

    /**
     * Direct prefix lookup via QNameEntry (zero-boxing).
     */
    @Benchmark
    public String namePoolGetPrefix() {
        return namePool.getPrefix(targetNameCode);
    }

    /**
     * Fingerprint computation from nameCode (fast bit-shift/mask).
     */
    @Benchmark
    public int namePoolGetFingerprint() {
        return namePool.getFingerprint(targetNameCode);
    }

    /**
     * Fingerprint lookup from URI and local name Strings with overflow guard check.
     */
    @Benchmark
    public int namePoolGetFingerprintByStrings() {
        return namePool.getFingerprint(targetUri, targetLocalName);
    }

    /**
     * Legacy Map-based lookup baseline (demonstrates boxing cost: int -> Integer).
     */
    @Benchmark
    public String legacyBoxedConcurrentMapGet() {
        return legacyCodeToLocalName.get(targetNameCode);
    }

    /**
     * FlatNodeStore getLocalName for a node ID (zero boxing).
     */
    @Benchmark
    public String nodeStoreGetLocalName() {
        return nodeStore.getLocalName(targetNodeId);
    }

    /**
     * FlatNodeStore getFingerprint for a node ID (zero boxing).
     */
    @Benchmark
    public int nodeStoreGetFingerprint() {
        return nodeStore.getFingerprint(targetNodeId);
    }

    /**
     * FlatNodeStore iterateNamespaces via SoA and virtual namespace nodes (zero allocation).
     */
    @Benchmark
    public int nodeStoreIterateNamespaces() {
        namespaceAccumulator.reset();
        nodeStore.iterateNamespaces(targetNodeId, namespaceAccumulator);
        return namespaceAccumulator.get();
    }

    /**
     * Direct consumer iteration (for unit/allocation tests).
     */
    public void nodeStoreIterateNamespaces(IntConsumer consumer) {
        nodeStore.iterateNamespaces(targetNodeId, consumer);
    }

    /**
     * In-scope namespaces resolution via parent traversal.
     */
    @Benchmark
    public Map<String, String> nodeStoreGetInScopeNamespaces() {
        return nodeStore.getInScopeNamespaces(targetNodeId);
    }

    /**
     * AxisNavigator NAMESPACE axis navigation with reusable zero-allocation IntConsumer.
     */
    @Benchmark
    public int axisNavigatorNamespaceIteration() {
        namespaceAccumulator.reset();
        AxisNavigator.iterate(AxisKind.NAMESPACE, nodeStore, targetNodeId, NodeFilters.anyNode(), namespaceAccumulator);
        return namespaceAccumulator.get();
    }
}
