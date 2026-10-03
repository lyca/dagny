package de.lyca.dagny.runtime.serializer;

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
        PROCESSING_INSTRUCTION
    }

    public record SerializerRecord(
            EventType type,
            String name,
            String value,
            CharSequence text,
            boolean disableEscaping
    ) {}

    private final List<SerializerRecord> records = new ArrayList<>();
    private boolean hasContent = false;

    public RecordingXmlSerializer() {
        super(new StringWriter());
    }

    public boolean hasContent() {
        return hasContent;
    }

    public String recordedText() {
        StringBuilder sb = new StringBuilder();
        for (SerializerRecord r : records) {
            if (r.type() == EventType.CHARACTERS && r.text() != null) {
                sb.append(r.text());
            }
        }
        return sb.toString();
    }

    public List<SerializerRecord> getRecords() {
        return records;
    }

    public boolean isPopulated() {
        if (records.isEmpty()) {
            return false;
        }
        int i = 0;
        while (i < records.size()) {
            SerializerRecord r = records.get(i);
            switch (r.type()) {
                case ATTRIBUTE, NAMESPACE -> {
                    return true;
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
                    boolean elemHasAttributes = false;
                    boolean elemHasPopulatedChildren = false;
                    while (j < records.size() && depth > 0) {
                        SerializerRecord child = records.get(j);
                        if (child.type() == EventType.START_ELEMENT) {
                            depth++;
                            elemHasPopulatedChildren = true;
                        } else if (child.type() == EventType.END_ELEMENT) {
                            depth--;
                        } else if (child.type() == EventType.ATTRIBUTE && depth == 1) {
                            elemHasAttributes = true;
                        } else if (child.type() == EventType.CHARACTERS && depth == 1) {
                            if (child.text() != null && child.text().length() > 0) {
                                elemHasPopulatedChildren = true;
                            }
                        } else if ((child.type() == EventType.COMMENT || child.type() == EventType.PROCESSING_INSTRUCTION) && depth == 1) {
                            if (child.text() != null && child.text().length() > 0) {
                                elemHasPopulatedChildren = true;
                            }
                        }
                        j++;
                    }
                    if (elemHasAttributes || elemHasPopulatedChildren) {
                        return true;
                    }
                    i = j;
                }
                case END_ELEMENT -> i++;
            }
        }
        return false;
    }

    public void replay(XmlSerializer target) {
        for (SerializerRecord r : records) {
            switch (r.type()) {
                case START_ELEMENT -> target.startElement(r.name(), r.value());
                case ATTRIBUTE -> target.attribute(r.name(), r.value());
                case NAMESPACE -> target.namespace(r.name(), r.value());
                case CHARACTERS -> target.characters(r.text(), r.disableEscaping());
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
        records.add(new SerializerRecord(EventType.START_ELEMENT, prefix, localName, null, false));
    }

    @Override
    public void startElement(String prefix, String localName) {
        hasContent = true;
        records.add(new SerializerRecord(EventType.START_ELEMENT, prefix, localName, null, false));
    }

    @Override
    public void attribute(String name, String value) {
        hasContent = true;
        records.add(new SerializerRecord(EventType.ATTRIBUTE, name, value, null, false));
    }

    @Override
    public void namespace(String prefix, String uri) {
        records.add(new SerializerRecord(EventType.NAMESPACE, prefix, uri, null, false));
    }

    @Override
    public void characters(CharSequence text, boolean disableOutputEscaping) {
        if (text != null && text.length() > 0) {
            hasContent = true;
            records.add(new SerializerRecord(EventType.CHARACTERS, null, null, text, disableOutputEscaping));
        }
    }

    @Override
    public void endElement() {
        records.add(new SerializerRecord(EventType.END_ELEMENT, null, null, null, false));
    }

    @Override
    public void endElement(String prefix, String localName) {
        records.add(new SerializerRecord(EventType.END_ELEMENT, prefix, localName, null, false));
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
