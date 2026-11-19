package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * High-performance streaming serializer writing formatted XML, HTML, and text trees
 * directly into an {@link Appendable} destination with minimal allocation.
 */
public class XmlSerializer {

    private Appendable out;
    private OutputProperties properties;
    protected boolean insideTag = false;
    private boolean documentStarted = false;
    private boolean doctypeWritten = false;
    private boolean xmlDeclWritten = false;
    private boolean hasWrittenContent = false;
    private boolean isClosed = false;
    private int contentMutationCount = 0;
    protected boolean temporaryOutputState = false;

    private int headDepth = 0;
    private boolean pendingHead = false;
    private StringBuilder headBuffer = null;
    private boolean headHasMetaContentType = false;
    private Appendable originalOut = null;

    private final Map<String, String> pendingAttributes = new LinkedHashMap<>();
    private final XmlNamespaceTracker nsTracker = new XmlNamespaceTracker();
    private final XmlTextEscaper textEscaper = new XmlTextEscaper();
    private final ArrayDeque<Integer> documentDepthStack = new ArrayDeque<>();

    private boolean startTagEmitted = false;
    private int indentLevel = 0;
    private int rootElementCount = 0;
    private int topLevelItemCount = 0;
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
        this.properties.validate();
        this.textEscaper.initCharsetEncoder(this.properties.encoding());
    }

    public boolean isClosed() { return isClosed; }

    public void setClosed(boolean isClosed) { this.isClosed = isClosed; }

    public int contentMutationCount() { return contentMutationCount; }

    protected void recordContentMutation() { contentMutationCount++; }

    public boolean isTemporaryOutputState() { return temporaryOutputState; }

    public void setTemporaryOutputState(boolean temporaryOutputState) { this.temporaryOutputState = temporaryOutputState; }

    public boolean hasWrittenContent() { return hasWrittenContent; }

    public boolean isInsideTag() { return insideTag; }

    public boolean isInsideElement() { return !nsTracker.elementStack.isEmpty(); }

    public int getElementDepth() { return nsTracker.elementStack.size(); }

    public boolean isCurrentElementInNoNamespace() { return nsTracker.isCurrentElementInNoNamespace(); }

    public boolean hasActiveDefaultNamespace() { return nsTracker.hasActiveDefaultNamespace(); }

    public String generateInventedPrefix(String basePrefix) { return nsTracker.generateInventedPrefix(basePrefix, pendingAttributes); }

    public String getInScopeUri(String prefix) { return nsTracker.getInScopeUri(prefix); }

    public OutputProperties getProperties() { return properties; }

    public void setProperties(OutputProperties properties) {
        if (!documentStarted) {
            this.properties = properties != null ? properties : OutputProperties.DEFAULT;
            this.properties.validate();
            this.textEscaper.initCharsetEncoder(this.properties.encoding());
        }
    }

    public static boolean isValidPubid(String s) { return OutputProperties.isValidPubid(s); }

    public void startDocument() {
        try {
            textEscaper.closeCdataIfNeeded(out);
            closeStartTagIfNeeded();
            documentDepthStack.push(nsTracker.elementStack.size());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void endDocument() {
        if (!documentDepthStack.isEmpty()) {
            documentDepthStack.pop();
        }
    }

    public void setBaseUri(String baseUri) {}

    public void ensureDocumentEnded() {
        try {
            textEscaper.closeCdataIfNeeded(out);
            closeStartTagIfNeeded();
            if (!documentStarted) {
                ensureDocumentStarted(null, null);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void ensureDocumentStarted(String rootPrefix, String rootLocal) throws IOException {
        if (isTemporaryOutputState() || xmlDeclWritten) {
            return;
        }
        if (rootLocal == null && (hasWrittenContent || topLevelItemCount > 0)) {
            return;
        }
        xmlDeclWritten = true;
        if ("xml".equalsIgnoreCase(properties.method()) || "xhtml".equalsIgnoreCase(properties.method())) {
            if (!properties.omitXmlDeclaration()) {
                out.append("<?xml version=\"").append(properties.version()).append("\" encoding=\"").append(properties.encoding()).append("\"");
                if (properties.standalone() != null && !"omit".equalsIgnoreCase(properties.standalone())) {
                    out.append(" standalone=\"").append(properties.standalone()).append("\"");
                }
                out.append("?>");
                if (properties.doctypeSystem() != null && !properties.doctypeSystem().isEmpty()) {
                    out.append("\n");
                }
            }
            if (rootLocal != null && properties.doctypeSystem() != null && !properties.doctypeSystem().isEmpty()) {
                String rootName = (rootPrefix != null && !rootPrefix.isEmpty()) ? rootPrefix + ":" + rootLocal : rootLocal;
                out.append("<!DOCTYPE ").append(rootName);
                if (properties.doctypePublic() != null && !properties.doctypePublic().isEmpty()) {
                    out.append(" PUBLIC \"").append(properties.doctypePublic()).append("\" \"").append(properties.doctypeSystem()).append("\"");
                } else {
                    out.append(" SYSTEM \"").append(properties.doctypeSystem()).append("\"");
                }
                out.append(">\n");
            }
        }
    }

    public void startElement(String prefix, String localName) {
        startElement(prefix, localName, null);
    }

    public void startElement(String qName) {
        int colon = qName.indexOf(':');
        if (colon >= 0) {
            startElement(qName.substring(0, colon), qName.substring(colon + 1));
        } else {
            startElement(null, qName);
        }
    }

    public void startElement(String prefix, String localName, String uri) {
        if (isClosed) {
            throw new XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        hasWrittenContent = true;
        contentMutationCount++;
        try {
            textEscaper.closeCdataIfNeeded(out);
            ensureDocumentStarted(prefix, localName);
            if (nsTracker.elementStack.isEmpty()) {
                emitItemSeparatorIfNeeded();
                topLevelItemCount++;
                rootElementCount++;
                if (rootElementCount > 1
                        && ((properties.standalone() != null && !"omit".equalsIgnoreCase(properties.standalone()))
                        || (properties.doctypeSystem() != null && !properties.doctypeSystem().isEmpty()))) {
                    throw new XsltDynamicError("SEPM0004", "Cannot have multiple root elements when standalone or doctype-system is specified");
                }
                if (!doctypeWritten) {
                    doctypeWritten = true;
                    if (!isTemporaryOutputState()) {
                        HtmlSerializationSupport.writeDoctype(out, properties, prefix, localName);
                    }
                }
            }
            closeStartTagIfNeeded();

            boolean isHead = HtmlSerializationSupport.isHtmlOrXhtml(properties) && "head".equalsIgnoreCase(localName);
            if (isHead && headDepth == 0 && properties.includeContentType()) {
                pendingHead = true;
                headDepth = 1;
            } else if (headDepth > 0) {
                headDepth++;
            }

            String p = prefix != null ? prefix : "";
            String u = uri != null ? uri : "";
            nsTracker.pushElement(p, localName, u);

            insideTag = true;
            if ("text".equalsIgnoreCase(properties.method())) {
                startTagEmitted = true;
                indentLevel++;
                return;
            }
            startTagEmitted = false;
            indentLevel++;

            if (p.isEmpty() && u.isEmpty() && nsTracker.hasActiveDefaultNamespace()) {
                namespace("", "");
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void validateCanWriteAttributeOrNamespace(String kind) {
        if (!documentDepthStack.isEmpty() && nsTracker.elementStack.size() == documentDepthStack.peek()) {
            throw new XsltDynamicError("XTDE0420", "Cannot write " + kind + " when no element is open");
        }
        if (!insideTag) {
            if (nsTracker.elementStack.isEmpty()) {
                throw new XsltDynamicError("XTDE0420", "Cannot write " + kind + " when no element is open");
            }
            throw new XsltDynamicError("XTDE0410", "Cannot write " + kind + " outside of start tag or after child nodes have been written");
        }
    }

    public void attribute(String name, String value) {
        if (isClosed) {
            throw new XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        validateCanWriteAttributeOrNamespace("attribute");
        if ("xmlns".equals(name) || name.startsWith("xmlns:")) {
            throw new XsltDynamicError("XTDE0855", "Cannot create attribute named 'xmlns' or with prefix 'xmlns'");
        }
        contentMutationCount++;
        pendingAttributes.put(name, value != null ? value : "");
    }

    public void namespace(String prefix, String uri) {
        if (isClosed) {
            throw new XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        validateCanWriteAttributeOrNamespace("namespace declaration");
        contentMutationCount++;
        nsTracker.declareNamespace(prefix != null ? prefix : "", uri != null ? uri : "",
                properties.undeclarePrefixes(), pendingAttributes);
    }

    public void characters(CharSequence text, boolean disableOutputEscaping) {
        lastWasAtomic = false;
        if (text == null || text.length() == 0) {
            return;
        }
        boolean blank = text.toString().isBlank();
        if (isClosed && !blank) {
            throw new XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        if (!blank) {
            hasWrittenContent = true;
            contentMutationCount++;
        }
        if (nsTracker.elementStack.isEmpty() && !blank) {
            if ((properties.standalone() != null && !"omit".equalsIgnoreCase(properties.standalone()))
                    || (properties.doctypeSystem() != null && !properties.doctypeSystem().isEmpty())) {
                throw new XsltDynamicError("SEPM0004", "Cannot have text node at root level when standalone or doctype-system is specified");
            }
        }
        try {
            ensureDocumentStarted(null, null);
            closeStartTagIfNeeded();

            if ("text".equalsIgnoreCase(properties.method())) {
                textEscaper.writeTextMethod(out, properties, text);
                lastWasText = true;
                return;
            }

            String currentElem = nsTracker.elementStack.peek();
            boolean isCdata = nsTracker.isCdataSectionElement(properties);
            if (isCdata && (!disableOutputEscaping || temporaryOutputState)) {
                textEscaper.writeCdataText(out, text);
            } else {
                textEscaper.closeCdataIfNeeded(out);
                if (disableOutputEscaping && !temporaryOutputState) {
                    out.append(text);
                } else if (HtmlSerializationSupport.isHtmlOrXhtml(properties)
                        && "html".equalsIgnoreCase(properties.method())
                        && HtmlSerializationSupport.isRawHtmlElement(currentElem)) {
                    out.append(text);
                } else {
                    textEscaper.writeEscapedText(out, properties, text);
                }
            }
            lastWasStartTag = false;
            lastWasEndTag = false;
            lastWasText = true;
            lastWasAtomic = false;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void characters(CharSequence text) {
        characters(text, false);
    }

    public void comment(CharSequence text) {
        if (isClosed) {
            throw new XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        contentMutationCount++;
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        if ("html".equalsIgnoreCase(properties.method())) {
            HtmlSerializationSupport.validateComment(text);
        }
        try {
            prepareNodeWrite();
            out.append("<!--").append(text != null ? text : "").append("-->");
            markNodeEnded();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void processingInstruction(String target, CharSequence data) {
        if (isClosed) {
            throw new XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        contentMutationCount++;
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        if ("html".equalsIgnoreCase(properties.method())) {
            HtmlSerializationSupport.validateProcessingInstruction(target, data);
        }
        try {
            prepareNodeWrite();
            out.append("<?").append(target);
            if (data != null && data.length() > 0) {
                out.append(' ').append(data);
            }
            out.append("?>");
            markNodeEnded();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void endElement() { endElement(null, null); }

    public void endElement(String localName) {
        int colon = localName != null ? localName.indexOf(':') : -1;
        if (colon >= 0) {
            endElement(localName.substring(0, colon), localName.substring(colon + 1));
        } else {
            endElement(null, localName);
        }
    }

    public void endElement(String prefix, String localName) {
        try {
            String peekElem = nsTracker.elementStack.peek();
            String checkName = (localName != null && !localName.isEmpty()) ? localName
                    : (peekElem != null && peekElem.contains(":") ? peekElem.substring(peekElem.indexOf(':') + 1) : peekElem);
            boolean isHtmlOrXhtml = HtmlSerializationSupport.isHtmlOrXhtml(properties);
            boolean isVoid = isHtmlOrXhtml && checkName != null && HtmlSerializationSupport.isVoidElement(checkName);

            if (insideTag) {
                if (isVoid) {
                    closeTag(true);
                    nsTracker.popElement(prefix, localName);
                    indentLevel = Math.max(0, indentLevel - 1);
                    if (headDepth > 1) headDepth--;
                    markNodeEnded();
                    return;
                }
                closeStartTagIfNeeded();
            }
            textEscaper.closeCdataIfNeeded(out);

            String currentElem = nsTracker.popElement(prefix, localName);
            indentLevel = Math.max(0, indentLevel - 1);

            if ("text".equalsIgnoreCase(properties.method())) {
                insideTag = false;
                return;
            }

            if (headDepth == 1) {
                headDepth = 0;
                out = originalOut;
                originalOut = null;
                if (!headHasMetaContentType && properties.includeContentType()) {
                    HtmlSerializationSupport.emitMetaContentType(out, properties, indentLevel);
                }
                out.append(headBuffer);
                headBuffer = null;
            } else if (headDepth > 1) {
                headDepth--;
            }

            if (isHtmlOrXhtml && isVoid) {
                lastWasStartTag = false;
                lastWasEndTag = true;
                lastWasText = false;
                return;
            }

            if (properties.indent() && !nsTracker.isSuppressIndentation(properties) && lastWasEndTag && !lastWasText) {
                writeIndent(indentLevel);
            }
            out.append("</").append(currentElem).append('>');
            markNodeEnded();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void resetAtomicState() { lastWasAtomic = false; }

    public boolean hasAsType() { return false; }

    public void recordSequence(Sequence seq) {}

    public void recordItem(Item item) { item(item); }

    public void item(Item item) {
        if (item != null) {
            if (item instanceof FunctionItem) {
                if (hasAsType()) {
                    recordItem(item);
                } else if (isInsideElement()) {
                    throw new XsltDynamicError("XTDE0450", "Cannot copy a function or map item to serializer");
                } else {
                    throw new XsltDynamicError("SENR0001", "Cannot serialize function or map item with output method " + properties.method());
                }
            } else if (item instanceof AtomicItem) {
                atomicValue(item.stringValue());
            } else {
                characters(item.stringValue(), false);
                lastWasAtomic = false;
            }
        }
    }

    public void atomicValue(String val) {
        if (isClosed && val != null && !val.isBlank()) {
            throw new XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        if (val != null && !val.isBlank()) {
            hasWrittenContent = true;
            contentMutationCount++;
        }
        String itemSep = properties.itemSeparator();
        if ("#absent".equals(itemSep)) itemSep = null;
        if (!nsTracker.elementStack.isEmpty()) {
            if (lastWasAtomic) {
                characters(" ", false);
            }
        } else {
            if (topLevelItemCount > 0) {
                if (itemSep != null) {
                    characters(itemSep, false);
                } else if (lastWasAtomic) {
                    characters(" ", false);
                }
            }
            topLevelItemCount++;
        }
        characters(val, false);
        lastWasAtomic = true;
    }

    private void emitItemSeparatorIfNeeded() throws IOException {
        String itemSep = properties.itemSeparator();
        if ("#absent".equals(itemSep)) itemSep = null;
        if (topLevelItemCount > 0 && itemSep != null) {
            out.append(itemSep);
        }
    }

    private void prepareNodeWrite() throws IOException {
        textEscaper.closeCdataIfNeeded(out);
        ensureDocumentStarted(null, null);
        hasWrittenContent = true;
        closeStartTagIfNeeded();
        if (nsTracker.elementStack.isEmpty()) {
            emitItemSeparatorIfNeeded();
            topLevelItemCount++;
        }
        if (properties.indent() && !nsTracker.isSuppressIndentation(properties) && (lastWasStartTag || lastWasEndTag)) {
            writeIndent(indentLevel);
        }
    }

    private void writeIndent(int level) throws IOException {
        out.append('\n');
        for (int i = 0; i < level; i++) {
            out.append("  ");
        }
    }

    private void markNodeEnded() {
        lastWasStartTag = false;
        lastWasEndTag = true;
        lastWasText = false;
        lastWasAtomic = false;
    }

    private void emitStartTagHeader() throws IOException {
        if (!startTagEmitted && insideTag && !nsTracker.elementStack.isEmpty()) {
            if ("text".equalsIgnoreCase(properties.method())) {
                startTagEmitted = true;
                return;
            }
            if (properties.indent() && !nsTracker.isSuppressIndentation(properties) && (lastWasStartTag || lastWasEndTag)) {
                writeIndent(indentLevel - 1);
            }
            out.append('<').append(nsTracker.elementStack.peek());
            startTagEmitted = true;
            lastWasStartTag = true;
            lastWasEndTag = false;
            lastWasText = false;
            lastWasAtomic = false;
        }
    }

    private void closeStartTagIfNeeded() throws IOException {
        closeTag(false);
    }

    private void closeTag(boolean emptyElement) throws IOException {
        if (!insideTag) return;
        if ("text".equalsIgnoreCase(properties.method())) {
            insideTag = false;
            pendingAttributes.clear();
            return;
        }
        nsTracker.ensureElementNamespaceDeclared(pendingAttributes);
        emitStartTagHeader();
        if (!emptyElement && nsTracker.elementStack.size() == 1 && !properties.isMethodExplicit()) {
            properties = HtmlSerializationSupport.detectImpliedMethodIfNeeded(
                    properties, nsTracker.elementStack.peek(), pendingAttributes);
        }
        if (headDepth > 0 && !nsTracker.elementStack.isEmpty()
                && HtmlSerializationSupport.isMetaContentTypeElement(nsTracker.elementStack.peek(), pendingAttributes)) {
            headHasMetaContentType = true;
        }
        boolean isHtmlOrXhtml = HtmlSerializationSupport.isHtmlOrXhtml(properties);
        boolean escapeUris = properties.escapeUriAttributes();
        for (var entry : pendingAttributes.entrySet()) {
            out.append(' ').append(entry.getKey()).append("=\"");
            String attrName = entry.getKey();
            String attrVal = entry.getValue();
            if (isHtmlOrXhtml && escapeUris && HtmlSerializationSupport.isUriAttribute(attrName)) {
                HtmlSerializationSupport.writeEscapedUriAttribute(out, properties, attrVal);
            } else {
                textEscaper.writeEscapedAttribute(out, properties, attrVal);
            }
            out.append('"');
        }
        pendingAttributes.clear();
        if (!emptyElement || "html".equalsIgnoreCase(properties.method())) {
            out.append('>');
        } else if ("xhtml".equalsIgnoreCase(properties.method())) {
            out.append(" />");
        } else {
            out.append("/>");
        }
        insideTag = false;

        if (pendingHead) {
            pendingHead = false;
            originalOut = out;
            headBuffer = new StringBuilder();
            out = headBuffer;
            headHasMetaContentType = false;
        }
    }

    @Override
    public String toString() {
        return (originalOut != null ? originalOut : out).toString();
    }
}
