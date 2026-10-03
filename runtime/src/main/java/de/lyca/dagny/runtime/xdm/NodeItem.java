package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.Objects;

/**
 * An XDM Item representing a node in a {@link NodeStore}.
 */
public record NodeItem(NodeStore nodeStore, int nodeId, NodeItem parentItem) implements Item {

    public NodeItem(NodeStore nodeStore, int nodeId) {
        this(nodeStore, nodeId, null);
    }

    public NodeItem {
        Objects.requireNonNull(nodeStore, "nodeStore must not be null");
        if (nodeId < 0) {
            throw new IllegalArgumentException("nodeId must be non-negative: " + nodeId);
        }
    }

    public static NodeItem of(NodeStore nodeStore, int nodeId) {
        return new NodeItem(nodeStore, nodeId, null);
    }

    public static NodeItem of(NodeStore nodeStore, int nodeId, NodeItem parentItem) {
        return new NodeItem(nodeStore, nodeId, parentItem);
    }

    public byte nodeKind() {
        return nodeStore.getNodeKind(nodeId);
    }

    public String localName() {
        return nodeStore.getLocalName(nodeId);
    }

    public String uri() {
        return nodeStore.getUri(nodeId);
    }

    public String prefix() {
        return nodeStore.getPrefix(nodeId);
    }

    public String qName() {
        return nodeStore.getQName(nodeId);
    }

    @Override
    public String stringValue() {
        return nodeStore.getStringValue(nodeId);
    }

    @Override
    public String toString() {
        return "NodeItem[kind=" + nodeKind() + ", id=" + nodeId + ", qName=" + qName() + "]";
    }
}
