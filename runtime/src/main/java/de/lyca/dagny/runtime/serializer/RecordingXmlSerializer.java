package de.lyca.dagny.runtime.serializer;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * An XmlSerializer implementation that records serialization events and detects
 * whether non-empty content was output, allowing events to be replayed onto a target serializer.
 */
public class RecordingXmlSerializer extends XmlSerializer {

    private final List<Consumer<XmlSerializer>> events = new ArrayList<>();
    private boolean hasContent = false;

    public RecordingXmlSerializer() {
        super(new StringWriter());
    }

    public boolean hasContent() {
        return hasContent;
    }

    public void replay(XmlSerializer target) {
        for (Consumer<XmlSerializer> event : events) {
            event.accept(target);
        }
    }

    @Override
    public void startElement(String prefix, String localName) {
        hasContent = true;
        events.add(s -> s.startElement(prefix, localName));
    }

    @Override
    public void attribute(String name, String value) {
        hasContent = true;
        events.add(s -> s.attribute(name, value));
    }

    @Override
    public void namespace(String prefix, String uri) {
        events.add(s -> s.namespace(prefix, uri));
    }

    @Override
    public void characters(CharSequence text, boolean disableOutputEscaping) {
        if (text != null && text.length() > 0) {
            hasContent = true;
            events.add(s -> s.characters(text, disableOutputEscaping));
        }
    }

    @Override
    public void endElement() {
        events.add(XmlSerializer::endElement);
    }

    @Override
    public void endElement(String prefix, String localName) {
        events.add(s -> s.endElement(prefix, localName));
    }

    @Override
    public void comment(CharSequence text) {
        hasContent = true;
        events.add(s -> s.comment(text));
    }

    @Override
    public void processingInstruction(String target, CharSequence data) {
        hasContent = true;
        events.add(s -> s.processingInstruction(target, data));
    }
}
