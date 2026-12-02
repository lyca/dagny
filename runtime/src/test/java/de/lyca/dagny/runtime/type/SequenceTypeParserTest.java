// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.util.Map;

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
        assertThat(((ElementTest) elem.itemType()).isWildcard()).isTrue();

        SequenceType namedElem = SequenceTypeParser.parse("element(foo)*");
        assertThat(namedElem.occurrence()).isEqualTo(Occurrence.ZERO_OR_MORE);
        assertThat(((ElementTest) namedElem.itemType()).localName()).isEqualTo("foo");

        SequenceType attr = SequenceTypeParser.parse("attribute(id)?");
        assertThat(attr.occurrence()).isEqualTo(Occurrence.ZERO_OR_ONE);
        assertThat(((AttributeTest) attr.itemType()).localName()).isEqualTo("id");

        SequenceType text = SequenceTypeParser.parse("text()");
        assertThat(text.itemType()).isInstanceOf(TextTest.class);

        SequenceType nsNode = SequenceTypeParser.parse("namespace-node()");
        assertThat(nsNode.itemType()).isInstanceOf(NamespaceNodeTest.class);

        SequenceType pi = SequenceTypeParser.parse("processing-instruction('xml-stylesheet')");
        assertThat(pi.itemType()).isInstanceOf(PiTest.class);
        assertThat(((PiTest) pi.itemType()).target()).isEqualTo("xml-stylesheet");

        SequenceType dtDuration = SequenceTypeParser.parse("xs:dayTimeDuration");
        assertThat(dtDuration.itemType()).isEqualTo(AtomicItemType.DAY_TIME_DURATION);

        SequenceType ymDuration = SequenceTypeParser.parse("xs:yearMonthDuration");
        assertThat(ymDuration.itemType()).isEqualTo(AtomicItemType.YEAR_MONTH_DURATION);
    }

    @Test
    void parseExtendedElementAndAttributeTests() {
        SequenceType elemUntyped = SequenceTypeParser.parse("element(*, xs:untyped)");
        assertThat(elemUntyped.itemType()).isInstanceOf(ElementTest.class);
        ElementTest et = (ElementTest) elemUntyped.itemType();
        assertThat(et.isWildcard()).isTrue();
        assertThat(et.schemaTypeName()).isEqualTo("xs:untyped");
        assertThat(et.nillable()).isFalse();

        SequenceType elemNamedNillable = SequenceTypeParser.parse("element(person, xs:untyped?)");
        ElementTest et2 = (ElementTest) elemNamedNillable.itemType();
        assertThat(et2.localName()).isEqualTo("person");
        assertThat(et2.schemaTypeName()).isEqualTo("xs:untyped");
        assertThat(et2.nillable()).isTrue();

        SequenceType attrUntyped = SequenceTypeParser.parse("attribute(*, xs:untypedAtomic)");
        assertThat(attrUntyped.itemType()).isInstanceOf(AttributeTest.class);
        AttributeTest at = (AttributeTest) attrUntyped.itemType();
        assertThat(at.isWildcard()).isTrue();
        assertThat(at.schemaTypeName()).isEqualTo("xs:untypedAtomic");
    }

    @Test
    void parseSchemaElementAndAttributeTests() {
        SequenceType schemaElem = SequenceTypeParser.parse("schema-element(order)");
        assertThat(schemaElem.itemType()).isInstanceOf(SchemaElementTest.class);
        SchemaElementTest se = (SchemaElementTest) schemaElem.itemType();
        assertThat(se.localName()).isEqualTo("order");

        SequenceType schemaAttr = SequenceTypeParser.parse("schema-attribute(id)");
        assertThat(schemaAttr.itemType()).isInstanceOf(SchemaAttributeTest.class);
        SchemaAttributeTest sa = (SchemaAttributeTest) schemaAttr.itemType();
        assertThat(sa.localName()).isEqualTo("id");
    }

    @Test
    void parseDocumentNodeTests() {
        SequenceType docAny = SequenceTypeParser.parse("document-node()");
        assertThat(docAny.itemType()).isInstanceOf(DocumentTest.class);
        assertThat(((DocumentTest) docAny.itemType()).elementTest()).isNull();

        SequenceType docElem = SequenceTypeParser.parse("document-node(element(root))");
        assertThat(docElem.itemType()).isInstanceOf(DocumentTest.class);
        DocumentTest dt = (DocumentTest) docElem.itemType();
        assertThat(dt.elementTest()).isInstanceOf(ElementTest.class);
        assertThat(((ElementTest) dt.elementTest()).localName()).isEqualTo("root");

        SequenceType docSchemaElem = SequenceTypeParser.parse("document-node(schema-element(root))");
        DocumentTest dt2 = (DocumentTest) docSchemaElem.itemType();
        assertThat(dt2.elementTest()).isInstanceOf(SchemaElementTest.class);
    }

    @Test
    void parseCommentsInSequenceType() {
        SequenceType typeWithComments = SequenceTypeParser.parse("(: comment 1 :) element( (: comment 2 :) foo (: comment 3 :) )*");
        assertThat(typeWithComments.occurrence()).isEqualTo(Occurrence.ZERO_OR_MORE);
        assertThat(typeWithComments.itemType()).isInstanceOf(ElementTest.class);
        assertThat(((ElementTest) typeWithComments.itemType()).localName()).isEqualTo("foo");

        SequenceType nestedDoc = SequenceTypeParser.parse("document-node( (: nested (: comment :) here :) element(bar) )");
        assertThat(nestedDoc.itemType()).isInstanceOf(DocumentTest.class);
        assertThat(((ElementTest) ((DocumentTest) nestedDoc.itemType()).elementTest()).localName()).isEqualTo("bar");
    }

    @Test
    void parseNamespaceResolution() {
        Map<String, String> ns = Map.of("my", "http://example.com/ns");
        SequenceType st = SequenceTypeParser.parse("element(my:item, xs:untyped)", ns::get);
        ElementTest et = (ElementTest) st.itemType();
        assertThat(et.uri()).isEqualTo("http://example.com/ns");
        assertThat(et.localName()).isEqualTo("item");
        assertThat(et.elementName()).isEqualTo("Q{http://example.com/ns}item");

        SequenceType schemaSt = SequenceTypeParser.parse("schema-element(my:order)", ns::get);
        SchemaElementTest se = (SchemaElementTest) schemaSt.itemType();
        assertThat(se.uri()).isEqualTo("http://example.com/ns");
        assertThat(se.localName()).isEqualTo("order");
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
