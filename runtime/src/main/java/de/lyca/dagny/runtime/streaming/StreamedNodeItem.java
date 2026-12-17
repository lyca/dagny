// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.streaming;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.StreamedNode;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Allocation-friendly XDM node representation for streaming StAX events.
 * Directly references the active StAX stream cursor and serves motionless
 * axis steps (attributes, name checking) without buffering full subtrees.
 */
public final class StreamedNodeItem implements StreamedNode {

    private final StreamContext streamContext;
    private final byte nodeKind;
    private final int depth;
    private final String prefix;
    private final String localName;
    private final String uri;
    private String stringValue;
    private List<StaxStreamCursor.AncestorElement.AttributeData> rawAttributes;
    private List<StreamedNodeItem> attributes;

    public StreamedNodeItem(StreamContext streamContext, byte nodeKind, int depth,
                            String prefix, String localName, String uri, String stringValue) {
        this(streamContext, nodeKind, depth, prefix, localName, uri, stringValue, null);
    }

    private StreamedNodeItem(StreamContext streamContext, byte nodeKind, int depth,
                             String prefix, String localName, String uri, String stringValue,
                             List<StaxStreamCursor.AncestorElement.AttributeData> rawAttributes) {
        this.streamContext = streamContext;
        this.nodeKind = nodeKind;
        this.depth = depth;
        this.prefix = prefix != null ? prefix : "";
        this.localName = localName != null ? localName : "";
        this.uri = uri != null ? uri : "";
        this.stringValue = stringValue;
        this.rawAttributes = rawAttributes;
    }

    /**
     * Creates a {@link StreamedNodeItem} capturing the current event from the StAX stream context.
     */
    public static StreamedNodeItem forCurrentEvent(StreamContext context) {
        Objects.requireNonNull(context, "context must not be null");
        StaxStreamCursor cursor = context.cursor();
        if (cursor == null) {
            return new StreamedNodeItem(context, NodeKind.ANY, 0, "", "", "", "");
        }
        XMLStreamReader reader = cursor.getReader();
        int event = reader.getEventType();
        int depth = cursor.depth();

        return switch (event) {
            case XMLStreamConstants.START_ELEMENT -> {
                StaxStreamCursor.AncestorElement cur = cursor.getCurrentAncestorElement();
                if (cur != null && cursor.ancestorDepth() == depth) {
                    yield new StreamedNodeItem(context, NodeKind.ELEMENT, depth,
                            cur.prefix(), cur.localName(), cur.uri(), null, cur.attributes());
                }
                String rawPrefix = reader.getPrefix();
                String rawLocal = reader.getLocalName();
                String rawUri = reader.getNamespaceURI();
                String prefix = rawPrefix == null ? "" : rawPrefix;
                String localName = rawLocal == null ? "" : rawLocal;
                String uri = rawUri == null ? "" : rawUri;
                yield new StreamedNodeItem(context, NodeKind.ELEMENT, depth, prefix, localName, uri, null, null);
            }
            case XMLStreamConstants.START_DOCUMENT ->
                new StreamedNodeItem(context, NodeKind.DOCUMENT, 0, "", "", "", null);
            case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA ->
                new StreamedNodeItem(context, NodeKind.TEXT, depth, "", "", "", reader.getText());
            case XMLStreamConstants.COMMENT ->
                new StreamedNodeItem(context, NodeKind.COMMENT, depth, "", "", "", reader.getText());
            case XMLStreamConstants.PROCESSING_INSTRUCTION ->
                new StreamedNodeItem(context, NodeKind.PROCESSING_INSTRUCTION, depth, "",
                        reader.getPITarget() != null ? reader.getPITarget() : "", "", reader.getPIData());
            default ->
                new StreamedNodeItem(context, NodeKind.ANY, depth, "", "", "", "");
        };
    }

    /**
     * Creates a {@link StreamedNodeItem} representing an attribute on an element.
     */
    public static StreamedNodeItem forAttribute(StreamContext context, int depth,
                                               String prefix, String localName, String uri, String value) {
        return new StreamedNodeItem(context, NodeKind.ATTRIBUTE, depth, prefix, localName, uri, value);
    }

    /**
     * Creates a {@link StreamedNodeItem} representing an ancestor element in the stream spine.
     */
    public static StreamedNodeItem forAncestor(StreamContext context, StaxStreamCursor.AncestorElement a, int depth) {
        if (a == null) {
            return null;
        }
        List<StaxStreamCursor.AncestorElement.AttributeData> attrs = a.attributes();
        return new StreamedNodeItem(context, NodeKind.ELEMENT, depth, a.prefix(), a.localName(), a.uri(), null,
                attrs != null ? attrs : List.of());
    }

    /**
     * Creates a {@link StreamedNodeItem} representing an element at END_ELEMENT,
     * populated with accumulated text content and attributes.
     */
    public static StreamedNodeItem forEndElement(StreamContext context, StaxStreamCursor.AncestorElement a, int depth) {
        if (a == null) {
            return new StreamedNodeItem(context, NodeKind.ELEMENT, depth, "", "", "", "", List.of());
        }
        List<StaxStreamCursor.AncestorElement.AttributeData> attrs = a.attributes();
        return new StreamedNodeItem(context, NodeKind.ELEMENT, depth, a.prefix(), a.localName(), a.uri(), a.textContent(),
                attrs != null ? attrs : List.of());
    }

    @Override
    public byte nodeKind() {
        return nodeKind;
    }

    @Override
    public String localName() {
        return localName;
    }

    @Override
    public String uri() {
        return uri;
    }

    @Override
    public String prefix() {
        return prefix;
    }

    @Override
    public String qName() {
        if (!prefix.isEmpty()) {
            return prefix + ":" + localName;
        }
        return localName;
    }

    public int depth() {
        return depth;
    }

    public StreamContext streamContext() {
        return streamContext;
    }

    /**
     * Materializes the subtree at this streamed node into a grounded NodeItem.
     * Advances the stream cursor past this element.
     */
    public NodeItem materializeSubtree() {
        if (streamContext != null && streamContext.cursor() != null) {
            try {
                if (nodeKind == NodeKind.DOCUMENT) {
                    return streamContext.cursor().materializeDocument();
                }
                if (nodeKind == NodeKind.ELEMENT && streamContext.cursor().getEventType() == XMLStreamConstants.START_ELEMENT && streamContext.cursor().depth() == depth) {
                    return streamContext.cursor().materializeSubtree();
                }
                return de.lyca.dagny.runtime.fn.NodePathFunctions.copyStreamedNode(this);
            } catch (XMLStreamException e) {
                throw new RuntimeException("Failed to materialize subtree for streaming node", e);
            }
        }
        throw new IllegalStateException("No active stream cursor for StreamedNodeItem");
    }

    /**
     * Materializes a grounded snapshot of this streamed node (including ancestor spine)
     * into a FlatNodeStore slice.
     */
    public NodeItem snapshot() {
        if (streamContext != null && streamContext.cursor() != null) {
            try {
                if (nodeKind == NodeKind.DOCUMENT) {
                    return streamContext.cursor().materializeDocument();
                } else if (nodeKind == NodeKind.ELEMENT && streamContext.cursor().getEventType() == XMLStreamConstants.START_ELEMENT && streamContext.cursor().depth() == depth) {
                    return streamContext.cursor().materializeSnapshotSubtree();
                } else {
                    return streamContext.cursor().materializeSnapshotNode(this);
                }
            } catch (XMLStreamException e) {
                throw new RuntimeException("Failed to create snapshot for streaming node", e);
            }
        }
        throw new IllegalStateException("No active stream cursor for StreamedNodeItem");
    }

    /**
     * Returns the string value of this node.
     * For text, comments, processing instructions, and attributes, this is the literal content.
     * For elements, if not already cached, consuming the element text advances the StAX cursor.
     */
    @Override
    public String stringValue() {
        if (stringValue != null) {
            return stringValue;
        }
        if (nodeKind == NodeKind.ELEMENT || nodeKind == NodeKind.DOCUMENT) {
            if (streamContext != null && streamContext.cursor() != null) {
                try {
                    stringValue = streamContext.cursor().readElementText();
                    return stringValue;
                } catch (XMLStreamException e) {
                    throw new RuntimeException("Failed to read text in streaming mode", e);
                }
            }
            return "";
        }
        return "";
    }

    /**
     * Motionless query for all attributes of this element node.
     * Populates attribute representations lazily without buffer allocations when empty.
     */
    public void setAttributes(List<StreamedNodeItem> attributes) {
        this.rawAttributes = null;
        this.attributes = attributes != null ? Collections.unmodifiableList(attributes) : List.of();
    }

    public List<StreamedNodeItem> attributes() {
        if (nodeKind != NodeKind.ELEMENT) {
            return List.of();
        }
        if (attributes != null) {
            return attributes;
        }
        if (rawAttributes != null) {
            int count = rawAttributes.size();
            if (count == 0) {
                attributes = List.of();
            } else {
                StreamedNodeItem[] arr = new StreamedNodeItem[count];
                for (int i = 0; i < count; i++) {
                    StaxStreamCursor.AncestorElement.AttributeData ad = rawAttributes.get(i);
                    arr[i] = new StreamedNodeItem(streamContext, NodeKind.ATTRIBUTE, depth,
                            ad.prefix(), ad.localName(), ad.uri(), ad.value());
                }
                attributes = List.of(arr);
            }
            rawAttributes = null;
            return attributes;
        }
        if (streamContext == null || streamContext.cursor() == null) {
            attributes = List.of();
            return attributes;
        }
        XMLStreamReader reader = streamContext.cursor().getReader();
        if (reader.getEventType() == XMLStreamConstants.START_ELEMENT && streamContext.cursor().depth() == depth) {
            int count = reader.getAttributeCount();
            if (count == 0) {
                attributes = List.of();
            } else {
                StreamedNodeItem[] arr = new StreamedNodeItem[count];
                for (int i = 0; i < count; i++) {
                    String rawPrefix = reader.getAttributePrefix(i);
                    String rawUri = reader.getAttributeNamespace(i);
                    String p = rawPrefix == null ? "" : rawPrefix;
                    String l = reader.getAttributeLocalName(i);
                    String u = rawUri == null ? "" : rawUri;
                    String v = reader.getAttributeValue(i);
                    arr[i] = new StreamedNodeItem(streamContext, NodeKind.ATTRIBUTE, depth, p, l, u, v);
                }
                attributes = List.of(arr);
            }
        } else {
            attributes = List.of();
        }
        return attributes;
    }

    /**
     * Motionless query for a specific attribute value by local name and optional namespace URI.
     * Evaluates directly against raw attributes or StAX reader without allocating attribute items when possible.
     */
    public String getAttributeValue(String targetLocalName, String targetNamespaceUri) {
        if (nodeKind != NodeKind.ELEMENT || targetLocalName == null) {
            return null;
        }
        if (attributes != null) {
            for (int i = 0, n = attributes.size(); i < n; i++) {
                StreamedNodeItem attr = attributes.get(i);
                if (targetLocalName.equals(attr.localName())
                        && (targetNamespaceUri == null || targetNamespaceUri.isEmpty() || targetNamespaceUri.equals(attr.uri()))) {
                    return attr.stringValue();
                }
            }
            return null;
        }
        if (rawAttributes != null) {
            for (int i = 0, n = rawAttributes.size(); i < n; i++) {
                StaxStreamCursor.AncestorElement.AttributeData ad = rawAttributes.get(i);
                if (targetLocalName.equals(ad.localName())
                        && (targetNamespaceUri == null || targetNamespaceUri.isEmpty() || targetNamespaceUri.equals(ad.uri()))) {
                    return ad.value();
                }
            }
            return null;
        }
        if (streamContext != null && streamContext.cursor() != null) {
            XMLStreamReader reader = streamContext.cursor().getReader();
            if (reader.getEventType() == XMLStreamConstants.START_ELEMENT && streamContext.cursor().depth() == depth) {
                return reader.getAttributeValue(targetNamespaceUri != null && !targetNamespaceUri.isEmpty() ? targetNamespaceUri : null, targetLocalName);
            }
        }
        return null;
    }

    /**
     * Motionless query for an attribute value in no namespace.
     */
    public String getAttributeValue(String targetLocalName) {
        return getAttributeValue(targetLocalName, null);
    }

    /**
     * Motionless lookup of a matching attribute item.
     */
    public StreamedNodeItem getAttribute(String targetLocalName, String targetNamespaceUri) {
        if (nodeKind != NodeKind.ELEMENT || targetLocalName == null) {
            return null;
        }
        if (attributes == null && rawAttributes != null) {
            for (int i = 0, n = rawAttributes.size(); i < n; i++) {
                StaxStreamCursor.AncestorElement.AttributeData ad = rawAttributes.get(i);
                if (targetLocalName.equals(ad.localName())
                        && (targetNamespaceUri == null || targetNamespaceUri.isEmpty() || targetNamespaceUri.equals(ad.uri()))) {
                    return new StreamedNodeItem(streamContext, NodeKind.ATTRIBUTE, depth,
                            ad.prefix(), ad.localName(), ad.uri(), ad.value());
                }
            }
            return null;
        }
        List<StreamedNodeItem> attrs = attributes();
        for (int i = 0, n = attrs.size(); i < n; i++) {
            StreamedNodeItem attr = attrs.get(i);
            if (targetLocalName.equals(attr.localName())
                    && (targetNamespaceUri == null || targetNamespaceUri.isEmpty() || targetNamespaceUri.equals(attr.uri()))) {
                return attr;
            }
        }
        return null;
    }

    public StreamedNodeItem getAttribute(String targetLocalName) {
        return getAttribute(targetLocalName, null);
    }

    public int getFingerprint() {
        de.lyca.dagny.runtime.transform.Controller ctrl = de.lyca.dagny.runtime.transform.Controller.current();
        de.lyca.dagny.runtime.nodestore.NamePool pool = ctrl != null ? ctrl.baseNamePool() : de.lyca.dagny.runtime.nodestore.NamePool.getDefault();
        return pool.findFingerprint(uri, localName);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StreamedNodeItem other)) return false;
        return nodeKind == other.nodeKind &&
                depth == other.depth &&
                Objects.equals(prefix, other.prefix) &&
                Objects.equals(localName, other.localName) &&
                Objects.equals(uri, other.uri) &&
                (nodeKind == NodeKind.ATTRIBUTE || nodeKind == NodeKind.TEXT ? Objects.equals(stringValue, other.stringValue) : true);
    }

    @Override
    public int hashCode() {
        return Objects.hash(nodeKind, depth, prefix, localName, uri);
    }

    @Override
    public String toString() {
        return "StreamedNodeItem[kind=" + NodeKind.toString(nodeKind) + ", depth=" + depth + ", qName=" + qName() + "]";
    }
}
