// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XsCastHelper;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.transform.FunctionLookupRuntimeHelper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static org.assertj.core.api.Assertions.assertThat;

class SequenceTypeTest {

    @Test
    void matchesAnyAndEmpty() {
        assertThat(SequenceType.ANY.matches(Sequence.empty())).isTrue();
        assertThat(SequenceType.ANY.matches(StringValue.of("hello"))).isTrue();
        assertThat(SequenceType.ANY.matches(Sequence.of(IntegerValue.of(1), IntegerValue.of(2)))).isTrue();

        assertThat(SequenceType.EMPTY.matches(Sequence.empty())).isTrue();
        assertThat(SequenceType.EMPTY.matches(StringValue.of("hello"))).isFalse();
    }

    @Test
    void matchesAtomicTypes() {
        assertThat(SequenceType.STRING.matches(StringValue.of("hello"))).isTrue();
        assertThat(SequenceType.STRING.matches(IntegerValue.of(42))).isFalse();
        assertThat(SequenceType.STRING.matches(Sequence.empty())).isFalse();

        assertThat(SequenceType.STRING_OPTIONAL.matches(Sequence.empty())).isTrue();
        assertThat(SequenceType.STRING_OPTIONAL.matches(StringValue.of("test"))).isTrue();
        assertThat(SequenceType.STRING_OPTIONAL.matches(Sequence.of(StringValue.of("a"), StringValue.of("b")))).isFalse();

        assertThat(SequenceType.INTEGER.matches(IntegerValue.of(100))).isTrue();
        assertThat(SequenceType.INTEGER.matches(StringValue.of("100"))).isFalse();
    }

    @Test
    void matchesNodeTypes() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        int docId = builder.startDocument();
        int elemId = builder.startElement("greeting");
        int attrId = builder.addAttribute("id", "123");
        int textId = builder.addText("world");
        builder.endElement();
        builder.endDocument();
        NodeStore store = builder.build();

        NodeItem docNode = NodeItem.of(store, docId);
        NodeItem elemNode = NodeItem.of(store, elemId);
        NodeItem attrNode = NodeItem.of(store, attrId);
        NodeItem textNode = NodeItem.of(store, textId);

        assertThat(SequenceType.NODE.matches(docNode)).isTrue();
        assertThat(SequenceType.NODE.matches(elemNode)).isTrue();
        assertThat(SequenceType.NODE.matches(textNode)).isTrue();
        assertThat(SequenceType.NODE.matches(StringValue.of("not a node"))).isFalse();

        SequenceType elemType = new SequenceType(ElementTest.ANY, Occurrence.EXACTLY_ONE);
        assertThat(elemType.matches(elemNode)).isTrue();
        assertThat(elemType.matches(textNode)).isFalse();

        SequenceType namedElemType = new SequenceType(new ElementTest("greeting"), Occurrence.EXACTLY_ONE);
        assertThat(namedElemType.matches(elemNode)).isTrue();

        SequenceType otherElemType = new SequenceType(new ElementTest("other"), Occurrence.EXACTLY_ONE);
        assertThat(otherElemType.matches(elemNode)).isFalse();

        // Extended ElementTest with type
        SequenceType untypedElemType = new SequenceType(new ElementTest("*", null, null, "xs:untyped", false), Occurrence.EXACTLY_ONE);
        assertThat(untypedElemType.matches(elemNode)).isTrue();

        // AttributeTest
        SequenceType attrType = new SequenceType(new AttributeTest("id", null, "id", "xs:untypedAtomic"), Occurrence.EXACTLY_ONE);
        assertThat(attrType.matches(attrNode)).isTrue();

        // SchemaElementTest & SchemaAttributeTest
        SequenceType schemaElemType = new SequenceType(new SchemaElementTest("greeting", null, "greeting"), Occurrence.EXACTLY_ONE);
        assertThat(schemaElemType.matches(elemNode)).isTrue();
        SequenceType schemaAttrType = new SequenceType(new SchemaAttributeTest("id", null, "id"), Occurrence.EXACTLY_ONE);
        assertThat(schemaAttrType.matches(attrNode)).isTrue();

        // DocumentTest with nested ElementTest
        SequenceType docTypeWithGreeting = new SequenceType(new DocumentTest(new ElementTest("greeting")), Occurrence.EXACTLY_ONE);
        assertThat(docTypeWithGreeting.matches(docNode)).isTrue();

        SequenceType docTypeWithOther = new SequenceType(new DocumentTest(new ElementTest("other")), Occurrence.EXACTLY_ONE);
        assertThat(docTypeWithOther.matches(docNode)).isFalse();
    }


    @Test
    void testNodeSequenceAtomizationEmptySequenceSafety() {
        FlatNodeStore store = FlatNodeStore.builder().build();
        NodeSequence emptyNodeSeq = NodeSequence.of(store, new int[0], 0);

        // Occurrence ? or * must succeed without throwing
        assertThat(emptyNodeSeq.atomize(SequenceType.INTEGER_OPTIONAL).isEmpty()).isTrue();
        assertThat(emptyNodeSeq.atomize(SequenceType.INTEGER_STAR).isEmpty()).isTrue();
        assertThat(emptyNodeSeq.atomize(SequenceType.STRING_OPTIONAL).isEmpty()).isTrue();
        assertThat(emptyNodeSeq.atomize(SequenceType.STRING_STAR).isEmpty()).isTrue();
        assertThat(emptyNodeSeq.atomize(SequenceType.EMPTY).isEmpty()).isTrue();

        // Cardinality + or exactly one must throw
        assertThatThrownBy(() -> emptyNodeSeq.atomize(SequenceType.INTEGER))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).errorCode()).isEqualTo("XTTE0570"));

        assertThatThrownBy(() -> emptyNodeSeq.atomize(SequenceType.INTEGER, "XTTE0590"))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).errorCode()).isEqualTo("XTTE0590"));

        SequenceType integerPlus = new SequenceType(AtomicItemType.INTEGER, Occurrence.ONE_OR_MORE);
        assertThatThrownBy(() -> emptyNodeSeq.atomize(integerPlus))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).errorCode()).isEqualTo("XTTE0570"));
    }

    @Test
    void testXsErrorTypeAndConstructorSemantics() {
        assertThat(SequenceType.ERROR.matches(Sequence.empty())).isFalse();
        assertThat(SequenceType.ERROR.matches(StringValue.of("x"))).isFalse();
        assertThat(SequenceType.ERROR_OPTIONAL.matches(Sequence.empty())).isTrue();
        assertThat(SequenceType.ERROR_OPTIONAL.matches(IntegerValue.of(1))).isFalse();
        assertThat(SequenceTypeParser.parse("xs:error*").matches(Sequence.empty())).isTrue();
        assertThat(SequenceTypeParser.parse("xs:error+").matches(Sequence.empty())).isFalse();

        assertThat(SequenceType.ERROR_OPTIONAL.isSubtypeOf(SequenceType.EMPTY)).isTrue();
        assertThat(SequenceTypeParser.parse("xs:error*").isSubtypeOf(SequenceType.EMPTY)).isTrue();
        assertThat(SequenceType.ERROR.isSubtypeOf(SequenceType.EMPTY)).isFalse();

        assertThat(XsCastHelper.castSequence(Sequence.empty(), "xs:error", true, null).isEmpty()).isTrue();
        assertThatThrownBy(() -> XsCastHelper.castSequence(Sequence.empty(), "xs:error", false, null))
                .isInstanceOf(XsltDynamicError.class)
                .satisfies(e -> assertThat(((XsltDynamicError) e).errorCode()).isEqualTo("XPTY0004"));
        assertThatThrownBy(() -> XsCastHelper.castSequence(StringValue.of("abc"), "xs:error", true, null))
                .isInstanceOf(XsltDynamicError.class)
                .satisfies(e -> assertThat(((XsltDynamicError) e).errorCode()).isEqualTo("FORG0001"));

        assertThat(XsCastHelper.castableSequence(Sequence.empty(), "xs:error", true, null)).isTrue();
        assertThat(XsCastHelper.castableSequence(Sequence.empty(), "xs:error", false, null)).isFalse();
        assertThat(XsCastHelper.castableSequence(IntegerValue.of(1), "xs:error", true, null)).isFalse();

        FunctionItem fnRef = FunctionLookupRuntimeHelper.resolveNamedRef(null, null, NodeStore.NULL_NODE, "xs:error", 1, null);
        assertThat(fnRef.arity()).isEqualTo(1);
        assertThat(fnRef.parameterTypes()).containsExactly(SequenceType.ANY_ATOMIC_TYPE_OPTIONAL);
        assertThat(fnRef.returnType()).isEqualTo(SequenceType.ERROR_OPTIONAL);
        assertThat(SequenceTypeParser.parse("function(xs:anyAtomicType?) as xs:error?").matches(fnRef)).isTrue();
        assertThat(SequenceTypeParser.parse("function(xs:string) as empty-sequence()").matches(fnRef)).isTrue();

        Sequence lookedUp = FunctionLookupRuntimeHelper.lookup(null, null, NodeStore.NULL_NODE,
                QNameValue.of("xs", FunctionRegistry.XS_URI, "error"), IntegerValue.of(1), null);
        assertThat(lookedUp.head()).isInstanceOf(FunctionItem.class);
        assertThat(((FunctionItem) lookedUp.head()).invoke(java.util.List.of(Sequence.empty())).isEmpty()).isTrue();
    }

    @Test
    void testDerivedAtomicSubtypesAndNotation() {
        Item intVal = IntegerValue.of(42, "int");
        Item longVal = IntegerValue.of(42, "long");
        Item ncnameVal = StringValue.of("foo", "NCName");

        assertThat(SequenceTypeParser.parse("xs:int").matches(intVal)).isTrue();
        assertThat(SequenceTypeParser.parse("xs:long").matches(intVal)).isTrue();
        assertThat(SequenceTypeParser.parse("xs:integer").matches(intVal)).isTrue();
        assertThat(SequenceTypeParser.parse("xs:short").matches(intVal)).isFalse();
        assertThat(SequenceTypeParser.parse("xs:int").matches(IntegerValue.of(42))).isFalse();
        assertThat(SequenceTypeParser.parse("xs:int").matches(longVal)).isFalse();
        assertThat(SequenceTypeParser.parse("xs:token").matches(ncnameVal)).isTrue();
        assertThat(SequenceTypeParser.parse("xs:NCName").matches(ncnameVal)).isTrue();
        assertThat(SequenceTypeParser.parse("xs:NCName").matches(StringValue.of("foo"))).isFalse();
        assertThat(SequenceTypeParser.parse("xs:NOTATION").matches(StringValue.of("foo"))).isFalse();

        assertThatThrownBy(() -> SequenceTypeParser.parse("undeclaredPrefix:integer", p -> null))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> assertThat(((XsltStaticError) e).errorCode()).isEqualTo("XPST0081"));
    }

    @Test
    void testParameterizedMapArrayAndBuiltinFunctionSubtyping() {
        MapItem map = MapItem.of(java.util.Map.of(StringValue.of("a"), Sequence.of(IntegerValue.of(1), IntegerValue.of(2))));
        assertThat(SequenceTypeParser.parse("map(xs:string, xs:integer+)").matches(map)).isTrue();
        assertThat(SequenceTypeParser.parse("map(xs:string, xs:integer)").matches(map)).isFalse();
        assertThat(SequenceTypeParser.parse("map(xs:integer, xs:integer+)").matches(map)).isFalse();
        assertThat(SequenceTypeParser.parse("map(xs:integer, xs:string)").matches(MapItem.EMPTY)).isTrue();

        ArrayItem arr = ArrayItem.of(IntegerValue.of(1), DecimalValue.of("2.5"));
        assertThat(SequenceTypeParser.parse("array(xs:decimal)").matches(arr)).isTrue();
        assertThat(SequenceTypeParser.parse("array(xs:integer)").matches(arr)).isFalse();
        assertThat(SequenceTypeParser.parse("array(xs:integer)").matches(ArrayItem.EMPTY)).isTrue();
        assertThat(SequenceTypeParser.parse("function(xs:integer) as item()*").matches(arr)).isTrue();
        assertThat(SequenceTypeParser.parse("function(xs:integer) as xs:decimal").matches(arr)).isTrue();
        assertThat(SequenceTypeParser.parse("function(xs:decimal) as item()*").matches(arr)).isFalse();

        assertThat(SequenceTypeParser.parse("map(xs:integer, xs:string)").isSubtypeOf(
                SequenceTypeParser.parse("function(xs:anyAtomicType) as item()*"))).isTrue();
        assertThat(SequenceTypeParser.parse("map(xs:integer, xs:string)").isSubtypeOf(
                SequenceTypeParser.parse("function(xs:anyAtomicType) as xs:string?"))).isTrue();
        assertThat(SequenceTypeParser.parse("array(xs:string)").isSubtypeOf(
                SequenceTypeParser.parse("function(xs:integer) as xs:string"))).isTrue();

        FunctionItem name1 = FunctionLookupRuntimeHelper.resolveNamedRef(null, null, NodeStore.NULL_NODE, "fn:name", 1, null);
        FunctionItem name0 = FunctionLookupRuntimeHelper.resolveNamedRef(null, null, NodeStore.NULL_NODE, "fn:name", 0, null);
        FunctionItem filter2 = FunctionLookupRuntimeHelper.resolveNamedRef(null, null, NodeStore.NULL_NODE, "fn:filter", 2, null);

        assertThat(SequenceTypeParser.parse("function(node()?) as xs:string").matches(name1)).isTrue();
        assertThat(SequenceTypeParser.parse("function(element(A)) as xs:anyAtomicType").matches(name1)).isTrue();
        assertThat(SequenceTypeParser.parse("function(element(A)) as xs:NCName").matches(name1)).isFalse();
        assertThat(SequenceTypeParser.parse("function(item()) as xs:string").matches(name1)).isFalse();
        assertThat(SequenceTypeParser.parse("function(item()) as xs:string").matches(name0)).isFalse();
        assertThat(SequenceTypeParser.parse("function(item()*, function(item()) as xs:boolean) as item()*").matches(filter2)).isTrue();
        assertThat(SequenceTypeParser.parse("function(item()*, function(item()*) as xs:boolean) as item()*").matches(filter2)).isTrue();
        assertThat(SequenceTypeParser.parse("function(function(*), item()*) as item()*").matches(filter2)).isFalse();
    }

    @Test
    void testDateTimeStampAndMapFunctionTypeMatching() {
        AtomicItem dts = XsCastHelper.castAtomicItem(StringValue.of("2025-01-01T12:00:00Z"), "xs:dateTimeStamp", null);
        assertThat(SequenceTypeParser.parse("xs:dateTimeStamp").matches(dts)).isTrue();
        assertThat(SequenceTypeParser.parse("xs:dateTime").matches(dts)).isTrue();
        AtomicItem plainDt = XdmCoercion.castAs(dts, AtomicType.DATE_TIME);
        assertThat(SequenceTypeParser.parse("xs:dateTimeStamp").matches(plainDt)).isFalse();
        assertThat(SequenceTypeParser.parse("xs:dateTime").matches(plainDt)).isTrue();
        assertThatThrownBy(() -> XsCastHelper.castAtomicItem(StringValue.of("2025-01-01T12:00:00"), "xs:dateTimeStamp", null))
                .isInstanceOf(XsltDynamicError.class).satisfies(e -> assertThat(((XsltDynamicError) e).errorCode()).isEqualTo("FORG0001"));

        MapItem map = MapItem.of(java.util.Map.of(StringValue.of("k"), IntegerValue.of(1)));
        assertThat(SequenceTypeParser.parse("function(xs:integer) as item()*").matches(map)).isTrue();
        assertThat(SequenceTypeParser.parse("function(xs:string) as item()*").matches(map)).isTrue();
        assertThat(SequenceTypeParser.parse("function(*)").matches(map)).isTrue();
        assertThat(SequenceTypeParser.parse("function(node()) as item()*").matches(map)).isFalse();
        assertThat(SequenceTypeParser.parse("function(xs:string) as xs:anyAtomicType*").matches(map)).isFalse();
        assertThat(SequenceTypeParser.parse("function(xs:string) as xs:string").matches(map)).isFalse();
    }
}
