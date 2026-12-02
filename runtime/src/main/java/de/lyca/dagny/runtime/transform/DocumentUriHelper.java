// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.key.KeyRuntime;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

/**
 * Helper for IRI-to-URI escaping, base URI resolution, and XSLT {@code fn:document()} fragment selection.
 */
public final class DocumentUriHelper {

    private static final char[] HEX_DIGITS = "0123456789ABCDEF".toCharArray();

    private DocumentUriHelper() {}

    public static URI resolveDocumentUri(URI baseUri, String uri) {
        if (uri.contains("\\")) {
            throw new XsltDynamicError("FODC0005", "Invalid URI containing backslash: " + uri);
        }
        try {
            URI raw = new URI(uri);
            return baseUri != null ? baseUri.resolve(raw) : raw;
        } catch (Exception firstFailure) {
            String escaped = escapeIri(uri);
            if (!escaped.equals(uri)) {
                try {
                    URI escapedUri = new URI(escaped);
                    return baseUri != null ? baseUri.resolve(escapedUri) : escapedUri;
                } catch (Exception secondFailure) {
                    throw new XsltDynamicError("FODC0005", "Invalid URI: " + uri, secondFailure);
                }
            }
            throw new XsltDynamicError("FODC0005", "Invalid URI: " + uri, firstFailure);
        }
    }

    public static boolean isRelativeUri(String uriStr) {
        if (uriStr == null || uriStr.isEmpty()) {
            return true;
        }
        try {
            return !new URI(uriStr).isAbsolute();
        } catch (Exception e) {
            if (!uriStr.contains("\\")) {
                try {
                    return !new URI(escapeIri(uriStr)).isAbsolute();
                } catch (Exception ignored) {
                    return true;
                }
            }
            return true;
        }
    }

    public static URI stripFragment(URI uri) {
        if (uri == null || uri.getRawFragment() == null) {
            return uri;
        }
        String s = uri.toString();
        int hashIdx = s.indexOf('#');
        if (hashIdx >= 0) {
            return URI.create(s.substring(0, hashIdx));
        }
        return uri;
    }

    public static void appendResolvedDocumentNodes(
            Controller ctrl,
            NodeStore store,
            String uriStr,
            String itemBaseUri,
            List<NodeItem> results,
            Set<String> seenKeys
    ) {
        int hashIdx = uriStr.indexOf('#');
        String docHref = hashIdx >= 0 ? uriStr.substring(0, hashIdx) : uriStr;
        String fragment = hashIdx >= 0 ? uriStr.substring(hashIdx + 1) : null;
        String lookupHref = (hashIdx >= 0 && docHref.isEmpty()) ? uriStr : docHref;

        Sequence docSeq = DocumentRuntime.doc(ctrl, lookupHref, store, itemBaseUri);
        if (docSeq == null || docSeq.isEmpty() || !(docSeq.head() instanceof NodeItem docNode)) {
            return;
        }

        if (fragment == null) {
            addUniqueNode(docNode, results, seenKeys);
            return;
        }
        if (!TypeValidator.isValidNCName(fragment)) {
            throw new XsltDynamicError("XTDE1160", "Invalid fragment identifier in document(): #" + fragment);
        }

        Sequence idMatches = KeyRuntime.lookupId(
                ctrl, docNode.nodeStore(), docNode.nodeId(), StringValue.of(fragment), null);
        if (idMatches == null || idMatches.isEmpty()) {
            return;
        }
        var it = idMatches.iterate();
        while (it.hasNext()) {
            Item match = it.next();
            if (match instanceof NodeItem matchNode) {
                addUniqueNode(matchNode, results, seenKeys);
            }
        }
    }

    private static void addUniqueNode(NodeItem node, List<NodeItem> results, Set<String> seenKeys) {
        String docUri = (node.nodeStore() instanceof FlatNodeStore fns) ? fns.getDocumentUri() : null;
        String docKey = docUri != null ? docUri : ("doc@" + System.identityHashCode(node.nodeStore()));
        String key = docKey + "#" + node.nodeId();
        if (seenKeys.add(key)) {
            results.add(node);
        }
    }

    public static String escapeIri(String s) {
        StringBuilder sb = null;
        int len = s.length();
        for (int i = 0; i < len; ) {
            int cp = s.codePointAt(i);
            int charCount = Character.charCount(cp);
            if (cp < 32 || cp > 126 || cp == ' ' || cp == '<' || cp == '>' || cp == '"'
                    || cp == '{' || cp == '}' || cp == '|' || cp == '^' || cp == '`') {
                if (sb == null) {
                    sb = new StringBuilder(len + 16);
                    sb.append(s, 0, i);
                }
                byte[] utf8 = s.substring(i, i + charCount).getBytes(StandardCharsets.UTF_8);
                for (byte b : utf8) {
                    sb.append('%');
                    sb.append(HEX_DIGITS[(b >>> 4) & 0xF]);
                    sb.append(HEX_DIGITS[b & 0xF]);
                }
            } else if (sb != null) {
                sb.appendCodePoint(cp);
            }
            i += charCount;
        }
        return sb != null ? sb.toString() : s;
    }
}
