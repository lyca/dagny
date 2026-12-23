// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.fn.FunctionIntrospectionHelper;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransformNodeSetAndIntrospectionTest {

    private static FlatNodeStore buildStore(NamePool pool, String docUri, String... kids) {
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
        if (docUri != null) {
            b.setDocumentUri(docUri);
        }
        b.startDocument();
        b.startElement("", "", "root");
        for (String k : kids) {
            b.startElement("", "", k);
            b.endElement();
        }
        b.endElement();
        b.endDocument();
        return b.build();
    }

    @Test
    void concatRangeNodeSetOperationsAndNodeComparisons() {
        // concatOperator (||)
        assertThat(TransformNodeSetAndTypeHelper.concatOperator(null, StringValue.of("a"), StringValue.of("b")).head().stringValue())
                .isEqualTo("ab");
        assertThat(TransformNodeSetAndTypeHelper.concatOperator(null, null, Sequence.empty()).head().stringValue()).isEmpty();
        assertThatThrownBy(() -> TransformNodeSetAndTypeHelper.concatOperator(null, Sequence.of(IntegerValue.of(1), IntegerValue.of(2)), StringValue.of("x")))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // range (to)
        assertThat(TransformNodeSetAndTypeHelper.range(null, IntegerValue.of(1), IntegerValue.of(4)).size()).isEqualTo(4);
        assertThat(TransformNodeSetAndTypeHelper.range(null, Sequence.empty(), IntegerValue.of(4)).isEmpty()).isTrue();
        assertThat(TransformNodeSetAndTypeHelper.range(null, UntypedAtomic.of("2"), UntypedAtomic.of("3")).size()).isEqualTo(2);
        BigInteger huge = BigInteger.TEN.pow(25);
        assertThat(TransformNodeSetAndTypeHelper.range(BigIntegerValue.of(huge.add(BigInteger.ONE)), BigIntegerValue.of(huge), false).isEmpty()).isTrue();
        assertThat(TransformNodeSetAndTypeHelper.range(BigIntegerValue.of(huge), BigIntegerValue.of(huge), false).head()).isEqualTo(BigIntegerValue.of(huge));
        assertThatThrownBy(() -> TransformNodeSetAndTypeHelper.range(BigIntegerValue.of(huge), BigIntegerValue.of(huge.add(BigInteger.ONE)), false))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0002");
        assertThat(TransformNodeSetAndTypeHelper.range(BigIntegerValue.of(BigInteger.valueOf(5)), IntegerValue.of(7), false).size()).isEqualTo(3);
        assertThat(TransformNodeSetAndTypeHelper.range(Sequence.of(IntegerValue.of(1), IntegerValue.of(2)), IntegerValue.of(3), true).size()).isEqualTo(3);
        assertThatThrownBy(() -> TransformNodeSetAndTypeHelper.range(Sequence.of(IntegerValue.of(1), IntegerValue.of(2)), IntegerValue.of(3), false))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> TransformNodeSetAndTypeHelper.range(StringValue.of("1"), IntegerValue.of(3), false))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // Node set operations: union, intersect, except
        NamePool pool = new NamePool();
        FlatNodeStore s1 = buildStore(pool, "urn:doc:1", "a", "b", "c");
        FlatNodeStore s2 = buildStore(pool, null, "x");
        int r1 = s1.getFirstChild(s1.getDocumentNode());
        int a = s1.getFirstChild(r1);
        int b = s1.getNextSibling(a);
        int c = s1.getNextSibling(b);
        int x = s2.getFirstChild(s2.getFirstChild(s2.getDocumentNode()));

        NodeSequence nsAB = NodeSequence.of(s1, new int[]{a, b}, 2);
        NodeSequence nsBC = NodeSequence.of(s1, new int[]{b, c}, 2);
        NodeSequence nsX = NodeSequence.of(s2, new int[]{x}, 1);

        assertThat(TransformNodeSetAndTypeHelper.union(null, nsAB, nsBC).size()).isEqualTo(3);
        assertThat(TransformNodeSetAndTypeHelper.union(null, nsAB, Sequence.empty()).size()).isEqualTo(2);
        assertThat(TransformNodeSetAndTypeHelper.union(null, Sequence.empty(), nsBC).size()).isEqualTo(2);
        assertThat(TransformNodeSetAndTypeHelper.union(null, nsAB, nsX).size()).isEqualTo(3);

        assertThat(TransformNodeSetAndTypeHelper.intersect(null, nsAB, nsBC).size()).isEqualTo(1);
        assertThat(TransformNodeSetAndTypeHelper.intersect(null, nsAB, Sequence.empty()).isEmpty()).isTrue();
        assertThat(TransformNodeSetAndTypeHelper.intersect(null, Sequence.of(NodeItem.of(s1, b), NodeItem.of(s2, x)), nsBC).size()).isEqualTo(1);

        assertThat(TransformNodeSetAndTypeHelper.except(null, nsAB, nsBC).size()).isEqualTo(1);
        assertThat(TransformNodeSetAndTypeHelper.except(null, nsAB, Sequence.empty()).size()).isEqualTo(2);
        assertThat(TransformNodeSetAndTypeHelper.except(null, Sequence.empty(), nsBC).isEmpty()).isTrue();
        assertThat(TransformNodeSetAndTypeHelper.except(null, Sequence.of(NodeItem.of(s1, a), NodeItem.of(s2, x)), nsAB).size()).isEqualTo(1);

        assertThatThrownBy(() -> TransformNodeSetAndTypeHelper.union(null, Sequence.of(IntegerValue.of(1)), Sequence.empty()))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // StreamedNodeItem set ops and node identity/order comparisons
        StreamedNodeItem sn1 = new StreamedNodeItem(null, NodeKind.ELEMENT, 1, "", "el", "", "");
        StreamedNodeItem sn1Copy = new StreamedNodeItem(null, NodeKind.ELEMENT, 1, "", "el", "", "");
        StreamedNodeItem sn2 = new StreamedNodeItem(null, NodeKind.ELEMENT, 2, "", "sub", "", "");
        StreamedNodeItem snAttr = StreamedNodeItem.forAttribute(null, 1, "", "el", "", "v");
        Sequence mixedSet = TransformNodeSetAndTypeHelper.toDocumentOrderedSequence(List.of(sn2, snAttr, sn1, sn1Copy));
        assertThat(mixedSet.size()).isEqualTo(3);

        // nodeIs / nodeBefore / nodeAfter
        NodeItem niA = NodeItem.of(s1, a);
        NodeItem niB = NodeItem.of(s1, b);
        NodeItem niX = NodeItem.of(s2, x);
        assertThat(TransformNodeSetAndTypeHelper.nodeIs(null, Sequence.empty(), niA).isEmpty()).isTrue();
        assertThat(TransformNodeSetAndTypeHelper.nodeIs(null, niA, NodeItem.of(s1, a))).isEqualTo(BooleanValue.TRUE);
        assertThat(TransformNodeSetAndTypeHelper.nodeIs(null, niA, niX)).isEqualTo(BooleanValue.FALSE);
        assertThat(TransformNodeSetAndTypeHelper.nodeIs(null, sn1, sn1)).isEqualTo(BooleanValue.TRUE);

        assertThat(TransformNodeSetAndTypeHelper.nodeBefore(null, Sequence.empty(), niA).isEmpty()).isTrue();
        assertThat(TransformNodeSetAndTypeHelper.nodeBefore(null, niA, niB)).isEqualTo(BooleanValue.TRUE);
        assertThat(TransformNodeSetAndTypeHelper.nodeBefore(null, niA, niX)).isEqualTo(BooleanValue.TRUE); // s1 has docUri, s2 does not
        assertThat(TransformNodeSetAndTypeHelper.nodeBefore(null, sn1, sn2)).isEqualTo(BooleanValue.TRUE);
        assertThat(TransformNodeSetAndTypeHelper.nodeBefore(null, niA, sn1)).isEqualTo(BooleanValue.FALSE);

        assertThat(TransformNodeSetAndTypeHelper.nodeAfter(null, Sequence.empty(), niA).isEmpty()).isTrue();
        assertThat(TransformNodeSetAndTypeHelper.nodeAfter(null, niB, niA)).isEqualTo(BooleanValue.TRUE);
        assertThat(TransformNodeSetAndTypeHelper.nodeAfter(null, niX, niA)).isEqualTo(BooleanValue.TRUE);
        assertThat(TransformNodeSetAndTypeHelper.nodeAfter(null, sn2, sn1)).isEqualTo(BooleanValue.TRUE);
        assertThat(TransformNodeSetAndTypeHelper.nodeAfter(null, niA, sn1)).isEqualTo(BooleanValue.FALSE);

        // Type errors on node comparisons
        assertThatThrownBy(() -> TransformNodeSetAndTypeHelper.nodeIs(null, nsAB, niA)).isInstanceOf(TypeError.class);
        assertThatThrownBy(() -> TransformNodeSetAndTypeHelper.nodeIs(null, IntegerValue.of(1), niA)).isInstanceOf(TypeError.class);
        assertThatThrownBy(() -> TransformNodeSetAndTypeHelper.nodeBefore(null, nsAB, niA)).isInstanceOf(TypeError.class);
        assertThatThrownBy(() -> TransformNodeSetAndTypeHelper.nodeBefore(null, IntegerValue.of(1), niA)).isInstanceOf(TypeError.class);
        assertThatThrownBy(() -> TransformNodeSetAndTypeHelper.nodeAfter(null, nsAB, niA)).isInstanceOf(TypeError.class);
        assertThatThrownBy(() -> TransformNodeSetAndTypeHelper.nodeAfter(null, IntegerValue.of(1), niA)).isInstanceOf(TypeError.class);

        // sortAndDeduplicateNodeItems across same & multiple stores
        List<NodeItem> sameSorted = TransformNodeSetAndTypeHelper.sortAndDeduplicateNodeItems(List.of(niB, niA, niB));
        assertThat(sameSorted).containsExactly(niA, niB);
        List<NodeItem> crossSorted = TransformNodeSetAndTypeHelper.sortAndDeduplicateNodeItems(List.of(niX, niB, niA, niX));
        assertThat(crossSorted).containsExactly(niA, niB, niX);
    }

    @Test
    void functionIntrospectionSystemPropertyFunctionsElementsAndTypes() {
        assertThat(FunctionIntrospectionHelper.availableSystemProperties().size()).isGreaterThanOrEqualTo(13);

        // Default capabilities report supports-namespace-axis = "yes"
        assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:supports-namespace-axis"), null).head().stringValue()).isEqualTo("yes");
        Controller capCtrl = new Controller();
        assertThat(capCtrl.isNamespaceAxisEnabled()).isTrue();
        assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:supports-namespace-axis"), null, capCtrl).head().stringValue()).isEqualTo("yes");
        capCtrl.setNamespaceAxisEnabled(false);
        assertThat(capCtrl.isNamespaceAxisEnabled()).isFalse();
        assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:supports-namespace-axis"), null, capCtrl).head().stringValue()).isEqualTo("no");
        capCtrl.reset();
        assertThat(capCtrl.isNamespaceAxisEnabled()).isTrue();

        // system-property: all standard properties, QName, EQName, prefix, capabilities, errors
        FunctionIntrospectionHelper.ProcessorCapabilities customCaps =
                new FunctionIntrospectionHelper.ProcessorCapabilities(false, false, false, false);
        ScopedValue.where(FunctionIntrospectionHelper.CURRENT_CAPABILITIES, customCaps).run(() -> {
            assertThat(FunctionIntrospectionHelper.systemProperty(Sequence.empty(), null)).isEqualTo(StringValue.EMPTY);
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:version"), null).head().stringValue()).isEqualTo("3.0");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:vendor"), null).head().stringValue()).isEqualTo("Dagn\u00fd");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:vendor-url"), null).head().stringValue()).contains("dagny");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:product-name"), null).head().stringValue()).isEqualTo("Dagn\u00fd");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:product-version"), null).head().stringValue()).isEqualTo("1.0.0");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:is-schema-aware"), null).head().stringValue()).isEqualTo("no");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:supports-streaming"), null).head().stringValue()).isEqualTo("no");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:supports-backwards-compatibility"), null).head().stringValue()).isEqualTo("no");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:supports-namespace-axis"), null).head().stringValue()).isEqualTo("no");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:supports-serialization"), null).head().stringValue()).isEqualTo("yes");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:supports-dynamic-evaluation"), null).head().stringValue()).isEqualTo("no");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:supports-higher-order-functions"), null).head().stringValue()).isEqualTo("yes");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:xpath-version"), null).head().stringValue()).isEqualTo("3.1");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:xsd-version"), null).head().stringValue()).isEqualTo("1.1");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xsl:unknown-prop"), null)).isEqualTo(StringValue.EMPTY);
            assertThat(FunctionIntrospectionHelper.systemProperty(QNameValue.of("xsl", "http://www.w3.org/1999/XSL/Transform", "version"), null).head().stringValue()).isEqualTo("3.0");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("Q{http://www.w3.org/1999/XSL/Transform}xpath-version"), null).head().stringValue()).isEqualTo("3.1");
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("xml:lang"), null)).isEqualTo(StringValue.EMPTY);
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("plain"), null)).isEqualTo(StringValue.EMPTY);
            assertThat(FunctionIntrospectionHelper.systemProperty(StringValue.of("x:version"), Map.of("x", "http://www.w3.org/1999/XSL/Transform")).head().stringValue()).isEqualTo("3.0");

            assertThatThrownBy(() -> FunctionIntrospectionHelper.systemProperty(StringValue.of("123bad"), null))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1390");
            assertThatThrownBy(() -> FunctionIntrospectionHelper.systemProperty(StringValue.of("undef:version"), null))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1390");
            assertThatThrownBy(() -> FunctionIntrospectionHelper.systemProperty(StringValue.of("undef:version"), Map.of("a", "urn:a")))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1390");
        });

        // function-available
        FunctionRegistry reg = FunctionRegistry.standardShared();
        assertThat(FunctionIntrospectionHelper.functionAvailable(Sequence.empty(), null, null, reg)).isEqualTo(BooleanValue.FALSE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("concat"), null, null, reg)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("fn:position"), IntegerValue.of(0), null, reg)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("fn:doc"), IntegerValue.of(1), null, reg)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("fn:document"), IntegerValue.of(2), null, reg)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("fn:key"), IntegerValue.of(3), null, reg)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("fn:function-lookup"), IntegerValue.of(2), null, reg)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("fn:uri-collection"), IntegerValue.of(0), null, reg)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("fn:count"), IntegerValue.of(-1), null, reg)).isEqualTo(BooleanValue.FALSE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("map:merge"), null, null, reg)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("array:size"), IntegerValue.of(1), null, reg)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("math:sin"), IntegerValue.of(1), null, reg)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("xs:integer"), IntegerValue.of(1), null, reg)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("xs:anyType"), IntegerValue.of(1), null, reg)).isEqualTo(BooleanValue.FALSE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("Q{http://www.w3.org/2005/xpath-functions}abs"), IntegerValue.of(1), null, reg)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("xml:nope"), null, null, reg)).isEqualTo(BooleanValue.FALSE);
        assertThat(FunctionIntrospectionHelper.functionAvailable(StringValue.of("m:get"), IntegerValue.of(2), Map.of("m", FunctionRegistry.MAP_URI), reg)).isEqualTo(BooleanValue.TRUE);
        assertThatThrownBy(() -> FunctionIntrospectionHelper.functionAvailable(StringValue.of("bad name"), null, null, reg))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1400");
        assertThatThrownBy(() -> FunctionIntrospectionHelper.functionAvailable(StringValue.of("u:fn"), null, null, reg))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1400");
        assertThatThrownBy(() -> FunctionIntrospectionHelper.functionAvailable(StringValue.of("u:fn"), null, Map.of("a", "urn:a"), reg))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1400");

        // element-available
        assertThat(FunctionIntrospectionHelper.elementAvailable(Sequence.empty(), null)).isEqualTo(BooleanValue.FALSE);
        assertThat(FunctionIntrospectionHelper.elementAvailable(StringValue.of("xsl:iterate"), null)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.elementAvailable(StringValue.of("Q{http://exslt.org/common}document"), null)).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.elementAvailable(StringValue.of("xml:space"), null)).isEqualTo(BooleanValue.FALSE);
        assertThat(FunctionIntrospectionHelper.elementAvailable(StringValue.of("template"), Map.of("", "http://www.w3.org/1999/XSL/Transform"))).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.elementAvailable(StringValue.of("plain"), null)).isEqualTo(BooleanValue.FALSE);
        assertThatThrownBy(() -> FunctionIntrospectionHelper.elementAvailable(StringValue.of("1bad"), null))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1440");
        assertThatThrownBy(() -> FunctionIntrospectionHelper.elementAvailable(StringValue.of("u:el"), null))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1440");
        assertThatThrownBy(() -> FunctionIntrospectionHelper.elementAvailable(StringValue.of("u:el"), Map.of("a", "urn:a")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1440");

        // type-available
        assertThat(FunctionIntrospectionHelper.typeAvailable(Sequence.empty())).isEqualTo(BooleanValue.FALSE);
        assertThat(FunctionIntrospectionHelper.typeAvailable(StringValue.of("xs:integer"))).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.typeAvailable(StringValue.of("xsd:dateTimeStamp"))).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.typeAvailable(StringValue.of("Q{http://www.w3.org/2001/XMLSchema}string"))).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.typeAvailable(StringValue.of("xml:lang"))).isEqualTo(BooleanValue.FALSE);
        assertThat(FunctionIntrospectionHelper.typeAvailable(StringValue.of("integer"), Map.of("", "http://www.w3.org/2001/XMLSchema"))).isEqualTo(BooleanValue.TRUE);
        assertThat(FunctionIntrospectionHelper.typeAvailable(StringValue.of("unknown"))).isEqualTo(BooleanValue.FALSE);
        assertThatThrownBy(() -> FunctionIntrospectionHelper.typeAvailable(StringValue.of("1bad")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1428");
        assertThatThrownBy(() -> FunctionIntrospectionHelper.typeAvailable(StringValue.of("u:t")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1428");
        assertThatThrownBy(() -> FunctionIntrospectionHelper.typeAvailable(StringValue.of("u:t"), Map.of("a", "urn:a")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1428");
    }
}
