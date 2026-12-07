// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Rewrites QT3 {@code Qt3toXSLT3converter.xsl} {@code unfolded:literal(...)} artifacts inside
 * {@code <xsl:variable xmlns:unfolded="http://www.w3.org/QT3/unfolded" select="..."/>}
 * stylesheet elements before passing the stylesheet to Dagný's pure XSLT/XPath compiler.
 */
public final class Qt3UnfoldedStylesheetPreprocessor {

    static final String QT3_UNFOLDED_NS = "http://www.w3.org/QT3/unfolded";
    private static final byte[] QT3_UNFOLDED_NS_BYTES = QT3_UNFOLDED_NS.getBytes(StandardCharsets.US_ASCII);
    private static final String XSL_VARIABLE_TAG = "<xsl:variable";

    private Qt3UnfoldedStylesheetPreprocessor() {}

    public static String preprocessFile(File file) throws IOException {
        if (file == null || !file.isFile()) {
            return null;
        }
        byte[] bytes = Files.readAllBytes(file.toPath());
        if (!containsAscii(bytes, QT3_UNFOLDED_NS_BYTES)) {
            return null;
        }
        String raw = new String(bytes, StandardCharsets.UTF_8);
        String normalized = preprocess(raw);
        return normalized.equals(raw) ? null : normalized;
    }

    private static boolean containsAscii(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    public static String preprocess(String xslt) {
        if (xslt == null || !xslt.contains(QT3_UNFOLDED_NS)) {
            return xslt;
        }
        int len = xslt.length();
        StringBuilder sb = null;
        int lastCopied = 0;
        int i = 0;
        while (i < len) {
            if (xslt.startsWith("<!--", i)) {
                int end = xslt.indexOf("-->", i + 4);
                i = end >= 0 ? end + 3 : len;
            } else if (xslt.startsWith("<![CDATA[", i)) {
                int end = xslt.indexOf("]]>", i + 9);
                i = end >= 0 ? end + 3 : len;
            } else if (xslt.startsWith("<?", i)) {
                int end = xslt.indexOf("?>", i + 2);
                i = end >= 0 ? end + 2 : len;
            } else if (xslt.startsWith(XSL_VARIABLE_TAG, i)
                    && i + XSL_VARIABLE_TAG.length() < len
                    && isXmlWs(xslt.charAt(i + XSL_VARIABLE_TAG.length()))) {
                int pos = i + XSL_VARIABLE_TAG.length();
                boolean hasUnfoldedNs = false;
                int selectStart = -1;
                int selectEnd = -1;
                char selectQuote = '"';

                while (pos < len) {
                    while (pos < len && isXmlWs(xslt.charAt(pos))) {
                        pos++;
                    }
                    if (pos >= len) {
                        break;
                    }
                    if (xslt.charAt(pos) == '>') {
                        pos++;
                        break;
                    }
                    if (xslt.startsWith("/>", pos)) {
                        pos += 2;
                        break;
                    }
                    int nameStart = pos;
                    while (pos < len && !isXmlWs(xslt.charAt(pos))
                            && xslt.charAt(pos) != '=' && xslt.charAt(pos) != '>' && xslt.charAt(pos) != '/') {
                        pos++;
                    }
                    String attrName = xslt.substring(nameStart, pos);
                    while (pos < len && isXmlWs(xslt.charAt(pos))) {
                        pos++;
                    }
                    if (pos >= len || xslt.charAt(pos) != '=') {
                        continue;
                    }
                    pos++;
                    while (pos < len && isXmlWs(xslt.charAt(pos))) {
                        pos++;
                    }
                    if (pos >= len || (xslt.charAt(pos) != '"' && xslt.charAt(pos) != '\'')) {
                        continue;
                    }
                    char quote = xslt.charAt(pos++);
                    int valStart = pos;
                    int valEnd = xslt.indexOf(quote, pos);
                    if (valEnd < 0) {
                        pos = len;
                        break;
                    }
                    pos = valEnd + 1;
                    if ("xmlns:unfolded".equals(attrName)) {
                        String nsVal = xmlUnescapeAttr(xslt.substring(valStart, valEnd));
                        if (QT3_UNFOLDED_NS.equals(nsVal)) {
                            hasUnfoldedNs = true;
                        }
                    } else if ("select".equals(attrName)) {
                        selectStart = valStart;
                        selectEnd = valEnd;
                        selectQuote = quote;
                    }
                }

                if (hasUnfoldedNs && selectStart >= 0) {
                    String decoded = xmlUnescapeAttr(xslt.substring(selectStart, selectEnd));
                    String normalized = Qt3ConverterNormalizer.normalize(decoded);
                    if (!normalized.equals(decoded)) {
                        if (sb == null) {
                            sb = new StringBuilder(len + 64);
                        }
                        sb.append(xslt, lastCopied, selectStart);
                        sb.append(xmlEscapeAttr(normalized, selectQuote));
                        lastCopied = selectEnd;
                    }
                }
                i = pos;
            } else {
                i++;
            }
        }
        if (sb == null) {
            return xslt;
        }
        sb.append(xslt, lastCopied, len);
        return sb.toString();
    }

    static String xmlUnescapeAttr(String raw) {
        int len = raw.length();
        StringBuilder out = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            char c = raw.charAt(i);
            if (c == '\r') {
                if (i + 1 < len && raw.charAt(i + 1) == '\n') {
                    i++;
                }
                out.append(' ');
                continue;
            }
            if (c == '\n' || c == '\t') {
                out.append(' ');
                continue;
            }
            if (c == '&') {
                int semi = raw.indexOf(';', i + 1);
                if (semi > i + 1 && semi - i <= 12) {
                    int cp = resolveXmlEntity(raw.substring(i + 1, semi));
                    if (cp >= 0) {
                        out.appendCodePoint(cp);
                        i = semi;
                        continue;
                    }
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    static String xmlEscapeAttr(String value, char quote) {
        int len = value.length();
        StringBuilder out = new StringBuilder(len + 16);
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '\n' -> out.append("&#xA;");
                case '\r' -> out.append("&#xD;");
                case '\t' -> out.append("&#x9;");
                default -> {
                    if (c == quote) {
                        out.append(quote == '"' ? "&quot;" : "&apos;");
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    private static int resolveXmlEntity(String ref) {
        return switch (ref) {
            case "lt" -> '<';
            case "gt" -> '>';
            case "amp" -> '&';
            case "quot" -> '"';
            case "apos" -> '\'';
            default -> {
                if (ref.startsWith("#x") || ref.startsWith("#X")) {
                    try {
                        int cp = Integer.parseInt(ref.substring(2), 16);
                        yield Character.isValidCodePoint(cp) ? cp : -1;
                    } catch (NumberFormatException e) {
                        yield -1;
                    }
                }
                if (ref.startsWith("#")) {
                    try {
                        int cp = Integer.parseInt(ref.substring(1), 10);
                        yield Character.isValidCodePoint(cp) ? cp : -1;
                    } catch (NumberFormatException e) {
                        yield -1;
                    }
                }
                yield -1;
            }
        };
    }

    private static boolean isXmlWs(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }
}
