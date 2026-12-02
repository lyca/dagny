// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * High-performance streaming serializer writing formatted XML, HTML, XHTML, text, JSON, and adaptive output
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
    private boolean suppressImplicitXhtmlDefault = false;

    private int headDepth = 0;
    private boolean pendingHead = false;
    private String headUri = "";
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

    public final void setTemporaryOutputState(boolean temporaryOutputState) { this.temporaryOutputState = temporaryOutputState; }

    public void setSuppressImplicitXhtmlDefault(boolean suppress) { this.suppressImplicitXhtmlDefault = suppress; }

    public boolean hasWrittenContent() { return hasWrittenContent; }

    public boolean isInsideTag() { return insideTag; }

    public boolean isInsideElement() { return !nsTracker.elementStack.isEmpty(); }

    public int getElementDepth() { return nsTracker.elementStack.size(); }

    public boolean isCurrentElementInNoNamespace() { return nsTracker.isCurrentElementInNoNamespace(); }

    public void setCurrentElementInheritNamespaces(boolean inherit) { nsTracker.setCurrentElementInheritNamespaces(inherit); }

    public boolean isCurrentElementInheritNamespaces() { return nsTracker.isCurrentElementInheritNamespaces(); }

    public boolean hasActiveDefaultNamespace() { return nsTracker.hasActiveDefaultNamespace(); }

    public String generateInventedPrefix(String basePrefix) { return nsTracker.generateInventedPrefix(basePrefix, pendingAttributes); }

    public String getInScopeUri(String prefix) { return nsTracker.getInScopeUri(prefix); }

    public OutputProperties getProperties() { return properties; }

    public void setProperties(OutputProperties properties) {
        if (!documentStarted) {
            this.properties = properties != null ? properties : OutputProperties.DEFAULT;
            this.suppressImplicitXhtmlDefault = false;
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

    public void propagateUnparsedEntities(de.lyca.dagny.runtime.nodestore.DtdMetadata dtd) {}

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
        if ("adaptive".equalsIgnoreCase(properties.method()) && rootLocal == null) {
            return;
        }
        xmlDeclWritten = true;
        String m = properties.method();
        if ("xml".equalsIgnoreCase(m) || "xhtml".equalsIgnoreCase(m) || "adaptive".equalsIgnoreCase(m)) {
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
        if (hasWrittenContent || topLevelItemCount > 0) {
            xmlDeclWritten = true;
        }
        hasWrittenContent = true;
        contentMutationCount++;
        try {
            textEscaper.closeCdataIfNeeded(out);

            if (!properties.isMethodExplicit() && nsTracker.elementStack.isEmpty() && "html".equalsIgnoreCase(localName)) {
                if (uri == null || uri.isEmpty()) {
                    properties = properties.withMethod("html");
                } else if (HtmlSerializationSupport.XHTML_NS.equals(uri) && !suppressImplicitXhtmlDefault && "html".equals(localName)) {
                    properties = properties.withMethod("xhtml");
                }
            }

            boolean normalizeHtml5 = HtmlSerializationSupport.isHtmlOrXhtml(properties)
                    && HtmlSerializationSupport.isHtml5(properties);
            String p = prefix != null ? prefix : "";
            String u = uri != null ? uri : "";
            if (normalizeHtml5 && HtmlSerializationSupport.isNormalizedHtml5Uri(u)) {
                p = "";
            }

            ensureDocumentStarted(p, localName);
            if (nsTracker.elementStack.isEmpty()) {
                emitItemSeparatorIfNeeded();
                topLevelItemCount++;
                rootElementCount++;
                if (rootElementCount > 1 && isXmlOrXhtmlMethod()
                        && ((properties.standalone() != null && !"omit".equalsIgnoreCase(properties.standalone()))
                        || (properties.doctypeSystem() != null && !properties.doctypeSystem().isEmpty()))) {
                    throw new XsltDynamicError("SEPM0004", "Cannot have multiple root elements when standalone or doctype-system is specified");
                }
                if (!doctypeWritten) {
                    doctypeWritten = true;
                    if (!isTemporaryOutputState()) {
                        HtmlSerializationSupport.writeDoctype(out, properties, p, localName);
                    }
                }
            }
            closeStartTagIfNeeded();

            boolean isHead = HtmlSerializationSupport.isHtmlOrXhtml(properties) && "head".equalsIgnoreCase(localName);
            if (isHead && headDepth == 0 && properties.includeContentType()) {
                pendingHead = true;
                headDepth = 1;
                headUri = u;
            } else if (headDepth > 0) {
                headDepth++;
            }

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
        if ("adaptive".equalsIgnoreCase(properties.method()) && !isInsideElement()) {
            writeRawSerialized(AdaptiveSerializationSupport.formatStandaloneAttribute(name, value));
            return;
        }
        validateCanWriteAttributeOrNamespace("attribute");
        if ("xmlns".equals(name) || name.startsWith("xmlns:")) {
            throw new XsltDynamicError("XTDE0855", "Cannot create attribute named 'xmlns' or with prefix 'xmlns'");
        }
        contentMutationCount++;
        boolean normalizeHtml5 = HtmlSerializationSupport.isHtmlOrXhtml(properties)
                && HtmlSerializationSupport.isHtml5(properties);
        if (normalizeHtml5) {
            nsTracker.promoteSuppressedPrefixForAttribute(name, pendingAttributes);
        }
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
        boolean normalizeHtml5 = HtmlSerializationSupport.isHtmlOrXhtml(properties)
                && HtmlSerializationSupport.isHtml5(properties);
        nsTracker.declareNamespace(prefix != null ? prefix : "", uri != null ? uri : "",
                properties.undeclarePrefixes(), normalizeHtml5, pendingAttributes);
    }

    public void undeclareMissingNamespaces(Map<String, String> inScope) {
        if (!"text".equalsIgnoreCase(properties.method())) {
            nsTracker.undeclareMissingNamespaces(inScope, properties.undeclarePrefixes(), pendingAttributes);
        }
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
        if (nsTracker.elementStack.isEmpty() && !blank && isXmlOrXhtmlMethod()) {
            if ((properties.standalone() != null && !"omit".equalsIgnoreCase(properties.standalone()))
                    || (properties.doctypeSystem() != null && !properties.doctypeSystem().isEmpty())) {
                throw new XsltDynamicError("SEPM0004", "Cannot have text node at root level when standalone or doctype-system is specified");
            }
        }
        try {
            boolean emitDeclBeforeRawRoot = !blank && disableOutputEscaping && nsTracker.elementStack.isEmpty();
            if (emitDeclBeforeRawRoot) {
                ensureDocumentStarted(null, null);
            }
            if (!blank) {
                hasWrittenContent = true;
                contentMutationCount++;
            }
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

    public void writeRawSerialized(String text) {
        if (isClosed) {
            throw new XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        if (text == null) return;
        hasWrittenContent = true;
        contentMutationCount++;
        lastWasAtomic = false;
        try {
            if (!xmlDeclWritten && "adaptive".equalsIgnoreCase(properties.method())) {
                xmlDeclWritten = true;
            }
            textEscaper.closeCdataIfNeeded(out);
            closeStartTagIfNeeded();
            if (nsTracker.elementStack.isEmpty()) {
                emitItemSeparatorIfNeeded();
                topLevelItemCount++;
            }
            out.append(text);
            lastWasStartTag = false;
            lastWasEndTag = false;
            lastWasText = false;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public boolean writeTypedItemIfSpecial(Item item) {
        if (item == null) return true;
        String m = properties.method();
        if (!isInsideElement()) {
            if ("json".equalsIgnoreCase(m)) {
                writeRawSerialized(JsonSerializationSupport.serializeJson(item, properties));
                return true;
            }
            if ("adaptive".equalsIgnoreCase(m)) {
                if ((item instanceof NodeItem ni && ni.nodeKind() != NodeKind.ATTRIBUTE && ni.nodeKind() != NodeKind.NAMESPACE)
                        || (item instanceof StreamedNodeItem sni && sni.nodeKind() != NodeKind.ATTRIBUTE)) {
                    return false;
                }
                writeRawSerialized(AdaptiveSerializationSupport.serializeAdaptive(item, properties));
                return true;
            }
        }
        if (item instanceof MapItem || item instanceof FunctionItem) {
            if (isInsideElement()) {
                throw new XsltDynamicError("XTDE0450", "Cannot copy a function or map item into an element or document");
            }
            throw new XsltDynamicError("SENR0001", "Cannot serialize function or map item with output method " + m);
        }
        return false;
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
            String method = properties.method();
            boolean isHtmlOrXhtml = HtmlSerializationSupport.isHtmlOrXhtml(properties);
            boolean html5 = HtmlSerializationSupport.isHtml5(properties);
            boolean isVoid = isHtmlOrXhtml && checkName != null && HtmlSerializationSupport.isVoidElement(checkName, html5);
            String elemUri = !nsTracker.elementUriStack.isEmpty() ? nsTracker.elementUriStack.peek() : "";
            boolean isHtmlNs = elemUri == null || elemUri.isEmpty() || HtmlSerializationSupport.XHTML_NS.equals(elemUri);
            boolean htmlVoidRule = isVoid && (elemUri == null || elemUri.isEmpty()
                    || (html5 && HtmlSerializationSupport.XHTML_NS.equals(elemUri)));

            if (insideTag) {
                boolean shouldSelfClose = ("xhtml".equalsIgnoreCase(method) && ((isVoid && isHtmlNs) || !isHtmlNs))
                        || ("html".equalsIgnoreCase(method) && htmlVoidRule)
                        || "adaptive".equalsIgnoreCase(method);
                if (shouldSelfClose) {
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

            if ("text".equalsIgnoreCase(method)) {
                insideTag = false;
                return;
            }

            if (headDepth == 1) {
                headDepth = 0;
                out = originalOut;
                originalOut = null;
                if (!headHasMetaContentType && properties.includeContentType()) {
                    HtmlSerializationSupport.emitMetaContentType(out, properties, indentLevel, headUri);
                }
                headUri = "";
                out.append(headBuffer);
                headBuffer = null;
            } else if (headDepth > 1) {
                headDepth--;
            }

            if ("html".equalsIgnoreCase(method) && htmlVoidRule) {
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
            if (writeTypedItemIfSpecial(item)) {
                return;
            }
            if (item instanceof AtomicItem) {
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
        String itemSep = effectiveItemSeparator();
        try {
            if (!nsTracker.elementStack.isEmpty()) {
                if (lastWasAtomic) {
                    characters(" ", false);
                }
            } else {
                ensureDocumentStarted(null, null);
                closeStartTagIfNeeded();
                if (topLevelItemCount > 0) {
                    if (itemSep != null) {
                        emitItemSeparatorIfNeeded();
                    } else if (lastWasAtomic) {
                        characters(" ", false);
                    }
                }
                topLevelItemCount++;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        characters(val, false);
        lastWasAtomic = true;
    }

    private String effectiveItemSeparator() {
        String itemSep = properties.itemSeparator();
        if ("#absent".equals(itemSep)) return null;
        if (itemSep == null && "adaptive".equalsIgnoreCase(properties.method())) {
            return "\n";
        }
        return itemSep;
    }

    private void emitItemSeparatorIfNeeded() throws IOException {
        String itemSep = effectiveItemSeparator();
        if (topLevelItemCount > 0 && itemSep != null) {
            if ("text".equalsIgnoreCase(properties.method())) {
                textEscaper.writeTextMethod(out, properties, itemSep);
            } else if ("json".equalsIgnoreCase(properties.method()) || "adaptive".equalsIgnoreCase(properties.method())) {
                out.append(itemSep);
            } else {
                textEscaper.writeEscapedText(out, properties, itemSep);
            }
        }
    }

    private void prepareNodeWrite() throws IOException {
        textEscaper.closeCdataIfNeeded(out);
        if ("adaptive".equalsIgnoreCase(properties.method()) && !xmlDeclWritten && !isTemporaryOutputState()) {
            xmlDeclWritten = true;
            if (!properties.omitXmlDeclaration()) {
                out.append("<?xml version=\"").append(properties.version()).append("\" encoding=\"").append(properties.encoding()).append("\"?>");
            }
        } else {
            ensureDocumentStarted(null, null);
        }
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
                    properties, nsTracker.elementStack.peek(), pendingAttributes, !suppressImplicitXhtmlDefault);
        }
        if (headDepth > 0 && !nsTracker.elementStack.isEmpty()
                && HtmlSerializationSupport.isMetaContentTypeElement(nsTracker.elementStack.peek(), pendingAttributes)) {
            headHasMetaContentType = true;
        }
        boolean isHtmlMethod = "html".equalsIgnoreCase(properties.method());
        boolean isHtmlOrXhtml = HtmlSerializationSupport.isHtmlOrXhtml(properties);
        boolean escapeUris = properties.escapeUriAttributes();
        String elemUri = !nsTracker.elementUriStack.isEmpty() ? nsTracker.elementUriStack.peek() : "";
        boolean elemIsHtml = elemUri == null || elemUri.isEmpty()
                || (HtmlSerializationSupport.isHtml5(properties) && HtmlSerializationSupport.XHTML_NS.equals(elemUri));
        for (var entry : pendingAttributes.entrySet()) {
            String attrName = entry.getKey();
            String attrVal = entry.getValue();
            if (isHtmlMethod && elemIsHtml && !attrName.contains(":")
                    && HtmlSerializationSupport.isBooleanHtmlAttribute(attrName)
                    && attrName.equalsIgnoreCase(attrVal)) {
                out.append(' ').append(attrName);
                continue;
            }
            out.append(' ').append(attrName).append("=\"");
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

    private boolean isXmlOrXhtmlMethod() {
        String m = properties.method();
        return m == null || m.isEmpty() || "xml".equalsIgnoreCase(m) || "xhtml".equalsIgnoreCase(m);
    }

    @Override
    public String toString() {
        return (originalOut != null ? originalOut : out).toString();
    }
}
