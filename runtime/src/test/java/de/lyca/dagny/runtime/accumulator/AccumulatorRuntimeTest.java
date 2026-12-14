// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.accumulator;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.AccumulatorDefinition;
import de.lyca.dagny.runtime.transform.AccumulatorValues;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TransientNodeRegistry;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccumulatorRuntimeTest {

    @Test
    void accumulatorValuesHandlesDenseStorageDynamicGrowthAndSpecialIds() {
        AccumulatorValues preSized = new AccumulatorValues(4);
        assertThat(preSized.size()).isEqualTo(4);
        assertThat(preSized.getBefore(0)).isNull();
        assertThat(preSized.hasBefore(0)).isFalse();

        preSized.setBefore(2, IntegerValue.of(42));
        preSized.setAfter(2, IntegerValue.of(99));
        assertThat(preSized.hasBefore(2)).isTrue();
        assertThat(preSized.hasAfter(2)).isTrue();
        assertThat(preSized.getBefore(2).head().stringValue()).isEqualTo("42");
        assertThat(preSized.getAfter(2).head().stringValue()).isEqualTo("99");

        // Negative, out-of-bounds, virtual namespace, and synthetic IDs must never throw or grow wildly
        int virtualNsId = NodeStore.VIRTUAL_NS_BIT | 1;
        int syntheticId = TransientNodeRegistry.SYNTHETIC_ID_START + 5;
        assertThat(preSized.getBefore(-1)).isNull();
        assertThat(preSized.getAfter(-1)).isNull();
        assertThat(preSized.getBefore(100)).isNull();
        assertThat(preSized.getAfter(100)).isNull();
        assertThat(preSized.getBefore(virtualNsId)).isNull();
        assertThat(preSized.getAfter(virtualNsId)).isNull();
        assertThat(preSized.getBefore(syntheticId)).isNull();
        assertThat(preSized.getAfter(syntheticId)).isNull();

        preSized.setBefore(-1, StringValue.of("ignored"));
        preSized.setAfter(virtualNsId, StringValue.of("ignored"));
        preSized.setBefore(syntheticId, StringValue.of("ignored"));
        assertThat(preSized.size()).isEqualTo(4);

        // Dynamic growth when using default constructor
        AccumulatorValues dynamic = new AccumulatorValues();
        dynamic.setBefore(50, StringValue.of("grown-before"));
        dynamic.setAfter(60, StringValue.of("grown-after"));
        assertThat(dynamic.getBefore(50).head().stringValue()).isEqualTo("grown-before");
        assertThat(dynamic.getAfter(60).head().stringValue()).isEqualTo("grown-after");
        assertThat(dynamic.size()).isGreaterThanOrEqualTo(61);
    }

    @Test
    void iterativeTraversalHandlesDepth10000WithoutStackOverflow() {
        final int depth = 10_000;
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int rootElemId = -1;
        int deepestElemId = -1;
        for (int i = 0; i < depth; i++) {
            int id = builder.startElement("n");
            if (i == 0) {
                rootElemId = id;
            }
            deepestElemId = id;
        }
        for (int i = 0; i < depth; i++) {
            builder.endElement();
        }
        builder.endDocument();
        FlatNodeStore store = builder.build();

        // Accumulator: +1 on element start-tag, +100000 on element end-tag
        AccumulatorDefinition acc = new AccumulatorDefinition() {
            @Override public String name() { return "counter"; }
            @Override public String qnameKey() { return "Q{}counter"; }
            @Override public String asType() { return "xs:integer"; }
            @Override public boolean streamable() { return false; }
            @Override public int importPrecedence() { return 0; }

            @Override
            public Sequence evaluateInitialValue(NodeStore s, int root, Controller ctrl) {
                return IntegerValue.of(0);
            }

            @Override
            public Sequence evaluateStartTag(NodeStore s, int node, Sequence currentVal, Controller ctrl) {
                if (s.getNodeKind(node) == NodeKind.ELEMENT) {
                    long v = Long.parseLong(currentVal.head().stringValue());
                    return IntegerValue.of(v + 1);
                }
                return currentVal;
            }

            @Override
            public Sequence evaluateEndTag(NodeStore s, int node, Sequence currentVal, Controller ctrl) {
                if (s.getNodeKind(node) == NodeKind.ELEMENT) {
                    long v = Long.parseLong(currentVal.head().stringValue());
                    return IntegerValue.of(v + 100_000L);
                }
                return currentVal;
            }
        };

        Controller ctrl = new Controller();
        ctrl.setCurrentAccumulators(List.of(acc));

        int docId = store.getDocumentNode();
        Sequence deepestBefore = AccumulatorRuntime.getAccumulatorValue(ctrl, store, deepestElemId, "counter", false);
        Sequence deepestAfter = AccumulatorRuntime.getAccumulatorValue(ctrl, store, deepestElemId, "counter", true);
        Sequence rootBefore = AccumulatorRuntime.getAccumulatorValue(ctrl, store, rootElemId, "counter", false);
        Sequence rootAfter = AccumulatorRuntime.getAccumulatorValue(ctrl, store, rootElemId, "counter", true);
        Sequence docAfter = AccumulatorRuntime.getAccumulatorValue(ctrl, store, docId, "counter", true);

        assertThat(deepestBefore.head().stringValue()).isEqualTo(String.valueOf(depth));
        assertThat(deepestAfter.head().stringValue()).isEqualTo(String.valueOf(depth + 100_000L));
        assertThat(rootBefore.head().stringValue()).isEqualTo("1");
        assertThat(rootAfter.head().stringValue()).isEqualTo(String.valueOf(depth + (long) depth * 100_000L));
        assertThat(docAfter.head().stringValue()).isEqualTo(String.valueOf(depth + (long) depth * 100_000L));
        assertThat(ctrl.temporaryOutputDepth()).isZero();
    }

    @Test
    void traversalPreservesExactPrePostOrderSkipsAttributesAndTracksTempOutputState() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int root = builder.startElement("root");
        builder.addAttribute("a", "1");
        int child1 = builder.startElement("c1");
        int grand1 = builder.startElement("g1");
        builder.endElement();
        int grand2 = builder.startElement("g2");
        builder.endElement();
        builder.endElement();
        int child2 = builder.startElement("c2");
        builder.addText("txt");
        builder.endElement();
        builder.endElement();
        builder.endDocument();
        FlatNodeStore store = builder.build();

        List<String> events = new ArrayList<>();
        AccumulatorDefinition acc = new AccumulatorDefinition() {
            @Override public String name() { return "trace"; }
            @Override public String qnameKey() { return "Q{}trace"; }
            @Override public String asType() { return "xs:integer"; }
            @Override public boolean streamable() { return false; }
            @Override public int importPrecedence() { return 0; }

            @Override
            public Sequence evaluateInitialValue(NodeStore s, int r, Controller ctrl) {
                return IntegerValue.of(0);
            }

            @Override
            public Sequence evaluateStartTag(NodeStore s, int node, Sequence currentVal, Controller ctrl) {
                assertThat(ctrl.temporaryOutputDepth()).isEqualTo(1);
                assertThat(s.getNodeKind(node)).isNotEqualTo(NodeKind.ATTRIBUTE);
                assertThat(s.getNodeKind(node)).isNotEqualTo(NodeKind.NAMESPACE);
                events.add("start:" + node);
                return IntegerValue.of(Long.parseLong(currentVal.head().stringValue()) + 1);
            }

            @Override
            public Sequence evaluateEndTag(NodeStore s, int node, Sequence currentVal, Controller ctrl) {
                assertThat(ctrl.temporaryOutputDepth()).isEqualTo(1);
                events.add("end:" + node);
                return IntegerValue.of(Long.parseLong(currentVal.head().stringValue()) + 1);
            }
        };

        Controller ctrl = new Controller();
        ctrl.setCurrentAccumulators(List.of(acc));

        int doc = store.getDocumentNode();
        int textNode = store.getFirstChild(child2);
        Sequence res = AccumulatorRuntime.getAccumulatorValue(ctrl, store, doc, "trace", true);

        assertThat(events).containsExactly(
                "start:" + doc,
                "start:" + root,
                "start:" + child1,
                "start:" + grand1, "end:" + grand1,
                "start:" + grand2, "end:" + grand2,
                "end:" + child1,
                "start:" + child2,
                "start:" + textNode, "end:" + textNode,
                "end:" + child2,
                "end:" + root,
                "end:" + doc
        );
        assertThat(res.head().stringValue()).isEqualTo(String.valueOf(events.size()));
        assertThat(ctrl.temporaryOutputDepth()).isZero();
    }

    @Test
    void postDescentSelfReferenceThrowsXTDE3400AndCopyAccumulatorValuesWorks() {
        FlatNodeStoreBuilder b1 = FlatNodeStore.builder();
        b1.startDocument();
        int root1 = b1.startElement("root");
        b1.endElement();
        b1.endDocument();
        FlatNodeStore srcStore = b1.build();

        AccumulatorDefinition badAcc = new AccumulatorDefinition() {
            @Override public String name() { return "selfAfter"; }
            @Override public String qnameKey() { return "Q{}selfAfter"; }
            @Override public String asType() { return "xs:integer"; }
            @Override public boolean streamable() { return false; }
            @Override public int importPrecedence() { return 0; }

            @Override
            public Sequence evaluateInitialValue(NodeStore s, int r, Controller ctrl) {
                return IntegerValue.of(0);
            }

            @Override
            public Sequence evaluateEndTag(NodeStore s, int node, Sequence currentVal, Controller ctrl) {
                return AccumulatorRuntime.getAccumulatorValue(ctrl, s, node, "selfAfter", true);
            }
        };

        Controller ctrl = new Controller();
        ctrl.setCurrentAccumulators(List.of(badAcc));

        assertThatThrownBy(() -> AccumulatorRuntime.getAccumulatorValue(ctrl, srcStore, root1, "selfAfter", true))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("XTDE3400");
        assertThat(ctrl.currentlyEvaluatingPostDescentAccumulator()).isNull();
        assertThat(ctrl.temporaryOutputDepth()).isZero();

        // Copy accumulator values to a new store
        FlatNodeStoreBuilder b2 = FlatNodeStore.builder();
        int dstRoot = b2.startElement("root");
        b2.endElement();
        FlatNodeStore dstStore = b2.build();

        AccumulatorValues srcValues = new AccumulatorValues(srcStore.nodeCount());
        srcValues.setBefore(root1, StringValue.of("before-root"));
        srcValues.setAfter(root1, StringValue.of("after-root"));
        ctrl.putAccumulatorValues(srcStore, "Q{}copied", srcValues);

        AccumulatorRuntime.copyAccumulatorValues(ctrl, srcStore, dstStore, Map.of(root1, dstRoot));
        AccumulatorValues copied = ctrl.getAccumulatorValues(dstStore, "Q{}copied");
        assertThat(copied).isNotNull();
        assertThat(copied.getBefore(dstRoot).head().stringValue()).isEqualTo("before-root");
        assertThat(copied.getAfter(dstRoot).head().stringValue()).isEqualTo("after-root");
    }
}
