package de.lyca.dagny.compiler.type;

import de.lyca.dagny.runtime.type.*;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SequenceTypeParserTest {

    @Test
    void parseDefaultAndEmpty() {
        assertThat(SequenceTypeParser.parse(null)).isEqualTo(SequenceType.ANY);
        assertThat(SequenceTypeParser.parse("")).isEqualTo(SequenceType.ANY);
        assertThat(SequenceTypeParser.parse("   ")).isEqualTo(SequenceType.ANY);
        assertThat(SequenceTypeParser.parse("empty-sequence()")).isEqualTo(SequenceType.EMPTY);
    }

    @Test
    void parseItemTypes() {
        SequenceType item = SequenceTypeParser.parse("item()");
        assertThat(item.occurrence()).isEqualTo(Occurrence.EXACTLY_ONE);
        assertThat(item.itemType()).isInstanceOf(AnyItemType.class);

        SequenceType itemStar = SequenceTypeParser.parse("item()*");
        assertThat(itemStar.occurrence()).isEqualTo(Occurrence.ZERO_OR_MORE);
        assertThat(itemStar.itemType()).isInstanceOf(AnyItemType.class);

        SequenceType itemPlus = SequenceTypeParser.parse("item()+");
        assertThat(itemPlus.occurrence()).isEqualTo(Occurrence.ONE_OR_MORE);

        SequenceType itemOpt = SequenceTypeParser.parse("item()?");
        assertThat(itemOpt.occurrence()).isEqualTo(Occurrence.ZERO_OR_ONE);
    }

    @Test
    void parseNodeTypes() {
        SequenceType nodeStar = SequenceTypeParser.parse("node()*");
        assertThat(nodeStar.occurrence()).isEqualTo(Occurrence.ZERO_OR_MORE);
        assertThat(nodeStar.itemType()).isInstanceOf(AnyNodeType.class);

        SequenceType elem = SequenceTypeParser.parse("element()");
        assertThat(elem.itemType()).isInstanceOf(ElementTest.class);
        assertThat(((ElementTest) elem.itemType()).localName()).isNull();

        SequenceType namedElem = SequenceTypeParser.parse("element(foo)*");
        assertThat(namedElem.occurrence()).isEqualTo(Occurrence.ZERO_OR_MORE);
        assertThat(((ElementTest) namedElem.itemType()).localName()).isEqualTo("foo");

        SequenceType attr = SequenceTypeParser.parse("attribute(id)?");
        assertThat(attr.occurrence()).isEqualTo(Occurrence.ZERO_OR_ONE);
        assertThat(((AttributeTest) attr.itemType()).localName()).isEqualTo("id");

        SequenceType text = SequenceTypeParser.parse("text()");
        assertThat(text.itemType()).isInstanceOf(TextTest.class);
    }

    @Test
    void parseAtomicTypes() {
        SequenceType str = SequenceTypeParser.parse("xs:string");
        assertThat(str.occurrence()).isEqualTo(Occurrence.EXACTLY_ONE);
        assertThat(str.itemType()).isEqualTo(AtomicItemType.STRING);
        assertThat(str.matches(StringValue.of("abc"))).isTrue();
        assertThat(str.matches(IntegerValue.of(123))).isFalse();

        SequenceType intOpt = SequenceTypeParser.parse("xs:integer?");
        assertThat(intOpt.occurrence()).isEqualTo(Occurrence.ZERO_OR_ONE);
        assertThat(intOpt.itemType()).isEqualTo(AtomicItemType.INTEGER);
        assertThat(intOpt.matches(Sequence.empty())).isTrue();
        assertThat(intOpt.matches(IntegerValue.of(42))).isTrue();

        SequenceType boolPlus = SequenceTypeParser.parse("xs:boolean+");
        assertThat(boolPlus.occurrence()).isEqualTo(Occurrence.ONE_OR_MORE);
        assertThat(boolPlus.itemType()).isEqualTo(AtomicItemType.BOOLEAN);
    }

    @Test
    void parseMapAndArray() {
        SequenceType mapType = SequenceTypeParser.parse("map(*)");
        assertThat(mapType.itemType()).isInstanceOf(MapTest.class);

        SequenceType arrayType = SequenceTypeParser.parse("array(*)?");
        assertThat(arrayType.occurrence()).isEqualTo(Occurrence.ZERO_OR_ONE);
        assertThat(arrayType.itemType()).isInstanceOf(ArrayTest.class);
    }
}
