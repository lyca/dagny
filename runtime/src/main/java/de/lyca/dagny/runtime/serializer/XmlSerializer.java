// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.fn.UnicodeNormalizer;
import de.lyca.dagny.runtime.nodestore.CharSequenceSlice;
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

    private final PendingAttributeList pendingAttributes = new PendingAttributeList();
    private final XmlNamespaceTracker nsTracker = new XmlNamespaceTracker();
    private final XmlTextEscaper textEscaper = new XmlTextEscaper();
    private final ArrayDeque<Integer> documentDepthStack = new ArrayDeque<>();

    private boolean isTextMethod;
    private boolean isHtmlMethod;
    private boolean isXhtmlMethod;
    private boolean isAdaptiveMethod;
    private boolean isJsonMethod;
    private boolean isXmlOrXhtmlMethod;
    private boolean isHtmlOrXhtml;
    private boolean isHtml5;
    private boolean isFullyNormalized;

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
        refreshMethodFlags();
    }

    private void refreshMethodFlags() {
        String m = this.properties.method();
        this.isTextMethod = "text".equalsIgnoreCase(m);
        this.isHtmlMethod = "html".equalsIgnoreCase(m);
        this.isXhtmlMethod = "xhtml".equalsIgnoreCase(m);
        this.isAdaptiveMethod = "adaptive".equalsIgnoreCase(m);
        this.isJsonMethod = "json".equalsIgnoreCase(m);
        this.isXmlOrXhtmlMethod = m == null || m.isEmpty() || "xml".equalsIgnoreCase(m) || this.isXhtmlMethod;
        this.isHtmlOrXhtml = this.isHtmlMethod || this.isXhtmlMethod;
        this.isHtml5 = this.isHtmlOrXhtml && HtmlSerializationSupport.isHtml5(this.properties);
        this.isFullyNormalized = UnicodeNormalizer.isFullyNormalizedForm(this.properties.normalizationForm());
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

    public boolean isInsideElement() { return !nsTracker.isEmpty(); }

    public int getElementDepth() { return nsTracker.depth(); }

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
            refreshMethodFlags();
        }
    }

    public static boolean isValidPubid(String s) { return OutputProperties.isValidPubid(s); }

    public void startDocument() {
        try {
            textEscaper.closeCdataIfNeeded(out);
            closeStartTagIfNeeded();
            documentDepthStack.push(nsTracker.depth());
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
            throw new DynamicError("XTDE1490", "Primary result document is already closed");
        }
        if (hasWrittenContent || topLevelItemCount > 0) {
            xmlDeclWritten = true;
        }
        hasWrittenContent = true;
        contentMutationCount++;
        try {
            textEscaper.closeCdataIfNeeded(out);

            if (!properties.isMethodExplicit() && nsTracker.isEmpty() && "html".equalsIgnoreCase(localName)) {
                if (uri == null || uri.isEmpty()) {
                    properties = properties.withMethod("html");
                    refreshMethodFlags();
                } else if (HtmlSerializationSupport.XHTML_NS.equals(uri) && !suppressImplicitXhtmlDefault && "html".equals(localName)) {
                    properties = properties.withMethod("xhtml");
                    refreshMethodFlags();
                }
            }

            boolean normalizeHtml5 = isHtml5;
            String p = prefix != null ? prefix : "";
            String u = uri != null ? uri : "";
            if (normalizeHtml5 && HtmlSerializationSupport.isNormalizedHtml5Uri(u)) {
                p = "";
            }
            if (isFullyNormalized && !isTextMethod) {
                if (!p.isEmpty()) {
                    p = UnicodeNormalizer.serializeFullyNormalized(p);
                }
                localName = UnicodeNormalizer.serializeFullyNormalized(localName);
            }

            ensureDocumentStarted(p, localName);
            if (nsTracker.isEmpty()) {
                emitItemSeparatorIfNeeded();
                topLevelItemCount++;
                rootElementCount++;
                if (rootElementCount > 1 && isXmlOrXhtmlMethod
                        && ((properties.standalone() != null && !"omit".equalsIgnoreCase(properties.standalone()))
                        || (properties.doctypeSystem() != null && !properties.doctypeSystem().isEmpty()))) {
                    throw new DynamicError("SEPM0004", "Cannot have multiple root elements when standalone or doctype-system is specified");
                }
                if (!doctypeWritten) {
                    doctypeWritten = true;
                    if (!isTemporaryOutputState()) {
                        HtmlSerializationSupport.writeDoctype(out, properties, p, localName);
                    }
                }
            }
            closeStartTagIfNeeded();

            boolean isHead = isHtmlOrXhtml && "head".equalsIgnoreCase(localName);
            if (isHead && headDepth == 0 && properties.includeContentType()) {
                pendingHead = true;
                headDepth = 1;
                headUri = u;
            } else if (headDepth > 0) {
                headDepth++;
            }

            nsTracker.pushElement(p, localName, u);

            insideTag = true;
            if (isTextMethod) {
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
        if (!documentDepthStack.isEmpty() && nsTracker.depth() == documentDepthStack.peek()) {
            throw new DynamicError("XTDE0420", "Cannot write " + kind + " when no element is open");
        }
        if (!insideTag) {
            if (nsTracker.isEmpty()) {
                throw new DynamicError("XTDE0420", "Cannot write " + kind + " when no element is open");
            }
            throw new DynamicError("XTDE0410", "Cannot write " + kind + " outside of start tag or after child nodes have been written");
        }
    }

    public void attribute(String name, String value) {
        attribute(name, (CharSequence) value);
    }

    public void attribute(String name, CharSequence value) {
        if (isClosed) {
            throw new DynamicError("XTDE1490", "Primary result document is already closed");
        }
        if (isTextMethod) {
            return;
        }
        if (isAdaptiveMethod && !isInsideElement()) {
            writeRawSerialized(AdaptiveSerializationSupport.formatStandaloneAttribute(name, value != null ? value.toString() : null));
            return;
        }
        validateCanWriteAttributeOrNamespace("attribute");
        if ("xmlns".equals(name) || name.startsWith("xmlns:")) {
            throw new DynamicError("XTDE0855", "Cannot create attribute named 'xmlns' or with prefix 'xmlns'");
        }
        contentMutationCount++;
        if (isHtml5) {
            nsTracker.promoteSuppressedPrefixForAttribute(name, pendingAttributes);
        }
        pendingAttributes.put(name, value != null ? value : "");
    }

    public void namespace(String prefix, String uri) {
        if (isClosed) {
            throw new DynamicError("XTDE1490", "Primary result document is already closed");
        }
        if (isTextMethod) {
            return;
        }
        validateCanWriteAttributeOrNamespace("namespace declaration");
        contentMutationCount++;
        nsTracker.declareNamespace(prefix != null ? prefix : "", uri != null ? uri : "",
                properties.undeclarePrefixes(), isHtml5, pendingAttributes);
    }

    public void undeclareMissingNamespaces(Map<String, String> inScope) {
        if (!isTextMethod) {
            nsTracker.undeclareMissingNamespaces(inScope, properties.undeclarePrefixes(), pendingAttributes);
        }
    }

    private static boolean isBlankCharSequence(CharSequence text) {
        if (text instanceof CharSequenceSlice slice) {
            char[] buf = slice.buffer();
            int off = slice.offset();
            for (int i = off, lim = off + slice.length(); i < lim; i++) {
                if (!Character.isWhitespace(buf[i])) {
                    return false;
                }
            }
            return true;
        }
        int len = text.length();
        for (int i = 0; i < len; i++) {
            if (!Character.isWhitespace(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    public void characters(CharSequence text, boolean disableOutputEscaping) {
        lastWasAtomic = false;
        if (text == null || text.length() == 0) {
            return;
        }
        boolean blank = isBlankCharSequence(text);
        if (isClosed && !blank) {
            throw new DynamicError("XTDE1490", "Primary result document is already closed");
        }
        if (nsTracker.isEmpty() && !blank && isXmlOrXhtmlMethod) {
            if ((properties.standalone() != null && !"omit".equalsIgnoreCase(properties.standalone()))
                    || (properties.doctypeSystem() != null && !properties.doctypeSystem().isEmpty())) {
                throw new DynamicError("SEPM0004", "Cannot have text node at root level when standalone or doctype-system is specified");
            }
        }
        try {
            boolean emitDeclBeforeRawRoot = !blank && disableOutputEscaping && nsTracker.isEmpty();
            if (emitDeclBeforeRawRoot) {
                ensureDocumentStarted(null, null);
            }
            if (!blank) {
                hasWrittenContent = true;
                contentMutationCount++;
            }
            ensureDocumentStarted(null, null);
            closeStartTagIfNeeded();
            boolean isConstructStart = !lastWasText;

            if (isTextMethod) {
                textEscaper.writeTextMethod(out, properties, text, isConstructStart);
                lastWasText = true;
                return;
            }

            String currentElem = nsTracker.currentQName();
            boolean isCdata = nsTracker.isCdataSectionElement(properties);
            if (isCdata && (!disableOutputEscaping || temporaryOutputState)) {
                textEscaper.writeCdataText(out, normalizeIfFullyNormalized(text, isConstructStart));
            } else {
                textEscaper.closeCdataIfNeeded(out);
                if (disableOutputEscaping && !temporaryOutputState) {
                    textEscaper.writeRawUnescaped(out, text);
                } else if (isHtmlMethod && HtmlSerializationSupport.isRawHtmlElement(currentElem)) {
                    textEscaper.writeRawUnescaped(out, normalizeIfFullyNormalized(text, isConstructStart));
                } else {
                    textEscaper.writeEscapedText(out, properties, text, isConstructStart);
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
            throw new DynamicError("XTDE1490", "Primary result document is already closed");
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
            if (nsTracker.isEmpty()) {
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
        if (!isInsideElement()) {
            if (isJsonMethod) {
                writeRawSerialized(JsonSerializationSupport.serializeJson(item, properties));
                return true;
            }
            if (isAdaptiveMethod) {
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
                throw new DynamicError("XTDE0450", "Cannot copy a function or map item into an element or document");
            }
            throw new DynamicError("SENR0001", "Cannot serialize function or map item with output method " + properties.method());
        }
        return false;
    }

    public void comment(CharSequence text) {
        if (isClosed) {
            throw new DynamicError("XTDE1490", "Primary result document is already closed");
        }
        contentMutationCount++;
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        if ("html".equalsIgnoreCase(properties.method())) {
            HtmlSerializationSupport.validateComment(text);
        }
        if (isFullyNormalized && text != null && text.length() > 0) {
            text = UnicodeNormalizer.serializeFullyNormalized(text.toString());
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
            throw new DynamicError("XTDE1490", "Primary result document is already closed");
        }
        contentMutationCount++;
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        if ("html".equalsIgnoreCase(properties.method())) {
            HtmlSerializationSupport.validateProcessingInstruction(target, data);
        }
        if (isFullyNormalized) {
            target = UnicodeNormalizer.serializeFullyNormalized(target);
            if (data != null && data.length() > 0) {
                data = UnicodeNormalizer.serializeFullyNormalized(data.toString());
            }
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
            String peekElem = nsTracker.currentQName();
            String checkName = (localName != null && !localName.isEmpty()) ? localName
                    : (peekElem != null && peekElem.contains(":") ? peekElem.substring(peekElem.indexOf(':') + 1) : peekElem);
            boolean isVoid = isHtmlOrXhtml && checkName != null && HtmlSerializationSupport.isVoidElement(checkName, isHtml5);
            String elemUri = nsTracker.currentUri();
            boolean isHtmlNs = elemUri == null || elemUri.isEmpty() || HtmlSerializationSupport.XHTML_NS.equals(elemUri);
            boolean htmlVoidRule = isVoid && (elemUri == null || elemUri.isEmpty()
                    || (isHtml5 && HtmlSerializationSupport.XHTML_NS.equals(elemUri)));

            if (insideTag) {
                boolean shouldSelfClose = (isXhtmlMethod && ((isVoid && isHtmlNs) || !isHtmlNs))
                        || (isHtmlMethod && htmlVoidRule)
                        || isAdaptiveMethod;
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

            if (isTextMethod) {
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

            if (isHtmlMethod && htmlVoidRule) {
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
            throw new DynamicError("XTDE1490", "Primary result document is already closed");
        }
        if (val != null && !val.isBlank()) {
            hasWrittenContent = true;
            contentMutationCount++;
        }
        String itemSep = effectiveItemSeparator();
        try {
            if (!nsTracker.isEmpty()) {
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
            if (isTextMethod) {
                textEscaper.writeTextMethod(out, properties, itemSep, false);
            } else if (isJsonMethod || isAdaptiveMethod) {
                out.append(itemSep);
            } else {
                textEscaper.writeEscapedText(out, properties, itemSep, !lastWasText);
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
        if (nsTracker.isEmpty()) {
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
        if (!startTagEmitted && insideTag && !nsTracker.isEmpty()) {
            if (isTextMethod) {
                startTagEmitted = true;
                return;
            }
            if (properties.indent() && !nsTracker.isSuppressIndentation(properties) && (lastWasStartTag || lastWasEndTag)) {
                writeIndent(indentLevel - 1);
            }
            out.append('<').append(nsTracker.currentQName());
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
        if (isTextMethod) {
            insideTag = false;
            pendingAttributes.clear();
            return;
        }
        nsTracker.ensureElementNamespaceDeclared(pendingAttributes);
        emitStartTagHeader();
        if (!emptyElement && nsTracker.depth() == 1 && !properties.isMethodExplicit()) {
            OutputProperties updated = HtmlSerializationSupport.detectImpliedMethodIfNeeded(
                    properties, nsTracker.currentQName(), pendingAttributes, !suppressImplicitXhtmlDefault);
            if (updated != properties) {
                properties = updated;
                refreshMethodFlags();
            }
        }
        if (headDepth > 0 && !nsTracker.isEmpty()
                && HtmlSerializationSupport.isMetaContentTypeElement(nsTracker.currentQName(), pendingAttributes)) {
            headHasMetaContentType = true;
        }
        int attrCount = pendingAttributes.size();
        if (attrCount > 0) {
            boolean escapeUris = isHtmlOrXhtml && properties.escapeUriAttributes();
            boolean elemIsHtml = false;
            if (isHtmlMethod) {
                String elemUri = nsTracker.currentUri();
                elemIsHtml = elemUri == null || elemUri.isEmpty()
                        || (isHtml5 && HtmlSerializationSupport.XHTML_NS.equals(elemUri));
            }
            for (int i = 0; i < attrCount; i++) {
                String attrName = pendingAttributes.name(i);
                CharSequence attrVal = pendingAttributes.value(i);
                if (isFullyNormalized) {
                    attrName = UnicodeNormalizer.serializeFullyNormalizedQName(attrName);
                }
                if (isHtmlMethod && elemIsHtml && !attrName.contains(":")
                        && HtmlSerializationSupport.isBooleanHtmlAttribute(attrName)
                        && attrName.equalsIgnoreCase(attrVal.toString())) {
                    out.append(' ').append(attrName);
                    continue;
                }
                out.append(' ').append(attrName).append("=\"");
                if (escapeUris && HtmlSerializationSupport.isUriAttribute(attrName)) {
                    HtmlSerializationSupport.writeEscapedUriAttribute(out, properties, textEscaper.getCharMapTable(properties),
                            normalizeIfFullyNormalized(attrVal, true));
                } else {
                    textEscaper.writeEscapedAttribute(out, properties, attrVal);
                }
                out.append('"');
            }
            pendingAttributes.clear();
        }
        if (!emptyElement || isHtmlMethod) {
            out.append('>');
        } else if (isXhtmlMethod) {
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

    private CharSequence normalizeIfFullyNormalized(CharSequence text, boolean checkLeading) {
        if (!isFullyNormalized) return text;
        CharSequence norm = UnicodeNormalizer.normalizeForSerialization(text, 0, text.length(), properties.normalizationForm(), checkLeading);
        return norm != null ? norm : text;
    }

    @Override
    public String toString() {
        return (originalOut != null ? originalOut : out).toString();
    }
}
