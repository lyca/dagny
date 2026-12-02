// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NodeSequenceTest {

    @Test
    void testExact64BitAndBigIntegerCasting() {
        // > 2^53 (9007199254740992) must not lose lower bits via double conversion
        Item largeLong = NodeSequence.castStringToTargetType("9007199254740993", "xs:integer");
        assertThat(largeLong).isInstanceOf(IntegerValue.class);
        assertThat(((IntegerItem) largeLong).asBigInteger()).isEqualTo(new BigInteger("9007199254740993"));

        Item maxLong = NodeSequence.castStringToTargetType(Long.toString(Long.MAX_VALUE), "xs:long");
        assertThat(maxLong).isEqualTo(IntegerValue.of(Long.MAX_VALUE));

        Item minLong = NodeSequence.castStringToTargetType(Long.toString(Long.MIN_VALUE), "xs:long");
        assertThat(minLong).isEqualTo(IntegerValue.of(Long.MIN_VALUE));

        // > Long.MAX_VALUE -> BigIntegerValue
        String huge = "123456789012345678901234567890";
        Item bigInt = NodeSequence.castStringToTargetType(" " + huge + " ", "xs:integer");
        assertThat(bigInt).isInstanceOf(BigIntegerValue.class);
        assertThat(((IntegerItem) bigInt).asBigInteger()).isEqualTo(new BigInteger(huge));

        String negHuge = "-99999999999999999999999999";
        Item negBigInt = NodeSequence.castStringToTargetType(negHuge, "xs:negativeInteger");
        assertThat(negBigInt).isInstanceOf(BigIntegerValue.class);
        assertThat(((IntegerItem) negBigInt).asBigInteger()).isEqualTo(new BigInteger(negHuge));

        // unsignedLong up to 2^64 - 1
        String uLongMax = "18446744073709551615";
        Item uLongItem = NodeSequence.castStringToTargetType(uLongMax, "xs:unsignedLong");
        assertThat(((IntegerItem) uLongItem).asBigInteger()).isEqualTo(new BigInteger(uLongMax));
    }

    @Test
    void testNodeSequenceAtomizeExactInteger() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int root = builder.startElement("num");
        builder.addText("9007199254740993");
        builder.endElement();
        builder.endDocument();
        FlatNodeStore store = builder.build();

        NodeSequence seq = NodeSequence.of(store, new int[]{root}, 1);
        Sequence atomized = seq.atomize("xs:integer");
        assertThat(atomized.size()).isEqualTo(1);
        assertThat(atomized.head()).isInstanceOf(IntegerItem.class);
        assertThat(((IntegerItem) atomized.head()).asBigInteger()).isEqualTo(new BigInteger("9007199254740993"));
    }

    @Test
    void testInvalidIntegerAndSubtypeBoundsThrowFORG0001() {
        String[] invalidIntegers = {"abc", "1.5", "1e5", "", "   ", "+", "-", "12 34"};
        for (String s : invalidIntegers) {
            assertThatThrownBy(() -> NodeSequence.castStringToTargetType(s, "xs:integer"))
                    .as("Expected FORG0001 for '" + s + "' as xs:integer")
                    .isInstanceOf(XsltDynamicError.class)
                    .hasMessageContaining("FORG0001");
        }

        // Subtype range violations
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("2147483648", "xs:int"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("32768", "xs:short"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("128", "xs:byte"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("-1", "xs:nonNegativeInteger"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("0", "xs:positiveInteger"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("1", "xs:nonPositiveInteger"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("0", "xs:negativeInteger"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("18446744073709551616", "xs:unsignedLong"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("9223372036854775808", "xs:long"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("4294967296", "xs:unsignedInt"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("65536", "xs:unsignedShort"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("256", "xs:unsignedByte"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");

        // Other invalid lexical values must propagate FORG0001 instead of falling back to UntypedAtomic
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("not-a-decimal", "xs:decimal"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("not-a-double", "xs:double"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("not-a-float", "xs:float"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
    }

    @Test
    void testCanonicalizationAndPrimitiveSetOperations() throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(
                "<root xmlns:n=\"urn:n\"><a/><b/><c/><d/><e/></root>"));
        int root = store.getFirstChild(0);
        int a = store.getFirstChild(root);
        int b = store.getNextSibling(a);
        int c = store.getNextSibling(b);
        int d = store.getNextSibling(c);
        int e = store.getNextSibling(d);

        NodeSequence sorted = NodeSequence.of(store, new int[]{a, c, e}, 3);
        NodeSequence unsortedWithDupes = NodeSequence.of(store, new int[]{d, b, d, a}, 4);
        assertThat(sorted.isSortedAndDeduplicated()).isTrue();
        assertThat(unsortedWithDupes.isSortedAndDeduplicated()).isFalse();

        NodeSequence canonical = unsortedWithDupes.toCanonicalNodeSequence();
        assertThat(canonical.isSortedAndDeduplicated()).isTrue();
        assertThat(toIdList(canonical)).containsExactly(a, b, d);
        // Original unsorted array must remain untouched
        assertThat(toIdList(unsortedWithDupes)).containsExactly(d, b, d, a);

        NodeSequence union = unsortedWithDupes.union(sorted);
        assertThat(union.isSortedAndDeduplicated()).isTrue();
        assertThat(toIdList(union)).containsExactly(a, b, c, d, e);

        NodeSequence intersect = unsortedWithDupes.intersect(sorted);
        assertThat(intersect.isSortedAndDeduplicated()).isTrue();
        assertThat(toIdList(intersect)).containsExactly(a);

        NodeSequence disjoint = sorted.intersect(NodeSequence.of(store, new int[]{b, d}, 2));
        assertThat(disjoint.isEmpty()).isTrue();

        NodeSequence except = unsortedWithDupes.except(sorted);
        assertThat(except.isSortedAndDeduplicated()).isTrue();
        assertThat(toIdList(except)).containsExactly(b, d);

        // Empty operand edge cases
        NodeSequence empty = NodeSequence.empty(store);
        assertThat(toIdList(empty.union(sorted))).containsExactly(a, c, e);
        assertThat(toIdList(sorted.union(empty))).containsExactly(a, c, e);
        assertThat(empty.intersect(sorted).isEmpty()).isTrue();
        assertThat(sorted.intersect(empty).isEmpty()).isTrue();
        assertThat(empty.except(sorted).isEmpty()).isTrue();
        assertThat(toIdList(sorted.except(empty))).containsExactly(a, c, e);

        // Cross-store guard
        FlatNodeStore otherStore = new XmlTreeLoader().load(new StringReader("<other/>"));
        NodeSequence otherSeq = NodeSequence.of(otherStore, new int[]{otherStore.getFirstChild(0)}, 1);
        assertThatThrownBy(() -> sorted.union(otherSeq)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sorted.intersect(otherSeq)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sorted.except(otherSeq)).isInstanceOf(IllegalArgumentException.class);

        // Virtual namespace nodes document ordering during merge
        NodeSequence nsNodes = AxisNavigator.select(AxisKind.NAMESPACE, store, root, NodeFilters.anyNode());
        NodeSequence mergedWithNs = nsNodes.union(NodeSequence.of(store, new int[]{root, a}, 2));
        assertThat(mergedWithNs.isSortedAndDeduplicated()).isTrue();
        // In document order: <root> precedes its namespace nodes, which precede child <a>
        assertThat(mergedWithNs.nodeIds()[0]).isEqualTo(root);
        assertThat(mergedWithNs.nodeIds()[mergedWithNs.size() - 1]).isEqualTo(a);
        assertThat(toIdList(mergedWithNs.except(nsNodes))).containsExactly(root, a);
        assertThat(toIdList(mergedWithNs.intersect(nsNodes))).isEqualTo(toIdList(nsNodes.toCanonicalNodeSequence()));
    }

    private static List<Integer> toIdList(NodeSequence seq) {
        List<Integer> ids = new ArrayList<>(seq.size());
        seq.forEachNodeId(ids::add);
        return ids;
    }
}
