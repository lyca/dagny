// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import de.lyca.dagny.runtime.xdm.Item;

import java.util.ArrayList;
import java.util.List;

final class CaptureReplayBuffer {

    enum ReplayKind {
        START_ELEMENT, END_ELEMENT, ATTRIBUTE, NAMESPACE, CHARACTERS,
        ATOMIC_VALUE, COMMENT, PROCESSING_INSTRUCTION, ITEM, RESET_ATOMIC,
        START_DOCUMENT, END_DOCUMENT, SET_BASE_URI, SET_INHERIT_NAMESPACES
    }

    record ReplayEvent(ReplayKind kind, String a, String b, String c, CharSequence text, boolean flag, Item item) {
    }

    private final List<ReplayEvent> events = new ArrayList<>();

    boolean isEmpty() {
        return events.isEmpty();
    }

    void addStartDocument() {
        events.add(new ReplayEvent(ReplayKind.START_DOCUMENT, null, null, null, null, false, null));
    }

    void addSetBaseUri(String baseUri) {
        events.add(new ReplayEvent(ReplayKind.SET_BASE_URI, baseUri, null, null, null, false, null));
    }

    void addSetInheritNamespaces(boolean inherit) {
        events.add(new ReplayEvent(ReplayKind.SET_INHERIT_NAMESPACES, null, null, null, null, inherit, null));
    }

    void addEndDocument() {
        events.add(new ReplayEvent(ReplayKind.END_DOCUMENT, null, null, null, null, false, null));
    }

    void addItem(Item item) {
        events.add(new ReplayEvent(ReplayKind.ITEM, null, null, null, null, false, item));
    }

    void addCharacters(CharSequence text, boolean disableOutputEscaping) {
        events.add(new ReplayEvent(ReplayKind.CHARACTERS, null, null, null, text, disableOutputEscaping, null));
    }

    void addAtomicValue(String val) {
        events.add(new ReplayEvent(ReplayKind.ATOMIC_VALUE, null, val, null, null, false, null));
    }

    void addStartElement(String prefix, String localName, String uri) {
        events.add(new ReplayEvent(ReplayKind.START_ELEMENT, prefix, localName, uri, null, false, null));
    }

    void addEndElement(String prefix, String localName) {
        events.add(new ReplayEvent(ReplayKind.END_ELEMENT, prefix, localName, null, null, false, null));
    }

    void addResetAtomic() {
        events.add(new ReplayEvent(ReplayKind.RESET_ATOMIC, null, null, null, null, false, null));
    }

    void addAttribute(String name, String val) {
        events.add(new ReplayEvent(ReplayKind.ATTRIBUTE, name, val, null, null, false, null));
    }

    void addNamespace(String prefix, String uri) {
        events.add(new ReplayEvent(ReplayKind.NAMESPACE, prefix, uri, null, null, false, null));
    }

    void addComment(CharSequence text) {
        events.add(new ReplayEvent(ReplayKind.COMMENT, null, null, null, text, false, null));
    }

    void addProcessingInstruction(String target, CharSequence data) {
        events.add(new ReplayEvent(ReplayKind.PROCESSING_INSTRUCTION, target, null, null, data, false, null));
    }

    void replayTo(XmlSerializer target, DtdMetadata capturedDtdMetadata) {
        if (target == null) {
            return;
        }
        if (capturedDtdMetadata != null) {
            target.propagateUnparsedEntities(capturedDtdMetadata);
        }
        for (ReplayEvent ev : events) {
            switch (ev.kind()) {
                case START_DOCUMENT -> target.startDocument();
                case END_DOCUMENT -> target.endDocument();
                case SET_BASE_URI -> target.setBaseUri(ev.a());
                case SET_INHERIT_NAMESPACES -> target.setCurrentElementInheritNamespaces(ev.flag());
                case START_ELEMENT -> target.startElement(ev.a(), ev.b(), ev.c());
                case END_ELEMENT -> target.endElement(ev.a(), ev.b());
                case ATTRIBUTE -> target.attribute(ev.a(), ev.b());
                case NAMESPACE -> target.namespace(ev.a(), ev.b());
                case CHARACTERS -> target.characters(ev.text(), ev.flag());
                case ATOMIC_VALUE -> target.atomicValue(ev.b());
                case COMMENT -> target.comment(ev.text());
                case PROCESSING_INSTRUCTION -> target.processingInstruction(ev.a(), ev.text());
                case RESET_ATOMIC -> target.resetAtomicState();
                case ITEM -> ComplexContentProcessor.emitComplexItemToTarget(ev.item(), target);
            }
        }
    }
}
