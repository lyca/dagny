// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.RangeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;
import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransformFastPathAndMathTest {

    private static FlatNodeStore buildFixture(NamePool pool) {
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
        b.startDocument();
        b.startElement("", "", "root");
        b.addAttribute("", "", "id", "42");
        b.addAttribute("", "", "label", "Hello");
        b.addAttribute("", "", "empty", "   ");
        b.addAttribute("", "", "bad", "abc");
        b.addAttribute("", "", "inf", "+INF");
        b.addAttribute("", "", "ninf", "-INF");
        b.addAttribute("", "", "nan", "NaN");
        b.addAttribute("", "", "sci", "1.5e2");
        b.addAttribute("", "", "bigdec", "1234567890123456789.5");
        b.addAttribute("", "", "neg", "-3.25");
        b.addAttribute("p", "urn:p", "nsAttr", "nsVal");
        b.startElement("", "", "emptyEl");
        b.endElement();
        b.startElement("", "", "item");
        b.addAttribute("", "", "k", "k1");
        b.addText("10");
        b.endElement();
        b.startElement("", "", "item");
        b.addAttribute("", "", "k", "k2");
        b.addText("20");
        b.endElement();
        b.startElement("", "", "mixed");
        b.addText("a");
        b.startElement("", "", "sub");
        b.addText("b");
        b.endElement();
        b.endElement();
        b.addComment("cm");
        b.endElement();
        b.endDocument();
        return b.build();
    }

    @Test
    void fastPathValueOfAndAvtDirectAndSynthetic() {
        NamePool basePool = new NamePool();
        NamePool childPool = basePool.createChildPool();
        FlatNodeStore store = buildFixture(childPool);
        int doc = store.getDocumentNode();
        int root = store.getFirstChild(doc);
        int emptyEl = store.getFirstChild(root);
        int item1 = store.getNextSibling(emptyEl);
        int item1Text = store.getFirstChild(item1);
        int mixed = store.getNextSibling(store.getNextSibling(item1));
        int comment = store.getNextSibling(mixed);

        Controller ctrl = new Controller();
        ctrl.setNamePool(basePool);
        int fpId = basePool.getFingerprint(basePool.allocate("", "", "id"));

        ScopedValue.where(Controller.CURRENT, ctrl).run(() -> {
            assertThat(TransformFastPathHelper.nodeRawCharSequence(store, emptyEl).toString()).isEmpty();
            assertThat(TransformFastPathHelper.nodeRawCharSequence(store, item1).toString()).isEqualTo("10");
            assertThat(TransformFastPathHelper.nodeRawCharSequence(store, mixed).toString()).isEqualTo("ab");
            assertThat(TransformFastPathHelper.nodeRawCharSequence(store, comment).toString()).isEqualTo("cm");
            assertThat(TransformFastPathHelper.resolveFingerprint(ctrl, store, "", "id", fpId)).isEqualTo(fpId);
            assertThat(TransformFastPathHelper.resolveFingerprint(ctrl, store, "", "missing", -1)).isEqualTo(-1);

            StringWriter sw = new StringWriter();
            XmlSerializer ser = new XmlSerializer(sw, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));
            TransformFastPathHelper.valueOfContext(ctrl, store, item1Text, false, ser);
            TransformFastPathHelper.valueOfContext(ctrl, store, comment, false, ser);
            TransformFastPathHelper.valueOfAttribute(ctrl, store, root, "", "id", fpId, false, ser);
            TransformFastPathHelper.valueOfAttribute(ctrl, store, doc, "", "id", fpId, false, ser);
            TransformFastPathHelper.valueOfAttribute(ctrl, store, root, "", "nope", -1, false, ser);
            TransformFastPathHelper.valueOfChildName(ctrl, store, root, "", "item", -1, false, ",", ser);
            TransformFastPathHelper.valueOfChildName(ctrl, store, comment, "", "item", -1, false, null, ser);
            TransformFastPathHelper.valueOfChildName(ctrl, store, root, "", "missing", -1, false, null, ser);
            TransformFastPathHelper.valueOfChildAttribute(ctrl, store, root, "", "item", -1, "", "k", -1, false, "|", ser);
            TransformFastPathHelper.valueOfChildAttribute(ctrl, store, comment, "", "item", -1, "", "k", -1, false, null, ser);
            TransformFastPathHelper.valueOfChildAttribute(ctrl, store, root, "", "missing", -1, "", "k", -1, false, null, ser);
            ser.ensureDocumentEnded();
            assertThat(sw.toString()).isEqualTo("10cm4210,20k1|k2");

            // Backwards-compatible mode takes only first matching child/attr when separator is null
            ctrl.backwardsCompatibleStack().push(Boolean.TRUE);
            StringWriter bcSw = new StringWriter();
            XmlSerializer bcSer = new XmlSerializer(bcSw, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));
            TransformFastPathHelper.valueOfChildName(ctrl, store, root, "", "item", -1, false, null, bcSer);
            TransformFastPathHelper.valueOfChildAttribute(ctrl, store, root, "", "item", -1, "", "k", -1, false, null, bcSer);
            bcSer.ensureDocumentEnded();
            assertThat(bcSw.toString()).isEqualTo("10k1");
            assertThat(TransformFastPathHelper.avtChildName(ctrl, store, root, "", "item", -1).toString()).isEqualTo("10");
            assertThat(TransformFastPathHelper.avtChildAttribute(ctrl, store, root, "", "item", -1, "", "k", -1).toString()).isEqualTo("k1");
            ctrl.backwardsCompatibleStack().pop();

            // AVT fast paths (direct)
            assertThat(TransformFastPathHelper.avtContext(ctrl, store, item1).toString()).isEqualTo("10");
            assertThat(TransformFastPathHelper.avtLocalName(ctrl, store, root).toString()).isEqualTo("root");
            assertThat(TransformFastPathHelper.avtAttribute(ctrl, store, root, "urn:p", "nsAttr", -1).toString()).isEqualTo("nsVal");
            assertThat(TransformFastPathHelper.avtAttribute(ctrl, store, doc, "", "id", -1).toString()).isEmpty();
            assertThat(TransformFastPathHelper.avtAttribute(ctrl, store, root, "", "nope", -1).toString()).isEmpty();
            assertThat(TransformFastPathHelper.avtChildName(ctrl, store, root, "", "item", -1).toString()).isEqualTo("10 20");
            assertThat(TransformFastPathHelper.avtChildName(ctrl, store, comment, "", "item", -1).toString()).isEmpty();
            assertThat(TransformFastPathHelper.avtChildName(ctrl, store, root, "", "nope", -1).toString()).isEmpty();
            assertThat(TransformFastPathHelper.avtChildAttribute(ctrl, store, root, "", "item", -1, "", "k", -1).toString()).isEqualTo("k1 k2");
            assertThat(TransformFastPathHelper.avtChildAttribute(ctrl, store, comment, "", "item", -1, "", "k", -1).toString()).isEmpty();
            assertThat(TransformFastPathHelper.avtChildAttribute(ctrl, store, root, "", "nope", -1, "", "k", -1).toString()).isEmpty();

            // Synthetic (non-direct) fallback paths
            int synthRoot = ctrl.registerSyntheticItem(NodeItem.of(store, root));
            StringWriter synthSw = new StringWriter();
            XmlSerializer synthSer = new XmlSerializer(synthSw, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));
            TransformFastPathHelper.valueOfContext(ctrl, store, synthRoot, false, synthSer);
            TransformFastPathHelper.valueOfAttribute(ctrl, store, synthRoot, "urn:p", "nsAttr", -1, false, synthSer);
            TransformFastPathHelper.valueOfAttribute(ctrl, store, synthRoot, "", "id", -1, false, synthSer);
            TransformFastPathHelper.valueOfChildName(ctrl, store, synthRoot, "", "item", -1, false, "-", synthSer);
            TransformFastPathHelper.valueOfChildAttribute(ctrl, store, synthRoot, "", "item", -1, "", "k", -1, false, "/", synthSer);
            synthSer.ensureDocumentEnded();
            assertThat(synthSw.toString()).contains("nsVal4210-20k1/k2");

            assertThat(TransformFastPathHelper.avtContext(ctrl, store, synthRoot).toString()).contains("1020ab");
            assertThat(TransformFastPathHelper.avtLocalName(ctrl, store, synthRoot).toString()).isEqualTo("root");
            assertThat(TransformFastPathHelper.avtAttribute(ctrl, store, synthRoot, "", "id", -1).toString()).isEqualTo("42");
            assertThat(TransformFastPathHelper.avtChildName(ctrl, store, synthRoot, "", "item", -1).toString()).isEqualTo("10 20");
            assertThat(TransformFastPathHelper.avtChildAttribute(ctrl, store, synthRoot, "", "item", -1, "", "k", -1).toString()).isEqualTo("k1 k2");
        });
    }

    @Test
    void compareFastPathStringDoubleCollationAndFallbacks() {
        NamePool pool = new NamePool();
        FlatNodeStore store = buildFixture(pool);
        int doc = store.getDocumentNode();
        int root = store.getFirstChild(doc);
        int emptyEl = store.getFirstChild(root);
        int comment = store.getNextSibling(store.getNextSibling(store.getNextSibling(store.getNextSibling(emptyEl))));

        Controller ctrl = new Controller();
        ctrl.setNamePool(pool);

        ScopedValue.where(Controller.CURRENT, ctrl).run(() -> {
            // String comparisons (direct)
            assertThat(TransformCompareFastPath.testAttrStringCompare(ctrl, store, root, "", "label", -1, "Hello", false, false)).isTrue();
            assertThat(TransformCompareFastPath.testAttrStringCompare(ctrl, store, root, "", "label", -1, "World", true, false)).isTrue();
            assertThat(TransformCompareFastPath.testAttrStringCompare(ctrl, store, root, "", "label", -1, "Hi", false, false)).isFalse();
            assertThat(TransformCompareFastPath.testAttrStringCompare(ctrl, store, doc, "", "label", -1, "Hello", false, false)).isFalse();
            assertThat(TransformCompareFastPath.testAttrStringCompare(ctrl, store, root, "", "absent", -1, "Hello", false, false)).isFalse();

            // Custom HTML ASCII case-insensitive collation
            ctrl.setDefaultCollation(CollationRegistry.HTML_ASCII_URI);
            assertThat(TransformCompareFastPath.testAttrStringCompare(ctrl, store, root, "", "label", -1, "hello", false, false)).isTrue();
            ctrl.setDefaultCollation(CollationRegistry.CODEPOINT_URI);

            assertThat(TransformCompareFastPath.testChildStringCompare(ctrl, store, root, "", "item", -1, "20", false, false)).isTrue();
            assertThat(TransformCompareFastPath.testChildStringCompare(ctrl, store, root, "", "item", -1, "99", false, false)).isFalse();
            assertThat(TransformCompareFastPath.testChildStringCompare(ctrl, store, comment, "", "item", -1, "10", false, false)).isFalse();
            assertThat(TransformCompareFastPath.testChildStringCompare(ctrl, store, root, "", "absent", -1, "10", false, false)).isFalse();
            assertThatThrownBy(() -> TransformCompareFastPath.testChildStringCompare(ctrl, store, root, "", "item", -1, "10", false, true))
                    .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

            // Double comparisons: all 6 opcodes + special lexical forms
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "id", -1, 42.0, TransformCompareFastPath.OP_EQ, false)).isTrue();
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "id", -1, 40.0, TransformCompareFastPath.OP_NE, false)).isTrue();
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "neg", -1, -3.0, TransformCompareFastPath.OP_LT, false)).isTrue();
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "neg", -1, -3.25, TransformCompareFastPath.OP_LE, false)).isTrue();
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "sci", -1, 100.0, TransformCompareFastPath.OP_GT, false)).isTrue();
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "bigdec", -1, 1.0, TransformCompareFastPath.OP_GE, false)).isTrue();
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "inf", -1, Double.POSITIVE_INFINITY, TransformCompareFastPath.OP_EQ, false)).isTrue();
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "ninf", -1, Double.NEGATIVE_INFINITY, TransformCompareFastPath.OP_EQ, false)).isTrue();
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "nan", -1, 0.0, TransformCompareFastPath.OP_NE, false)).isTrue();
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, doc, "", "id", -1, 42.0, TransformCompareFastPath.OP_EQ, false)).isFalse();
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "absent", -1, 42.0, TransformCompareFastPath.OP_EQ, false)).isFalse();

            // Invalid double cast errors vs backwards-compatible NaN
            assertThatThrownBy(() -> TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "empty", -1, 0.0, TransformCompareFastPath.OP_EQ, false))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
            assertThatThrownBy(() -> TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "bad", -1, 0.0, TransformCompareFastPath.OP_EQ, false))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
            ctrl.backwardsCompatibleStack().push(Boolean.TRUE);
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "empty", -1, 0.0, TransformCompareFastPath.OP_EQ, false)).isFalse();
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, root, "", "bad", -1, 0.0, TransformCompareFastPath.OP_NE, false)).isTrue();
            ctrl.backwardsCompatibleStack().pop();

            // Child double comparison + XPTY0004 on value comp with multiple children
            assertThat(TransformCompareFastPath.testChildDoubleCompare(ctrl, store, root, "", "item", -1, 20.0, TransformCompareFastPath.OP_EQ, false)).isTrue();
            assertThat(TransformCompareFastPath.testChildDoubleCompare(ctrl, store, comment, "", "item", -1, 10.0, TransformCompareFastPath.OP_EQ, false)).isFalse();
            assertThat(TransformCompareFastPath.testChildDoubleCompare(ctrl, store, root, "", "absent", -1, 10.0, TransformCompareFastPath.OP_EQ, false)).isFalse();
            assertThatThrownBy(() -> TransformCompareFastPath.testChildDoubleCompare(ctrl, store, root, "", "item", -1, 10.0, TransformCompareFastPath.OP_EQ, true))
                    .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

            // Synthetic fallback paths
            int synthRoot = ctrl.registerSyntheticItem(NodeItem.of(store, root));
            assertThat(TransformCompareFastPath.testAttrStringCompare(ctrl, store, synthRoot, "urn:p", "nsAttr", -1, "nsVal", false, false)).isTrue();
            assertThat(TransformCompareFastPath.testChildStringCompare(ctrl, store, synthRoot, "", "item", -1, "10", false, false)).isTrue();
            assertThat(TransformCompareFastPath.testAttrDoubleCompare(ctrl, store, synthRoot, "", "id", -1, 42.0, TransformCompareFastPath.OP_LE, false)).isTrue();
            assertThat(TransformCompareFastPath.testChildDoubleCompare(ctrl, store, synthRoot, "", "item", -1, 15.0, TransformCompareFastPath.OP_GT, false)).isTrue();
        });
    }

    @Test
    void primitiveMathRuntimeHelperOverflowPromotionFocusAndUnboxing() {
        assertThat(PrimitiveMathRuntimeHelper.addLong(3L, 4L)).isEqualTo(7L);
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.addLong(Long.MAX_VALUE, 1L))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0002");
        assertThat(PrimitiveMathRuntimeHelper.addLongOrBig(Long.MAX_VALUE, 1L).asBigInteger())
                .isEqualTo(BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE));

        assertThat(PrimitiveMathRuntimeHelper.subLong(10L, 4L)).isEqualTo(6L);
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.subLong(Long.MIN_VALUE, 1L))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0002");
        assertThat(PrimitiveMathRuntimeHelper.subLongOrBig(Long.MIN_VALUE, 1L).asBigInteger())
                .isEqualTo(BigInteger.valueOf(Long.MIN_VALUE).subtract(BigInteger.ONE));

        assertThat(PrimitiveMathRuntimeHelper.mulLong(6L, 7L)).isEqualTo(42L);
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.mulLong(Long.MAX_VALUE, 2L))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0002");
        assertThat(PrimitiveMathRuntimeHelper.mulLongOrBig(Long.MAX_VALUE, 2L).asBigInteger())
                .isEqualTo(BigInteger.valueOf(Long.MAX_VALUE).multiply(BigInteger.TWO));

        assertThat(PrimitiveMathRuntimeHelper.negLong(5L)).isEqualTo(-5L);
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.negLong(Long.MIN_VALUE))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0002");
        assertThat(PrimitiveMathRuntimeHelper.negLongOrBig(Long.MIN_VALUE).asBigInteger())
                .isEqualTo(BigInteger.valueOf(Long.MIN_VALUE).negate());

        assertThat(PrimitiveMathRuntimeHelper.idivLong(17L, 5L)).isEqualTo(3L);
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.idivLong(1L, 0L))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0001");
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.idivLong(Long.MIN_VALUE, -1L))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0002");
        assertThat(PrimitiveMathRuntimeHelper.idivLongOrBig(Long.MIN_VALUE, -1L).asBigInteger())
                .isEqualTo(BigInteger.valueOf(Long.MIN_VALUE).negate());
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.idivLongOrBig(1L, 0L))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0001");

        assertThat(PrimitiveMathRuntimeHelper.modLong(17L, 5L)).isEqualTo(2L);
        assertThat(PrimitiveMathRuntimeHelper.modLong(Long.MIN_VALUE, -1L)).isEqualTo(0L);
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.modLong(1L, 0L))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0001");

        // positionLong / lastLong
        Controller ctrl = new Controller();
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.positionLong(ctrl))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XPDY0002");
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.lastLong(ctrl))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XPDY0002");
        assertThat(PrimitiveMathRuntimeHelper.positionLong(ctrl, 0)).isEqualTo(1L);
        assertThat(PrimitiveMathRuntimeHelper.lastLong(ctrl, 0)).isEqualTo(1L);
        ctrl.pushIteration(3, 9);
        assertThat(PrimitiveMathRuntimeHelper.positionLong(ctrl)).isEqualTo(3L);
        assertThat(PrimitiveMathRuntimeHelper.lastLong(ctrl)).isEqualTo(9L);
        ctrl.popIteration();

        // countLong / numberDouble / unboxLong / unboxDouble
        assertThat(PrimitiveMathRuntimeHelper.countLong(null)).isEqualTo(0L);
        assertThat(PrimitiveMathRuntimeHelper.countLong(RangeSequence.of(1L, 100L))).isEqualTo(100L);
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.countLong(RangeSequence.of(Long.MIN_VALUE, Long.MAX_VALUE)))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0002");
        assertThat(PrimitiveMathRuntimeHelper.numberDouble(ctrl, StringValue.of("3.5"))).isEqualTo(3.5);

        assertThat(PrimitiveMathRuntimeHelper.unboxLong(IntegerValue.of(7))).isEqualTo(7L);
        assertThat(PrimitiveMathRuntimeHelper.unboxLong(Sequence.of(BigIntegerValue.of(BigInteger.valueOf(9))))).isEqualTo(9L);
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.unboxLong(Sequence.of(BigIntegerValue.of(BigInteger.TEN.pow(30)))))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0002");
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.unboxLong(StringValue.of("x")))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        assertThat(PrimitiveMathRuntimeHelper.unboxDouble(DoubleValue.of(2.5))).isEqualTo(2.5);
        assertThat(PrimitiveMathRuntimeHelper.unboxDouble(Sequence.of(DoubleValue.of(1.25)))).isEqualTo(1.25);
        assertThatThrownBy(() -> PrimitiveMathRuntimeHelper.unboxDouble(IntegerValue.of(1)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
    }
}
