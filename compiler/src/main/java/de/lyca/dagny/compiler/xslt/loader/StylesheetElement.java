package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import org.w3c.dom.*;

import java.util.*;

/**
 * Lightweight {@link Element} adapter backed directly by a {@link FlatNodeStore} node ID.
 * Bridges DOM-dependent loader code during migration while preserving zero-allocation
 * source locations and non-mutating subtree exclusions and attribute overrides.
 */
public class StylesheetElement implements Element {

    private final FlatNodeStore store;
    private final int nodeId;
    private final Map<Integer, Map<String, String>> attributeOverrides;
    private final Set<Integer> excludedElements;
    private Map<String, Object> userDataMap;

    public StylesheetElement(FlatNodeStore store, int nodeId) {
        this(store, nodeId, new HashMap<>(), Collections.emptySet());
    }

    public StylesheetElement(
            FlatNodeStore store,
            int nodeId,
            Map<Integer, Map<String, String>> attributeOverrides,
            Set<Integer> excludedElements
    ) {
        this.store = Objects.requireNonNull(store);
        this.nodeId = nodeId;
        this.attributeOverrides = attributeOverrides != null ? attributeOverrides : new HashMap<>();
        this.excludedElements = excludedElements != null ? excludedElements : Collections.emptySet();
    }

    public FlatNodeStore store() {
        return store;
    }

    public int nodeId() {
        return nodeId;
    }

    public SourceLocation getSourceLocation() {
        return store.getSourceLocation(nodeId);
    }

    @Override
    public String getTagName() {
        return getNodeName();
    }

    @Override
    public String getAttribute(String name) {
        if (attributeOverrides != null) {
            Map<String, String> ov = attributeOverrides.get(nodeId);
            if (ov != null && ov.containsKey(name)) {
                String val = ov.get(name);
                return val != null ? val : "";
            }
        }
        if ("xmlns".equals(name)) {
            Map<String, String> localNs = LoaderUtils.getLocalDeclaredNamespaces(store, nodeId);
            return localNs.getOrDefault("", "");
        }
        if (name != null && name.startsWith("xmlns:")) {
            String prefix = name.substring(6);
            Map<String, String> localNs = LoaderUtils.getLocalDeclaredNamespaces(store, nodeId);
            return localNs.getOrDefault(prefix, "");
        }
        String val = LoaderUtils.getAttribute(store, nodeId, name);
        if (val == null && name != null && name.contains(":")) {
            String local = name.substring(name.indexOf(':') + 1);
            val = LoaderUtils.getAttribute(store, nodeId, local);
        }
        return val != null ? val : "";
    }

    @Override
    public void setAttribute(String name, String value) {
        if (attributeOverrides != null) {
            attributeOverrides.computeIfAbsent(nodeId, k -> new HashMap<>()).put(name, value);
        }
    }

    @Override
    public void removeAttribute(String name) {
        if (attributeOverrides != null) {
            attributeOverrides.computeIfAbsent(nodeId, k -> new HashMap<>()).put(name, null);
        }
    }

    @Override
    public Attr getAttributeNode(String name) {
        if (!hasAttribute(name)) return null;
        return new StylesheetAttr(this, "", name, name, getAttribute(name));
    }

    @Override
    public Attr setAttributeNode(Attr newAttr) throws DOMException {
        if (newAttr != null) {
            setAttribute(newAttr.getName(), newAttr.getValue());
        }
        return newAttr;
    }

    @Override
    public Attr removeAttributeNode(Attr oldAttr) throws DOMException {
        if (oldAttr != null) {
            removeAttribute(oldAttr.getName());
        }
        return oldAttr;
    }

    @Override
    public NodeList getElementsByTagName(String name) {
        return getElementsByTagNameNS("*", name);
    }

    @Override
    public String getAttributeNS(String namespaceURI, String localName) {
        if (attributeOverrides != null) {
            Map<String, String> ov = attributeOverrides.get(nodeId);
            if (ov != null && ov.containsKey(localName)) {
                String val = ov.get(localName);
                return val != null ? val : "";
            }
        }
        String val = LoaderUtils.getAttribute(store, nodeId, namespaceURI, localName);
        return val != null ? val : "";
    }

    @Override
    public void setAttributeNS(String namespaceURI, String qualifiedName, String value) {
        setAttribute(qualifiedName, value);
    }

    @Override
    public void removeAttributeNS(String namespaceURI, String localName) {
        removeAttribute(localName);
    }

    @Override
    public Attr getAttributeNodeNS(String namespaceURI, String localName) {
        if (!hasAttributeNS(namespaceURI, localName)) return null;
        return new StylesheetAttr(this, namespaceURI, localName, localName, getAttributeNS(namespaceURI, localName));
    }

    @Override
    public Attr setAttributeNodeNS(Attr newAttr) throws DOMException {
        return setAttributeNode(newAttr);
    }

    @Override
    public NodeList getElementsByTagNameNS(String namespaceURI, String localName) {
        List<Node> list = new ArrayList<>();
        int end = store.getSubtreeEnd(nodeId);
        boolean matchAllNs = "*".equals(namespaceURI) || namespaceURI == null;
        boolean matchAllLocal = "*".equals(localName) || localName == null;

        int curr = nodeId + 1;
        while (curr <= end) {
            if (excludedElements != null && excludedElements.contains(curr)) {
                curr = store.getSubtreeEnd(curr) + 1;
                continue;
            }
            if (store.getNodeKind(curr) == NodeKind.ELEMENT) {
                String u = store.getUri(curr);
                String l = store.getLocalName(curr);
                boolean nsMatch = matchAllNs || Objects.equals(namespaceURI, u != null ? u : "");
                boolean localMatch = matchAllLocal || Objects.equals(localName, l);
                if (nsMatch && localMatch) {
                    list.add(new StylesheetElement(store, curr, attributeOverrides, excludedElements));
                }
            }
            curr++;
        }
        return new StylesheetNodeList(list);
    }

    @Override
    public boolean hasAttribute(String name) {
        if (attributeOverrides != null) {
            Map<String, String> ov = attributeOverrides.get(nodeId);
            if (ov != null && ov.containsKey(name)) {
                return ov.get(name) != null;
            }
        }
        if ("xmlns".equals(name)) {
            Map<String, String> localNs = LoaderUtils.getLocalDeclaredNamespaces(store, nodeId);
            return localNs.containsKey("");
        }
        if (name != null && name.startsWith("xmlns:")) {
            String prefix = name.substring(6);
            Map<String, String> localNs = LoaderUtils.getLocalDeclaredNamespaces(store, nodeId);
            return localNs.containsKey(prefix);
        }
        boolean has = LoaderUtils.hasAttribute(store, nodeId, name);
        if (!has && name != null && name.contains(":")) {
            String local = name.substring(name.indexOf(':') + 1);
            has = LoaderUtils.hasAttribute(store, nodeId, local);
        }
        return has;
    }

    @Override
    public boolean hasAttributeNS(String namespaceURI, String localName) {
        if (attributeOverrides != null) {
            Map<String, String> ov = attributeOverrides.get(nodeId);
            if (ov != null && ov.containsKey(localName)) {
                return ov.get(localName) != null;
            }
        }
        return LoaderUtils.hasAttribute(store, nodeId, namespaceURI, localName);
    }

    @Override
    public TypeInfo getSchemaTypeInfo() {
        return null;
    }

    @Override
    public void setIdAttribute(String name, boolean isId) throws DOMException {}

    @Override
    public void setIdAttributeNS(String namespaceURI, String localName, boolean isId) throws DOMException {}

    @Override
    public void setIdAttributeNode(Attr idAttr, boolean isId) throws DOMException {}

    @Override
    public String getNodeName() {
        String p = store.getPrefix(nodeId);
        String l = store.getLocalName(nodeId);
        return (p != null && !p.isEmpty()) ? p + ":" + l : (l != null ? l : "");
    }

    @Override
    public String getNodeValue() {
        return null;
    }

    @Override
    public void setNodeValue(String nodeValue) {}

    @Override
    public short getNodeType() {
        return Node.ELEMENT_NODE;
    }

    @Override
    public Node getParentNode() {
        int p = store.getParent(nodeId);
        if (p == NodeStore.NULL_NODE || p < 0) return null;
        if (p == store.getDocumentNode()) {
            return new StylesheetDocument(store, this);
        }
        return new StylesheetElement(store, p, attributeOverrides, excludedElements);
    }

    @Override
    public NodeList getChildNodes() {
        List<Node> children = new ArrayList<>();
        for (int c = store.getFirstChild(nodeId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (excludedElements != null && excludedElements.contains(c)) {
                continue;
            }
            byte kind = store.getNodeKind(c);
            switch (kind) {
                case NodeKind.ELEMENT -> children.add(new StylesheetElement(store, c, attributeOverrides, excludedElements));
                case NodeKind.TEXT -> children.add(store.isCdata(c) ? new StylesheetCDATA(store, c, this) : new StylesheetText(store, c, this));
                case NodeKind.COMMENT -> children.add(new StylesheetComment(store, c, this));
                case NodeKind.PROCESSING_INSTRUCTION -> children.add(new StylesheetPI(store, c, this));
            }
        }
        return new StylesheetNodeList(children);
    }

    @Override
    public Node getFirstChild() {
        for (int c = store.getFirstChild(nodeId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (excludedElements != null && excludedElements.contains(c)) {
                continue;
            }
            byte kind = store.getNodeKind(c);
            return switch (kind) {
                case NodeKind.ELEMENT -> new StylesheetElement(store, c, attributeOverrides, excludedElements);
                case NodeKind.TEXT -> store.isCdata(c) ? new StylesheetCDATA(store, c, this) : new StylesheetText(store, c, this);
                case NodeKind.COMMENT -> new StylesheetComment(store, c, this);
                case NodeKind.PROCESSING_INSTRUCTION -> new StylesheetPI(store, c, this);
                default -> null;
            };
        }
        return null;
    }

    @Override
    public Node getLastChild() {
        Node last = null;
        for (int c = store.getFirstChild(nodeId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (excludedElements != null && excludedElements.contains(c)) {
                continue;
            }
            byte kind = store.getNodeKind(c);
            switch (kind) {
                case NodeKind.ELEMENT -> last = new StylesheetElement(store, c, attributeOverrides, excludedElements);
                case NodeKind.TEXT -> last = store.isCdata(c) ? new StylesheetCDATA(store, c, this) : new StylesheetText(store, c, this);
                case NodeKind.COMMENT -> last = new StylesheetComment(store, c, this);
                case NodeKind.PROCESSING_INSTRUCTION -> last = new StylesheetPI(store, c, this);
            }
        }
        return last;
    }

    @Override
    public Node getPreviousSibling() {
        for (int s = store.getPrevSibling(nodeId); s != NodeStore.NULL_NODE; s = store.getPrevSibling(s)) {
            if (excludedElements != null && excludedElements.contains(s)) {
                continue;
            }
            byte kind = store.getNodeKind(s);
            return switch (kind) {
                case NodeKind.ELEMENT -> new StylesheetElement(store, s, attributeOverrides, excludedElements);
                case NodeKind.TEXT -> store.isCdata(s) ? new StylesheetCDATA(store, s, (StylesheetElement) getParentNode()) : new StylesheetText(store, s, (StylesheetElement) getParentNode());
                case NodeKind.COMMENT -> new StylesheetComment(store, s, (StylesheetElement) getParentNode());
                case NodeKind.PROCESSING_INSTRUCTION -> new StylesheetPI(store, s, (StylesheetElement) getParentNode());
                default -> null;
            };
        }
        return null;
    }

    @Override
    public Node getNextSibling() {
        for (int s = store.getNextSibling(nodeId); s != NodeStore.NULL_NODE; s = store.getNextSibling(s)) {
            if (excludedElements != null && excludedElements.contains(s)) {
                continue;
            }
            byte kind = store.getNodeKind(s);
            return switch (kind) {
                case NodeKind.ELEMENT -> new StylesheetElement(store, s, attributeOverrides, excludedElements);
                case NodeKind.TEXT -> store.isCdata(s) ? new StylesheetCDATA(store, s, (StylesheetElement) getParentNode()) : new StylesheetText(store, s, (StylesheetElement) getParentNode());
                case NodeKind.COMMENT -> new StylesheetComment(store, s, (StylesheetElement) getParentNode());
                case NodeKind.PROCESSING_INSTRUCTION -> new StylesheetPI(store, s, (StylesheetElement) getParentNode());
                default -> null;
            };
        }
        return null;
    }

    @Override
    public NamedNodeMap getAttributes() {
        Map<String, Attr> map = new LinkedHashMap<>();
        Map<String, String> localNamespaces = LoaderUtils.getLocalDeclaredNamespaces(store, nodeId);
        for (var entry : localNamespaces.entrySet()) {
            String p = entry.getKey();
            String u = entry.getValue();
            String qName = p.isEmpty() ? "xmlns" : "xmlns:" + p;
            String local = p.isEmpty() ? "xmlns" : p;
            map.put(qName, new StylesheetAttr(this, "http://www.w3.org/2000/xmlns/", local, qName, u));
        }
        for (int a = store.getFirstAttribute(nodeId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
            String u = store.getUri(a);
            String l = store.getLocalName(a);
            String q = store.getQName(a);
            String val = store.getStringValue(a);
            map.put(q != null ? q : l, new StylesheetAttr(this, u != null ? u : "", l, q != null ? q : l, val));
        }
        if (attributeOverrides != null) {
            Map<String, String> ov = attributeOverrides.get(nodeId);
            if (ov != null) {
                for (var entry : ov.entrySet()) {
                    String k = entry.getKey();
                    String v = entry.getValue();
                    if (v == null) {
                        map.remove(k);
                    } else {
                        map.put(k, new StylesheetAttr(this, "", k, k, v));
                    }
                }
            }
        }
        return new StylesheetNamedNodeMap(new ArrayList<>(map.values()));
    }

    @Override
    public Document getOwnerDocument() {
        return new StylesheetDocument(store, this);
    }

    @Override
    public Node insertBefore(Node newChild, Node refChild) throws DOMException {
        throw new UnsupportedOperationException();
    }

    @Override
    public Node replaceChild(Node newChild, Node oldChild) throws DOMException {
        throw new UnsupportedOperationException();
    }

    @Override
    public Node removeChild(Node oldChild) throws DOMException {
        if (oldChild instanceof StylesheetElement se) {
            excludedElements.add(se.nodeId());
            return oldChild;
        }
        return oldChild;
    }

    @Override
    public Node appendChild(Node newChild) throws DOMException {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean hasChildNodes() {
        return getFirstChild() != null;
    }

    @Override
    public Node cloneNode(boolean deep) {
        return new StylesheetElement(store, nodeId, attributeOverrides, excludedElements);
    }

    @Override
    public void normalize() {}
    @Override
    public boolean isSupported(String feature, String version) {
        return false;
    }

    @Override
    public String getNamespaceURI() {
        return store.getUri(nodeId);
    }

    @Override
    public String getPrefix() {
        return store.getPrefix(nodeId);
    }

    @Override
    public void setPrefix(String prefix) {}
    @Override
    public String getLocalName() {
        return store.getLocalName(nodeId);
    }

    @Override
    public boolean hasAttributes() {
        return store.getFirstAttribute(nodeId) != NodeStore.NULL_NODE ||
                store.getNsDeclCount(nodeId) > 0 ||
                (attributeOverrides != null && attributeOverrides.containsKey(nodeId) && !attributeOverrides.get(nodeId).isEmpty());
    }

    @Override
    public String getBaseURI() {
        return store.getBaseUri(nodeId);
    }

    @Override
    public short compareDocumentPosition(Node other) {
        if (other instanceof StylesheetElement se) {
            return (short) store.compareDocumentOrder(nodeId, se.nodeId);
        }
        return 0;
    }

    @Override
    public String getTextContent() {
        return store.getStringValue(nodeId);
    }

    @Override
    public void setTextContent(String textContent) {}
    @Override
    public boolean isSameNode(Node other) {
        return (other instanceof StylesheetElement se) && se.store == this.store && se.nodeId == this.nodeId;
    }

    @Override
    public String lookupPrefix(String namespaceURI) {
        Map<String, String> ns = store.getInScopeNamespaces(nodeId);
        for (var e : ns.entrySet()) {
            if (Objects.equals(e.getValue(), namespaceURI)) {
                return e.getKey();
            }
        }
        return null;
    }

    @Override
    public boolean isDefaultNamespace(String namespaceURI) {
        String def = lookupNamespaceURI("");
        return Objects.equals(def, namespaceURI);
    }

    @Override
    public String lookupNamespaceURI(String prefix) {
        Map<String, String> ns = store.getInScopeNamespaces(nodeId);
        return ns.get(prefix != null ? prefix : "");
    }

    @Override
    public boolean isEqualNode(Node arg) {
        return isSameNode(arg);
    }

    @Override
    public Object getFeature(String feature, String version) {
        return null;
    }

    @Override
    public Object setUserData(String key, Object data, UserDataHandler handler) {
        if (userDataMap == null) {
            userDataMap = new HashMap<>();
        }
        return userDataMap.put(key, data);
    }

    @Override
    public Object getUserData(String key) {
        if (SourceLocation.USER_DATA_KEY.equals(key)) {
            return store.getSourceLocation(nodeId);
        }
        return userDataMap != null ? userDataMap.get(key) : null;
    }

    // --- Inner Helper Implementations for DOM Compatibility ---

    public static class StylesheetNodeList implements NodeList {
        private final List<Node> nodes;

        public StylesheetNodeList(List<Node> nodes) {
            this.nodes = Objects.requireNonNull(nodes);
        }

        @Override
        public Node item(int index) {
            return (index >= 0 && index < nodes.size()) ? nodes.get(index) : null;
        }

        @Override
        public int getLength() {
            return nodes.size();
        }
    }

    public static class StylesheetNamedNodeMap implements NamedNodeMap {
        private final List<Attr> attrs;

        public StylesheetNamedNodeMap(List<Attr> attrs) {
            this.attrs = Objects.requireNonNull(attrs);
        }

        @Override
        public Node getNamedItem(String name) {
            for (Attr a : attrs) {
                if (Objects.equals(name, a.getName()) || Objects.equals(name, a.getLocalName())) {
                    return a;
                }
            }
            return null;
        }

        @Override
        public Node setNamedItem(Node arg) {
            return null;
        }

        @Override
        public Node removeNamedItem(String name) {
            return null;
        }

        @Override
        public Node item(int index) {
            return (index >= 0 && index < attrs.size()) ? attrs.get(index) : null;
        }

        @Override
        public int getLength() {
            return attrs.size();
        }

        @Override
        public Node getNamedItemNS(String namespaceURI, String localName) {
            for (Attr a : attrs) {
                if (Objects.equals(namespaceURI, a.getNamespaceURI()) && Objects.equals(localName, a.getLocalName())) {
                    return a;
                }
            }
            return null;
        }

        @Override
        public Node setNamedItemNS(Node arg) {
            return null;
        }

        @Override
        public Node removeNamedItemNS(String namespaceURI, String localName) {
            return null;
        }
    }

    public static class StylesheetAttr implements Attr {
        private final StylesheetElement owner;
        private final String namespaceUri;
        private final String localName;
        private final String qualifiedName;
        private String value;

        public StylesheetAttr(StylesheetElement owner, String name, String value) {
            this(owner, "", name, name, value);
        }

        public StylesheetAttr(StylesheetElement owner, String namespaceUri, String localName, String qualifiedName, String value) {
            this.owner = owner;
            this.namespaceUri = namespaceUri;
            this.localName = localName;
            this.qualifiedName = qualifiedName;
            this.value = value;
        }

        @Override public String getName() { return qualifiedName != null ? qualifiedName : localName; }
        @Override public boolean getSpecified() { return true; }
        @Override public String getValue() { return value != null ? value : ""; }
        @Override
        public void setValue(String value) {
            this.value = value;
            if (owner != null) {
                owner.setAttribute(getName(), value);
            }
        }
        @Override public Element getOwnerElement() { return owner; }
        @Override public TypeInfo getSchemaTypeInfo() { return null; }
        @Override public boolean isId() { return false; }
        @Override public String getNodeName() { return getName(); }
        @Override public String getNodeValue() { return getValue(); }
        @Override public void setNodeValue(String nodeValue) { setValue(nodeValue); }
        @Override public short getNodeType() { return Node.ATTRIBUTE_NODE; }
        @Override public Node getParentNode() { return null; }
        @Override public NodeList getChildNodes() { return new StylesheetNodeList(Collections.emptyList()); }
        @Override public Node getFirstChild() { return null; }
        @Override public Node getLastChild() { return null; }
        @Override public Node getPreviousSibling() { return null; }
        @Override public Node getNextSibling() { return null; }
        @Override public NamedNodeMap getAttributes() { return null; }
        @Override public Document getOwnerDocument() { return owner != null ? owner.getOwnerDocument() : null; }
        @Override public Node insertBefore(Node newChild, Node refChild) { throw new UnsupportedOperationException(); }
        @Override public Node replaceChild(Node newChild, Node oldChild) { throw new UnsupportedOperationException(); }
        @Override public Node removeChild(Node oldChild) { throw new UnsupportedOperationException(); }
        @Override public Node appendChild(Node newChild) { throw new UnsupportedOperationException(); }
        @Override public boolean hasChildNodes() { return false; }
        @Override public Node cloneNode(boolean deep) { return new StylesheetAttr(owner, namespaceUri, localName, qualifiedName, value); }
        @Override public void normalize() {}
        @Override public boolean isSupported(String feature, String version) { return false; }
        @Override public String getNamespaceURI() { return namespaceUri; }
        @Override public String getPrefix() {
            String q = getName();
            int idx = q.indexOf(':');
            return idx > 0 ? q.substring(0, idx) : null;
        }
        @Override public void setPrefix(String prefix) {}
        @Override public String getLocalName() { return localName; }
        @Override public boolean hasAttributes() { return false; }
        @Override public String getBaseURI() { return owner != null ? owner.getBaseURI() : null; }
        @Override public short compareDocumentPosition(Node other) { return 0; }
        @Override public String getTextContent() { return getValue(); }
        @Override public void setTextContent(String textContent) { setValue(textContent); }
        @Override public boolean isSameNode(Node other) { return this == other; }
        @Override public String lookupPrefix(String namespaceURI) { return owner != null ? owner.lookupPrefix(namespaceURI) : null; }
        @Override public boolean isDefaultNamespace(String namespaceURI) { return owner != null && owner.isDefaultNamespace(namespaceURI); }
        @Override public String lookupNamespaceURI(String prefix) { return owner != null ? owner.lookupNamespaceURI(prefix) : null; }
        @Override public boolean isEqualNode(Node arg) { return isSameNode(arg); }
        @Override public Object getFeature(String feature, String version) { return null; }
        @Override public Object setUserData(String key, Object data, UserDataHandler handler) { return null; }
        @Override public Object getUserData(String key) { return null; }
    }

    public static class StylesheetCDATA extends StylesheetText implements CDATASection {
        public StylesheetCDATA(FlatNodeStore store, int nodeId, StylesheetElement parent) {
            super(store, nodeId, parent);
        }
        @Override public short getNodeType() { return Node.CDATA_SECTION_NODE; }
        @Override public String getNodeName() { return "#cdata-section"; }
    }

    public static class StylesheetText implements Text {
        private final FlatNodeStore store;
        private final int nodeId;
        private final StylesheetElement parent;

        public StylesheetText(FlatNodeStore store, int nodeId, StylesheetElement parent) {
            this.store = store;
            this.nodeId = nodeId;
            this.parent = parent;
        }

        @Override public Text splitText(int offset) { throw new UnsupportedOperationException(); }
        @Override public boolean isElementContentWhitespace() { return false; }
        @Override public String getWholeText() { return getData(); }
        @Override public Text replaceWholeText(String content) { throw new UnsupportedOperationException(); }
        @Override public String getData() { return store.getStringValue(nodeId); }
        @Override public void setData(String data) {}
        @Override public int getLength() { return getData().length(); }
        @Override public String substringData(int offset, int count) { return getData().substring(offset, offset + count); }
        @Override public void appendData(String arg) {}
        @Override public void insertData(int offset, String arg) {}
        @Override public void deleteData(int offset, int count) {}
        @Override public void replaceData(int offset, int count, String arg) {}
        @Override public String getNodeName() { return "#text"; }
        @Override public String getNodeValue() { return getData(); }
        @Override public void setNodeValue(String nodeValue) {}
        @Override public short getNodeType() { return Node.TEXT_NODE; }
        @Override public Node getParentNode() { return parent; }
        @Override public NodeList getChildNodes() { return new StylesheetNodeList(Collections.emptyList()); }
        @Override public Node getFirstChild() { return null; }
        @Override public Node getLastChild() { return null; }
        @Override public Node getPreviousSibling() { return null; }
        @Override public Node getNextSibling() { return null; }
        @Override public NamedNodeMap getAttributes() { return null; }
        @Override public Document getOwnerDocument() { return parent != null ? parent.getOwnerDocument() : null; }
        @Override public Node insertBefore(Node newChild, Node refChild) { throw new UnsupportedOperationException(); }
        @Override public Node replaceChild(Node newChild, Node oldChild) { throw new UnsupportedOperationException(); }
        @Override public Node removeChild(Node oldChild) { throw new UnsupportedOperationException(); }
        @Override public Node appendChild(Node newChild) { throw new UnsupportedOperationException(); }
        @Override public boolean hasChildNodes() { return false; }
        @Override public Node cloneNode(boolean deep) { return new StylesheetText(store, nodeId, parent); }
        @Override public void normalize() {}
        @Override public boolean isSupported(String feature, String version) { return false; }
        @Override public String getNamespaceURI() { return null; }
        @Override public String getPrefix() { return null; }
        @Override public void setPrefix(String prefix) {}
        @Override public String getLocalName() { return null; }
        @Override public boolean hasAttributes() { return false; }
        @Override public String getBaseURI() { return store.getBaseUri(nodeId); }
        @Override public short compareDocumentPosition(Node other) { return 0; }
        @Override public String getTextContent() { return getData(); }
        @Override public void setTextContent(String textContent) {}
        @Override public boolean isSameNode(Node other) { return this == other; }
        @Override public String lookupPrefix(String namespaceURI) { return null; }
        @Override public boolean isDefaultNamespace(String namespaceURI) { return false; }
        @Override public String lookupNamespaceURI(String prefix) { return null; }
        @Override public boolean isEqualNode(Node arg) { return isSameNode(arg); }
        @Override public Object getFeature(String feature, String version) { return null; }
        @Override public Object setUserData(String key, Object data, UserDataHandler handler) { return null; }
        @Override public Object getUserData(String key) {
            if (SourceLocation.USER_DATA_KEY.equals(key)) return store.getSourceLocation(nodeId);
            return null;
        }
    }

    public static class StylesheetComment implements Comment {
        private final FlatNodeStore store;
        private final int nodeId;
        private final StylesheetElement parent;

        public StylesheetComment(FlatNodeStore store, int nodeId, StylesheetElement parent) {
            this.store = store;
            this.nodeId = nodeId;
            this.parent = parent;
        }

        @Override public String getData() { return store.getStringValue(nodeId); }
        @Override public void setData(String data) {}
        @Override public int getLength() { return getData().length(); }
        @Override public String substringData(int offset, int count) { return getData().substring(offset, offset + count); }
        @Override public void appendData(String arg) {}
        @Override public void insertData(int offset, String arg) {}
        @Override public void deleteData(int offset, int count) {}
        @Override public void replaceData(int offset, int count, String arg) {}
        @Override public String getNodeName() { return "#comment"; }
        @Override public String getNodeValue() { return getData(); }
        @Override public void setNodeValue(String nodeValue) {}
        @Override public short getNodeType() { return Node.COMMENT_NODE; }
        @Override public Node getParentNode() { return parent; }
        @Override public NodeList getChildNodes() { return new StylesheetNodeList(Collections.emptyList()); }
        @Override public Node getFirstChild() { return null; }
        @Override public Node getLastChild() { return null; }
        @Override public Node getPreviousSibling() { return null; }
        @Override public Node getNextSibling() { return null; }
        @Override public NamedNodeMap getAttributes() { return null; }
        @Override public Document getOwnerDocument() { return parent != null ? parent.getOwnerDocument() : null; }
        @Override public Node insertBefore(Node newChild, Node refChild) { throw new UnsupportedOperationException(); }
        @Override public Node replaceChild(Node newChild, Node oldChild) { throw new UnsupportedOperationException(); }
        @Override public Node removeChild(Node oldChild) { throw new UnsupportedOperationException(); }
        @Override public Node appendChild(Node newChild) { throw new UnsupportedOperationException(); }
        @Override public boolean hasChildNodes() { return false; }
        @Override public Node cloneNode(boolean deep) { return new StylesheetComment(store, nodeId, parent); }
        @Override public void normalize() {}
        @Override public boolean isSupported(String feature, String version) { return false; }
        @Override public String getNamespaceURI() { return null; }
        @Override public String getPrefix() { return null; }
        @Override public void setPrefix(String prefix) {}
        @Override public String getLocalName() { return null; }
        @Override public boolean hasAttributes() { return false; }
        @Override public String getBaseURI() { return store.getBaseUri(nodeId); }
        @Override public short compareDocumentPosition(Node other) { return 0; }
        @Override public String getTextContent() { return getData(); }
        @Override public void setTextContent(String textContent) {}
        @Override public boolean isSameNode(Node other) { return this == other; }
        @Override public String lookupPrefix(String namespaceURI) { return null; }
        @Override public boolean isDefaultNamespace(String namespaceURI) { return false; }
        @Override public String lookupNamespaceURI(String prefix) { return null; }
        @Override public boolean isEqualNode(Node arg) { return isSameNode(arg); }
        @Override public Object getFeature(String feature, String version) { return null; }
        @Override public Object setUserData(String key, Object data, UserDataHandler handler) { return null; }
        @Override public Object getUserData(String key) { return null; }
    }

    public static class StylesheetPI implements ProcessingInstruction {
        private final FlatNodeStore store;
        private final int nodeId;
        private final StylesheetElement parent;

        public StylesheetPI(FlatNodeStore store, int nodeId, StylesheetElement parent) {
            this.store = store;
            this.nodeId = nodeId;
            this.parent = parent;
        }

        @Override public String getTarget() { return store.getLocalName(nodeId); }
        @Override public String getData() { return store.getStringValue(nodeId); }
        @Override public void setData(String data) {}
        @Override public String getNodeName() { return getTarget(); }
        @Override public String getNodeValue() { return getData(); }
        @Override public void setNodeValue(String nodeValue) {}
        @Override public short getNodeType() { return Node.PROCESSING_INSTRUCTION_NODE; }
        @Override public Node getParentNode() { return parent; }
        @Override public NodeList getChildNodes() { return new StylesheetNodeList(Collections.emptyList()); }
        @Override public Node getFirstChild() { return null; }
        @Override public Node getLastChild() { return null; }
        @Override public Node getPreviousSibling() { return null; }
        @Override public Node getNextSibling() { return null; }
        @Override public NamedNodeMap getAttributes() { return null; }
        @Override public Document getOwnerDocument() { return parent != null ? parent.getOwnerDocument() : null; }
        @Override public Node insertBefore(Node newChild, Node refChild) { throw new UnsupportedOperationException(); }
        @Override public Node replaceChild(Node newChild, Node oldChild) { throw new UnsupportedOperationException(); }
        @Override public Node removeChild(Node oldChild) { throw new UnsupportedOperationException(); }
        @Override public Node appendChild(Node newChild) { throw new UnsupportedOperationException(); }
        @Override public boolean hasChildNodes() { return false; }
        @Override public Node cloneNode(boolean deep) { return new StylesheetPI(store, nodeId, parent); }
        @Override public void normalize() {}
        @Override public boolean isSupported(String feature, String version) { return false; }
        @Override public String getNamespaceURI() { return null; }
        @Override public String getPrefix() { return null; }
        @Override public void setPrefix(String prefix) {}
        @Override public String getLocalName() { return null; }
        @Override public boolean hasAttributes() { return false; }
        @Override public String getBaseURI() { return store.getBaseUri(nodeId); }
        @Override public short compareDocumentPosition(Node other) { return 0; }
        @Override public String getTextContent() { return getData(); }
        @Override public void setTextContent(String textContent) {}
        @Override public boolean isSameNode(Node other) { return this == other; }
        @Override public String lookupPrefix(String namespaceURI) { return null; }
        @Override public boolean isDefaultNamespace(String namespaceURI) { return false; }
        @Override public String lookupNamespaceURI(String prefix) { return null; }
        @Override public boolean isEqualNode(Node arg) { return isSameNode(arg); }
        @Override public Object getFeature(String feature, String version) { return null; }
        @Override public Object setUserData(String key, Object data, UserDataHandler handler) { return null; }
        @Override public Object getUserData(String key) { return null; }
    }

    public static class StylesheetDocument implements Document {
        private final FlatNodeStore store;
        private final StylesheetElement rootElement;

        public StylesheetDocument(FlatNodeStore store) {
            this(store, null);
        }

        public StylesheetDocument(FlatNodeStore store, StylesheetElement rootElement) {
            this.store = Objects.requireNonNull(store);
            this.rootElement = rootElement;
        }

        @Override public DocumentType getDoctype() { return null; }
        @Override public DOMImplementation getImplementation() { return null; }
        @Override
        public Element getDocumentElement() {
            if (rootElement != null) return rootElement;
            int root = store.getDocumentElement();
            return root != NodeStore.NULL_NODE ? new StylesheetElement(store, root) : null;
        }
        @Override public Element createElement(String tagName) { throw new UnsupportedOperationException(); }
        @Override public DocumentFragment createDocumentFragment() { throw new UnsupportedOperationException(); }
        @Override public Text createTextNode(String data) { throw new UnsupportedOperationException(); }
        @Override public Comment createComment(String data) { throw new UnsupportedOperationException(); }
        @Override public CDATASection createCDATASection(String data) { throw new UnsupportedOperationException(); }
        @Override public ProcessingInstruction createProcessingInstruction(String target, String data) { throw new UnsupportedOperationException(); }
        @Override public Attr createAttribute(String name) { throw new UnsupportedOperationException(); }
        @Override public EntityReference createEntityReference(String name) { throw new UnsupportedOperationException(); }
        @Override public NodeList getElementsByTagName(String tagname) { return getDocumentElement().getElementsByTagName(tagname); }
        @Override public Node importNode(Node importedNode, boolean deep) { throw new UnsupportedOperationException(); }
        @Override public Element createElementNS(String namespaceURI, String qualifiedName) { throw new UnsupportedOperationException(); }
        @Override public Attr createAttributeNS(String namespaceURI, String qualifiedName) { throw new UnsupportedOperationException(); }
        @Override public NodeList getElementsByTagNameNS(String namespaceURI, String localName) { return getDocumentElement().getElementsByTagNameNS(namespaceURI, localName); }
        @Override public Element getElementById(String elementId) { return null; }
        @Override public String getInputEncoding() { return "UTF-8"; }
        @Override public String getXmlEncoding() { return "UTF-8"; }
        @Override public boolean getXmlStandalone() { return false; }
        @Override public void setXmlStandalone(boolean xmlStandalone) {}
        @Override public String getXmlVersion() { return "1.0"; }
        @Override public void setXmlVersion(String xmlVersion) {}
        @Override public boolean getStrictErrorChecking() { return false; }
        @Override public void setStrictErrorChecking(boolean strictErrorChecking) {}
        @Override public String getDocumentURI() { return store.getDocumentUri(); }
        @Override public void setDocumentURI(String documentURI) {}
        @Override public Node adoptNode(Node source) { throw new UnsupportedOperationException(); }
        @Override public DOMConfiguration getDomConfig() { return null; }
        @Override public void normalizeDocument() {}
        @Override public Node renameNode(Node n, String namespaceURI, String qualifiedName) { throw new UnsupportedOperationException(); }
        @Override public String getNodeName() { return "#document"; }
        @Override public String getNodeValue() { return null; }
        @Override public void setNodeValue(String nodeValue) {}
        @Override public short getNodeType() { return Node.DOCUMENT_NODE; }
        @Override public Node getParentNode() { return null; }
        @Override public NodeList getChildNodes() {
            Element root = getDocumentElement();
            return new StylesheetNodeList(root != null ? List.of(root) : List.of());
        }
        @Override public Node getFirstChild() { return getDocumentElement(); }
        @Override public Node getLastChild() { return getDocumentElement(); }
        @Override public Node getPreviousSibling() { return null; }
        @Override public Node getNextSibling() { return null; }
        @Override public NamedNodeMap getAttributes() { return null; }
        @Override public Document getOwnerDocument() { return null; }
        @Override public Node insertBefore(Node newChild, Node refChild) { throw new UnsupportedOperationException(); }
        @Override public Node replaceChild(Node newChild, Node oldChild) { throw new UnsupportedOperationException(); }
        @Override public Node removeChild(Node oldChild) { throw new UnsupportedOperationException(); }
        @Override public Node appendChild(Node newChild) { throw new UnsupportedOperationException(); }
        @Override public boolean hasChildNodes() { return getDocumentElement() != null; }
        @Override public Node cloneNode(boolean deep) { return new StylesheetDocument(store, rootElement); }
        @Override public void normalize() {}
        @Override public boolean isSupported(String feature, String version) { return false; }
        @Override public String getNamespaceURI() { return null; }
        @Override public String getPrefix() { return null; }
        @Override public void setPrefix(String prefix) {}
        @Override public String getLocalName() { return null; }
        @Override public boolean hasAttributes() { return false; }
        @Override public String getBaseURI() { return store.getBaseUri(store.getDocumentNode()); }
        @Override public short compareDocumentPosition(Node other) { return 0; }
        @Override public String getTextContent() { return null; }
        @Override public void setTextContent(String textContent) {}
        @Override public boolean isSameNode(Node other) { return this == other; }
        @Override public String lookupPrefix(String namespaceURI) { return null; }
        @Override public boolean isDefaultNamespace(String namespaceURI) { return false; }
        @Override public String lookupNamespaceURI(String prefix) { return null; }
        @Override public boolean isEqualNode(Node arg) { return isSameNode(arg); }
        @Override public Object getFeature(String feature, String version) { return null; }
        @Override public Object setUserData(String key, Object data, UserDataHandler handler) { return null; }
        @Override public Object getUserData(String key) { return null; }
    }
}
