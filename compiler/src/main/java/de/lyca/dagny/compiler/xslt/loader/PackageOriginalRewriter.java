// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites {@code xsl:original} references inside {@code <xsl:override>} components
 * to call/reference the preserved {@code *_original_} component copy.
 */
final class PackageOriginalRewriter {
    private static final Pattern ORIG_VAR_PATTERN = Pattern.compile("\\$([a-zA-Z0-9_-]+:)?original\\b");
    private static final Pattern ORIG_CALL_PATTERN = Pattern.compile("(?<![a-zA-Z0-9_$-])([a-zA-Z0-9_-]+:)?original(?=\\s*[(#])");
    private static final Pattern ORIG_REF_PATTERN = Pattern.compile("(?<![a-zA-Z0-9_$-])([a-zA-Z0-9_-]+:)?original\\b");

    private PackageOriginalRewriter() {}

    static ParseContext rewriteIfContainsOriginal(FlatNodeStore store, int ovEl, String origName, ParseContext context) {
        if (!containsOriginal(store, ovEl, context)) {
            return null;
        }
        Map<Integer, Map<String, String>> attrOverrides = context.attributeOverrides() != null
                ? new HashMap<>(context.attributeOverrides()) : new HashMap<>();
        Map<Integer, String> textOverrides = context.textOverrides() != null
                ? new HashMap<>(context.textOverrides()) : new HashMap<>();
        rewriteOriginalInElement(store, ovEl, origName, attrOverrides, textOverrides, context);
        return context.withAttributeOverrides(attrOverrides).withTextOverrides(textOverrides);
    }

    private static boolean containsOriginal(FlatNodeStore store, int node, ParseContext context) {
        int kind = store.getNodeKind(node);
        if (kind == NodeKind.ELEMENT) {
            for (LoaderUtils.NodeAttribute attr : LoaderUtils.getEffectiveAttributes(store, node, context.attributeOverrides())) {
                String val = attr.value();
                if (val != null && (val.contains("original") || val.contains("xsl:original"))) {
                    return true;
                }
            }
            for (int ch = store.getFirstChild(node); ch != NodeStore.NULL_NODE; ch = store.getNextSibling(ch)) {
                if (!context.isExcluded(ch) && containsOriginal(store, ch, context)) {
                    return true;
                }
            }
        } else if (kind == NodeKind.TEXT) {
            String val = context.getText(store, node);
            return val != null && val.contains("original");
        }
        return false;
    }

    private static void rewriteOriginalInElement(FlatNodeStore store, int elemId, String origName,
                                                 Map<Integer, Map<String, String>> attrOverrides,
                                                 Map<Integer, String> textOverrides, ParseContext context) {
        for (LoaderUtils.NodeAttribute attr : LoaderUtils.getEffectiveAttributes(store, elemId, attrOverrides)) {
            String val = attr.value();
            if (val != null && val.contains("original")) {
                attrOverrides.computeIfAbsent(elemId, k -> new HashMap<>()).put(attr.qName(), rewriteOriginalString(val, origName));
            }
        }
        for (int ch = store.getFirstChild(elemId); ch != NodeStore.NULL_NODE; ch = store.getNextSibling(ch)) {
            if (context.isExcluded(ch)) continue;
            int kind = store.getNodeKind(ch);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(ch)) && "call-template".equals(store.getLocalName(ch))) {
                    String ctName = attrOverrides.containsKey(ch) && attrOverrides.get(ch).containsKey("name")
                            ? attrOverrides.get(ch).get("name")
                            : context.getAttribute(store, ch, "name");
                    if (ctName != null) {
                        ctName = ctName.trim();
                        if ("xsl:original".equals(ctName) || ctName.endsWith(":original")) {
                            attrOverrides.computeIfAbsent(ch, k -> new HashMap<>()).put("name", origName);
                        }
                    }
                }
                rewriteOriginalInElement(store, ch, origName, attrOverrides, textOverrides, context);
            } else if (kind == NodeKind.TEXT) {
                String val = textOverrides.getOrDefault(ch, context.getText(store, ch));
                if (val != null && val.contains("original")) {
                    textOverrides.put(ch, rewriteOriginalString(val, origName));
                }
            }
        }
    }

    private static String rewriteOriginalString(String str, String origName) {
        String quoted = Matcher.quoteReplacement(origName);
        String s1 = ORIG_VAR_PATTERN.matcher(str).replaceAll("\\$" + quoted);
        String s2 = ORIG_CALL_PATTERN.matcher(s1).replaceAll(quoted);
        return ORIG_REF_PATTERN.matcher(s2).replaceAll(quoted);
    }
}
