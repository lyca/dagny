// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.CharSequenceSlice;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.OffHeapCharSequenceSlice;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MathFunctionsTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "0", "+0", "1", "+1", "-1", "42", "-42", "+999",
        "123456789012345", "-123456789012345", "999999999999999", "-999999999999999",
        "0.0", "+0.0", "0.", ".0",
        "0.1", "0.2", "0.3", "-0.1", "+0.25", "12.345", "-12.345",
        ".5", "-.5", "5.", "-5.",
        "0.00000000000001", "-0.00000000000001", "0.99999999999999", ".999999999999999",
        "123456.789012345", "-123456.789012345", "99999999999999.9",
        // 16+ digits and scientific notation -> fallback must stay bit-identical to Double.parseDouble
        "1234567890123456", "-1234567890123456", "9007199254740993",
        "0.1234567890123456", "0.0000000000000001", "00000000000000001",
        "1e5", "-2.5E-3", "+1.7976931348623157e308", "4.9e-324",
        // XML whitespace around values
        "  42  ", "\t\r\n 12.345 \n\t", " \r\n -0.1 \t "
    })
    void testParseSumDoubleBitIdenticalToDoubleParseDouble(String lexical) {
        double expected = Double.parseDouble(lexical.trim());
        long expectedBits = Double.doubleToRawLongBits(expected);

        assertThat(Double.doubleToRawLongBits(MathFunctions.parseSumDouble(lexical)))
                .as("String input '%s'", lexical)
                .isEqualTo(expectedBits);

        char[] padded = ("xx" + lexical + "yy").toCharArray();
        CharSequenceSlice slice = new CharSequenceSlice(padded, 2, lexical.length());
        assertThat(Double.doubleToRawLongBits(MathFunctions.parseSumDouble(slice)))
                .as("CharSequenceSlice input '%s'", lexical)
                .isEqualTo(expectedBits);

        StringBuilder sb = new StringBuilder(lexical);
        assertThat(Double.doubleToRawLongBits(MathFunctions.parseSumDouble(sb)))
                .as("StringBuilder input '%s'", lexical)
                .isEqualTo(expectedBits);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0", "-0.0", "-0.000", "-0.", "-.0", " -0 ", "\t-0.0\n"})
    void testParseSumDoublePreservesNegativeZero(String lexical) {
        long negZeroBits = Double.doubleToRawLongBits(-0.0);
        assertThat(Double.doubleToRawLongBits(MathFunctions.parseSumDouble(lexical))).isEqualTo(negZeroBits);

        CharSequenceSlice slice = new CharSequenceSlice(lexical.toCharArray(), 0, lexical.length());
        assertThat(Double.doubleToRawLongBits(MathFunctions.parseSumDouble(slice))).isEqualTo(negZeroBits);
    }

    @Test
    void testParseSumDoubleSpecialIeeeValues() {
        for (String inf : List.of("INF", "+INF", "  INF \t", "\n+INF\r")) {
            assertThat(MathFunctions.parseSumDouble(inf)).isEqualTo(Double.POSITIVE_INFINITY);
            CharSequenceSlice slice = new CharSequenceSlice(inf.toCharArray(), 0, inf.length());
            assertThat(MathFunctions.parseSumDouble(slice)).isEqualTo(Double.POSITIVE_INFINITY);
        }
        for (String negInf : List.of("-INF", " -INF\t")) {
            assertThat(MathFunctions.parseSumDouble(negInf)).isEqualTo(Double.NEGATIVE_INFINITY);
            CharSequenceSlice slice = new CharSequenceSlice(negInf.toCharArray(), 0, negInf.length());
            assertThat(MathFunctions.parseSumDouble(slice)).isEqualTo(Double.NEGATIVE_INFINITY);
        }
        for (String nan : List.of("NaN", "\r\n NaN ")) {
            assertThat(MathFunctions.parseSumDouble(nan)).isNaN();
            CharSequenceSlice slice = new CharSequenceSlice(nan.toCharArray(), 0, nan.length());
            assertThat(MathFunctions.parseSumDouble(slice)).isNaN();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "", "   ", "\t\r\n", ".", "+", "-", "+.", "-.", "abc",
        "1..2", "1 2", "1.0d", "1.0f", "Infinity", "-Infinity", "0x1p0", "\u000B42"
    })
    void testParseSumDoubleRejectsInvalidLexicalWithForg0001(String invalid) {
        assertThatThrownBy(() -> MathFunctions.parseSumDouble(invalid))
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> assertThat(((DynamicError) e).errorCode()).isEqualTo("FORG0001"));

        CharSequenceSlice slice = new CharSequenceSlice(invalid.toCharArray(), 0, invalid.length());
        assertThatThrownBy(() -> MathFunctions.parseSumDouble(slice))
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> assertThat(((DynamicError) e).errorCode()).isEqualTo("FORG0001"));
    }

    @Test
    void testParseSumDoubleNullThrowsForg0001() {
        assertThatThrownBy(() -> MathFunctions.parseSumDouble(null))
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> assertThat(((DynamicError) e).errorCode()).isEqualTo("FORG0001"));
    }

    @Test
    void testSumAndAvgOnFlatNodeStore() {
        verifyNodeStoreSumAndAvg(new FlatNodeStoreBuilder(), CharSequenceSlice.class);
    }

    @Test
    void testSumAndAvgOnMemorySegmentNodeStore() {
        verifyNodeStoreSumAndAvg(MemorySegmentNodeStore.builder(), OffHeapCharSequenceSlice.class);
    }

    private void verifyNodeStoreSumAndAvg(NodeStoreBuilder builder, Class<? extends CharSequence> expectedSliceType) {
        int doc = builder.startDocument();
        int root = builder.startElement("ns", "urn:test", "root", -1, -1);
        builder.addNamespaceDeclaration(root, "ns", "urn:test");

        int attr1 = builder.addAttribute("a1", "10.5");
        int attr2 = builder.addAttribute("a2", " 20.25 ");

        // Single-text-child elements (with and without attributes)
        int elem1 = builder.startElement("p");
        builder.addAttribute("sku", "SKU-1");
        builder.addAttribute("cat", "c1");
        int text1 = builder.addText("12.5");
        builder.endElement();

        int elem2 = builder.startElement("p");
        builder.addText(" -0.5 ");
        builder.endElement();

        int elemNegZero = builder.startElement("z");
        builder.addText("-0");
        builder.endElement();

        // Mixed/multiple children element: text + comment + text => string value "12"
        int mixedElem = builder.startElement("mixed");
        builder.addText("1");
        builder.addComment("ignored", -1, -1);
        builder.addText("2");
        builder.endElement();

        // Nested element: <nested><inner>30</inner></nested> => string value "30"
        int nestedElem = builder.startElement("nested");
        builder.startElement("inner");
        builder.addText("30");
        builder.endElement();
        builder.endElement();

        // Empty element: <empty/> => FORG0001
        int emptyElem = builder.startElement("empty");
        builder.endElement();

        // Special IEEE values in elements
        int infElem = builder.startElement("inf");
        builder.addText("INF");
        builder.endElement();

        int nanElem = builder.startElement("nan");
        builder.addText("NaN");
        builder.endElement();

        int invalidElem = builder.startElement("bad");
        builder.addText("not-a-number");
        builder.endElement();

        int comment = builder.addComment("42", -1, -1);
        int pi = builder.addProcessingInstruction("target", "42", -1, -1);

        builder.endElement();
        builder.endDocument();

        NodeStore store = builder.buildNodeStore();

        // Verify fastNodeTextOrNull fast paths and fallbacks
        assertThat(MathFunctions.fastNodeTextOrNull(store, attr1, NodeKind.ATTRIBUTE)).isInstanceOf(expectedSliceType);
        assertThat(MathFunctions.fastNodeTextOrNull(store, text1, NodeKind.TEXT)).isInstanceOf(expectedSliceType);
        assertThat(MathFunctions.fastNodeTextOrNull(store, elem1, NodeKind.ELEMENT)).isInstanceOf(expectedSliceType);
        assertThat(MathFunctions.fastNodeTextOrNull(store, elem2, NodeKind.ELEMENT)).isInstanceOf(expectedSliceType);
        assertThat(MathFunctions.fastNodeTextOrNull(store, mixedElem, NodeKind.ELEMENT)).isNull();
        assertThat(MathFunctions.fastNodeTextOrNull(store, nestedElem, NodeKind.ELEMENT)).isNull();
        assertThat(MathFunctions.fastNodeTextOrNull(store, emptyElem, NodeKind.ELEMENT)).isNull();
        assertThat(MathFunctions.fastNodeTextOrNull(store, doc, NodeKind.DOCUMENT)).isNull();

        // Empty NodeSequence
        NodeSequence emptySeq = NodeSequence.empty(store);
        assertThat(MathFunctions.sum(emptySeq)).isEqualTo(IntegerValue.ZERO);
        assertThat(MathFunctions.sum(emptySeq, DoubleValue.of(99.0))).isEqualTo(DoubleValue.of(99.0));
        assertThat(MathFunctions.avg(emptySeq).isEmpty()).isTrue();

        // Single-node sum & avg
        assertThat(MathFunctions.sum(NodeSequence.ofSingle(store, elem1))).isEqualTo(DoubleValue.of(12.5));
        assertThat(MathFunctions.avg(NodeSequence.ofSingle(store, elem1))).isEqualTo(DoubleValue.of(12.5));
        assertThat(MathFunctions.sum(NodeSequence.ofSingle(store, attr1))).isEqualTo(DoubleValue.of(10.5));
        assertThat(MathFunctions.avg(NodeSequence.ofSingle(store, attr1))).isEqualTo(DoubleValue.of(10.5));

        // Single-node -0 preserves negative zero
        DoubleValue singleSumNegZero = (DoubleValue) MathFunctions.sum(NodeSequence.ofSingle(store, elemNegZero));
        assertThat(Double.doubleToRawLongBits(singleSumNegZero.value())).isEqualTo(Double.doubleToRawLongBits(-0.0));
        DoubleValue singleAvgNegZero = (DoubleValue) MathFunctions.avg(NodeSequence.ofSingle(store, elemNegZero));
        assertThat(Double.doubleToRawLongBits(singleAvgNegZero.value())).isEqualTo(Double.doubleToRawLongBits(-0.0));

        // Multi-node (-0, -0) preserves negative zero
        NodeSequence twoNegZeros = NodeSequence.of(store, new int[] { elemNegZero, elemNegZero }, 2);
        DoubleValue multiSumNegZero = (DoubleValue) MathFunctions.sum(twoNegZeros);
        assertThat(Double.doubleToRawLongBits(multiSumNegZero.value())).isEqualTo(Double.doubleToRawLongBits(-0.0));
        DoubleValue multiAvgNegZero = (DoubleValue) MathFunctions.avg(twoNegZeros);
        assertThat(Double.doubleToRawLongBits(multiAvgNegZero.value())).isEqualTo(Double.doubleToRawLongBits(-0.0));

        // Multi-node sum & avg combining fast-path (elem, attr, text) and fallback (mixed, nested)
        NodeSequence combined = NodeSequence.of(store, new int[] { attr1, attr2, elem1, elem2, mixedElem, nestedElem }, 6);
        double expectedSum = 10.5 + 20.25 + 12.5 + (-0.5) + 12.0 + 30.0;
        assertThat(MathFunctions.sum(combined)).isEqualTo(DoubleValue.of(expectedSum));
        assertThat(MathFunctions.avg(combined)).isEqualTo(DoubleValue.of(expectedSum / 6));

        // Special IEEE values in NodeSequence
        NodeSequence withInf = NodeSequence.of(store, new int[] { elem1, infElem }, 2);
        assertThat(((DoubleValue) MathFunctions.sum(withInf)).value()).isEqualTo(Double.POSITIVE_INFINITY);
        assertThat(((DoubleValue) MathFunctions.avg(withInf)).value()).isEqualTo(Double.POSITIVE_INFINITY);

        NodeSequence withNaN = NodeSequence.of(store, new int[] { elem1, nanElem }, 2);
        assertThat(((DoubleValue) MathFunctions.sum(withNaN)).value()).isNaN();
        assertThat(((DoubleValue) MathFunctions.avg(withNaN)).value()).isNaN();

        // FORG0001 on empty or non-numeric element
        assertThatThrownBy(() -> MathFunctions.sum(NodeSequence.ofSingle(store, emptyElem)))
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> assertThat(((DynamicError) e).errorCode()).isEqualTo("FORG0001"));
        assertThatThrownBy(() -> MathFunctions.avg(NodeSequence.ofSingle(store, invalidElem)))
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> assertThat(((DynamicError) e).errorCode()).isEqualTo("FORG0001"));

        // FORG0006 on COMMENT, PROCESSING_INSTRUCTION, NAMESPACE (single and multi-node)
        List<Integer> nsNodes = new ArrayList<>();
        store.iterateNamespaces(root, nsNodes::add);
        assertThat(nsNodes).isNotEmpty();
        int nsNode = nsNodes.getFirst();

        for (int forbiddenId : List.of(comment, pi, nsNode)) {
            NodeSequence singleForbidden = NodeSequence.ofSingle(store, forbiddenId);
            NodeSequence multiForbidden = NodeSequence.of(store, new int[] { elem1, forbiddenId }, 2);

            assertThatThrownBy(() -> MathFunctions.sum(singleForbidden))
                    .isInstanceOf(TypeError.class)
                    .satisfies(e -> assertThat(((TypeError) e).errorCode()).isEqualTo("FORG0006"));
            assertThatThrownBy(() -> MathFunctions.sum(multiForbidden))
                    .isInstanceOf(TypeError.class)
                    .satisfies(e -> assertThat(((TypeError) e).errorCode()).isEqualTo("FORG0006"));
            assertThatThrownBy(() -> MathFunctions.avg(singleForbidden))
                    .isInstanceOf(TypeError.class)
                    .satisfies(e -> assertThat(((TypeError) e).errorCode()).isEqualTo("FORG0006"));
            assertThatThrownBy(() -> MathFunctions.avg(multiForbidden))
                    .isInstanceOf(TypeError.class)
                    .satisfies(e -> assertThat(((TypeError) e).errorCode()).isEqualTo("FORG0006"));
        }
    }

    @Test
    void testSumAndAvgOnUntypedAtomicSpecialValues() {
        Sequence seq = Sequence.of(UntypedAtomic.of("1.5"), UntypedAtomic.of("2.5"));
        assertThat(MathFunctions.sum(seq)).isEqualTo(DoubleValue.of(4.0));
        assertThat(MathFunctions.avg(seq)).isEqualTo(DoubleValue.of(2.0));

        Sequence infSeq = Sequence.of(UntypedAtomic.of("INF"), UntypedAtomic.of("1"));
        assertThat(((DoubleValue) MathFunctions.sum(infSeq)).value()).isEqualTo(Double.POSITIVE_INFINITY);
        assertThat(((DoubleValue) MathFunctions.avg(infSeq)).value()).isEqualTo(Double.POSITIVE_INFINITY);

        Sequence negInfSeq = Sequence.of(UntypedAtomic.of("-INF"), UntypedAtomic.of("1"));
        assertThat(((DoubleValue) MathFunctions.sum(negInfSeq)).value()).isEqualTo(Double.NEGATIVE_INFINITY);
        assertThat(((DoubleValue) MathFunctions.avg(negInfSeq)).value()).isEqualTo(Double.NEGATIVE_INFINITY);

        Sequence nanSeq = Sequence.of(UntypedAtomic.of("NaN"), UntypedAtomic.of("1"));
        assertThat(((DoubleValue) MathFunctions.sum(nanSeq)).value()).isNaN();
        assertThat(((DoubleValue) MathFunctions.avg(nanSeq)).value()).isNaN();

        Sequence badSeq = Sequence.of(UntypedAtomic.of("Infinity"));
        assertThatThrownBy(() -> MathFunctions.sum(badSeq))
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> assertThat(((DynamicError) e).errorCode()).isEqualTo("FORG0001"));
        assertThatThrownBy(() -> MathFunctions.avg(badSeq))
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> assertThat(((DynamicError) e).errorCode()).isEqualTo("FORG0001"));
    }

    @Test
    void testSumAndAvgOnDocumentNodeFallback() {
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder();
        int doc = b.startDocument();
        b.startElement("val");
        b.addText("42.5");
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();

        assertThat(MathFunctions.sum(NodeSequence.ofSingle(store, doc))).isEqualTo(DoubleValue.of(42.5));
        assertThat(MathFunctions.avg(NodeSequence.ofSingle(store, doc))).isEqualTo(DoubleValue.of(42.5));
    }

    @Test
    void testDirectFlatNodeStoreSumEdgeCases() {
        // Element with a child element having an attribute followed by a sibling text node must NOT use directTextNodeId
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder();
        b.startDocument();
        int root = b.startElement("root");
        int emptyAttr = b.addAttribute("emptyAttr", "");
        int tricky = b.startElement("tricky");
        b.startElement("child");
        b.addAttribute("a", "ignored");
        b.addText("1");
        b.endElement();
        b.addText("2");
        b.endElement();
        int singleDigit = b.startElement("d1");
        b.addText("7");
        b.endElement();
        int twoDigit = b.startElement("d2");
        b.addText("42");
        b.endElement();
        int nineDigit = b.startElement("d9");
        b.addText("999999999");
        b.endElement();
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();

        assertThat(store.directTextNodeId(tricky)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.directTextNodeId(singleDigit)).isNotEqualTo(NodeStore.NULL_NODE);
        assertThat(store.directTextNodeId(twoDigit)).isNotEqualTo(NodeStore.NULL_NODE);
        assertThat(store.directTextNodeId(nineDigit)).isNotEqualTo(NodeStore.NULL_NODE);
        assertThat(store.directTextNodeId(root)).isEqualTo(NodeStore.NULL_NODE);

        NodeSequence seq = NodeSequence.of(store, new int[] { tricky, singleDigit, twoDigit, nineDigit }, 4);
        assertThat(MathFunctions.sum(seq)).isEqualTo(DoubleValue.of(12.0 + 7.0 + 42.0 + 999999999.0));
        assertThat(MathFunctions.avg(seq)).isEqualTo(DoubleValue.of((12.0 + 7.0 + 42.0 + 999999999.0) / 4.0));

        assertThatThrownBy(() -> MathFunctions.sum(NodeSequence.ofSingle(store, emptyAttr)))
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> assertThat(((DynamicError) e).errorCode()).isEqualTo("FORG0001"));

        // Single-node store with null textBuffer (empty text node) throws FORG0001 cleanly
        FlatNodeStore emptyTextStore = FlatNodeStore.singleRootNode(null, NodeKind.TEXT, -1, "");
        assertThatThrownBy(() -> MathFunctions.sum(NodeSequence.ofSingle(emptyTextStore, 0)))
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> assertThat(((DynamicError) e).errorCode()).isEqualTo("FORG0001"));
    }
}
