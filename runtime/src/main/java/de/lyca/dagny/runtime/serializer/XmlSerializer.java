package de.lyca.dagny.runtime.serializer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * High-performance streaming serializer writing formatted XML, HTML, and text trees
 * directly into an {@link Appendable} destination with minimal allocation.
 */
public class XmlSerializer {

    private static final Set<String> HTML_VOID_ELEMENTS = Set.of(
            "area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr"
    );

    private static boolean isVoidElement(String name) {
        return name != null && HTML_VOID_ELEMENTS.contains(name.toLowerCase());
    }

    private Appendable out;
    private OutputProperties properties;
    protected boolean insideTag = false;
    private boolean documentStarted = false;
    private boolean doctypeWritten = false;
    private boolean hasWrittenContent = false;
    private boolean isClosed = false;

    public boolean isClosed() {
        return isClosed;
    }

    public void setClosed(boolean isClosed) {
        this.isClosed = isClosed;
    }
    private int contentMutationCount = 0;

    public int contentMutationCount() {
        return contentMutationCount;
    }

    protected void recordContentMutation() {
        contentMutationCount++;
    }
    protected boolean temporaryOutputState = false;

    public boolean isTemporaryOutputState() {
        return temporaryOutputState;
    }

    public void setTemporaryOutputState(boolean temporaryOutputState) {
        this.temporaryOutputState = temporaryOutputState;
    }
    private int headDepth = 0;
    private boolean pendingHead = false;
    private StringBuilder headBuffer = null;
    private boolean headHasMetaContentType = false;
    private Appendable originalOut = null;

    private final Map<String, String> pendingAttributes = new LinkedHashMap<>();
    private final Deque<String> elementStack = new ArrayDeque<>();
    private final Deque<String> elementPrefixStack = new ArrayDeque<>();
    private final Deque<String> elementLocalNameStack = new ArrayDeque<>();
    private final Deque<String> elementUriStack = new ArrayDeque<>();
    private final Deque<Map<String, String>> nsScopeStack = new ArrayDeque<>();
    private final Deque<Map<String, String>> explicitNsStack = new ArrayDeque<>();
    private boolean startTagEmitted = false;
    private int indentLevel = 0;
    private int rootElementCount = 0;
    private int topLevelItemCount = 0;

    private boolean isSuppressIndentation() {
        if (properties.suppressIndentation() == null || properties.suppressIndentation().isEmpty()) {
            return false;
        }
        for (String elem : elementStack) {
            if (properties.suppressIndentation().contains(elem)) return true;
            String local = elem != null && elem.contains(":") ? elem.substring(elem.indexOf(":") + 1) : elem;
            if (properties.suppressIndentation().contains(local)) return true;
        }
        return false;
    }
    private boolean lastWasStartTag = false;
    private boolean lastWasEndTag = false;
    private boolean lastWasText = false;
    private boolean lastWasAtomic = false;

    private boolean cdataOpen = false;
    private int trailingCdataBrackets = 0;
    private CharsetEncoder charsetEncoder;
    private int maxEncodableChar = 0x10FFFF;

    public XmlSerializer(Appendable out) {
        this(out, OutputProperties.DEFAULT);
    }

    public XmlSerializer(Appendable out, OutputProperties properties) {
        this.out = out;
        this.properties = properties != null ? properties : OutputProperties.DEFAULT;
        validateProperties(this.properties);
        initCharsetEncoder(this.properties.encoding());
    }

    public boolean isCurrentElementInNoNamespace() {
        return elementUriStack.isEmpty() || elementUriStack.peek().isEmpty();
    }

    public boolean hasActiveDefaultNamespace() {
        for (Map<String, String> scope : nsScopeStack) {
            if (scope.containsKey("")) {
                return !scope.get("").isEmpty();
            }
        }
        return false;
    }

    public String generateInventedPrefix(String basePrefix) {
        String base = (basePrefix == null || basePrefix.isEmpty()) ? "ns" : basePrefix;
        int i = 0;
        while (true) {
            String candidate = base + "_" + i;
            boolean used = false;
            for (Map<String, String> scope : nsScopeStack) {
                if (scope.containsKey(candidate)) {
                    used = true;
                    break;
                }
            }
            if (!used && pendingAttributes.containsKey("xmlns:" + candidate)) {
                used = true;
            }
            if (!used) {
                return candidate;
            }
            i++;
        }
    }

    public String getInScopeUri(String prefix) {
        String p = prefix != null ? prefix : "";
        for (Map<String, String> scope : nsScopeStack) {
            if (scope.containsKey(p)) {
                return scope.get(p);
            }
        }
        return null;
    }

    public OutputProperties getProperties() {
        return properties;
    }

    public void setProperties(OutputProperties properties) {
        if (!documentStarted) {
            this.properties = properties != null ? properties : OutputProperties.DEFAULT;
            validateProperties(this.properties);
            initCharsetEncoder(this.properties.encoding());
        }
    }

    public static boolean isValidPubid(String s) {
        if (s == null) return true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) continue;
            if (c == ' ' || c == '\r' || c == '\n') continue;
            if ("-'()+,./:=?;!*#@$_%".indexOf(c) >= 0) continue;
            return false;
        }
        return true;
    }

    private boolean isHtml5() {
        if (properties.htmlVersion() != null) {
            String v = properties.htmlVersion().trim();
            return "5".equals(v) || "5.0".equals(v);
        }
        if ("html".equalsIgnoreCase(properties.method())) {
            String v = properties.version();
            return "5".equals(v) || "5.0".equals(v);
        }
        return false;
    }

    private void validateProperties(OutputProperties props) {
        if (props == null) return;
        if (props.undeclarePrefixes() && "1.0".equals(props.version()) && "xml".equalsIgnoreCase(props.method())) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("SEPM0010", "undeclare-prefixes='yes' cannot be used with version='1.0'");
        }
        if (props.normalizationForm() != null && !props.normalizationForm().isEmpty()) {
            String nf = props.normalizationForm().trim();
            if (!"NFC".equalsIgnoreCase(nf) && !"NFD".equalsIgnoreCase(nf) && !"NFKC".equalsIgnoreCase(nf) && !"NFKD".equalsIgnoreCase(nf) && !"none".equalsIgnoreCase(nf)) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("SESU0011", "Unsupported normalization-form: " + nf);
            }
        }
        if (props.doctypePublic() != null && !isValidPubid(props.doctypePublic())) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("SEPM0016", "Invalid doctype-public: " + props.doctypePublic());
        }
        if ("xml".equalsIgnoreCase(props.method()) || "xhtml".equalsIgnoreCase(props.method())) {
            if (props.omitXmlDeclaration()) {
                if (props.standalone() != null && !"omit".equalsIgnoreCase(props.standalone())) {
                    throw new de.lyca.dagny.runtime.error.XsltDynamicError("SEPM0009", "omit-xml-declaration='yes' cannot be combined with standalone='" + props.standalone() + "'");
                }
                if (props.version() != null && !"1.0".equals(props.version()) && props.doctypeSystem() != null && !props.doctypeSystem().isEmpty()) {
                    throw new de.lyca.dagny.runtime.error.XsltDynamicError("SEPM0009", "omit-xml-declaration='yes' cannot be combined with version!=1.0 and doctype-system");
                }
            }
        }
        if (props.encoding() != null && !props.encoding().isEmpty()) {
            try {
                java.nio.charset.Charset.forName(props.encoding());
            } catch (Exception e) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("SESU0007", "Unsupported encoding: " + props.encoding());
            }
        }
        if ("html".equalsIgnoreCase(props.method())) {
            if (props.doctypeSystem() != null && !props.doctypeSystem().isEmpty() && (props.doctypePublic() == null || props.doctypePublic().isEmpty())) {
                if (!isHtml5()) {
                    throw new de.lyca.dagny.runtime.error.XsltDynamicError("SESU0013", "doctype-system cannot be specified in HTML output method without doctype-public");
                }
            }
            if (props.version() != null && !props.version().isEmpty() && !"1.0".equals(props.version()) && !"4.0".equals(props.version()) && !"4.01".equals(props.version()) && !"5.0".equals(props.version()) && !"5".equals(props.version())) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("SESU0013", "Unsupported HTML version: " + props.version());
            }
        }
    }

    private void initCharsetEncoder(String encoding) {
        if (encoding == null || encoding.isEmpty()) {
            this.charsetEncoder = null;
            this.maxEncodableChar = 0x10FFFF;
            return;
        }
        try {
            Charset cs = Charset.forName(encoding);
            String canonicalName = cs.name();
            if ("UTF-8".equalsIgnoreCase(canonicalName) || canonicalName.startsWith("UTF-")) {
                this.charsetEncoder = null;
                this.maxEncodableChar = 0x10FFFF;
            } else if ("US-ASCII".equalsIgnoreCase(canonicalName)) {
                this.charsetEncoder = null;
                this.maxEncodableChar = 0x7F;
            } else if ("ISO-8859-1".equalsIgnoreCase(canonicalName)) {
                this.charsetEncoder = null;
                this.maxEncodableChar = 0xFF;
            } else {
                this.charsetEncoder = cs.newEncoder();
                this.maxEncodableChar = 0x10FFFF;
            }
        } catch (Exception e) {
            this.charsetEncoder = null;
            this.maxEncodableChar = 0x10FFFF;
        }
    }

    private boolean canEncode(int cp) {
        if (cp > maxEncodableChar) {
            return false;
        }
        if (charsetEncoder != null) {
            if (cp <= 0xFFFF) {
                return charsetEncoder.canEncode((char) cp);
            } else {
                return charsetEncoder.canEncode(Character.toString(cp));
            }
        }
        return true;
    }

    private void closeCdataIfNeeded() throws IOException {
        if (cdataOpen) {
            out.append("]]>");
            cdataOpen = false;
            trailingCdataBrackets = 0;
        }
    }

    private void writeCdataText(CharSequence text) throws IOException {
        int len = text.length();

        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            int cp;
            int charCount;
            String charStr;
            if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(text.charAt(i + 1))) {
                cp = Character.toCodePoint(c, text.charAt(i + 1));
                charCount = 2;
                charStr = text.subSequence(i, i + 2).toString();
            } else {
                cp = c;
                charCount = 1;
                charStr = String.valueOf(c);
            }

            if (!canEncode(cp)) {
                closeCdataIfNeeded();
                out.append("&#x").append(Integer.toHexString(cp)).append(';');
                if (charCount == 2) {
                    i++;
                }
                continue;
            }

            if (!cdataOpen) {
                out.append("<![CDATA[");
                cdataOpen = true;
                trailingCdataBrackets = 0;
            }

            if (charCount == 2) {
                trailingCdataBrackets = 0;
                out.append(charStr);
                i++;
            } else if (c == ']') {
                trailingCdataBrackets++;
                out.append(']');
            } else if (c == '>' && trailingCdataBrackets >= 2) {
                out.append("]]><![CDATA[>");
                trailingCdataBrackets = 0;
            } else {
                trailingCdataBrackets = 0;
                out.append(c);
            }
        }
    }


    public boolean hasWrittenContent() {
        return hasWrittenContent;
    }

    private final java.util.ArrayDeque<Integer> documentDepthStack = new java.util.ArrayDeque<>();

    public void startDocument() {
        try {
            closeCdataIfNeeded();
            closeStartTagIfNeeded();
            documentDepthStack.push(elementStack.size());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void endDocument() {
        if (!documentDepthStack.isEmpty()) {
            documentDepthStack.pop();
        }
    }

    public void setBaseUri(String baseUri) {
    }

    public void ensureDocumentEnded() {
        try {
            closeCdataIfNeeded();
            closeStartTagIfNeeded();
            if (!documentStarted) {
                ensureDocumentStarted(null, null);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void writeDoctypeIfNeeded(String rootPrefix, String rootLocal) throws IOException {
        if (doctypeWritten) {
            return;
        }
        doctypeWritten = true;
        if (isTemporaryOutputState()) {
            return;
        }

        boolean isHtmlOrXhtml = isHtmlOrXhtml();
        if (!isHtmlOrXhtml && !properties.isMethodExplicit()) {
            if ("html".equalsIgnoreCase(rootLocal) && (rootPrefix == null || rootPrefix.isEmpty())) {
                isHtmlOrXhtml = true;
            }
        }
        if (!isHtmlOrXhtml) {
            return;
        }

        boolean isHtmlMethod = "html".equalsIgnoreCase(properties.method());
        boolean isXhtmlMethod = "xhtml".equalsIgnoreCase(properties.method());

        if (isHtml5() && properties.doctypePublic() == null && properties.doctypeSystem() == null) {
            if (isHtmlMethod || (isXhtmlMethod && "html".equalsIgnoreCase(rootLocal))) {
                out.append("<!DOCTYPE html>\n");
                return;
            }
        }

        if (isXhtmlMethod) {
            // Per Serialization §7.3: In XHTML, if doctype-system is not specified, doctype-public MUST be ignored
            if (properties.doctypeSystem() != null && !properties.doctypeSystem().isEmpty()) {
                String rootName = (rootPrefix != null && !rootPrefix.isEmpty()) ? rootPrefix + ":" + rootLocal : rootLocal;
                out.append("<!DOCTYPE ").append(rootName);
                if (properties.doctypePublic() != null && !properties.doctypePublic().isEmpty()) {
                    out.append(" PUBLIC \"").append(properties.doctypePublic()).append("\" \"").append(properties.doctypeSystem()).append("\"");
                } else {
                    out.append(" SYSTEM \"").append(properties.doctypeSystem()).append("\"");
                }
                out.append(">\n");
            }
            return;
        }

        if ("html".equalsIgnoreCase(rootLocal)) {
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
        } else if (properties.doctypeSystem() != null || properties.doctypePublic() != null) {
            String rootName = (rootPrefix != null && !rootPrefix.isEmpty()) ? rootPrefix + ":" + rootLocal : rootLocal;
            out.append("<!DOCTYPE ").append(rootName);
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

    private boolean xmlDeclWritten = false;

    private void ensureDocumentStarted(String rootPrefix, String rootLocal) throws IOException {
        if (isTemporaryOutputState()) {
            return;
        }
        if (!xmlDeclWritten) {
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
    }

    public void startElement(String prefix, String localName) {
        startElement(prefix, localName, null);
    }

    public void startElement(String prefix, String localName, String uri) {
        if (isClosed) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        hasWrittenContent = true;
        contentMutationCount++;
        try {
            closeCdataIfNeeded();
            ensureDocumentStarted(prefix, localName);
            if (elementStack.isEmpty()) {
                String itemSep = properties.itemSeparator();
                if ("#absent".equals(itemSep)) itemSep = null;
                if (topLevelItemCount > 0 && itemSep != null) {
                    out.append(itemSep);
                }
                topLevelItemCount++;
                rootElementCount++;
                if (rootElementCount > 1) {
                    if ((properties.standalone() != null && !"omit".equalsIgnoreCase(properties.standalone())) || (properties.doctypeSystem() != null && !properties.doctypeSystem().isEmpty())) {
                        throw new de.lyca.dagny.runtime.error.XsltDynamicError("SEPM0004", "Cannot have multiple root elements when standalone or doctype-system is specified");
                    }
                }
                writeDoctypeIfNeeded(prefix, localName);
            }
            closeStartTagIfNeeded();

            boolean isHead = isHtmlOrXhtml() && "head".equalsIgnoreCase(localName);
            if (isHead && headDepth == 0 && properties.includeContentType()) {
                pendingHead = true;
                headDepth = 1;
            } else if (headDepth > 0) {
                headDepth++;
            }

            String p = prefix != null ? prefix : "";
            String l = localName != null ? localName : "";
            String u = uri != null ? uri : "";
            String qName = !p.isEmpty() ? p + ":" + l : l;
            elementStack.push(qName);
            elementPrefixStack.push(p);
            elementLocalNameStack.push(l);
            elementUriStack.push(u);
            nsScopeStack.push(new HashMap<>());
            explicitNsStack.push(new HashMap<>());

            if ("text".equalsIgnoreCase(properties.method())) {
                insideTag = true;
                startTagEmitted = true;
                indentLevel++;
                return;
            }

            insideTag = true;
            startTagEmitted = false;
            indentLevel++;

            if (p.isEmpty() && u.isEmpty() && hasActiveDefaultNamespace()) {
                namespace("", "");
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void startElement(String qName) {
        int colon = qName.indexOf(':');
        if (colon >= 0) {
            startElement(qName.substring(0, colon), qName.substring(colon + 1));
        } else {
            startElement(null, qName);
        }
    }

    public boolean isInsideTag() {
        return insideTag;
    }

    public boolean isInsideElement() {
        return !elementStack.isEmpty();
    }

    public int getElementDepth() {
        return elementStack.size();
    }

    public void validateCanWriteAttributeOrNamespace(String kind) {
        if (!documentDepthStack.isEmpty() && elementStack.size() == documentDepthStack.peek()) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE0420", "Cannot write " + kind + " when no element is open");
        }
        if (!insideTag) {
            if (elementStack.isEmpty()) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE0420", "Cannot write " + kind + " when no element is open");
            } else {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE0410", "Cannot write " + kind + " outside of start tag or after child nodes have been written");
            }
        }
    }

    public void attribute(String name, String value) {
        if (isClosed) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        validateCanWriteAttributeOrNamespace("attribute");
        if ("xmlns".equals(name) || name.startsWith("xmlns:")) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE0855", "Cannot create attribute named 'xmlns' or with prefix 'xmlns'");
        }
        contentMutationCount++;
        pendingAttributes.put(name, value != null ? value : "");
    }

    public void namespace(String prefix, String uri) {
        if (isClosed) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        validateCanWriteAttributeOrNamespace("namespace declaration");
        contentMutationCount++;
        String p = prefix != null ? prefix : "";
        String u = uri != null ? uri : "";

        if (!p.isEmpty() && u.isEmpty() && !properties.undeclarePrefixes()) {
            return;
        }

        if (p.isEmpty() && u.isEmpty()) {
            boolean parentHasDefaultNs = false;
            var it = nsScopeStack.iterator();
            if (it.hasNext()) it.next();
            while (it.hasNext()) {
                Map<String, String> parentScope = it.next();
                if (parentScope.containsKey("")) {
                    if (!parentScope.get("").isEmpty()) {
                        parentHasDefaultNs = true;
                    }
                    break;
                }
            }
            if (!parentHasDefaultNs) {
                return;
            }
        }

        if (p.isEmpty() && !u.isEmpty() && !elementPrefixStack.isEmpty() && elementPrefixStack.peek().isEmpty() && !elementUriStack.isEmpty() && elementUriStack.peek().isEmpty()) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE0440", "Cannot add default namespace with non-empty URI to an element in no namespace");
        }

        Map<String, String> currentScope = nsScopeStack.peek();
        Map<String, String> explicitNs = explicitNsStack.peek();

        if (!elementPrefixStack.isEmpty() && p.equals(elementPrefixStack.peek())) {
            if (!elementUriStack.isEmpty() && elementUriStack.peek().isEmpty() && !u.isEmpty()) {
                elementUriStack.pop();
                elementUriStack.push(u);
            } else if (!elementUriStack.isEmpty() && !elementUriStack.peek().isEmpty() && !u.equals(elementUriStack.peek())) {
                String origUri = elementUriStack.peek();
                String newPrefix = generateInventedPrefix(p);
                elementPrefixStack.pop();
                elementPrefixStack.push(newPrefix);
                String local = !elementLocalNameStack.isEmpty() ? elementLocalNameStack.peek() : "";
                elementStack.pop();
                elementStack.push(newPrefix + ":" + local);
                if (currentScope != null) {
                    currentScope.remove(p);
                    currentScope.put(newPrefix, origUri);
                }
                if (explicitNs != null) {
                    explicitNs.remove(p);
                    explicitNs.put(newPrefix, origUri);
                }
                pendingAttributes.remove("xmlns:" + p);
                pendingAttributes.put("xmlns:" + newPrefix, origUri);
            }
        }

        if (explicitNs != null && explicitNs.containsKey(p)) {
            String existingUri = explicitNs.get(p);
            if (!existingUri.equals(u)) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE0430",
                        "Cannot add namespace with prefix '" + p + "' and URI '" + u +
                        "' because prefix is already bound to '" + existingUri + "' on this element");
            }
            return;
        }
        if (explicitNs != null) {
            explicitNs.put(p, u);
        }

        if (currentScope != null && currentScope.containsKey(p)) {
            String existingUri = currentScope.get(p);
            if (!existingUri.equals(u)) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE0430",
                        "Cannot add namespace with prefix '" + p + "' and URI '" + u +
                        "' because prefix is already bound to '" + existingUri + "' on this element");
            }
            return;
        }

        for (Map<String, String> scope : nsScopeStack) {
            if (u.equals(scope.get(p))) {
                return;
            }
            if (scope.containsKey(p)) {
                break;
            }
        }
        if (currentScope != null) {
            currentScope.put(p, u);
        }
        String attrName = p.isEmpty() ? "xmlns" : "xmlns:" + p;
        pendingAttributes.put(attrName, u);
    }

    private boolean isCdataSectionElement() {
        if (elementStack.isEmpty()) {
            return false;
        }
        Set<String> cdataElements = properties.cdataSectionElements();
        if (cdataElements == null || cdataElements.isEmpty()) {
            return false;
        }
        String currentElem = elementStack.peek();
        String currentLocal = !elementLocalNameStack.isEmpty() ? elementLocalNameStack.peek() : "";
        String currentUri = !elementUriStack.isEmpty() ? elementUriStack.peek() : "";

        if (currentUri != null && !currentUri.isEmpty()) {
            if (cdataElements.contains("Q{" + currentUri + "}" + currentLocal)) {
                return true;
            }
            if (currentElem != null && currentElem.contains(":") && cdataElements.contains(currentElem)) {
                return true;
            }
            return false;
        } else {
            if (cdataElements.contains(currentLocal) || cdataElements.contains("Q{}" + currentLocal)) {
                return true;
            }
            if (currentElem != null && cdataElements.contains(currentElem)) {
                return true;
            }
            return false;
        }
    }

    public void characters(CharSequence text, boolean disableOutputEscaping) {
        lastWasAtomic = false;
        if (text == null || text.length() == 0) {
            return;
        }
        if (isClosed && !text.toString().isBlank()) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        if (!text.toString().isBlank()) {
            hasWrittenContent = true;
            contentMutationCount++;
        }
        if (elementStack.isEmpty() && !text.toString().isBlank()) {
            if ((properties.standalone() != null && !"omit".equalsIgnoreCase(properties.standalone())) || (properties.doctypeSystem() != null && !properties.doctypeSystem().isEmpty())) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("SEPM0004", "Cannot have text node at root level when standalone or doctype-system is specified");
            }
        }
        try {
            ensureDocumentStarted(null, null);
            closeStartTagIfNeeded();

            if ("text".equalsIgnoreCase(properties.method())) {
                writeTextMethod(text);
                lastWasText = true;
                return;
            }

            String currentElem = elementStack.peek();
            boolean isCdata = isCdataSectionElement();

            if (isCdata && (!disableOutputEscaping || temporaryOutputState)) {
                writeCdataText(text);
            } else {
                closeCdataIfNeeded();
                if (disableOutputEscaping && !temporaryOutputState) {
                    out.append(text);
                } else if (isHtmlOrXhtml() && "html".equalsIgnoreCase(properties.method()) && isRawHtmlElement(currentElem)) {
                    out.append(text);
                } else {
                    writeEscapedText(text);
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
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        contentMutationCount++;
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        if ("html".equalsIgnoreCase(properties.method())) {
            if (text != null && text.toString().contains(">")) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("SERE0015", "HTML comment cannot contain '>'");
            }
        }
        try {
            closeCdataIfNeeded();
            ensureDocumentStarted(null, null);
            hasWrittenContent = true;
            closeStartTagIfNeeded();

            if (elementStack.isEmpty()) {
                String itemSep = properties.itemSeparator();
                if ("#absent".equals(itemSep)) itemSep = null;
                if (topLevelItemCount > 0 && itemSep != null) {
                    out.append(itemSep);
                }
                topLevelItemCount++;
            }
            if (properties.indent() && !isSuppressIndentation() && (lastWasStartTag || lastWasEndTag)) {
                out.append('\n');
                for (int i = 0; i < indentLevel; i++) {
                    out.append("  ");
                }
            }
            out.append("<!--").append(text != null ? text : "").append("-->");
            lastWasStartTag = false;
            lastWasEndTag = true;
            lastWasText = false;
            lastWasAtomic = false;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void processingInstruction(String target, CharSequence data) {
        if (isClosed) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        contentMutationCount++;
        if ("text".equalsIgnoreCase(properties.method())) {
            return;
        }
        if ("html".equalsIgnoreCase(properties.method())) {
            if ((target != null && target.contains(">")) || (data != null && data.toString().contains(">"))) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("SERE0015", "HTML processing instruction cannot contain '>'");
            }
        }
        try {
            closeCdataIfNeeded();
            ensureDocumentStarted(null, null);
            hasWrittenContent = true;
            closeStartTagIfNeeded();

            if (elementStack.isEmpty()) {
                String itemSep = properties.itemSeparator();
                if ("#absent".equals(itemSep)) itemSep = null;
                if (topLevelItemCount > 0 && itemSep != null) {
                    out.append(itemSep);
                }
                topLevelItemCount++;
            }
            if (properties.indent() && !isSuppressIndentation() && (lastWasStartTag || lastWasEndTag)) {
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
            lastWasAtomic = false;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void endElement() {
        endElement(null, null);
    }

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
            String peekElem = elementStack.peek();
            String checkName = (localName != null && !localName.isEmpty()) ? localName : (peekElem != null && peekElem.contains(":") ? peekElem.substring(peekElem.indexOf(':') + 1) : peekElem);
            boolean isHtmlOrXhtml = isHtmlOrXhtml();
            boolean isVoid = isHtmlOrXhtml && checkName != null && isVoidElement(checkName);
            if (insideTag) {
                if (isVoid) {
                    closeEmptyElementTag();
                    elementStack.pop();
                    if (!elementPrefixStack.isEmpty()) {
                        elementPrefixStack.pop();
                        elementUriStack.pop();
                    }
                    if (!elementLocalNameStack.isEmpty()) {
                        elementLocalNameStack.pop();
                    }
                    if (!explicitNsStack.isEmpty()) {
                        explicitNsStack.pop();
                    }
                    if (!nsScopeStack.isEmpty()) {
                        nsScopeStack.pop();
                    }
                    indentLevel = Math.max(0, indentLevel - 1);
                    if (headDepth > 1) {
                        headDepth--;
                    }
                    lastWasStartTag = false;
                    lastWasEndTag = true;
                    lastWasText = false;
                    lastWasAtomic = false;
                    return;
                } else {
                    closeStartTagIfNeeded();
                }
            }
            closeCdataIfNeeded();

            if (!nsScopeStack.isEmpty()) {
                nsScopeStack.pop();
            }
            if (!explicitNsStack.isEmpty()) {
                explicitNsStack.pop();
            }
            String currentElem = !elementStack.isEmpty() ? elementStack.pop() : (prefix != null && !prefix.isEmpty() ? prefix + ":" + localName : localName);
            if (!elementPrefixStack.isEmpty()) {
                elementPrefixStack.pop();
                elementUriStack.pop();
            }
            if (!elementLocalNameStack.isEmpty()) {
                elementLocalNameStack.pop();
            }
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
                    String enc = (properties.encoding() != null && !properties.encoding().isEmpty()) ? properties.encoding() : "UTF-8";
                    String media = (properties.mediaType() != null && !properties.mediaType().isEmpty()) ? properties.mediaType() : "text/html";
                    String metaTag = "html".equalsIgnoreCase(properties.method())
                            ? "<meta http-equiv=\"Content-Type\" content=\"" + media + "; charset=" + enc + "\">"
                            : "<meta http-equiv=\"Content-Type\" content=\"" + media + "; charset=" + enc + "\" />";
                    if (properties.indent()) {
                        out.append('\n');
                        for (int i = 0; i <= indentLevel; i++) {
                            out.append("  ");
                        }
                    }
                    out.append(metaTag);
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

            if (properties.indent() && !isSuppressIndentation() && lastWasEndTag && !lastWasText) {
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


    public boolean hasAsType() {
        return false;
    }

    public void recordSequence(Sequence seq) {
    }

    public void recordItem(Item item) {
        item(item);
    }

    public void item(Item item) {
        if (item != null) {
            if (item instanceof de.lyca.dagny.runtime.xdm.FunctionItem) {
                if (hasAsType()) {
                    recordItem(item);
                } else if (isInsideElement()) {
                    throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE0450", "Cannot copy a function or map item to serializer");
                } else {
                    throw new de.lyca.dagny.runtime.error.XsltDynamicError("SENR0001", "Cannot serialize function or map item with output method " + properties.method());
                }
            } else if (item instanceof de.lyca.dagny.runtime.xdm.AtomicItem) {
                atomicValue(item.stringValue());
            } else {
                characters(item.stringValue(), false);
                lastWasAtomic = false;
            }
        }
    }

    public void atomicValue(String val) {
        if (isClosed && val != null && !val.isBlank()) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XTDE1490", "Primary result document is already closed");
        }
        if (val != null && !val.isBlank()) {
            hasWrittenContent = true;
            contentMutationCount++;
        }
        String itemSep = properties.itemSeparator();
        if ("#absent".equals(itemSep)) itemSep = null;
        if (!elementStack.isEmpty()) {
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

    private void checkMetaContentType() {
        if (!elementStack.isEmpty()) {
            String currentElem = elementStack.peek();
            String local = currentElem != null && currentElem.contains(":") ? currentElem.substring(currentElem.indexOf(':') + 1) : currentElem;
            if ("meta".equalsIgnoreCase(local)) {
                for (var entry : pendingAttributes.entrySet()) {
                    if ("http-equiv".equalsIgnoreCase(entry.getKey())
                            && "content-type".equalsIgnoreCase(entry.getValue().trim())) {
                        headHasMetaContentType = true;
                        break;
                    } else if ("charset".equalsIgnoreCase(entry.getKey())) {
                        headHasMetaContentType = true;
                        break;
                    }
                }
            }
        }
    }

    private void emitStartTagHeader() throws IOException {
        if (!startTagEmitted && insideTag && !elementStack.isEmpty()) {
            if ("text".equalsIgnoreCase(properties.method())) {
                startTagEmitted = true;
                return;
            }
            if (properties.indent() && !isSuppressIndentation() && (lastWasStartTag || lastWasEndTag)) {
                out.append('\n');
                for (int i = 0; i < indentLevel - 1; i++) {
                    out.append("  ");
                }
            }
            out.append('<');
            out.append(elementStack.peek());
            startTagEmitted = true;
            lastWasStartTag = true;
            lastWasEndTag = false;
            lastWasText = false;
            lastWasAtomic = false;
        }
    }

    private void ensureElementNamespaceDeclared() {
        if (elementPrefixStack.isEmpty() || elementUriStack.isEmpty()) {
            return;
        }
        String p = elementPrefixStack.peek();
        String u = elementUriStack.peek();
        if (u == null || u.isEmpty()) {
            return;
        }
        String attrName = p.isEmpty() ? "xmlns" : "xmlns:" + p;
        if (!pendingAttributes.containsKey(attrName)) {
            boolean alreadyInScope = false;
            for (Map<String, String> scope : nsScopeStack) {
                if (u.equals(scope.get(p))) {
                    alreadyInScope = true;
                    break;
                }
                if (scope.containsKey(p)) {
                    break;
                }
            }
            if (!alreadyInScope) {
                pendingAttributes.put(attrName, u);
                Map<String, String> currentScope = nsScopeStack.peek();
                if (currentScope != null) {
                    currentScope.put(p, u);
                }
            }
        }
    }

    private void closeStartTagIfNeeded() throws IOException {
        if (insideTag) {
            if ("text".equalsIgnoreCase(properties.method())) {
                insideTag = false;
                pendingAttributes.clear();
                return;
            }
            ensureElementNamespaceDeclared();
            emitStartTagHeader();
            if (elementStack.size() == 1 && !properties.isMethodExplicit()) {
                String rootName = elementStack.peek();
                String rootLocal = rootName.contains(":") ? rootName.substring(rootName.indexOf(':') + 1) : rootName;
                if ("html".equalsIgnoreCase(rootLocal)) {
                    String defaultNs = pendingAttributes.get("xmlns");
                    String newMethod;
                    if ("http://www.w3.org/1999/xhtml".equals(defaultNs)) {
                        newMethod = "xhtml";
                    } else if (defaultNs == null || defaultNs.isEmpty()) {
                        newMethod = "html";
                    } else {
                        newMethod = "xml";
                    }
                    if (!newMethod.equalsIgnoreCase(properties.method())) {
                        this.properties = new OutputProperties(
                                newMethod,
                                properties.byteOrderMark(),
                                properties.cdataSectionElements(),
                                properties.doctypePublic(),
                                properties.doctypeSystem(),
                                properties.encoding(),
                                properties.indent(),
                                properties.mediaType(),
                                properties.omitXmlDeclaration(),
                                properties.standalone(),
                                properties.version(),
                                properties.characterMaps(),
                                properties.escapeUriAttributes(),
                                true,
                                properties.includeContentType(),
                                properties.htmlVersion(),
                                properties.allowDuplicateNames()
                        );
                    }
                }
            }
            if (headDepth > 0) {
                checkMetaContentType();
            }
            boolean isHtmlOrXhtml = isHtmlOrXhtml();
            boolean escapeUris = properties.escapeUriAttributes();
            for (var entry : pendingAttributes.entrySet()) {
                out.append(' ').append(entry.getKey()).append("=\"");
                String attrName = entry.getKey();
                String attrVal = entry.getValue();
                if (isHtmlOrXhtml && escapeUris && isUriAttribute(attrName)) {
                    writeEscapedUriAttribute(attrVal);
                } else {
                    writeEscapedAttribute(attrVal);
                }
                out.append('"');
            }
            pendingAttributes.clear();
            out.append('>');
            insideTag = false;

            if (pendingHead) {
                pendingHead = false;
                originalOut = out;
                headBuffer = new StringBuilder();
                out = headBuffer;
                headHasMetaContentType = false;
            }
        }
    }

    private void closeEmptyElementTag() throws IOException {
        if (insideTag) {
            if ("text".equalsIgnoreCase(properties.method())) {
                insideTag = false;
                pendingAttributes.clear();
                return;
            }
            ensureElementNamespaceDeclared();
            emitStartTagHeader();
            if (headDepth > 0) {
                checkMetaContentType();
            }
            boolean isHtmlOrXhtml = isHtmlOrXhtml();
            boolean escapeUris = properties.escapeUriAttributes();
            for (var entry : pendingAttributes.entrySet()) {
                out.append(' ').append(entry.getKey()).append("=\"");
                String attrName = entry.getKey();
                String attrVal = entry.getValue();
                if (isHtmlOrXhtml && escapeUris && isUriAttribute(attrName)) {
                    writeEscapedUriAttribute(attrVal);
                } else {
                    writeEscapedAttribute(attrVal);
                }
                out.append('"');
            }
            pendingAttributes.clear();
            if ("html".equalsIgnoreCase(properties.method())) {
                out.append(">");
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
    }

    private boolean isHtmlOrXhtml() {
        String m = properties.method();
        return "html".equalsIgnoreCase(m) || "xhtml".equalsIgnoreCase(m);
    }

    private static boolean isRawHtmlElement(String elem) {
        if (elem == null) return false;
        int colon = elem.indexOf(':');
        String local = colon >= 0 ? elem.substring(colon + 1) : elem;
        return "script".equalsIgnoreCase(local) || "style".equalsIgnoreCase(local);
    }

    private static final Set<String> URI_ATTRIBUTES = Set.of(
            "href", "src", "action", "cite", "longdesc", "usemap",
            "background", "codebase", "data", "profile", "formaction",
            "poster", "archive", "classid"
    );

    private static boolean isUriAttribute(String attrName) {
        if (attrName == null) return false;
        int colon = attrName.indexOf(':');
        String local = colon >= 0 ? attrName.substring(colon + 1) : attrName;
        return URI_ATTRIBUTES.contains(local.toLowerCase());
    }

    private void writeEscapedUriAttribute(CharSequence text) throws IOException {
        if (text == null) return;
        String normalized = java.text.Normalizer.normalize(text.toString(), java.text.Normalizer.Form.NFC);
        int len = normalized.length();
        Map<String, String> charMaps = properties.characterMaps();
        boolean hasCharMaps = charMaps != null && !charMaps.isEmpty();

        for (int i = 0; i < len; i++) {
            char c = normalized.charAt(i);
            if (hasCharMaps) {
                String repl = charMaps.get(String.valueOf(c));
                if (repl != null) {
                    out.append(repl);
                    continue;
                }
            }
            if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(normalized.charAt(i + 1))) {
                char low = normalized.charAt(i + 1);
                int codePoint = Character.toCodePoint(c, low);
                byte[] bytes = new String(Character.toChars(codePoint)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    out.append(String.format("%%%02X", b & 0xFF));
                }
                i++;
            } else if (c > 127) {
                byte[] bytes = Character.toString(c).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    out.append(String.format("%%%02X", b & 0xFF));
                }
            } else {
                switch (c) {
                    case '<' -> out.append("&lt;");
                    case '>' -> out.append("&gt;");
                    case '&' -> out.append("&amp;");
                    case '"' -> out.append("&#34;");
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
    }

    private void appendCodePoint(int cp) throws IOException {
        if (Character.isBmpCodePoint(cp)) {
            out.append((char) cp);
        } else {
            out.append(Character.highSurrogate(cp)).append(Character.lowSurrogate(cp));
        }
    }

    private java.text.Normalizer.Form getNormalizerForm() {
        String nf = properties.normalizationForm();
        if (nf == null || nf.isEmpty() || "none".equalsIgnoreCase(nf)) {
            return null;
        }
        return switch (nf.toUpperCase()) {
            case "NFC" -> java.text.Normalizer.Form.NFC;
            case "NFD" -> java.text.Normalizer.Form.NFD;
            case "NFKC" -> java.text.Normalizer.Form.NFKC;
            case "NFKD" -> java.text.Normalizer.Form.NFKD;
            default -> null;
        };
    }

    private void writeTextMethod(CharSequence text) throws IOException {
        if (text == null || text.length() == 0) return;
        Map<String, String> charMaps = properties.characterMaps();
        boolean hasCharMaps = charMaps != null && !charMaps.isEmpty();
        java.text.Normalizer.Form nForm = getNormalizerForm();

        StringBuilder unmappedBuf = new StringBuilder();
        int len = text.length();
        int i = 0;
        while (i < len) {
            int cp = Character.codePointAt(text, i);
            int charCount = Character.charCount(cp);
            String matchKey = text.subSequence(i, i + charCount).toString();
            String repl = hasCharMaps ? charMaps.get(matchKey) : null;
            if (repl != null) {
                if (unmappedBuf.length() > 0) {
                    flushTextUnmapped(unmappedBuf, nForm);
                    unmappedBuf.setLength(0);
                }
                for (int ri = 0; ri < repl.length(); ) {
                    int rcp = Character.codePointAt(repl, ri);
                    if (!canEncode(rcp)) {
                        throw new de.lyca.dagny.runtime.error.XsltDynamicError("SERE0008",
                                "Character in character-map replacement cannot be encoded: 0x" + Integer.toHexString(rcp));
                    }
                    ri += Character.charCount(rcp);
                }
                out.append(repl);
            } else {
                unmappedBuf.append(matchKey);
            }
            i += charCount;
        }
        if (unmappedBuf.length() > 0) {
            flushTextUnmapped(unmappedBuf, nForm);
        }
    }

    private void flushTextUnmapped(CharSequence buf, java.text.Normalizer.Form form) throws IOException {
        String s = (form != null) ? java.text.Normalizer.normalize(buf, form) : buf.toString();
        for (int i = 0; i < s.length(); ) {
            int cp = Character.codePointAt(s, i);
            if (!canEncode(cp)) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("SERE0008",
                        "Character cannot be encoded in text output method: 0x" + Integer.toHexString(cp));
            }
            i += Character.charCount(cp);
        }
        out.append(s);
    }

    private void writeCharMapReplacement(String repl) throws IOException {
        for (int i = 0; i < repl.length(); ) {
            int cp = Character.codePointAt(repl, i);
            if (!canEncode(cp)) {
                out.append("&#x").append(Integer.toHexString(cp).toUpperCase()).append(';');
            } else {
                appendCodePoint(cp);
            }
            i += Character.charCount(cp);
        }
    }

    private void writeEscapedText(CharSequence text) throws IOException {
        if (text == null || text.length() == 0) return;
        Map<String, String> charMaps = properties.characterMaps();
        boolean hasCharMaps = charMaps != null && !charMaps.isEmpty();
        java.text.Normalizer.Form nForm = getNormalizerForm();

        StringBuilder unmappedBuf = new StringBuilder();
        int len = text.length();
        int i = 0;
        while (i < len) {
            int cp = Character.codePointAt(text, i);
            int charCount = Character.charCount(cp);
            String matchKey = text.subSequence(i, i + charCount).toString();
            String repl = hasCharMaps ? charMaps.get(matchKey) : null;
            if (repl != null) {
                if (unmappedBuf.length() > 0) {
                    flushEscapedTextUnmapped(unmappedBuf, nForm);
                    unmappedBuf.setLength(0);
                }
                writeCharMapReplacement(repl);
            } else {
                unmappedBuf.append(matchKey);
            }
            i += charCount;
        }
        if (unmappedBuf.length() > 0) {
            flushEscapedTextUnmapped(unmappedBuf, nForm);
        }
    }

    private void flushEscapedTextUnmapped(CharSequence buf, java.text.Normalizer.Form form) throws IOException {
        String s = (form != null) ? java.text.Normalizer.normalize(buf, form) : buf.toString();
        boolean isXml11 = "1.1".equals(properties.version());
        boolean isXml = "xml".equalsIgnoreCase(properties.method());
        boolean isHtml = "html".equalsIgnoreCase(properties.method());

        int len = s.length();
        int i = 0;
        while (i < len) {
            int cp = Character.codePointAt(s, i);
            int charCount = Character.charCount(cp);

            if (isHtml) {
                if (cp >= 0x7F && cp <= 0x9F) {
                    boolean isHtml5 = "5.0".equals(properties.version()) || "5".equals(properties.version()) || isHtml5();
                    if (!isHtml5) {
                        throw new de.lyca.dagny.runtime.error.XsltDynamicError("SERE0014",
                                "HTML output method does not allow characters in range 0x7F-0x9F: 0x" + Integer.toHexString(cp));
                    }
                    out.append("&#x").append(Integer.toHexString(cp).toUpperCase()).append(';');
                    i += charCount;
                    continue;
                }
            } else if (isXml) {
                if (!isXml11) {
                    if (cp < 0x20 && cp != 9 && cp != 10 && cp != 13) {
                        throw new de.lyca.dagny.runtime.error.XsltDynamicError("SERE0006",
                                "Character 0x" + Integer.toHexString(cp) + " is not allowed in XML 1.0");
                    }
                } else {
                    if ((cp >= 1 && cp <= 0x1F && cp != 9 && cp != 10 && cp != 13)
                            || (cp >= 0x7F && cp <= 0x84) || cp == 0x85
                            || (cp >= 0x86 && cp <= 0x9F) || cp == 0x2028) {
                        out.append("&#").append(Integer.toString(cp)).append(';');
                        i += charCount;
                        continue;
                    }
                }
            }

            switch (cp) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                case 13 -> out.append("&#xd;");
                default -> {
                    if (!canEncode(cp)) {
                        out.append("&#x").append(Integer.toHexString(cp).toUpperCase()).append(';');
                    } else if (cp < 0x20 && cp != 9 && cp != 10) {
                        out.append("&#").append(Integer.toString(cp)).append(';');
                    } else {
                        appendCodePoint(cp);
                    }
                }
            }
            i += charCount;
        }
    }

    private void writeEscapedAttribute(CharSequence text) throws IOException {
        if (text == null || text.length() == 0) return;
        Map<String, String> charMaps = properties.characterMaps();
        boolean hasCharMaps = charMaps != null && !charMaps.isEmpty();
        java.text.Normalizer.Form nForm = getNormalizerForm();

        StringBuilder unmappedBuf = new StringBuilder();
        int len = text.length();
        int i = 0;
        while (i < len) {
            int cp = Character.codePointAt(text, i);
            int charCount = Character.charCount(cp);
            String matchKey = text.subSequence(i, i + charCount).toString();
            String repl = hasCharMaps ? charMaps.get(matchKey) : null;
            if (repl != null) {
                if (unmappedBuf.length() > 0) {
                    flushAttributeUnmapped(unmappedBuf, nForm);
                    unmappedBuf.setLength(0);
                }
                writeCharMapReplacement(repl);
            } else {
                unmappedBuf.append(matchKey);
            }
            i += charCount;
        }
        if (unmappedBuf.length() > 0) {
            flushAttributeUnmapped(unmappedBuf, nForm);
        }
    }

    private void flushAttributeUnmapped(CharSequence buf, java.text.Normalizer.Form form) throws IOException {
        String s = (form != null) ? java.text.Normalizer.normalize(buf, form) : buf.toString();
        boolean isXml11 = "1.1".equals(properties.version());
        boolean isXml = "xml".equalsIgnoreCase(properties.method());

        int len = s.length();
        int i = 0;
        while (i < len) {
            int cp = Character.codePointAt(s, i);
            int charCount = Character.charCount(cp);

            if (isXml) {
                if (!isXml11) {
                    if (cp < 0x20 && cp != 9 && cp != 10 && cp != 13) {
                        throw new de.lyca.dagny.runtime.error.XsltDynamicError("SERE0006",
                                "Character 0x" + Integer.toHexString(cp) + " is not allowed in XML 1.0");
                    }
                } else {
                    if ((cp >= 1 && cp <= 0x1F && cp != 9 && cp != 10 && cp != 13)
                            || (cp >= 0x7F && cp <= 0x84) || cp == 0x85
                            || (cp >= 0x86 && cp <= 0x9F) || cp == 0x2028) {
                        out.append("&#").append(Integer.toString(cp)).append(';');
                        i += charCount;
                        continue;
                    }
                }
            }

            switch (cp) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                case '"' -> {
                    if (isHtmlOrXhtml()) {
                        out.append("&#34;");
                    } else {
                        out.append("&quot;");
                    }
                }
                case 13 -> out.append("&#xd;");
                case 10 -> out.append("&#xa;");
                case 9 -> out.append("&#x9;");
                default -> {
                    if (!canEncode(cp)) {
                        out.append("&#x").append(Integer.toHexString(cp).toUpperCase()).append(';');
                    } else if (cp < 0x20 || (cp >= 0x7F && cp <= 0x9F)) {
                        out.append("&#").append(Integer.toString(cp)).append(';');
                    } else {
                        appendCodePoint(cp);
                    }
                }
            }
            i += charCount;
        }
    }

    @Override
    public String toString() {
        return (originalOut != null ? originalOut : out).toString();
    }
}
