// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StaxStreamCursor;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Resolves fragment identifiers ({@code #id}) in {@code xsl:source-document} URIs
 * for both full-tree and streaming modes.
 */
public final class SourceDocumentFragmentHelper {

    private static final String XML_NS = "http://www.w3.org/XML/1998/namespace";

    private SourceDocumentFragmentHelper() {}

    /**
     * Validates any fragment identifier and returns the URI without the {@code #fragment} suffix.
     */
    public static String stripFragment(String href) {
        if (href == null) return null;
        int hash = href.indexOf('#');
        if (hash < 0) return href;
        validateFragment(href, href.substring(hash + 1));
        return href.substring(0, hash);
    }

    /**
     * Extracts and validates the fragment identifier from {@code href}, or returns {@code null} if absent.
     */
    public static String extractFragment(String href) {
        if (href == null) return null;
        int hash = href.indexOf('#');
        if (hash < 0) return null;
        String fragment = href.substring(hash + 1);
        validateFragment(href, fragment);
        return fragment;
    }

    private static void validateFragment(String href, String fragment) {
        if (fragment.isEmpty() || !TypeValidator.isValidNCName(fragment)) {
            throw new XsltDynamicError("FODC0005", "Invalid fragment identifier in URI: " + href);
        }
    }

    /**
     * Loads a non-streamed source document after stripping any valid fragment identifier.
     */
    public static NodeStore loadSourceDocumentResolved(Controller ctrl, NodeStore currentStore, String href, String baseUri) {
        return DocumentRuntime.loadSourceDocumentResolved(ctrl, currentStore, stripFragment(href), baseUri);
    }

    /**
     * Registers the {@code use-accumulators} applicability set on a non-streamed loaded document store.
     */
    public static void applyUseAccumulators(Controller ctrl, NodeStore store, String useAccumulators) {
        if (ctrl == null || store == null) return;
        String ua = useAccumulators != null ? useAccumulators.trim() : "";
        if ("#all".equals(ua)) {
            java.util.Set<String> all = new java.util.HashSet<>();
            for (AccumulatorDefinition ad : ctrl.currentAccumulators()) {
                all.add(ad.name());
                all.add(ad.qnameKey());
            }
            ctrl.setApplicableAccumulators(store, all);
        } else if (ua.isEmpty() || "#none".equals(ua)) {
            ctrl.setApplicableAccumulators(store, java.util.Set.of());
        } else {
            ctrl.setApplicableAccumulators(store, new java.util.HashSet<>(java.util.Arrays.asList(ua.split("\\s+"))));
        }
    }

    /**
     * Resolves the starting node within {@code store}: either the element identified by the
     * shorthand pointer {@code #fragment} (via {@code xml:id} or DTD {@code ID} attribute),
     * or the document node when no fragment is present.
     */
    public static int resolveStartNode(NodeStore store, String href) {
        if (store == null) return NodeStore.NULL_NODE;
        String fragment = extractFragment(href);
        int docNode = store.getDocumentNode();
        if (fragment == null) {
            return docNode;
        }
        int found = findElementById(store, docNode >= 0 ? docNode : 0, fragment, store.getDtdMetadata());
        if (found == NodeStore.NULL_NODE) {
            throw new XsltDynamicError("FODC0002", "Fragment identifier #" + fragment + " not found in document: " + href);
        }
        return found;
    }

    private static int findElementById(NodeStore store, int nodeId, String id, DtdMetadata dtd) {
        if (nodeId < 0) return NodeStore.NULL_NODE;
        byte kind = store.getNodeKind(nodeId);
        if (kind == NodeKind.ELEMENT) {
            for (int attr = store.getFirstAttribute(nodeId); attr != NodeStore.NULL_NODE; attr = store.getNextAttribute(attr)) {
                int code = store.getNameCode(attr);
                String local = code >= 0 ? store.getNamePool().getLocalName(code) : null;
                String uri = code >= 0 ? store.getNamePool().getUri(code) : null;
                boolean isId = ("id".equals(local) && XML_NS.equals(uri))
                        || (dtd != null && dtd.isIdAttribute(attr));
                if (isId) {
                    CharSequence raw = store.getRawValue(attr);
                    if (raw != null && id.equals(raw.toString().trim())) {
                        return nodeId;
                    }
                }
            }
        }
        if (kind == NodeKind.DOCUMENT || kind == NodeKind.ELEMENT) {
            for (int child = store.getFirstChild(nodeId); child != NodeStore.NULL_NODE; child = store.getNextSibling(child)) {
                int match = findElementById(store, child, id, dtd);
                if (match != NodeStore.NULL_NODE) {
                    return match;
                }
            }
        }
        return NodeStore.NULL_NODE;
    }

    /**
     * Advances a {@link StaxStreamCursor} forward until positioned at the {@code START_ELEMENT}
     * matching {@code #fragment}.
     */
    public static void advanceToFragment(StaxStreamCursor cursor, String fragment) throws XMLStreamException {
        if (cursor == null || fragment == null) return;
        XMLStreamReader reader = cursor.getReader();
        if (reader.getEventType() == XMLStreamConstants.START_ELEMENT && matchesStartElementId(reader, fragment)) {
            return;
        }
        while (cursor.hasNext()) {
            int ev = cursor.next();
            if (ev == XMLStreamConstants.START_ELEMENT && matchesStartElementId(cursor.getReader(), fragment)) {
                return;
            }
        }
        throw new XsltDynamicError("FODC0002", "Fragment identifier #" + fragment + " not found in streamed document");
    }

    private static boolean matchesStartElementId(XMLStreamReader reader, String id) {
        String xmlId = reader.getAttributeValue(XML_NS, "id");
        if (xmlId != null && id.equals(xmlId.trim())) {
            return true;
        }
        int attrCount = reader.getAttributeCount();
        for (int i = 0; i < attrCount; i++) {
            if ("ID".equals(reader.getAttributeType(i))) {
                String val = reader.getAttributeValue(i);
                if (val != null && id.equals(val.trim())) {
                    return true;
                }
            }
        }
        return false;
    }
}
