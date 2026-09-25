package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.*;
import de.lyca.dagny.runtime.error.XsltTypeError;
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
}
