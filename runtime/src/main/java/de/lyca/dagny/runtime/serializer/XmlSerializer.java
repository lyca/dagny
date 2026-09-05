package de.lyca.dagny.runtime.serializer;

import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * High-performance streaming XML serializer writing formatted elements, attributes, and text
 * directly into an {@link Appendable} destination with minimal allocation.
 */
public class XmlSerializer {

    private final Appendable out;
    private boolean insideTag = false;
    private final java.util.Map<String, String> pendingAttributes = new java.util.LinkedHashMap<>();

    public XmlSerializer(Appendable out) {
        this.out = out;
    }

    public void startElement(String prefix, String localName) {
        try {
            closeStartTagIfNeeded();
            out.append('<');
            if (prefix != null && !prefix.isEmpty()) {
                out.append(prefix).append(':');
            }
            out.append(localName);
            insideTag = true;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void attribute(String name, String value) {
        if (!insideTag) {
            throw new IllegalStateException("Cannot write attribute outside of start tag");
        }
        pendingAttributes.put(name, value != null ? value : "");
    }

    public void namespace(String prefix, String uri) {
        if (!insideTag) {
            throw new IllegalStateException("Cannot write namespace declaration outside of start tag");
        }
        String attrName = (prefix == null || prefix.isEmpty()) ? "xmlns" : "xmlns:" + prefix;
        pendingAttributes.put(attrName, uri != null ? uri : "");
    }

    public void characters(CharSequence text, boolean disableOutputEscaping) {
        if (text == null || text.length() == 0) return;
        try {
            closeStartTagIfNeeded();
            if (disableOutputEscaping) {
                out.append(text);
            } else {
                writeEscapedText(text);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void endElement(String prefix, String localName) {
        try {
            closeStartTagIfNeeded();
            out.append("</");
            if (prefix != null && !prefix.isEmpty()) {
                out.append(prefix).append(':');
            }
            out.append(localName).append('>');
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void closeStartTagIfNeeded() throws IOException {
        if (insideTag) {
            for (var entry : pendingAttributes.entrySet()) {
                out.append(' ').append(entry.getKey()).append("=\"");
                writeEscapedAttribute(entry.getValue());
                out.append('"');
            }
            pendingAttributes.clear();
            out.append('>');
            insideTag = false;
        }
    }

    private void writeEscapedText(CharSequence text) throws IOException {
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            switch (c) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                default -> out.append(c);
            }
        }
    }

    private void writeEscapedAttribute(CharSequence text) throws IOException {
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            switch (c) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                case '"' -> out.append("&quot;");
                default -> out.append(c);
            }
        }
    }
}
