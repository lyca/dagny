// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.CopyRuntime;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * An XmlSerializer implementation that records serialization events and detects
 * whether non-empty content was output or whether items are populated according to
 * XSLT 3.0 rules, allowing events to be replayed onto a target serializer.
 */
public class RecordingXmlSerializer extends XmlSerializer {

    public enum EventType {
        START_ELEMENT,
        ATTRIBUTE,
        NAMESPACE,
        CHARACTERS,
        END_ELEMENT,
        COMMENT,
        PROCESSING_INSTRUCTION,
        ATOMIC_VALUE,
        ITEM
    }

    public record SerializerRecord(
            EventType type,
            String name,
            String value,
            CharSequence text,
            boolean disableEscaping,
            int depth,
            Item item
    ) {
        public SerializerRecord(EventType type, String name, String value, CharSequence text, boolean disableEscaping) {
            this(type, name, value, text, disableEscaping, 0, null);
        }

        public SerializerRecord(EventType type, String name, String value, CharSequence text, boolean disableEscaping, int depth) {
            this(type, name, value, text, disableEscaping, depth, null);
        }
    }

    private final List<SerializerRecord> records = new ArrayList<>();
    private final List<Item> recordedItems = new ArrayList<>();
    private boolean hasContent = false;
    private int elementDepth = 0;
    private final XmlSerializer parentSerializer;
    private final boolean valueOfCapture;

    public RecordingXmlSerializer() {
        this(null, false);
    }

    public RecordingXmlSerializer(boolean valueOfCapture) {
        this(null, valueOfCapture);
    }

    public RecordingXmlSerializer(XmlSerializer parentSerializer) {
        this(parentSerializer, false);
    }

    public RecordingXmlSerializer(XmlSerializer parentSerializer, boolean valueOfCapture) {
        super(new StringWriter());
        this.parentSerializer = parentSerializer;
        this.valueOfCapture = valueOfCapture;
    }

    public boolean isValueOfCapture() {
        return valueOfCapture;
    }

    public boolean hasContent() {
        return hasContent;
    }

    public String recordedText(String separator) {
        if (records.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        String sep = separator != null ? separator : "";
        boolean previousWasAtomic = false;
        boolean hasPreviousItem = false;

        for (SerializerRecord r : records) {
            if (r.type() == EventType.CHARACTERS) {
                if (r.text() != null) {
                    if (hasPreviousItem && previousWasAtomic) {
                        sb.append(sep);
                    }
                    sb.append(r.text());
                    hasPreviousItem = true;
                    previousWasAtomic = false;
                }
            } else if (r.type() == EventType.ATOMIC_VALUE) {
                if (r.value() != null) {
                    if (hasPreviousItem) {
                        sb.append(sep);
                    }
                    sb.append(r.value());
                    hasPreviousItem = true;
                    previousWasAtomic = true;
                }
            } else if (r.type() == EventType.ATTRIBUTE) {
                if (r.depth() == 0 && r.value() != null) {
                    if (hasPreviousItem) {
                        sb.append(sep);
                    }
                    sb.append(r.value());
                    hasPreviousItem = true;
                    previousWasAtomic = true;
                }
            }
        }
        return sb.toString();
    }

    public String recordedText() {
        return recordedText("");
    }

    public String recordedMessageContent() {
        if (records.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (SerializerRecord r : records) {
            switch (r.type()) {
                case CHARACTERS -> {
                    if (r.text() != null) sb.append(r.text());
                }
                case COMMENT -> {
                    if (r.text() != null) sb.append("<!--").append(r.text()).append("-->");
                }
                case PROCESSING_INSTRUCTION -> {
                    sb.append("<?").append(r.name() != null ? r.name() : "").append(" ").append(r.text() != null ? r.text() : "").append("?>");
                }
                case ATOMIC_VALUE -> {
                    if (r.value() != null) sb.append(r.value());
                }
                case START_ELEMENT -> {
                    sb.append("<").append(r.name()).append(">");
                }
                case END_ELEMENT -> {
                    sb.append("</").append(r.name()).append(">");
                }
                case ATTRIBUTE -> {
                    if (r.value() != null) sb.append(r.value());
                }
                default -> {}
            }
        }
        return sb.toString();
    }

    public List<SerializerRecord> getRecords() {
        return records;
    }

    @Override
    public void item(Item item) {
        if (item != null) {
            if (isNonEmptyContentItem(item)) {
                hasContent = true;
            }
            recordedItems.add(item);
            records.add(new SerializerRecord(EventType.ITEM, null, null, null, false, elementDepth, item));
        }
    }

    private static boolean isNonEmptyContentItem(Item item) {
        if (item instanceof AtomicItem ai) {
            return !ai.stringValue().isEmpty();
        }
        if (item instanceof NodeItem ni) {
            NodeStore ns = ni.nodeStore();
            byte k = ns.getNodeKind(ni.nodeId());
            if (k == NodeKind.DOCUMENT) {
                for (int c = ns.getFirstChild(ni.nodeId()); c != NodeStore.NULL_NODE; c = ns.getNextSibling(c)) {
                    if (ns.getNodeKind(c) != NodeKind.TEXT) return true;
                    CharSequence raw = ns.getRawValue(c);
                    if (raw != null && raw.length() > 0) return true;
                }
                return false;
            } else if (k == NodeKind.TEXT) {
                return !ni.stringValue().isEmpty();
            }
        }
        return true;
    }

    public void recordItem(Item item) {
        item(item);
    }

    public List<Item> getRecordedItems() {
        return recordedItems;
    }

    @Override
    public void atomicValue(String val) {
        if (val != null) {
            if (!val.isEmpty()) {
                hasContent = true;
            }
            records.add(new SerializerRecord(EventType.ATOMIC_VALUE, null, val, null, false));
        }
    }

    public boolean isPopulated() {
        if (records.isEmpty()) {
            return false;
        }
        int i = 0;
        while (i < records.size()) {
            SerializerRecord r = records.get(i);
            switch (r.type()) {
                case ITEM -> {
                    if (isItemPopulated(r.item())) {
                        return true;
                    }
                    i++;
                }
                case ATOMIC_VALUE -> {
                    if (r.value() != null && !r.value().isEmpty()) {
                        return true;
                    }
                    i++;
                }
                case ATTRIBUTE -> {
                    if (r.value() != null && !r.value().isEmpty()) {
                        return true;
                    }
                    i++;
                }
                case NAMESPACE -> {
                    i++;
                }
                case CHARACTERS -> {
                    if (r.text() != null && r.text().length() > 0) {
                        return true;
                    }
                    i++;
                }
                case COMMENT, PROCESSING_INSTRUCTION -> {
                    if (r.text() != null && r.text().length() > 0) {
                        return true;
                    }
                    i++;
                }
                case START_ELEMENT -> {
                    int depth = 1;
                    int j = i + 1;
                    boolean elemHasPopulatedChildren = false;
                    while (j < records.size() && depth > 0) {
                        SerializerRecord child = records.get(j);
                        if (child.type() == EventType.START_ELEMENT) {
                            depth++;
                            elemHasPopulatedChildren = true;
                        } else if (child.type() == EventType.END_ELEMENT) {
                            depth--;
                        } else if (child.type() == EventType.CHARACTERS && depth == 1) {
                            if (child.text() != null && child.text().length() > 0) {
                                elemHasPopulatedChildren = true;
                            }
                        } else if (child.type() == EventType.ATOMIC_VALUE && depth == 1) {
                            if (child.value() != null && !child.value().isEmpty()) {
                                elemHasPopulatedChildren = true;
                            }
                        } else if (child.type() == EventType.ITEM && depth == 1) {
                            if (isItemPopulated(child.item())) {
                                elemHasPopulatedChildren = true;
                            }
                        } else if ((child.type() == EventType.COMMENT || child.type() == EventType.PROCESSING_INSTRUCTION) && depth == 1) {
                            if (child.text() != null && child.text().length() > 0) {
                                elemHasPopulatedChildren = true;
                            }
                        }
                        j++;
                    }
                    if (elemHasPopulatedChildren) {
                        return true;
                    }
                    i = j;
                }
                case END_ELEMENT -> i++;
            }
        }
        return false;
    }

    private static boolean isItemPopulated(Item item) {
        if (item == null) return false;
        if (item instanceof MapItem map) {
            return map.mapSize() > 0;
        }
        if (item instanceof ArrayItem arr) {
            return arr.arrayLength() > 0;
        }
        if (item instanceof AtomicItem ai) {
            return !ai.stringValue().isEmpty();
        }
        if (item instanceof NodeItem ni) {
            NodeStore ns = ni.nodeStore();
            byte k = ns.getNodeKind(ni.nodeId());
            if (k == NodeKind.DOCUMENT) {
                for (int c = ns.getFirstChild(ni.nodeId()); c != NodeStore.NULL_NODE; c = ns.getNextSibling(c)) {
                    byte ck = ns.getNodeKind(c);
                    if (ck == NodeKind.TEXT) {
                        CharSequence raw = ns.getRawValue(c);
                        if (raw != null && raw.length() > 0) {
                            return true;
                        }
                    } else {
                        return true;
                    }
                }
                return false;
            }
            if (k == NodeKind.ELEMENT) {
                return ns.getFirstChild(ni.nodeId()) != -1;
            } else if (k == NodeKind.ATTRIBUTE || k == NodeKind.TEXT) {
                return !ni.stringValue().isEmpty();
            }
            return true;
        }
        return true;
    }

    public void replay(XmlSerializer target) {
        replay(target, false);
    }

    public void replayPopulated(XmlSerializer target) {
        replay(target, true);
    }

    private void replay(XmlSerializer target, boolean filterUnpopulated) {
        for (SerializerRecord r : records) {
            switch (r.type()) {
                case ITEM -> {
                    if (!filterUnpopulated || isItemPopulated(r.item())) {
                        if (target instanceof CaptureSerializer || target instanceof RecordingXmlSerializer) {
                            target.recordItem(r.item());
                        } else {
                            CopyRuntime.emitSequenceItem(r.item(), target);
                            target.resetAtomicState();
                        }
                    }
                }
                case ATOMIC_VALUE -> {
                    if (r.value() != null && (!filterUnpopulated || !r.value().isEmpty())) {
                        target.atomicValue(r.value());
                    }
                }
                case START_ELEMENT -> target.startElement(r.name(), r.value());
                case ATTRIBUTE -> target.attribute(r.name(), r.value());
                case NAMESPACE -> target.namespace(r.name(), r.value());
                case CHARACTERS -> {
                    if (!filterUnpopulated || (r.text() != null && r.text().length() > 0)) {
                        target.characters(r.text(), r.disableEscaping());
                    }
                }
                case END_ELEMENT -> {
                    if (r.name() != null) {
                        target.endElement(r.name(), r.value());
                    } else {
                        target.endElement();
                    }
                }
                case COMMENT -> target.comment(r.text());
                case PROCESSING_INSTRUCTION -> target.processingInstruction(r.name(), r.text());
            }
        }
    }

    @Override
    public void startElement(String prefix, String localName, String uri) {
        hasContent = true;
        elementDepth++;
        records.add(new SerializerRecord(EventType.START_ELEMENT, prefix, localName, null, false, elementDepth));
    }

    @Override
    public void startElement(String prefix, String localName) {
        hasContent = true;
        elementDepth++;
        records.add(new SerializerRecord(EventType.START_ELEMENT, prefix, localName, null, false, elementDepth));
    }

    @Override
    public void attribute(String name, CharSequence value) {
        attribute(name, value != null ? value.toString() : null);
    }

    @Override
    public void attribute(String name, String value) {
        if (elementDepth == 0 && parentSerializer != null) {
            parentSerializer.validateCanWriteAttributeOrNamespace("attribute");
        }
        hasContent = true;
        records.add(new SerializerRecord(EventType.ATTRIBUTE, name, value, null, false, elementDepth));
    }

    @Override
    public void namespace(String prefix, String uri) {
        if (elementDepth == 0 && parentSerializer != null) {
            parentSerializer.validateCanWriteAttributeOrNamespace("namespace declaration");
        }
        hasContent = true;
        records.add(new SerializerRecord(EventType.NAMESPACE, prefix, uri, null, false));
    }

    @Override
    public void characters(CharSequence text, boolean disableOutputEscaping) {
        if (text != null) {
            if (text.length() > 0) {
                hasContent = true;
            }
            records.add(new SerializerRecord(EventType.CHARACTERS, null, null, text, disableOutputEscaping));
        }
    }

    @Override
    public void endElement() {
        if (elementDepth > 0) elementDepth--;
        records.add(new SerializerRecord(EventType.END_ELEMENT, null, null, null, false, elementDepth));
    }

    @Override
    public void endElement(String prefix, String localName) {
        if (elementDepth > 0) elementDepth--;
        records.add(new SerializerRecord(EventType.END_ELEMENT, prefix, localName, null, false, elementDepth));
    }

    @Override
    public void comment(CharSequence text) {
        hasContent = true;
        records.add(new SerializerRecord(EventType.COMMENT, null, null, text, false));
    }

    @Override
    public void processingInstruction(String target, CharSequence data) {
        hasContent = true;
        records.add(new SerializerRecord(EventType.PROCESSING_INSTRUCTION, target, null, data, false));
    }
}
