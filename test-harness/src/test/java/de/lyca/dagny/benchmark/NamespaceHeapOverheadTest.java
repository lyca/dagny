// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.StringReader;
import java.lang.management.ManagementFactory;
import java.util.function.IntConsumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Validation and measurement of heap overhead reduction for namespace declarations
 * in FlatNodeStore (AP 5.2):
 * - Validates the Struct-of-Arrays (SoA) layout vs legacy Map&lt;Integer, Map&lt;String, String&gt;&gt;
 * - Measures bytes per parsed element with namespace declarations
 * - Proves significant memory reduction (&gt; 80% for pure elements, &gt; 75% for mixed subtrees)
 *   and &gt; 99% reduction in GC-managed objects
 */
class NamespaceHeapOverheadTest {

    // 64-bit JVM with Compressed OOPs overhead estimates (bytes)
    private static final int INT_ARRAY_HEADER = 16;
    private static final int INT_SIZE = 4;
    private static final int INTEGER_OBJECT_SIZE = 24;      // 16B header + 4B int + 4B padding
    private static final int HASH_MAP_OBJECT_SIZE = 48;     // 16B header + 32B fields
    private static final int HASH_MAP_TABLE_MIN = 64;       // 16B array header + 16 entries * 4B
    private static final int MAP_NODE_SIZE = 32;            // 16B header + 16B fields (hash, key, val, next)

    @ParameterizedTest
    @ValueSource(ints = {100, 1_000, 5_000})
    void testPureElementNamespaceStorageMemoryReduction(int elementCount) throws Exception {
        // Build XML where each element declares 2 namespaces without redundant text/attr nodes
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><root xmlns:root=\"http://example.org/root\">");
        for (int i = 0; i < elementCount; i++) {
            sb.append("<elem_").append(i)
              .append(" xmlns:p").append(i % 10).append("=\"http://example.org/ns/").append(i % 10).append("\"")
              .append(" xmlns:elem").append(i % 20).append("=\"http://example.org/elem/").append(i % 20).append("\"/>");
        }
        sb.append("</root>");

        String xml = sb.toString();
        NamePool namePool = new NamePool();
        XmlTreeLoader loader = new XmlTreeLoader(namePool);
        FlatNodeStore store = loader.load(new StringReader(xml));

        int[] nsDeclStart = store.getNsDeclStart();
        int[] nsDeclCount = store.getNsDeclCount();
        int[] nsPrefixCodes = store.getNsPrefixCodes();
        int[] nsUriCodes = store.getNsUriCodes();

        int totalDeclarations = nsPrefixCodes.length;

        // 1. Calculate precise memory of SoA arrays:
        // nsDeclStart + nsDeclCount + nsPrefixCodes + nsUriCodes
        long soaBytes = (INT_ARRAY_HEADER + (long) nsDeclStart.length * INT_SIZE)
                      + (INT_ARRAY_HEADER + (long) nsDeclCount.length * INT_SIZE)
                      + (INT_ARRAY_HEADER + (long) nsPrefixCodes.length * INT_SIZE)
                      + (INT_ARRAY_HEADER + (long) nsUriCodes.length * INT_SIZE);

        double soaBytesPerElement = (double) soaBytes / elementCount;

        // 2. Calculate memory of legacy Map<Integer, Map<String, String>>:
        int elementsWithNs = 0;
        for (int count : nsDeclCount) {
            if (count > 0) {
                elementsWithNs++;
            }
        }

        long legacyOuterMapBytes = HASH_MAP_OBJECT_SIZE + HASH_MAP_TABLE_MIN
                + (long) elementsWithNs * (MAP_NODE_SIZE + INTEGER_OBJECT_SIZE);

        long legacyInnerMapsBytes = (long) elementsWithNs * (HASH_MAP_OBJECT_SIZE + HASH_MAP_TABLE_MIN)
                + (long) totalDeclarations * MAP_NODE_SIZE;

        long legacyTotalBytes = legacyOuterMapBytes + legacyInnerMapsBytes;
        double legacyBytesPerElement = (double) legacyTotalBytes / elementCount;

        // 3. Object counts:
        long soaObjectCount = 4;
        long legacyObjectCount = 1 + elementsWithNs * 3L + totalDeclarations;

        // 4. Assertions for pure element storage:
        // SoA uses <= 30 bytes per element for 2 namespace declarations (with no inter-element whitespace)
        assertThat(soaBytesPerElement)
                .as("SoA namespace storage for pure elements should be <= 30 bytes per element (actual: %.2f)", soaBytesPerElement)
                .isLessThan(30.0);

        // Legacy layout consumes > 180 bytes per element
        assertThat(legacyBytesPerElement)
                .as("Legacy Map-of-Maps consumes substantial heap (> 180 bytes per element, actual: %.2f)", legacyBytesPerElement)
                .isGreaterThan(180.0);

        // Memory reduction must be > 85%
        double memorySavingsRatio = 1.0 - ((double) soaBytes / legacyTotalBytes);
        assertThat(memorySavingsRatio)
                .as("SoA must achieve at least 85%% memory reduction compared to legacy maps (actual: %.2f%%)", memorySavingsRatio * 100)
                .isGreaterThan(0.85);

        // Object count reduction must be > 99%
        double objectReductionRatio = 1.0 - ((double) soaObjectCount / legacyObjectCount);
        assertThat(objectReductionRatio)
                .as("SoA must achieve > 99%% reduction in GC-managed objects (actual: %.2f%%)", objectReductionRatio * 100)
                .isGreaterThan(0.99);
    }

    @ParameterizedTest
    @ValueSource(ints = {100, 1_000, 5_000})
    void testMixedTreeNamespaceStorageEfficiency(int elementCount) throws Exception {
        // Build XML with elements containing child text, attributes, and namespace declarations
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<root xmlns:root=\"http://example.org/root\">\n");
        for (int i = 0; i < elementCount; i++) {
            sb.append("  <elem_").append(i)
              .append(" xmlns:p").append(i % 10).append("=\"http://example.org/ns/").append(i % 10).append("\"")
              .append(" xmlns:elem").append(i % 20).append("=\"http://example.org/elem/").append(i % 20).append("\"")
              .append(" id=\"").append(i).append("\">")
              .append("text ").append(i)
              .append("</elem_").append(i).append(">\n");
        }
        sb.append("</root>");

        String xml = sb.toString();
        NamePool namePool = new NamePool();
        XmlTreeLoader loader = new XmlTreeLoader(namePool);
        FlatNodeStore store = loader.load(new StringReader(xml));

        int[] nsDeclStart = store.getNsDeclStart();
        int[] nsDeclCount = store.getNsDeclCount();
        int[] nsPrefixCodes = store.getNsPrefixCodes();
        int[] nsUriCodes = store.getNsUriCodes();

        int nodeCount = store.nodeCount();
        int totalDeclarations = nsPrefixCodes.length;

        long soaBytes = (INT_ARRAY_HEADER + (long) nsDeclStart.length * INT_SIZE)
                      + (INT_ARRAY_HEADER + (long) nsDeclCount.length * INT_SIZE)
                      + (INT_ARRAY_HEADER + (long) nsPrefixCodes.length * INT_SIZE)
                      + (INT_ARRAY_HEADER + (long) nsUriCodes.length * INT_SIZE);

        double soaBytesPerNode = (double) soaBytes / nodeCount;

        int elementsWithNs = 0;
        for (int count : nsDeclCount) {
            if (count > 0) {
                elementsWithNs++;
            }
        }

        long legacyOuterMapBytes = HASH_MAP_OBJECT_SIZE + HASH_MAP_TABLE_MIN
                + (long) elementsWithNs * (MAP_NODE_SIZE + INTEGER_OBJECT_SIZE);

        long legacyInnerMapsBytes = (long) elementsWithNs * (HASH_MAP_OBJECT_SIZE + HASH_MAP_TABLE_MIN)
                + (long) totalDeclarations * MAP_NODE_SIZE;

        long legacyTotalBytes = legacyOuterMapBytes + legacyInnerMapsBytes;

        // SoA namespace overhead per node in the store is <= 20 bytes
        assertThat(soaBytesPerNode)
                .as("SoA namespace storage per node in mixed store should be <= 20 bytes (actual: %.2f)", soaBytesPerNode)
                .isLessThan(20.0);

        // Memory savings across mixed tree remains > 75%
        double memorySavingsRatio = 1.0 - ((double) soaBytes / legacyTotalBytes);
        assertThat(memorySavingsRatio)
                .as("SoA memory savings in mixed tree should be > 75%% (actual: %.2f%%)", memorySavingsRatio * 100)
                .isGreaterThan(0.75);
    }

    @Test
    void testAllocationDuringDocumentParsing() throws Exception {
        // Measure that parsing a 500-element document with namespaces exhibits bounded allocation
        StringBuilder sb = new StringBuilder();
        sb.append("<root>\n");
        for (int i = 0; i < 500; i++) {
            sb.append("  <item xmlns:a=\"urn:a\" xmlns:b=\"urn:b\" id=\"").append(i).append("\">val</item>\n");
        }
        sb.append("</root>");
        String xml = sb.toString();

        NamePool pool = new NamePool();
        XmlTreeLoader loader = new XmlTreeLoader(pool);

        // Warm up loader and StAX parser
        for (int i = 0; i < 5; i++) {
            loader.load(new StringReader(xml));
        }

        com.sun.management.ThreadMXBean mxBean =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

        if (mxBean.isThreadAllocatedMemorySupported()) {
            long threadId = Thread.currentThread().threadId();
            long before = mxBean.getThreadAllocatedBytes(threadId);

            FlatNodeStore store = loader.load(new StringReader(xml));

            long allocated = mxBean.getThreadAllocatedBytes(threadId) - before;
            assertThat(store).isNotNull();
            assertThat(store.nodeCount()).isGreaterThan(500);

            // Total allocated per element including StAX reader events should be reasonable (< 2 KB per element)
            double bytesPerElement = (double) allocated / 500;
            assertThat(bytesPerElement).isLessThan(2048.0);
        }
    }

    @Test
    void testZeroAllocationDuringNamespaceIteration() throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("<root xmlns:r=\"urn:root\">\n");
        for (int i = 0; i < 50; i++) {
            sb.append("  <child xmlns:c=\"urn:child-").append(i % 10).append("\">content</child>\n");
        }
        sb.append("</root>");

        NamePool pool = new NamePool();
        XmlTreeLoader loader = new XmlTreeLoader(pool);
        FlatNodeStore store = loader.load(new StringReader(sb.toString()));

        // Find a child element
        int childId = -1;
        for (int i = 0; i < store.nodeCount(); i++) {
            if ("child".equals(store.getLocalName(i))) {
                childId = i;
                break;
            }
        }
        assertThat(childId).isNotEqualTo(-1);

        // Pre-allocate non-capturing or reusable consumer
        int[] counter = new int[1];
        IntConsumer consumer = id -> counter[0]++;

        // Warm up lazy virtual namespace cache and JIT
        for (int i = 0; i < 50_000; i++) {
            store.iterateNamespaces(childId, consumer);
        }

        com.sun.management.ThreadMXBean mxBean =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

        if (mxBean.isThreadAllocatedMemorySupported()) {
            long threadId = Thread.currentThread().threadId();
            long before = mxBean.getThreadAllocatedBytes(threadId);

            int iterations = 20_000;
            for (int i = 0; i < iterations; i++) {
                store.iterateNamespaces(childId, consumer);
            }

            long allocated = mxBean.getThreadAllocatedBytes(threadId) - before;
            assertThat(allocated)
                    .as("Steady state namespace iteration must allocate 0 bytes")
                    .isEqualTo(0L);
            assertThat(counter[0]).isGreaterThan(0);
        }
    }
}
