package de.lyca.dagny.runtime.serializer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * High-performance streaming serializer writing formatted XML, HTML, and text trees
 * directly into an {@link Appendable} destination with minimal allocation.
 */
public class XmlSerializer {

    private static final Set<String> HTML_VOID_ELEMENTS = Set.of(
            "area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr"
    );

    private final Appendable out;
    private OutputProperties properties;
    private boolean insideTag = false;
    private boolean documentStarted = false;
    private boolean hasWrittenContent = false;
    private final Map<String, String> pendingAttributes = new LinkedHashMap<>();
    private final Deque<String> elementStack = new ArrayDeque<>();
    private final Deque<Map<String, String>> nsScopeStack = new ArrayDeque<>();
    private int indentLevel = 0;
    private boolean lastWasStartTag = false;
    private boolean lastWasEndTag = false;
    private boolean lastWasText = false;
    private boolean lastWasAtomic = false;

    public XmlSerializer(Appendable out) {
        this(out, OutputProperties.DEFAULT);
    }

    public XmlSerializer(Appendable out, OutputProperties properties) {
        this.out = out;
        this.properties = properties != null ? properties : OutputProperties.DEFAULT;
    }

    public OutputProperties getProperties() {
        return properties;
    }

    public void setProperties(OutputProperties properties) {
        if (!documentStarted) {
            this.properties = properties != null ? properties : OutputProperties.DEFAULT;
        }
    }

    public boolean hasWrittenContent() {
        return hasWrittenContent;
    }

    public void ensureDocumentEnded() {
        try {
            closeStartTagIfNeeded();
            if (!documentStarted) {
                ensureDocumentStarted(null, null);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void ensureDocumentStarted(String rootPrefix, String rootLocal) throws IOException {
        if (!documentStarted) {
            documentStarted = true;
            if ("xml".equalsIgnoreCase(properties.method())) {
                if (!properties.omitXmlDeclaration()) {
                    out.append("<?xml version=\"").append(properties.version()).append("\" encoding=\"").append(properties.encoding()).append("\"");
                    if (properties.standalone() != null && !"omit".equalsIgnoreCase(properties.standalone())) {
                        out.append(" standalone=\"").append(properties.standalone()).append("\"");
                    }
                    out.append("?>\n");
                }
                                if (properties.doctypeSystem() != null) {
                    String rootName = (rootPrefix != null && !rootPrefix.isEmpty()) ? rootPrefix + ":" + rootLocal : rootLocal;
                    out.append("<!DOCTYPE ").append(rootName);
                    if (properties.doctypePublic() != null) {
                        out.append(" PUBLIC \"").append(properties.doctypePublic()).append("\" \"").append(properties.doctypeSystem()).append("\"");
                    } else {
                        out.append(" SYSTEM \"").append(properties.doctypeSystem()).append("\"");
                    }
                    out.append(">\n");
                }
            } else if ("html".equalsIgnoreCase(properties.method())) {
                if (properties.doctypePublic() != null || properties.doctypeSystem() != null) {
                    out.append("<!DOCTYPE html");
                    if (properties.doctypePublic() != null) {
                        out.append(" PUBLIC \"").append(properties.doctypePublic()).append("\"");
                        if (properties.doctypeSystem() != null) {
                            out.append(" \"").append(properties.doctypeSystem()).append("\"");
                        }
                    } else if (properties.doctypeSystem() != null) {
                        out.append(" SYSTEM \"").append(properties.doctypeSystem()).append("\"");
                    }
                    out.append(">\n");
                }
            }
        }
    }

    public void startElement(String prefix, String localName) {
        hasWrittenContent = true;
        try {
            ensureDocumentStarted(prefix, localName);
            closeStartTagIfNeeded();

            String qName = (prefix != null && !prefix.isEmpty()) ? prefix + ":" + localName : localName;
            elementStack.push(qName);
            nsScopeStack.push(new HashMap<>());

            if ("text".equalsIgnoreCase(properties.method())) {
                return;
            }

            if (properties.indent() && (lastWasStartTag || lastWasEndTag)) {
                out.append('\n');
                for (int i = 0; i < indentLevel; i++) {
                    out.append("  ");
                }
            }

            out.append('<');
            if (prefix != null && !prefix.isEmpty()) {
                out.append(prefix).append(':');
            }
            out.append(localName);
            insideTag = true;
            lastWasStartTag = true;
            lastWasEndTag = false;
            lastWasText = false;
            lastWasAtomic = false;
            indentLevel++;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public boolean isInsideTag() {
        return insideTag;
    }

    public boolean isInsideElement() {
        return !elementStack.isEmpty();
    }

    public void attribute(String name, String value) {
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        if (!insideTag) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE0410", "Cannot write attribute outside of start tag or after child nodes have been written");
        }
        if ("xmlns".equals(name) || name.startsWith("xmlns:")) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE0850", "Cannot create attribute named 'xmlns' or with prefix 'xmlns'");
        }
        pendingAttributes.put(name, value != null ? value : "");
    }

    public void namespace(String prefix, String uri) {
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        if (!insideTag) {
            throw new IllegalStateException("Cannot write namespace declaration outside of start tag");
        }
        String p = prefix != null ? prefix : "";
        String u = uri != null ? uri : "";
        for (Map<String, String> scope : nsScopeStack) {
            if (u.equals(scope.get(p))) {
                return;
            }
            if (scope.containsKey(p)) {
                break;
            }
        }
        if (!nsScopeStack.isEmpty()) {
            nsScopeStack.peek().put(p, u);
        }
        String attrName = p.isEmpty() ? "xmlns" : "xmlns:" + p;
        pendingAttributes.put(attrName, u);
    }

    public void characters(CharSequence text, boolean disableOutputEscaping) {
        if (text == null || text.length() == 0) return;
        if (!text.toString().isBlank()) {
            hasWrittenContent = true;
        }
        try {
            ensureDocumentStarted(null, null);
            closeStartTagIfNeeded();

            if ("text".equalsIgnoreCase(properties.method())) {
                out.append(text);
                lastWasText = true;
                return;
            }

            String currentElem = elementStack.peek();
            boolean isCdata = currentElem != null && (
                    properties.cdataSectionElements().contains(currentElem) ||
                    (currentElem.contains(":") && properties.cdataSectionElements().contains(currentElem.substring(currentElem.indexOf(':') + 1)))
            );

            if (isCdata) {
                out.append("<![CDATA[").append(text).append("]]>");
            } else if (disableOutputEscaping) {
                out.append(text);
            } else {
                writeEscapedText(text);
            }
            lastWasStartTag = false;
            lastWasEndTag = false;
            lastWasText = true;
            lastWasAtomic = false;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void comment(CharSequence text) {
        hasWrittenContent = true;
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        try {
            ensureDocumentStarted(null, null);
            closeStartTagIfNeeded();

            if (properties.indent() && (lastWasStartTag || lastWasEndTag)) {
                out.append('\n');
                for (int i = 0; i < indentLevel; i++) {
                    out.append("  ");
                }
            }

            out.append("<!--").append(text != null ? text : "").append("-->");
            lastWasStartTag = false;
            lastWasEndTag = true;
            lastWasText = false;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void processingInstruction(String target, CharSequence data) {
        hasWrittenContent = true;
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        try {
            ensureDocumentStarted(null, null);
            closeStartTagIfNeeded();

            if (properties.indent() && (lastWasStartTag || lastWasEndTag)) {
                out.append('\n');
                for (int i = 0; i < indentLevel; i++) {
                    out.append("  ");
                }
            }

            out.append("<?").append(target);
            if (data != null && data.length() > 0) {
                out.append(' ').append(data);
            }
            out.append("?>");
            lastWasStartTag = false;
            lastWasEndTag = true;
            lastWasText = false;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void endElement() {
        endElement(null, null);
    }

    public void endElement(String prefix, String localName) {
        try {
            closeStartTagIfNeeded();
            if (!nsScopeStack.isEmpty()) {
                nsScopeStack.pop();
            }
            String currentElem = !elementStack.isEmpty() ? elementStack.pop() : (prefix != null && !prefix.isEmpty() ? prefix + ":" + localName : localName);
            indentLevel = Math.max(0, indentLevel - 1);

            if ("text".equalsIgnoreCase(properties.method())) {
                return;
            }

            String checkName = (localName != null && !localName.isEmpty()) ? localName : (currentElem.contains(":") ? currentElem.substring(currentElem.indexOf(':') + 1) : currentElem);
            boolean isHtml = "html".equalsIgnoreCase(properties.method());
            if (isHtml && HTML_VOID_ELEMENTS.contains(checkName.toLowerCase())) {
                lastWasStartTag = false;
                lastWasEndTag = true;
                lastWasText = false;
                return;
            }

            if (properties.indent() && lastWasEndTag && !lastWasText) {
                out.append('\n');
                for (int i = 0; i < indentLevel; i++) {
                    out.append("  ");
                }
            }

            out.append("</").append(currentElem).append('>');

            lastWasStartTag = false;
            lastWasEndTag = true;
            lastWasText = false;
            lastWasAtomic = false;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void resetAtomicState() {
        lastWasAtomic = false;
    }

    public void atomicValue(String val) {
        if (val != null && !val.isBlank()) {
            hasWrittenContent = true;
        }
        if (lastWasAtomic) {
            characters(" ", false);
        }
        characters(val, false);
        lastWasAtomic = true;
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
        Map<String, String> charMaps = properties.characterMaps();
        boolean hasCharMaps = charMaps != null && !charMaps.isEmpty();

        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (hasCharMaps) {
                String repl = charMaps.get(String.valueOf(c));
                if (repl != null) {
                    out.append(repl);
                    continue;
                }
            }
            switch (c) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                case 13 -> out.append("&#xd;");
                default -> {
                    if (c < 0x20 && c != 9 && c != 10) {
                        out.append("&#").append(Integer.toString((int) c)).append(';');
                    } else {
                        out.append(c);
                    }
                }
            }
        }
    }

    private void writeEscapedAttribute(CharSequence text) throws IOException {
        int len = text.length();
        Map<String, String> charMaps = properties.characterMaps();
        boolean hasCharMaps = charMaps != null && !charMaps.isEmpty();

        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (hasCharMaps) {
                String repl = charMaps.get(String.valueOf(c));
                if (repl != null) {
                    out.append(repl);
                    continue;
                }
            }
            switch (c) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                case '"' -> out.append("&quot;");
                case 13 -> out.append("&#xd;");
                case 10 -> out.append("&#xa;");
                case 9 -> out.append("&#x9;");
                default -> {
                    if (c < 0x20) {
                        out.append("&#").append(Integer.toString((int) c)).append(';');
                    } else {
                        out.append(c);
                    }
                }
            }
        }
    }
    @Override
    public String toString() {
        return out.toString();
    }
}
