// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.io.IOException;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.Map;
import java.util.Set;

/**
 * HTML and XHTML serialization rules (void elements, raw text elements,
 * URI attribute escaping, DOCTYPE generation, HTML5 prefix normalization, and meta Content-Type injection).
 */
final class HtmlSerializationSupport {

    static final String XHTML_NS = "http://www.w3.org/1999/xhtml";
    static final String SVG_NS = "http://www.w3.org/2000/svg";
    static final String MATHML_NS = "http://www.w3.org/1998/Math/MathML";

    private static final Set<String> HTML_VOID_ELEMENTS = Set.of(
            "area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr"
    );

    private static final Set<String> HTML5_EXTRA_VOID_ELEMENTS = Set.of(
            "command", "keygen"
    );

    private static final Set<String> URI_ATTRIBUTES = Set.of(
            "href", "src", "action", "cite", "longdesc", "usemap",
            "background", "codebase", "data", "profile", "formaction",
            "poster", "archive", "classid"
    );

    private static final Set<String> BOOLEAN_HTML_ATTRIBUTES = Set.of(
            "allowfullscreen", "async", "autofocus", "autoplay", "checked", "compact",
            "controls", "declare", "default", "defer", "disabled", "formnovalidate",
            "hidden", "inert", "ismap", "itemscope", "loop", "multiple", "muted",
            "nohref", "nomodule", "noresize", "noshade", "novalidate", "nowrap",
            "open", "playsinline", "readonly", "required", "reversed", "scoped",
            "seamless", "selected", "truespeed", "typemustmatch"
    );

    private HtmlSerializationSupport() {}

    static boolean isNormalizedHtml5Uri(String uri) {
        return XHTML_NS.equals(uri) || SVG_NS.equals(uri) || MATHML_NS.equals(uri);
    }

    static boolean isVoidElement(String name) {
        return isVoidElement(name, false);
    }

    static boolean isVoidElement(String name, boolean html5) {
        if (name == null) return false;
        String lower = name.toLowerCase();
        return HTML_VOID_ELEMENTS.contains(lower) || (html5 && HTML5_EXTRA_VOID_ELEMENTS.contains(lower));
    }

    static boolean isHtmlOrXhtml(OutputProperties properties) {
        String m = properties.method();
        return "html".equalsIgnoreCase(m) || "xhtml".equalsIgnoreCase(m);
    }

    static boolean isHtml5(OutputProperties properties) {
        String v = null;
        if (properties.htmlVersion() != null && !properties.htmlVersion().isBlank()) {
            v = properties.htmlVersion().trim();
        } else if ("html".equalsIgnoreCase(properties.method()) && properties.version() != null && !properties.version().isBlank()) {
            v = properties.version().trim();
        }
        if (v == null) return false;
        try {
            return new BigDecimal(v).intValue() == 5;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static boolean isRawHtmlElement(String elem) {
        if (elem == null) return false;
        int colon = elem.indexOf(':');
        String local = colon >= 0 ? elem.substring(colon + 1) : elem;
        return "script".equalsIgnoreCase(local) || "style".equalsIgnoreCase(local);
    }

    static boolean isUriAttribute(String attrName) {
        if (attrName == null) return false;
        int colon = attrName.indexOf(':');
        String local = colon >= 0 ? attrName.substring(colon + 1) : attrName;
        return URI_ATTRIBUTES.contains(local.toLowerCase());
    }

    static boolean isBooleanHtmlAttribute(String attrName) {
        if (attrName == null) return false;
        return BOOLEAN_HTML_ATTRIBUTES.contains(attrName.toLowerCase());
    }

    static OutputProperties detectImpliedMethodIfNeeded(OutputProperties properties, String rootQName,
                                                        Map<String, String> pendingAttributes,
                                                        boolean allowXhtmlDefault) {
        String rootLocal = rootQName.contains(":") ? rootQName.substring(rootQName.indexOf(':') + 1) : rootQName;
        if (!"html".equalsIgnoreCase(rootLocal)) {
            return properties;
        }
        String defaultNs = pendingAttributes.get("xmlns");
        String newMethod;
        if (XHTML_NS.equals(defaultNs)) {
            newMethod = (allowXhtmlDefault && "html".equals(rootLocal)) ? "xhtml" : "xml";
        } else if (defaultNs == null || defaultNs.isEmpty()) {
            newMethod = "html";
        } else {
            newMethod = "xml";
        }
        return !newMethod.equalsIgnoreCase(properties.method()) ? properties.withMethod(newMethod) : properties;
    }

    static boolean isMetaContentTypeElement(String currentElem, Map<String, String> pendingAttributes) {
        String local = currentElem != null && currentElem.contains(":")
                ? currentElem.substring(currentElem.indexOf(':') + 1) : currentElem;
        if (!"meta".equalsIgnoreCase(local)) {
            return false;
        }
        for (var entry : pendingAttributes.entrySet()) {
            if ("http-equiv".equalsIgnoreCase(entry.getKey())
                    && "content-type".equalsIgnoreCase(entry.getValue().trim())) {
                return true;
            }
            if ("charset".equalsIgnoreCase(entry.getKey())) {
                return true;
            }
        }
        return false;
    }

    static void emitMetaContentType(Appendable out, OutputProperties properties, int indentLevel) throws IOException {
        emitMetaContentType(out, properties, indentLevel, "");
    }

    static void emitMetaContentType(Appendable out, OutputProperties properties, int indentLevel, String headUri) throws IOException {
        String enc = (properties.encoding() != null && !properties.encoding().isEmpty()) ? properties.encoding() : "UTF-8";
        String media = (properties.mediaType() != null && !properties.mediaType().isEmpty()) ? properties.mediaType() : "text/html";
        String metaTag;
        if ("html".equalsIgnoreCase(properties.method())) {
            String base = "<meta http-equiv=\"Content-Type\" content=\"" + media + "; charset=" + enc + "\">";
            metaTag = (!isHtml5(properties) && headUri != null && !headUri.isEmpty()) ? base + "</meta>" : base;
        } else {
            metaTag = "<meta http-equiv=\"Content-Type\" content=\"" + media + "; charset=" + enc + "\" />";
        }
        if (properties.indent()) {
            out.append('\n');
            for (int i = 0; i <= indentLevel; i++) {
                out.append("  ");
            }
        }
        out.append(metaTag);
    }

    static void writeDoctype(Appendable out, OutputProperties properties, String rootPrefix, String rootLocal) throws IOException {
        boolean isHtmlOrXhtml = isHtmlOrXhtml(properties);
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

        if (isHtml5(properties) && (properties.doctypeSystem() == null || properties.doctypeSystem().isEmpty())
                && "html".equalsIgnoreCase(rootLocal)) {
            out.append("<!DOCTYPE ").append(rootLocal).append(">\n");
            return;
        }

        if (isXhtmlMethod) {
            if (properties.doctypeSystem() != null && !properties.doctypeSystem().isEmpty()) {
                String rootName = (rootPrefix != null && !rootPrefix.isEmpty()) ? rootPrefix + ":" + rootLocal : rootLocal;
                appendDoctypeDecl(out, rootName, properties.doctypePublic(), properties.doctypeSystem(), true);
            }
            return;
        }

        if ("html".equalsIgnoreCase(rootLocal)) {
            if (properties.doctypePublic() != null || properties.doctypeSystem() != null) {
                appendDoctypeDecl(out, "html", properties.doctypePublic(), properties.doctypeSystem(), false);
            }
        } else if (properties.doctypeSystem() != null || properties.doctypePublic() != null) {
            String rootName = (rootPrefix != null && !rootPrefix.isEmpty()) ? rootPrefix + ":" + rootLocal : rootLocal;
            appendDoctypeDecl(out, rootName, properties.doctypePublic(), properties.doctypeSystem(), false);
        }
    }

    private static void appendDoctypeDecl(Appendable out, String rootName, String pub, String sys, boolean requireNonEmpty) throws IOException {
        out.append("<!DOCTYPE ").append(rootName);
        boolean hasPub = requireNonEmpty ? (pub != null && !pub.isEmpty()) : pub != null;
        if (hasPub) {
            out.append(" PUBLIC \"").append(pub).append("\"");
            if (sys != null) {
                out.append(" \"").append(sys).append("\"");
            }
        } else if (sys != null) {
            out.append(" SYSTEM \"").append(sys).append("\"");
        }
        out.append(">\n");
    }

    static void validateComment(CharSequence text) {
        if (text != null && text.toString().contains(">")) {
            throw new XsltDynamicError("SERE0015", "HTML comment cannot contain '>'");
        }
    }

    static void validateProcessingInstruction(String target, CharSequence data) {
        if ((target != null && target.contains(">")) || (data != null && data.toString().contains(">"))) {
            throw new XsltDynamicError("SERE0015", "HTML processing instruction cannot contain '>'");
        }
    }

    static void writeEscapedUriAttribute(Appendable out, OutputProperties properties, CharSequence text) throws IOException {
        if (text == null) return;
        String normalized = Normalizer.normalize(text.toString(), Normalizer.Form.NFC);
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
                int codePoint = Character.toCodePoint(c, normalized.charAt(i + 1));
                appendPercentEncodedUtf8(out, new String(Character.toChars(codePoint)));
                i++;
            } else if (c > 127) {
                appendPercentEncodedUtf8(out, Character.toString(c));
            } else {
                switch (c) {
                    case '<' -> out.append("&lt;");
                    case '>' -> out.append("&gt;");
                    case '&' -> out.append("&amp;");
                    case '"' -> out.append("&#34;");
                    case 13 -> out.append("&#xD;");
                    case 10 -> out.append("&#xA;");
                    case 9 -> out.append("&#x9;");
                    default -> {
                        if (c < 0x20) {
                            out.append("&#").append(Integer.toString(c)).append(';');
                        } else {
                            out.append(c);
                        }
                    }
                }
            }
        }
    }

    private static void appendPercentEncodedUtf8(Appendable out, String s) throws IOException {
        byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        for (byte b : bytes) {
            out.append(String.format("%%%02X", b & 0xFF));
        }
    }
}
