package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.junit.jupiter.api.Test;

import java.io.StringReader;

import static org.assertj.core.api.Assertions.assertThat;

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
        assertThat(plainAttr.size()).isEqualTo(1);
        assertThat(plainAttr.head().stringValue()).isEqualTo("r1");

        Sequence uriAttr = TransformExpressionHelper.selectAttributeByUriAndLocalName(null, store, rootId, "urn:x", "id");
        assertThat(uriAttr.size()).isEqualTo(1);
        assertThat(uriAttr.head().stringValue()).isEqualTo("rx");

        Sequence missingAttr = TransformExpressionHelper.selectAttributeByUriAndLocalName(null, store, rootId, "urn:missing", "missingAttr");
        assertThat(missingAttr.isEmpty()).isTrue();
        assertThat(store.getNamePool().findLocalNameCode("missingAttr")).isEqualTo(-1);
    }
}
