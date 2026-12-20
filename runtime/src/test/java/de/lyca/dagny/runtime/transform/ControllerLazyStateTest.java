// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ControllerLazyStateTest {

    private static Object getField(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    @Test
    @DisplayName("Fresh Controller and read-only fast paths allocate zero lazy maps, stacks, or helpers")
    void testZeroLazyAllocationsOnFreshControllerAndReadFastPaths() throws Exception {
        Controller c = new Controller();

        // Read-only fast paths must not trigger any lazy allocations
        assertThat(c.getDocument("file:///missing.xml")).isNull();
        assertThat(c.hasDocumentCache()).isFalse();
        assertThat(c.getCachedFunctionResult("fn#1")).isNull();
        assertThat(c.hasTrackedResources()).isFalse();
        assertThat(c.isInTryBlock()).isFalse();
        assertThat(c.currentTryScope()).isNull();
        assertThat(c.<Object>getAttachment("missing")).isNull();
        assertThat(c.getSuppliedParameter("p")).isNull();
        assertThat(c.hasSuppliedParameters()).isFalse();
        assertThat(c.getCollectionUris("urn:c")).isNull();
        assertThat(c.hasCollections()).isFalse();
        assertThat(c.getResource("urn:r")).isNull();
        assertThat(c.hasResources()).isFalse();
        assertThat(c.isKeyEvaluating("k")).isFalse();
        assertThat(c.currentKeys()).isEmpty();
        assertThat(c.currentAccumulators()).isEmpty();
        assertThat(c.hasActiveFunctions()).isFalse();
        assertThat(c.getSyntheticItem(TransientNodeRegistry.SYNTHETIC_ID_START + 1)).isNull();
        assertThat(c.isVariableEvaluating("v")).isFalse();
        assertThat(c.baseUri()).isNull();
        assertThat(c.isBackwardsCompatible()).isFalse();
        assertThat(c.peekBackwardsCompatible()).isNull();
        assertThat(c.hasStreamContext()).isFalse();
        assertThat(c.streamContext()).isNull();
        assertThat(c.popStreamCopyElement()).isFalse();
        assertThat(c.popStreamCopyKind()).isNull();
        assertThat(c.regexGroup(1)).isEmpty();
        assertThat(c.currentPackageStylesheet()).isNull();
        assertThat(c.peekPrecedence(-1)).isEqualTo(-1);
        assertThat(c.isFocusReset()).isFalse();
        assertThat(c.pinnedCurrentItem()).isNull();
        assertThat(c.hasPinnedCurrentBarrier()).isFalse();
        c.checkReadUriAllowed("file:///any.xml");
        c.closeTransformResources(Set.of());

        // Stylesheet attachment fast-path also must not allocate aux/attachments map
        Object dummyStylesheet = new Object();
        c.setAttachment("stylesheet", dummyStylesheet);
        assertThat(c.<Object>getAttachment("stylesheet")).isSameAs(dummyStylesheet);

        // Verify aux holder and dynamicContext are still null
        assertThat(getField(c, "aux")).isNull();
        assertThat(getField(c, "dynamicContext")).isNull();

        // Lazy dynamicContext materializes once and stays fixed for the transform
        java.time.OffsetDateTime firstTs = c.currentDateTime();
        assertThat(getField(c, "dynamicContext")).isNotNull();
        assertThat(c.currentDateTime()).isSameAs(firstTs);
        assertThat(c.dynamicContext().currentDateTime()).isSameAs(firstTs);
        assertThat(c.implicitTimezone()).isEqualTo(firstTs.getOffset());

        // Verify all lazy stacks/arrays in ControllerExecutionStacks are still null
        ControllerExecutionStacks stacks = c.stacks();
        for (String fieldName : List.of(
                "modeStack", "ruleStack", "iterPosStack", "iterSizeStack", "iterItemStack",
                "xsltCurrentItemStack", "focusResetStack", "iterateStack", "baseUriStack",
                "regexGroupStack", "groupingStack", "mergeStack", "precedenceStack",
                "minPrecedenceStack", "ruleRankStack", "declarationIdStack", "priorityStack",
                "defaultCollationStack", "backwardsCompatibleStack", "packageStylesheetStack",
                "resultDocUriStack", "serializerStack", "streamContextStack",
                "streamContextBarrierStack", "streamCopyElementStack")) {
            assertThat(getField(stacks, fieldName))
                    .as("ControllerExecutionStacks.%s should remain null", fieldName)
                    .isNull();
        }

        // Verify all lazy fields in FrameManager are still null
        FrameManager fm = c.frameManager();
        for (String fieldName : List.of(
                "scopePool", "templatePool", "pendingParamsStack", "pendingTunnelParamsStack",
                "nextFrameParams", "nextFrameTunnelParams", "tunnelStack",
                "currentlyEvaluatingVariables", "templateFrameStack", "templateContextNodeStack")) {
            assertThat(getField(fm, fieldName))
                    .as("FrameManager.%s should remain null", fieldName)
                    .isNull();
        }

        // Reset on untouched controller must also not allocate anything
        c.reset();
        assertThat(getField(c, "aux")).isNull();
        assertThat(c.<Object>getAttachment("stylesheet")).isNull();
    }

    @Test
    @DisplayName("Stylesheet attachment migrates cleanly into attachments map when materialized")
    void testStylesheetAttachmentMigration() {
        Controller c = new Controller();
        Object sheet = new Object();
        c.setAttachment("stylesheet", sheet);
        assertThat(c.<Object>getAttachment("stylesheet")).isSameAs(sheet);

        // Materializing via another attachment preserves stylesheet entry
        c.setAttachment("other", "val");
        assertThat(c.<Object>getAttachment("stylesheet")).isSameAs(sheet);
        assertThat(c.<Object>getAttachment("other")).isEqualTo("val");
        assertThat(c.attachments()).containsEntry("stylesheet", sheet).containsEntry("other", "val");

        c.setAttachment("stylesheet", null);
        assertThat(c.<Object>getAttachment("stylesheet")).isNull();
        assertThat(c.attachments()).doesNotContainKey("stylesheet");
    }

    @Test
    @DisplayName("TryScope snapshot and rollback handle partially uninitialized stacks cleanly")
    void testTryScopeRollbackWithPartiallyUninitializedStacks() throws Exception {
        Controller c = new Controller();
        XmlSerializer origSer = new XmlSerializer(new StringWriter());

        // Enter try when ALL stacks in ControllerExecutionStacks and FrameManager are still null
        c.enterTryScope(origSer, true);

        // Mutate only a subset of stacks inside try
        c.pushBaseUri("http://example.com/a.xsl");
        c.pushPrecedence(5);
        c.pushPriority(2.5);
        c.pushRegexGroups(new String[]{"match", "g1"});
        c.pushDefaultCollation("http://example.com/collation");
        c.pushPendingParams();
        c.tunnelStack().push(Map.of("k", StringValue.of("v")));
        c.pushIteration(1, 4, StringValue.of("item"));

        // Verify untouched stacks are still null even after snapshot and partial mutations
        ControllerExecutionStacks stacks = c.stacks();
        assertThat(getField(stacks, "mergeStack")).isNull();
        assertThat(getField(stacks, "groupingStack")).isNull();
        assertThat(getField(stacks, "streamContextStack")).isNull();
        assertThat(getField(stacks, "iterateStack")).isNull();

        // Rollback must unwind mutated stacks and leave untouched stacks null
        XmlSerializer restored = c.rollbackTryScope(new RuntimeException("boom"));
        assertThat(restored).isSameAs(origSer);
        assertThat(c.baseUri()).isNull();
        assertThat(c.precedenceDepth()).isZero();
        assertThat(c.priorityDepth()).isZero();
        assertThat(c.regexGroup(1)).isEmpty();
        assertThat(c.defaultCollation()).isNull();
        assertThat(c.currentPosition()).isZero();
        assertThat(c.currentSize()).isZero();
        assertThat(c.tunnelStack()).hasSize(1);
        assertThat(c.pendingParamsStack()).hasSize(1);
        assertThat(c.pendingTunnelParamsStack()).isEmpty();
        assertThat(getField(stacks, "mergeStack")).isNull();
        assertThat(getField(stacks, "groupingStack")).isNull();
        assertThat(getField(stacks, "streamContextStack")).isNull();
        assertThat(getField(stacks, "iterateStack")).isNull();

        // Snapshot/rollback when NOTHING is mutated inside try
        c.popScope();
        c.enterTryScope(origSer, false);
        c.rollbackTryScope(new RuntimeException("noop"));
        assertThat(c.isInTryBlock()).isFalse();
    }

    @Test
    @DisplayName("All lazy accessors initialize on demand and reset cleanly")
    void testLazyAccessorsAndReset() {
        Controller c = new Controller();

        FlatNodeStoreBuilder b = FlatNodeStore.builder();
        b.startDocument();
        int root = b.startElement("root");
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();

        // Native node in toContextNode does not allocate TransientNodeRegistry
        assertThat(c.toContextNode(store, NodeItem.of(store, root))).isEqualTo(root);
        assertThat(c.resolveStore(store, root)).isSameAs(store);
        assertThat(c.resolveNodeId(root)).isEqualTo(root);

        // Populate lazy structures
        c.documentCache().put("file:///a.xml", store);
        assertThat(c.getDocument("file:///a.xml")).isSameAs(store);
        assertThat(c.hasDocumentCache()).isTrue();

        c.putCachedFunctionResult("fn#1", IntegerValue.of(7));
        assertThat(c.getCachedFunctionResult("fn#1")).isEqualTo(IntegerValue.of(7));

        c.setSuppliedParameters(Map.of("p", StringValue.of("hello")));
        assertThat(c.hasSuppliedParameters()).isTrue();
        assertThat(c.getSuppliedParameter("p")).isEqualTo(StringValue.of("hello"));

        c.registerCollection("urn:col", List.of("file:///a.xml"));
        assertThat(c.hasCollections()).isTrue();
        assertThat(c.getCollectionUris("urn:col")).containsExactly("file:///a.xml");

        c.registerResource("urn:res", Path.of("/tmp/r.txt"), "UTF-8", "text/plain");
        assertThat(c.hasResources()).isTrue();
        assertThat(c.getResource("urn:res").mediaType()).isEqualTo("text/plain");

        c.recordWriteUri("file:///out.xml");
        assertThatThrownBy(() -> c.checkReadUriAllowed("file:///out.xml"))
                .hasMessageContaining("XTDE1500");

        AtomicBoolean closed = new AtomicBoolean(false);
        c.trackResource((AutoCloseable) () -> closed.set(true));
        assertThat(c.hasTrackedResources()).isTrue();

        c.startEvaluatingKey("k1");
        assertThat(c.isKeyEvaluating("k1")).isTrue();
        c.finishEvaluatingKey("k1");
        assertThat(c.isKeyEvaluating("k1")).isFalse();

        // Reset clears per-transform state and closes tracked resources
        c.reset();
        assertThat(closed.get()).isTrue();
        assertThat(c.hasTrackedResources()).isFalse();
        assertThat(c.hasDocumentCache()).isFalse();
        assertThat(c.getDocument("file:///a.xml")).isNull();
        assertThat(c.getCachedFunctionResult("fn#1")).isNull();
        assertThat(c.hasSuppliedParameters()).isFalse();
        assertThat(c.getSuppliedParameter("p")).isNull();
        assertThat(c.isKeyEvaluating("k1")).isFalse();
        // Read conflict tracker was reset
        c.checkReadUriAllowed("file:///out.xml");
    }
}
