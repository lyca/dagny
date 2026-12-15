// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.NodeItem;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;

class CaptureSerializerTest {

    @Test
    void testDeepTree5000ElementsNormalAndReplayMode() {
        int depth = 5_000;

        // 1. Direct tree construction mode
        CaptureSerializer direct = new CaptureSerializer(false);
        direct.startDocument();
        for (int i = 0; i < depth; i++) {
            if (i == 0) {
                direct.startElement("", "e", "urn:def");
                direct.namespace("", "urn:def");
                direct.namespace("a", "urn:a1");
            } else if (i == 2_500) {
                direct.startElement("a", "rebind", "urn:a2");
                direct.namespace("a", "urn:a2");
            } else if (i == 4_000) {
                direct.startElement("", "plain", "");
            } else if (i < 4_000) {
                direct.startElement("", "e", "urn:def");
            } else {
                direct.startElement("", "e", "");
            }
        }
        direct.characters("leaf");
        for (int i = 0; i < depth; i++) {
            direct.endElement();
        }
        direct.endDocument();

        assertThat(direct.getElementDepth()).isZero();
        assertThat(direct.getCapturedItems()).hasSize(1);
        NodeItem doc = (NodeItem) direct.getCapturedItems().get(0);
        NodeStore store = doc.nodeStore();
        assertThat(store.getStringValue(doc.nodeId())).isEqualTo("leaf");

        // Walk down to leaf and verify namespaces at key levels
        int cur = store.getFirstChild(doc.nodeId());
        for (int i = 0; i < depth; i++) {
            if (i == 0) {
                assertThat(store.lookupNamespaceUri(cur, "")).isEqualTo("urn:def");
                assertThat(store.lookupNamespaceUri(cur, "a")).isEqualTo("urn:a1");
            } else if (i == 2_500) {
                assertThat(store.lookupNamespaceUri(cur, "a")).isEqualTo("urn:a2");
            } else if (i == 4_000) {
                assertThat(store.lookupNamespaceUri(cur, "")).isEmpty();
                assertThat(store.lookupNamespaceUri(cur, "a")).isEqualTo("urn:a2");
            }
            if (i < depth - 1) {
                cur = store.getFirstChild(cur);
            }
        }
        assertThat(store.getStringValue(cur)).isEqualTo("leaf");

        // 2. Replay mode
        CaptureSerializer replay = new CaptureSerializer(null, false, OutputProperties.DEFAULT.withOmitXmlDeclaration(true), null, true);
        replay.startDocument();
        for (int i = 0; i < depth; i++) {
            if (i == 0) {
                replay.startElement("", "r", "urn:def");
                replay.namespace("", "urn:def");
            } else {
                replay.startElement("", "r", "urn:def");
            }
        }
        replay.characters("ok");
        for (int i = 0; i < depth; i++) {
            replay.endElement();
        }
        replay.endDocument();
        assertThat(replay.getElementDepth()).isZero();

        StringWriter sw = new StringWriter();
        XmlSerializer target = new XmlSerializer(sw, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));
        replay.replayTo(target);
        assertThat(sw.toString()).startsWith("<r xmlns=\"urn:def\"><r>").contains(">ok</r>");
    }

    @Test
    void testInheritNamespacesNoNormalAndReplayMode() {
        // Direct mode
        CaptureSerializer cap = new CaptureSerializer(false);
        cap.startElement("", "outer", "urn:def");
        cap.namespace("", "urn:def");
        cap.namespace("p", "urn:p");
        cap.namespace("q", "urn:q");
        cap.setCurrentElementInheritNamespaces(false);

        // Child does not inherit 'p', 'q', or default unless explicitly declared
        cap.startElement("", "child", "");
        cap.namespace("q", "urn:q-override");
        cap.characters("inside");
        cap.endElement();

        // Sibling after child also does not inherit from outer, unless explicitly declared
        cap.startElement("p", "kept", "urn:p2");
        cap.namespace("p", "urn:p2");
        cap.endElement();
        cap.endElement();

        NodeItem root = (NodeItem) cap.getCapturedItems().get(0);
        NodeStore store = root.nodeStore();
        assertThat(store.getInScopeNamespaces(root.nodeId()))
                .containsEntry("", "urn:def")
                .containsEntry("p", "urn:p")
                .containsEntry("q", "urn:q");

        int child = store.getFirstChild(root.nodeId());
        assertThat(store.lookupNamespaceUri(child, "p")).isEmpty();
        assertThat(store.lookupNamespaceUri(child, "q")).isEqualTo("urn:q-override");
        assertThat(store.lookupNamespaceUri(child, "")).isEmpty();

        int kept = store.getNextSibling(child);
        assertThat(store.lookupNamespaceUri(kept, "p")).isEqualTo("urn:p2");
        assertThat(store.lookupNamespaceUri(kept, "q")).isEmpty();
        assertThat(store.lookupNamespaceUri(kept, "")).isEmpty();

        // Replay mode
        CaptureSerializer replay = new CaptureSerializer(null, false, OutputProperties.DEFAULT.withOmitXmlDeclaration(true), null, true);
        replay.startElement("", "outer", "urn:def");
        replay.namespace("", "urn:def");
        replay.namespace("p", "urn:p");
        replay.setCurrentElementInheritNamespaces(false);
        replay.startElement("", "child", "");
        replay.characters("x");
        replay.endElement();
        replay.endElement();

        StringWriter sw = new StringWriter();
        XmlSerializer xmlSer = new XmlSerializer(sw, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));
        replay.replayTo(xmlSer);
        assertThat(sw.toString()).isEqualTo("<outer xmlns=\"urn:def\" xmlns:p=\"urn:p\"><child xmlns=\"\">x</child></outer>");
    }

    @Test
    void testAtomicSpacingAndNestedResetAndAttributeNamespaceResolution() {
        CaptureSerializer cap = new CaptureSerializer(false);
        cap.startElement("", "root", "");
        cap.namespace("m", "urn:meta");
        cap.attribute("m:id", "7");
        cap.atomicValue("a");
        cap.atomicValue("b");
        cap.startElement("", "inner", "");
        cap.atomicValue("c");
        cap.resetAtomicState();
        cap.atomicValue("d");
        cap.endElement();
        cap.atomicValue("e");
        cap.endElement();

        NodeItem root = (NodeItem) cap.getCapturedItems().get(0);
        NodeStore store = root.nodeStore();
        int attr = store.getFirstAttribute(root.nodeId());
        assertThat(store.getPrefix(attr)).isEqualTo("m");
        assertThat(store.getUri(attr)).isEqualTo("urn:meta");
        assertThat(store.getLocalName(attr)).isEqualTo("id");
        assertThat(store.getStringValue(attr)).isEqualTo("7");
        assertThat(store.getStringValue(root.nodeId())).isEqualTo("a bcd e");
    }
}
