// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStore;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.SequenceTypeParser;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class TransformResourceTrackerTest {

    private static MemorySegmentNodeStore buildSharedOffHeapStore(String text) {
        MemorySegmentNodeStoreBuilder b = MemorySegmentNodeStore.builder();
        b.startDocument();
        b.startElement("root");
        b.addText(text);
        b.endElement();
        b.endDocument();
        return b.buildShared();
    }

    @Test
    void testRetainsNodeStoresThroughPartialApplyTypeCoercionAndClosesUnretained() {
        try (MemorySegmentNodeStore storeA = buildSharedOffHeapStore("A");
             MemorySegmentNodeStore storeB = buildSharedOffHeapStore("B");
             MemorySegmentNodeStore storeUnused = buildSharedOffHeapStore("Unused")) {
            NodeItem nodeA = new NodeItem(storeA, storeA.getDocumentElement());
            NodeItem nodeB = new NodeItem(storeB, storeB.getDocumentElement());

            FunctionItem innerFn = new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return nodeB;
                }

                @Override
                public int arity() {
                    return 2;
                }

                @Override
                public void collectRetainedNodeStores(Set<NodeStore> out, Set<Object> visited) {
                    TransformResourceTracker.collectFromSequence(nodeB, out, visited);
                }
            };

            FunctionItem partial = HofRuntimeHelper.partialApply(innerFn, new Sequence[]{ArrayItem.of(nodeA), null});
            SequenceType fnType = SequenceTypeParser.parse("function(xs:string) as xs:string");
            Sequence coercedSeq = TypeValidator.validateAndCoerceFunctionReturn("test", partial, fnType);

            MapItem envelope = MapItem.of(StringValue.of("fn"), coercedSeq);
            Set<NodeStore> retained = TransformResourceTracker.collectNodeStores(envelope);
            assertThat(retained).containsExactlyInAnyOrder(storeA, storeB);

            TransformResourceTracker tracker = new TransformResourceTracker();
            tracker.track(storeA);
            tracker.track(storeB);
            tracker.track(storeUnused);
            tracker.closeUnretained(retained);

            assertThat(storeA.isClosed()).isFalse();
            assertThat(storeB.isClosed()).isFalse();
            assertThat(storeUnused.isClosed()).isTrue();
        }
    }

    @Test
    void testCyclicFunctionItemGraphTerminatesSafely() {
        try (MemorySegmentNodeStore store = buildSharedOffHeapStore("Cycle")) {
            NodeItem node = new NodeItem(store, store.getDocumentElement());
            AtomicReference<FunctionItem> refB = new AtomicReference<>();

            FunctionItem fnA = new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return Sequence.empty();
                }

                @Override
                public void collectRetainedNodeStores(Set<NodeStore> out, Set<Object> visited) {
                    TransformResourceTracker.collectFromSequence(refB.get(), out, visited);
                }
            };
            FunctionItem fnB = new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return Sequence.empty();
                }

                @Override
                public void collectRetainedNodeStores(Set<NodeStore> out, Set<Object> visited) {
                    TransformResourceTracker.collectFromSequence(fnA, out, visited);
                    TransformResourceTracker.collectFromSequence(node, out, visited);
                }
            };
            refB.set(fnB);

            Set<NodeStore> retained = TransformResourceTracker.collectNodeStores(fnA);
            assertThat(retained).containsExactly(store);
        }
    }
}
