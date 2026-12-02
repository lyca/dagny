// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.text.Normalizer;
import java.util.Map;

/**
 * Character encoding checks, Unicode normalization, character-map expansion,
 * CDATA section splitting, and XML/HTML/text escaping for {@link XmlSerializer}.
 */
final class XmlTextEscaper {
    private boolean cdataOpen = false;
    private int trailingCdataBrackets = 0;
    private CharsetEncoder charsetEncoder;
    private int maxEncodableChar = 0x10FFFF;

    void initCharsetEncoder(String encoding) {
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

    boolean canEncode(int cp) {
        if (cp > maxEncodableChar) {
            return false;
        }
        if (charsetEncoder != null) {
            return cp <= 0xFFFF
                    ? charsetEncoder.canEncode((char) cp)
                    : charsetEncoder.canEncode(Character.toString(cp));
        }
        return true;
    }

    void closeCdataIfNeeded(Appendable out) throws IOException {
        if (cdataOpen) {
            out.append("]]>");
            cdataOpen = false;
            trailingCdataBrackets = 0;
        }
    }

    void writeCdataText(Appendable out, CharSequence text) throws IOException {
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
                closeCdataIfNeeded(out);
                out.append("&#x").append(Integer.toHexString(cp)).append(';');
                if (charCount == 2) i++;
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

    void writeTextMethod(Appendable out, OutputProperties properties, CharSequence text) throws IOException {
        writeWithCharMaps(out, properties, text, Mode.TEXT);
    }

    void writeEscapedText(Appendable out, OutputProperties properties, CharSequence text) throws IOException {
        writeWithCharMaps(out, properties, text, Mode.XML_TEXT);
    }

    void writeEscapedAttribute(Appendable out, OutputProperties properties, CharSequence text) throws IOException {
        writeWithCharMaps(out, properties, text, Mode.ATTRIBUTE);
    }

    private enum Mode { TEXT, XML_TEXT, ATTRIBUTE }

    private void writeWithCharMaps(Appendable out, OutputProperties properties, CharSequence text, Mode mode) throws IOException {
        if (text == null || text.length() == 0) return;
        Map<String, String> charMaps = properties.characterMaps();
        boolean hasCharMaps = charMaps != null && !charMaps.isEmpty();
        Normalizer.Form nForm = getNormalizerForm(properties);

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
                    flushUnmapped(out, properties, unmappedBuf, nForm, mode);
                    unmappedBuf.setLength(0);
                }
                writeCharMapReplacement(out, repl, mode == Mode.TEXT);
            } else {
                unmappedBuf.append(matchKey);
            }
            i += charCount;
        }
        if (unmappedBuf.length() > 0) {
            flushUnmapped(out, properties, unmappedBuf, nForm, mode);
        }
    }

    private void writeCharMapReplacement(Appendable out, String repl, boolean strictTextMethod) throws IOException {
        for (int i = 0; i < repl.length(); ) {
            int cp = Character.codePointAt(repl, i);
            if (!canEncode(cp)) {
                if (strictTextMethod) {
                    throw new XsltDynamicError("SERE0008", "Character in character-map replacement cannot be encoded: 0x" + Integer.toHexString(cp));
                }
                out.append("&#x").append(Integer.toHexString(cp).toUpperCase()).append(';');
            } else {
                if (!strictTextMethod) {
                    appendCodePoint(out, cp);
                }
            }
            i += Character.charCount(cp);
        }
        if (strictTextMethod) {
            out.append(repl);
        }
    }

    private void flushUnmapped(Appendable out, OutputProperties properties, CharSequence buf, Normalizer.Form form, Mode mode) throws IOException {
        String s = (form != null) ? Normalizer.normalize(buf, form) : buf.toString();
        switch (mode) {
            case TEXT -> flushTextUnmapped(out, s);
            case XML_TEXT -> flushEscapedTextUnmapped(out, properties, s);
            case ATTRIBUTE -> flushAttributeUnmapped(out, properties, s);
        }
    }

    private void flushTextUnmapped(Appendable out, String s) throws IOException {
        for (int i = 0; i < s.length(); ) {
            int cp = Character.codePointAt(s, i);
            if (!canEncode(cp)) {
                throw new XsltDynamicError("SERE0008", "Character cannot be encoded in text output method: 0x" + Integer.toHexString(cp));
            }
            i += Character.charCount(cp);
        }
        out.append(s);
    }

    private void flushEscapedTextUnmapped(Appendable out, OutputProperties properties, String s) throws IOException {
        boolean isXml11 = "1.1".equals(properties.version());
        boolean isXml = "xml".equalsIgnoreCase(properties.method()) || "adaptive".equalsIgnoreCase(properties.method());
        boolean isHtml = "html".equalsIgnoreCase(properties.method());

        int len = s.length();
        for (int i = 0; i < len; ) {
            int cp = Character.codePointAt(s, i);
            int charCount = Character.charCount(cp);

            if (isHtml && cp >= 0x7F && cp <= 0x9F) {
                if (!HtmlSerializationSupport.isHtml5(properties)) {
                    throw new XsltDynamicError("SERE0014", "HTML output method does not allow characters in range 0x7F-0x9F: 0x" + Integer.toHexString(cp));
                }
                out.append("&#x").append(Integer.toHexString(cp).toUpperCase()).append(';');
                i += charCount;
                continue;
            } else if (isXml && emitXmlControlCharIfHandled(out, cp, isXml11)) {
                i += charCount;
                continue;
            }

            switch (cp) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                case 13 -> out.append("&#xD;");
                default -> {
                    if (!canEncode(cp)) {
                        out.append("&#x").append(Integer.toHexString(cp).toUpperCase()).append(';');
                    } else if (cp < 0x20 && cp != 9 && cp != 10) {
                        out.append("&#").append(Integer.toString(cp)).append(';');
                    } else {
                        appendCodePoint(out, cp);
                    }
                }
            }
            i += charCount;
        }
    }

    private void flushAttributeUnmapped(Appendable out, OutputProperties properties, String s) throws IOException {
        boolean isXml11 = "1.1".equals(properties.version());
        boolean isXml = "xml".equalsIgnoreCase(properties.method()) || "adaptive".equalsIgnoreCase(properties.method());
        boolean isHtmlOrXhtml = HtmlSerializationSupport.isHtmlOrXhtml(properties);

        int len = s.length();
        for (int i = 0; i < len; ) {
            int cp = Character.codePointAt(s, i);
            int charCount = Character.charCount(cp);

            if (isXml && emitXmlControlCharIfHandled(out, cp, isXml11)) {
                i += charCount;
                continue;
            }

            switch (cp) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                case '"' -> out.append(isHtmlOrXhtml ? "&#34;" : "&quot;");
                case 13 -> out.append("&#xD;");
                case 10 -> out.append("&#xA;");
                case 9 -> out.append("&#x9;");
                default -> {
                    if (!canEncode(cp)) {
                        out.append("&#x").append(Integer.toHexString(cp).toUpperCase()).append(';');
                    } else if (cp < 0x20 || (cp >= 0x7F && cp <= 0x9F)) {
                        out.append("&#").append(Integer.toString(cp)).append(';');
                    } else {
                        appendCodePoint(out, cp);
                    }
                }
            }
            i += charCount;
        }
    }

    private static boolean emitXmlControlCharIfHandled(Appendable out, int cp, boolean isXml11) throws IOException {
        if (!isXml11) {
            if (cp < 0x20 && cp != 9 && cp != 10 && cp != 13) {
                throw new XsltDynamicError("SERE0006", "Character 0x" + Integer.toHexString(cp) + " is not allowed in XML 1.0");
            }
            return false;
        }
        if ((cp >= 1 && cp <= 0x1F && cp != 9 && cp != 10 && cp != 13)
                || (cp >= 0x7F && cp <= 0x84) || cp == 0x85
                || (cp >= 0x86 && cp <= 0x9F) || cp == 0x2028) {
            out.append("&#").append(Integer.toString(cp)).append(';');
            return true;
        }
        return false;
    }

    private static void appendCodePoint(Appendable out, int cp) throws IOException {
        if (Character.isBmpCodePoint(cp)) {
            out.append((char) cp);
        } else {
            out.append(Character.highSurrogate(cp)).append(Character.lowSurrogate(cp));
        }
    }

    private static Normalizer.Form getNormalizerForm(OutputProperties properties) {
        String nf = properties.normalizationForm();
        if (nf == null || nf.isEmpty() || "none".equalsIgnoreCase(nf)) {
            return null;
        }
        return switch (nf.toUpperCase()) {
            case "NFC" -> Normalizer.Form.NFC;
            case "NFD" -> Normalizer.Form.NFD;
            case "NFKC" -> Normalizer.Form.NFKC;
            case "NFKD" -> Normalizer.Form.NFKD;
            default -> null;
        };
    }
}
