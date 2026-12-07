// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.RangeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransformExpressionHelperTest {

    @Test
    void testSelectChildrenAndAttributesViaFingerprints() throws Exception {
        String xml = """
                <root xmlns:x="urn:x" xmlns:y="urn:y" id="r1" x:id="rx">
                  <?item pi?>
                  <item>plain</item>
                  <x:item>fromX</x:item>
                  <y:item>fromY</y:item>
                </root>
                """;
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        int rootId = store.getFirstChild(0);

        Sequence plainChild = TransformExpressionHelper.selectChildByName(null, store, rootId, "item");
        assertThat(plainChild.size()).isEqualTo(1);
        assertThat(plainChild.head().stringValue()).isEqualTo("plain");

        Sequence uriChild = TransformExpressionHelper.selectChildByUriAndLocalName(null, store, rootId, "urn:x", "item");
        assertThat(uriChild.size()).isEqualTo(1);
        assertThat(uriChild.head().stringValue()).isEqualTo("fromX");

        Sequence missingChild = TransformExpressionHelper.selectChildByUriAndLocalName(null, store, rootId, "urn:missing", "nope");
        assertThat(missingChild.isEmpty()).isTrue();
        assertThat(store.getNamePool().findUriCode("urn:missing")).isEqualTo(-1);
        assertThat(store.getNamePool().findLocalNameCode("nope")).isEqualTo(-1);

        Sequence plainAttr = TransformExpressionHelper.selectAttribute(null, store, rootId, "id");
        assertThat(plainAttr).isInstanceOf(NodeItem.class);
        assertThat(plainAttr.size()).isEqualTo(1);
        assertThat(plainAttr.head().stringValue()).isEqualTo("r1");
        assertThat(PathRuntimeHelper.toInitialNodeSequence(plainAttr).head()).isEqualTo(plainAttr);
        Sequence parentFromAttr = PathRuntimeHelper.stepName(
                PathRuntimeHelper.toInitialNodeSequence(plainAttr), AxisKind.PARENT.ordinal(), "", "root", false);
        assertThat(parentFromAttr.size()).isEqualTo(1);

        Sequence uriAttr = TransformExpressionHelper.selectAttributeByUriAndLocalName(null, store, rootId, "urn:x", "id");
        assertThat(uriAttr).isInstanceOf(NodeItem.class);
        assertThat(uriAttr.size()).isEqualTo(1);
        assertThat(uriAttr.head().stringValue()).isEqualTo("rx");

        Sequence missingAttr = TransformExpressionHelper.selectAttributeByUriAndLocalName(null, store, rootId, "urn:missing", "missingAttr");
        assertThat(missingAttr.isEmpty()).isTrue();
        assertThat(store.getNamePool().findLocalNameCode("missingAttr")).isEqualTo(-1);
    }

    @Test
    void testPreResolvedFingerprintFastPathAndFallback() throws Exception {
        NamePool basePool = new NamePool();
        int itemFp = basePool.getFingerprint("", "item");
        int xIdFp = basePool.getFingerprint("urn:x", "id");
        NamePool childPool = basePool.createChildPool();
        String xml = "<root xmlns:x=\"urn:x\" x:id=\"rx\"><item>v</item></root>";
        FlatNodeStore sharedStore = new XmlTreeLoader(childPool).load(new StringReader(xml));
        int rootId = sharedStore.getFirstChild(0);

        Controller ctrl = new Controller();
        ctrl.setNamePool(basePool);
        assertThat(TransformExpressionHelper.selectChildByName(ctrl, sharedStore, rootId, "item", itemFp).head().stringValue())
                .isEqualTo("v");
        assertThat(TransformExpressionHelper.selectAttributeByUriAndLocalName(ctrl, sharedStore, rootId, "urn:x", "id", xIdFp).head().stringValue())
                .isEqualTo("rx");

        // Independent NamePool must ignore mismatched preResolvedFp and fall back cleanly
        FlatNodeStore isolatedStore = new XmlTreeLoader(new NamePool()).load(new StringReader(xml));
        int isolatedRoot = isolatedStore.getFirstChild(0);
        int wrongFp = basePool.getFingerprint("", "root");
        assertThat(TransformExpressionHelper.selectChildByName(ctrl, isolatedStore, isolatedRoot, "item", wrongFp).head().stringValue())
                .isEqualTo("v");
    }

    @Test
    void testAvtPartFormattingAndAdjacentTextMerging() {
        Controller ctrl = new Controller();

        // Empty / null fast paths
        assertThat(TransformRuntime.avtPartToString(ctrl, null)).isEmpty();
        assertThat(TransformRuntime.avtPartToString(ctrl, Sequence.empty())).isEmpty();

        // Single atomic & range
        assertThat(TransformRuntime.avtPartToString(ctrl, StringValue.of("hello"))).isEqualTo("hello");
        assertThat(TransformRuntime.avtPartToString(ctrl, IntegerValue.of(42))).isEqualTo("42");
        assertThat(TransformRuntime.avtPartToString(ctrl, RangeSequence.of(1, 3))).isEqualTo("1 2 3");

        // Array flattening
        ArrayItem nested = ArrayItem.of(StringValue.of("a"), ArrayItem.of(IntegerValue.of(2), IntegerValue.of(3)));
        assertThat(TransformRuntime.avtPartToString(ctrl, nested)).isEqualTo("a 2 3");

        // Text nodes: adjacent text nodes merge without spaces; empty text nodes are dropped
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder();
        builder.startDocument();
        int t1 = builder.addRootText("hel");
        int tEmpty = builder.addRootText("");
        int t2 = builder.addRootText("lo");
        int child = builder.startElement("", "child", "child");
        builder.addText("mid");
        builder.endElement();
        int t3 = builder.addRootText("wor");
        int t4 = builder.addRootText("ld");
        builder.endDocument();
        FlatNodeStore store = builder.build();

        assertThat(TransformRuntime.avtPartToString(ctrl, NodeItem.of(store, tEmpty))).isEmpty();
        Sequence mixed = Sequence.of(
                NodeItem.of(store, t1), NodeItem.of(store, tEmpty), NodeItem.of(store, t2),
                NodeItem.of(store, child),
                NodeItem.of(store, t3), NodeItem.of(store, t4),
                IntegerValue.of(9));
        assertThat(TransformRuntime.avtPartToString(ctrl, mixed)).isEqualTo("hello mid world 9");

        StringBuilder sb = new StringBuilder("pre:");
        TransformRuntime.appendAvtPart(ctrl, sb, mixed);
        assertThat(sb.toString()).isEqualTo("pre:hello mid world 9");

        // Backwards compatible (XSLT 1.0): only first atomized item
        ctrl.backwardsCompatibleStack().push(true);
        assertThat(TransformRuntime.avtPartToString(ctrl, mixed)).isEqualTo("hello");
        assertThat(TransformRuntime.avtPartToString(ctrl, RangeSequence.of(7, 9))).isEqualTo("7");
        ctrl.backwardsCompatibleStack().pop();

        // Function / Map item raises FOTY0013
        assertThatThrownBy(() -> TransformRuntime.avtPartToString(ctrl, MapItem.EMPTY))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("FOTY0013");
        FunctionItem fn = args -> Sequence.empty();
        assertThatThrownBy(() -> TransformRuntime.avtPartToString(ctrl, fn))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("FOTY0013");
    }

    @Test
    void testBooleanOrderingComparisons() {
        assertThat(TransformComparisonHelper.compare(
                de.lyca.dagny.runtime.xdm.BooleanValue.FALSE,
                de.lyca.dagny.runtime.xdm.BooleanValue.TRUE,
                TransformExpressionHelper.CompareOp.LT, true, false, null))
                .isEqualTo(de.lyca.dagny.runtime.xdm.BooleanValue.TRUE);
        assertThat(TransformComparisonHelper.compare(
                de.lyca.dagny.runtime.xdm.BooleanValue.TRUE,
                de.lyca.dagny.runtime.xdm.BooleanValue.FALSE,
                TransformExpressionHelper.CompareOp.GT, false, false, null))
                .isEqualTo(de.lyca.dagny.runtime.xdm.BooleanValue.TRUE);
        assertThat(TransformComparisonHelper.compare(
                de.lyca.dagny.runtime.xdm.BooleanValue.TRUE,
                de.lyca.dagny.runtime.xdm.BooleanValue.FALSE,
                TransformExpressionHelper.CompareOp.LE, true, false, null))
                .isEqualTo(de.lyca.dagny.runtime.xdm.BooleanValue.FALSE);
    }

    @Test
    void testConstructSimpleContent() {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder();
        builder.startDocument();
        int t1 = builder.addRootText("ab");
        int tEmpty = builder.addRootText("");
        int t2 = builder.addRootText("cd");
        builder.endDocument();
        FlatNodeStore store = builder.build();

        Sequence mixed = Sequence.of(
                NodeItem.of(store, t1),
                NodeItem.of(store, tEmpty),
                NodeItem.of(store, t2),
                IntegerValue.of(42),
                ArrayItem.of(StringValue.of("x"), StringValue.of("y")));
        assertThat(RuntimeCopyAndAttributeHelper.constructSimpleContent(mixed, ",")).isEqualTo("abcd,42,x,y");
        assertThat(RuntimeCopyAndAttributeHelper.constructSimpleContent(ArrayItem.EMPTY, " ")).isEmpty();

        FunctionItem fn = args -> Sequence.empty();
        assertThatThrownBy(() -> RuntimeCopyAndAttributeHelper.constructSimpleContent(fn, " "))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("FOTY0013");
        assertThatThrownBy(() -> RuntimeCopyAndAttributeHelper.constructSimpleContent(MapItem.EMPTY, " "))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("FOTY0013");
    }

    @Test
    void testLosslessRangeAndDurationComparisons() {
        RangeSequence singleAbove53Bit = new RangeSequence(9007199254740992L, 9007199254740992L);
        IntegerValue int2Pow53Plus1 = IntegerValue.of(9007199254740993L);
        assertThat(TransformComparisonHelper.compare(
                int2Pow53Plus1, singleAbove53Bit, TransformExpressionHelper.CompareOp.EQ, false, false, null))
                .isEqualTo(BooleanValue.FALSE);
        assertThat(TransformComparisonHelper.compare(
                singleAbove53Bit, int2Pow53Plus1, TransformExpressionHelper.CompareOp.EQ, false, false, null))
                .isEqualTo(BooleanValue.FALSE);

        BigIntegerValue big2Pow53Plus1 = BigIntegerValue.of(new BigInteger("9007199254740993"));
        assertThat(TransformComparisonHelper.compare(
                big2Pow53Plus1, singleAbove53Bit, TransformExpressionHelper.CompareOp.EQ, false, false, null))
                .isEqualTo(BooleanValue.FALSE);
        RangeSequence rangeCovering = new RangeSequence(9007199254740992L, 9007199254740994L);
        assertThat(TransformComparisonHelper.compare(
                big2Pow53Plus1, rangeCovering, TransformExpressionHelper.CompareOp.EQ, false, false, null))
                .isEqualTo(BooleanValue.TRUE);
        assertThat(TransformComparisonHelper.compare(
                DoubleValue.of(9007199254740992.0), new RangeSequence(9007199254740992L, 9007199254740993L),
                TransformExpressionHelper.CompareOp.NE, false, false, null))
                .isEqualTo(BooleanValue.FALSE);
        assertThat(TransformComparisonHelper.compare(
                FloatValue.of(16777216.0f), new RangeSequence(16777216L, 16777217L),
                TransformExpressionHelper.CompareOp.NE, false, false, null))
                .isEqualTo(BooleanValue.FALSE);

        RangeSequence smallRange = new RangeSequence(1L, 2L);
        DecimalValue tinyFracAboveOne = DecimalValue.of("1.00000000000000001");
        assertThat(TransformComparisonHelper.compare(
                tinyFracAboveOne, smallRange, TransformExpressionHelper.CompareOp.EQ, false, false, null))
                .isEqualTo(BooleanValue.FALSE);
        assertThat(TransformComparisonHelper.compare(
                smallRange, tinyFracAboveOne, TransformExpressionHelper.CompareOp.EQ, false, false, null))
                .isEqualTo(BooleanValue.FALSE);
        assertThat(TransformComparisonHelper.compare(
                DecimalValue.of("1.000"), smallRange, TransformExpressionHelper.CompareOp.EQ, false, false, null))
                .isEqualTo(BooleanValue.TRUE);
        assertThat(TransformComparisonHelper.compare(
                tinyFracAboveOne, smallRange, TransformExpressionHelper.CompareOp.GT, false, false, null))
                .isEqualTo(BooleanValue.TRUE);

        DurationValue d1 = DurationValue.parse("P1000000000DT0.001S", AtomicType.DAY_TIME_DURATION);
        DurationValue d2 = DurationValue.parse("P1000000000DT0.002S", AtomicType.DAY_TIME_DURATION);
        assertThat(TransformComparisonHelper.compare(
                d1, d2, TransformExpressionHelper.CompareOp.LT, true, false, null))
                .isEqualTo(BooleanValue.TRUE);
        assertThat(TransformComparisonHelper.compare(
                d1, d2, TransformExpressionHelper.CompareOp.EQ, true, false, null))
                .isEqualTo(BooleanValue.FALSE);
        DurationValue dur1 = DurationValue.parse("P1000000000DT0.001S", AtomicType.DURATION);
        DurationValue dur2 = DurationValue.parse("P1000000000DT0.002S", AtomicType.DURATION);
        assertThat(TransformComparisonHelper.compare(
                dur1, dur2, TransformExpressionHelper.CompareOp.EQ, true, false, null))
                .isEqualTo(BooleanValue.FALSE);
    }
}
