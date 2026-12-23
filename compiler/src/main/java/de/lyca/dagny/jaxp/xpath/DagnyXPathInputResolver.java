// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp.xpath;

import de.lyca.dagny.jaxp.StaxSourceLoader;
import de.lyca.dagny.runtime.loader.SafeHttpLoader;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

import javax.xml.transform.Source;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stax.StAXSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.xpath.XPathExpressionException;
import java.io.InputStream;
import java.io.Reader;
import java.net.URI;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

/**
 * Resolves JAXP and native Dagny XPath evaluation inputs into a {@link ResolvedInput}
 * (supporting zero-copy {@link NodeStore}/{@link NodeItem}/{@link Item}/{@link Sequence},
 * W3C DOM nodes, SAX {@link InputSource}, JAXP {@link Source}, {@link Reader}, and {@link InputStream}).
 */
public final class DagnyXPathInputResolver {

    public record ResolvedInput(NodeStore store, int contextNode, Item syntheticContextItem, Map<Integer, Node> domNodes) {
        public static final ResolvedInput ABSENT = new ResolvedInput(null, NodeStore.NULL_NODE, null, Map.of());
    }

    private DagnyXPathInputResolver() {}

    public static ResolvedInput resolveObject(Object item, NamePool namePool) throws XPathExpressionException {
        return resolveObject(item, namePool, XmlSecurityPolicy.DEFAULT);
    }

    public static ResolvedInput resolveObject(Object item, NamePool namePool, XmlSecurityPolicy securityPolicy) throws XPathExpressionException {
        XmlSecurityPolicy policy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
        if (item == null) {
            return ResolvedInput.ABSENT;
        }
        if (item instanceof NodeItem ni) {
            return new ResolvedInput(ni.nodeStore(), ni.nodeId(), null, Map.of());
        }
        if (item instanceof NodeStore store) {
            int doc = store.getDocumentNode();
            if (doc < 0 && store.nodeCount() > 0) {
                doc = 0;
            }
            return new ResolvedInput(store, doc, null, Map.of());
        }
        if (item instanceof Item it) {
            return new ResolvedInput(null, NodeStore.NULL_NODE, it, Map.of());
        }
        if (item instanceof Sequence seq) {
            if (seq.isEmpty()) {
                return ResolvedInput.ABSENT;
            }
            if (seq.size() > 1) {
                throw new XPathExpressionException("XPTY0004: Context item must be a single item, got sequence of size " + seq.size());
            }
            Item head = seq.head();
            if (head instanceof NodeItem ni) {
                return new ResolvedInput(ni.nodeStore(), ni.nodeId(), null, Map.of());
            }
            return new ResolvedInput(null, NodeStore.NULL_NODE, head, Map.of());
        }
        if (item instanceof Node domNode) {
            DagnyDomBridge.DomLoadedStore loaded = DagnyDomBridge.fromDomNode(domNode, namePool);
            return new ResolvedInput(loaded.store(), loaded.contextNodeId(), null, loaded.nodeIdToDom());
        }
        if (item instanceof InputSource is) {
            return resolveInputSource(is, namePool, policy);
        }
        if (item instanceof Source src) {
            return resolveSource(src, namePool, policy);
        }
        if (item instanceof Reader reader) {
            return loadFromReader(reader, null, namePool, policy);
        }
        if (item instanceof InputStream in) {
            return loadFromInputStream(in, null, namePool, policy);
        }
        throw new XPathExpressionException("Unsupported XPath context item type: " + item.getClass().getName());
    }

    public static ResolvedInput resolveInputSource(InputSource source, NamePool namePool) throws XPathExpressionException {
        return resolveInputSource(source, namePool, XmlSecurityPolicy.DEFAULT);
    }

    public static ResolvedInput resolveInputSource(InputSource source, NamePool namePool, XmlSecurityPolicy securityPolicy) throws XPathExpressionException {
        if (source == null) {
            throw new NullPointerException("source must not be null");
        }
        XmlSecurityPolicy policy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
        try {
            XmlTreeLoader loader = new XmlTreeLoader(namePool, policy);
            String sysId = source.getSystemId();
            FlatNodeStore store;
            if (source.getCharacterStream() != null) {
                store = loader.load(source.getCharacterStream(), null, sysId);
            } else if (source.getByteStream() != null) {
                store = loader.load(source.getByteStream(), null, sysId);
            } else if (sysId != null && !sysId.isEmpty()) {
                store = loadSystemId(loader, sysId);
            } else {
                throw new XPathExpressionException("InputSource has no Reader, InputStream, or systemId");
            }
            return new ResolvedInput(store, store.getDocumentNode(), null, Map.of());
        } catch (XPathExpressionException e) {
            throw e;
        } catch (Exception e) {
            throw new XPathExpressionException(e);
        }
    }

    public static ResolvedInput resolveSource(Source source, NamePool namePool) throws XPathExpressionException {
        return resolveSource(source, namePool, XmlSecurityPolicy.DEFAULT);
    }

    public static ResolvedInput resolveSource(Source source, NamePool namePool, XmlSecurityPolicy securityPolicy) throws XPathExpressionException {
        XmlSecurityPolicy policy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
        if (source == null) {
            return ResolvedInput.ABSENT;
        }
        if (source instanceof DOMSource domSource) {
            DagnyDomBridge.DomLoadedStore loaded = DagnyDomBridge.fromDomNode(domSource.getNode(), namePool);
            return new ResolvedInput(loaded.store(), loaded.contextNodeId(), null, loaded.nodeIdToDom());
        }
        if (source instanceof SAXSource saxSource && saxSource.getInputSource() != null) {
            return resolveInputSource(saxSource.getInputSource(), namePool, policy);
        }
        if (source instanceof StAXSource staxSource) {
            try {
                FlatNodeStore store = StaxSourceLoader.loadFlatNodeStore(
                        staxSource, namePool, null, policy, staxSource.getSystemId());
                return new ResolvedInput(store, store.getDocumentNode(), null, Map.of());
            } catch (Exception e) {
                throw new XPathExpressionException(e);
            }
        }
        if (source instanceof StreamSource ss) {
            try {
                XmlTreeLoader loader = new XmlTreeLoader(namePool, policy);
                String sysId = ss.getSystemId();
                FlatNodeStore store;
                if (ss.getReader() != null) {
                    store = loader.load(ss.getReader(), null, sysId);
                } else if (ss.getInputStream() != null) {
                    store = loader.load(ss.getInputStream(), null, sysId);
                } else if (sysId != null && !sysId.isEmpty()) {
                    store = loadSystemId(loader, sysId);
                } else {
                    throw new XPathExpressionException("StreamSource has no Reader, InputStream, or systemId");
                }
                return new ResolvedInput(store, store.getDocumentNode(), null, Map.of());
            } catch (XPathExpressionException e) {
                throw e;
            } catch (Exception e) {
                throw new XPathExpressionException(e);
            }
        }
        throw new XPathExpressionException("Unsupported javax.xml.transform.Source type: " + source.getClass().getName());
    }

    private static ResolvedInput loadFromReader(Reader reader, String sysId, NamePool namePool, XmlSecurityPolicy policy) throws XPathExpressionException {
        try {
            FlatNodeStore store = new XmlTreeLoader(namePool, policy).load(reader, null, sysId);
            return new ResolvedInput(store, store.getDocumentNode(), null, Map.of());
        } catch (Exception e) {
            throw new XPathExpressionException(e);
        }
    }

    private static ResolvedInput loadFromInputStream(InputStream in, String sysId, NamePool namePool, XmlSecurityPolicy policy) throws XPathExpressionException {
        try {
            FlatNodeStore store = new XmlTreeLoader(namePool, policy).load(in, null, sysId);
            return new ResolvedInput(store, store.getDocumentNode(), null, Map.of());
        } catch (Exception e) {
            throw new XPathExpressionException(e);
        }
    }

    private static FlatNodeStore loadSystemId(XmlTreeLoader loader, String sysId) throws Exception {
        XmlSecurityPolicy policy = loader.getSecurityPolicy();
        URI uri = null;
        String scheme = null;
        try {
            uri = URI.create(sysId);
            scheme = uri.getScheme();
        } catch (IllegalArgumentException ignored) {
        }
        String effectiveScheme = (scheme == null || scheme.isEmpty()) ? "file" : scheme;
        if (!policy.allowsExternalResource(effectiveScheme)) {
            throw new XPathExpressionException(
                    "External resource access with protocol '" + effectiveScheme + "' is disallowed by security policy: " + sysId);
        }
        if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
            try (InputStream in = SafeHttpLoader.openStream(uri, policy)) {
                return loader.load(in, null, sysId);
            }
        }
        if ("file".equalsIgnoreCase(scheme) || scheme == null) {
            Path path = "file".equalsIgnoreCase(scheme) ? Path.of(uri) : Path.of(sysId);
            return loader.load(path, null, sysId);
        }
        throw new XPathExpressionException("Unsupported URI scheme for XPath input: " + scheme);
    }
}
