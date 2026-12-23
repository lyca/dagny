// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.fn.UnicodeNormalizer;
import de.lyca.dagny.runtime.nodestore.CharSequenceSlice;
import de.lyca.dagny.runtime.nodestore.OffHeapCharSequenceSlice;

import java.io.IOException;
import java.io.Writer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.util.Map;

/**
 * Character encoding checks, Unicode normalization, character-map expansion,
 * CDATA section splitting, and XML/HTML/text escaping for {@link XmlSerializer}.
 */
final class XmlTextEscaper {
    static final char[] HEX_UPPER = "0123456789ABCDEF".toCharArray();
    static final char[] HEX_LOWER = "0123456789abcdef".toCharArray();
    private static final int SCRATCH_SIZE = 1024;

    private boolean cdataOpen = false;
    private int trailingCdataBrackets = 0;
    private CharsetEncoder charsetEncoder;
    private int maxEncodableChar = 0x10FFFF;
    private boolean allEncodable = true;
    private final char[] surrogateBuf = new char[2];
    private final CharBuffer surrogateCharBuf = CharBuffer.wrap(surrogateBuf);
    private char[] scratch;
    private Map<String, String> cachedCharMapsRef;
    private CharMapTable cachedCharMapTable;

    private char[] scratchBuffer() {
        char[] buf = this.scratch;
        if (buf == null) {
            buf = new char[SCRATCH_SIZE];
            this.scratch = buf;
        }
        return buf;
    }

    void writeRawUnescaped(Appendable out, CharSequence text) throws IOException {
        if (text instanceof OffHeapCharSequenceSlice offHeap) {
            offHeap.writeTo(out, scratchBuffer());
        } else if (text instanceof CharSequenceSlice slice) {
            slice.writeTo(out);
        } else {
            out.append(text);
        }
    }

    private static void writeChars(Appendable out, char[] buf, int off, int len) throws IOException {
        if (len <= 0) {
            return;
        }
        if (out instanceof Writer w) {
            w.write(buf, off, len);
        } else if (out instanceof StringBuilder sb) {
            sb.append(buf, off, len);
        } else {
            for (int i = 0; i < len; i++) {
                out.append(buf[off + i]);
            }
        }
    }

    void initCharsetEncoder(String encoding) {
        if (encoding == null || encoding.isEmpty()) {
            this.charsetEncoder = null;
            this.maxEncodableChar = 0x10FFFF;
            this.allEncodable = true;
            return;
        }
        try {
            Charset cs = Charset.forName(encoding);
            String canonicalName = cs.name();
            if ("UTF-8".equalsIgnoreCase(canonicalName) || canonicalName.startsWith("UTF-")) {
                this.charsetEncoder = null;
                this.maxEncodableChar = 0x10FFFF;
                this.allEncodable = true;
            } else if ("US-ASCII".equalsIgnoreCase(canonicalName)) {
                this.charsetEncoder = null;
                this.maxEncodableChar = 0x7F;
                this.allEncodable = false;
            } else if ("ISO-8859-1".equalsIgnoreCase(canonicalName)) {
                this.charsetEncoder = null;
                this.maxEncodableChar = 0xFF;
                this.allEncodable = false;
            } else {
                this.charsetEncoder = cs.newEncoder();
                this.maxEncodableChar = 0x10FFFF;
                this.allEncodable = false;
            }
        } catch (Exception e) {
            this.charsetEncoder = null;
            this.maxEncodableChar = 0x10FFFF;
            this.allEncodable = true;
        }
    }

    boolean canEncode(int cp) {
        if (cp > maxEncodableChar) {
            return false;
        }
        if (charsetEncoder != null) {
            return canEncodeWithEncoder(cp);
        }
        return true;
    }

    private boolean canEncodeWithEncoder(int cp) {
        if (cp <= 0xFFFF) {
            return charsetEncoder.canEncode((char) cp);
        }
        surrogateBuf[0] = Character.highSurrogate(cp);
        surrogateBuf[1] = Character.lowSurrogate(cp);
        surrogateCharBuf.position(0).limit(2);
        return charsetEncoder.canEncode(surrogateCharBuf);
    }

    CharMapTable getCharMapTable(OutputProperties properties) {
        Map<String, String> charMaps = properties.characterMaps();
        if (charMaps == null || charMaps.isEmpty()) {
            return null;
        }
        if (charMaps == cachedCharMapsRef) {
            return cachedCharMapTable;
        }
        CharMapTable table = CharMapTable.from(charMaps);
        cachedCharMapsRef = charMaps;
        cachedCharMapTable = table;
        return table;
    }

    private void ensureCdataOpen(Appendable out) throws IOException {
        if (!cdataOpen) {
            out.append("<![CDATA[");
            cdataOpen = true;
        }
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
        int runStart = 0;
        int i = 0;
        while (i < len) {
            char c = text.charAt(i);
            int cp;
            int charCount;
            if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(text.charAt(i + 1))) {
                cp = Character.toCodePoint(c, text.charAt(i + 1));
                charCount = 2;
            } else {
                cp = c;
                charCount = 1;
            }

            if (!canEncode(cp)) {
                if (i > runStart) {
                    ensureCdataOpen(out);
                    out.append(text, runStart, i);
                }
                closeCdataIfNeeded(out);
                appendHexCharRef(out, cp, HEX_LOWER);
                i += charCount;
                runStart = i;
                continue;
            }

            if (charCount == 2) {
                trailingCdataBrackets = 0;
            } else if (c == ']') {
                trailingCdataBrackets++;
            } else if (c == '>' && trailingCdataBrackets >= 2) {
                ensureCdataOpen(out);
                if (i > runStart) {
                    out.append(text, runStart, i);
                }
                out.append("]]><![CDATA[>");
                trailingCdataBrackets = 0;
                i += 1;
                runStart = i;
                continue;
            } else {
                trailingCdataBrackets = 0;
            }
            i += charCount;
        }
        if (runStart < len) {
            ensureCdataOpen(out);
            out.append(text, runStart, len);
        }
    }

    void writeTextMethod(Appendable out, OutputProperties properties, CharSequence text) throws IOException {
        writeTextMethod(out, properties, text, true);
    }

    void writeTextMethod(Appendable out, OutputProperties properties, CharSequence text, boolean checkLeading) throws IOException {
        writeWithCharMaps(out, properties, text, Mode.TEXT, checkLeading);
    }

    void writeEscapedText(Appendable out, OutputProperties properties, CharSequence text) throws IOException {
        writeEscapedText(out, properties, text, true);
    }

    void writeEscapedText(Appendable out, OutputProperties properties, CharSequence text, boolean checkLeading) throws IOException {
        writeWithCharMaps(out, properties, text, Mode.XML_TEXT, checkLeading);
    }

    void writeEscapedAttribute(Appendable out, OutputProperties properties, CharSequence text) throws IOException {
        writeWithCharMaps(out, properties, text, Mode.ATTRIBUTE, true);
    }

    private enum Mode { TEXT, XML_TEXT, ATTRIBUTE }

    private void writeWithCharMaps(Appendable out, OutputProperties properties, CharSequence text, Mode mode,
                                   boolean checkLeading) throws IOException {
        if (text == null) {
            return;
        }
        int len = text.length();
        if (len == 0) {
            return;
        }
        CharMapTable charMapTable = getCharMapTable(properties);
        String normForm = properties.normalizationForm();
        boolean hasNorm = normForm != null && !normForm.isEmpty() && !"none".equalsIgnoreCase(normForm);

        if (charMapTable == null) {
            if (!hasNorm) {
                flushMode(out, properties, text, 0, len, mode);
            } else {
                flushUnmapped(out, properties, text, 0, len, normForm, checkLeading, mode);
            }
            return;
        }

        int spanStart = 0;
        int i = 0;
        while (i < len) {
            char c = text.charAt(i);
            int cp;
            int charCount;
            if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(text.charAt(i + 1))) {
                cp = Character.toCodePoint(c, text.charAt(i + 1));
                charCount = 2;
            } else {
                cp = c;
                charCount = 1;
            }
            String repl = charMapTable.get(cp);
            if (repl != null) {
                if (i > spanStart) {
                    flushUnmapped(out, properties, text, spanStart, i, normForm, checkLeading && spanStart == 0, mode);
                }
                writeCharMapReplacement(out, repl, mode == Mode.TEXT);
                i += charCount;
                spanStart = i;
            } else {
                i += charCount;
            }
        }
        if (spanStart < len) {
            flushUnmapped(out, properties, text, spanStart, len, normForm, checkLeading && spanStart == 0, mode);
        }
    }

    private void writeCharMapReplacement(Appendable out, String repl, boolean strictTextMethod) throws IOException {
        int len = repl.length();
        if (len == 0) {
            return;
        }
        if (allEncodable) {
            out.append(repl);
            return;
        }
        if (strictTextMethod) {
            for (int i = 0; i < len; ) {
                int cp = repl.codePointAt(i);
                if (!canEncode(cp)) {
                    throw new DynamicError("SERE0008",
                            "Character in character-map replacement cannot be encoded: 0x" + Integer.toHexString(cp));
                }
                i += Character.charCount(cp);
            }
            out.append(repl);
            return;
        }
        int runStart = 0;
        for (int i = 0; i < len; ) {
            int cp = repl.codePointAt(i);
            int charCount = Character.charCount(cp);
            if (!canEncode(cp)) {
                if (i > runStart) {
                    out.append(repl, runStart, i);
                }
                appendHexCharRef(out, cp, HEX_UPPER);
                runStart = i + charCount;
            }
            i += charCount;
        }
        if (runStart < len) {
            out.append(repl, runStart, len);
        }
    }

    private void flushUnmapped(Appendable out, OutputProperties properties, CharSequence text, int start, int end,
                               String normForm, boolean checkLeading, Mode mode) throws IOException {
        if (normForm != null && !normForm.isEmpty() && !"none".equalsIgnoreCase(normForm) && !isPureAscii(text, start, end)) {
            CharSequence normalized = UnicodeNormalizer.normalizeForSerialization(text, start, end, normForm, checkLeading);
            if (normalized != null) {
                flushMode(out, properties, normalized, 0, normalized.length(), mode);
                return;
            }
        }
        flushMode(out, properties, text, start, end, mode);
    }

    private void flushMode(Appendable out, OutputProperties properties, CharSequence s, int start, int end, Mode mode)
            throws IOException {
        switch (mode) {
            case TEXT -> flushTextUnmapped(out, s, start, end);
            case XML_TEXT -> flushEscapedTextUnmapped(out, properties, s, start, end);
            case ATTRIBUTE -> flushAttributeUnmapped(out, properties, s, start, end);
        }
    }

    private void flushTextUnmapped(Appendable out, CharSequence s, int start, int end) throws IOException {
        if (s instanceof CharSequenceSlice slice) {
            flushTextChars(out, slice.buffer(), slice.offset() + start, slice.offset() + end);
            return;
        }
        if (s instanceof OffHeapCharSequenceSlice offHeap) {
            char[] buf = scratchBuffer();
            int pos = start;
            if (allEncodable) {
                while (pos < end) {
                    int chunkLen = Math.min(end - pos, buf.length);
                    offHeap.copyChars(pos, buf, 0, chunkLen);
                    writeChars(out, buf, 0, chunkLen);
                    pos += chunkLen;
                }
            } else {
                while (pos < end) {
                    int chunkLen = Math.min(end - pos, buf.length);
                    offHeap.copyChars(pos, buf, 0, chunkLen);
                    if (chunkLen > 1 && pos + chunkLen < end && Character.isHighSurrogate(buf[chunkLen - 1])) {
                        chunkLen--;
                    }
                    flushTextChars(out, buf, 0, chunkLen);
                    pos += chunkLen;
                }
            }
            return;
        }
        if (!allEncodable) {
            for (int i = start; i < end; ) {
                char c = s.charAt(i);
                int cp;
                int charCount;
                if (Character.isHighSurrogate(c) && i + 1 < end && Character.isLowSurrogate(s.charAt(i + 1))) {
                    cp = Character.toCodePoint(c, s.charAt(i + 1));
                    charCount = 2;
                } else {
                    cp = c;
                    charCount = 1;
                }
                if (!canEncode(cp)) {
                    throw new DynamicError("SERE0008", "Character cannot be encoded in text output method: 0x" + Integer.toHexString(cp));
                }
                i += charCount;
            }
        }
        out.append(s, start, end);
    }

    private void flushTextChars(Appendable out, char[] buf, int start, int end) throws IOException {
        if (!allEncodable) {
            for (int i = start; i < end; ) {
                char c = buf[i];
                int cp;
                int charCount;
                if (Character.isHighSurrogate(c) && i + 1 < end && Character.isLowSurrogate(buf[i + 1])) {
                    cp = Character.toCodePoint(c, buf[i + 1]);
                    charCount = 2;
                } else {
                    cp = c;
                    charCount = 1;
                }
                if (!canEncode(cp)) {
                    throw new DynamicError("SERE0008", "Character cannot be encoded in text output method: 0x" + Integer.toHexString(cp));
                }
                i += charCount;
            }
        }
        writeChars(out, buf, start, end - start);
    }

    private void flushEscapedTextUnmapped(Appendable out, OutputProperties properties, CharSequence s, int start, int end)
            throws IOException {
        if (s instanceof CharSequenceSlice slice) {
            flushEscapedTextChars(out, properties, slice.buffer(), slice.offset() + start, slice.offset() + end);
            return;
        }
        if (s instanceof OffHeapCharSequenceSlice offHeap) {
            char[] buf = scratchBuffer();
            int pos = start;
            while (pos < end) {
                int chunkLen = Math.min(end - pos, buf.length);
                offHeap.copyChars(pos, buf, 0, chunkLen);
                if (chunkLen > 1 && pos + chunkLen < end && Character.isHighSurrogate(buf[chunkLen - 1])) {
                    chunkLen--;
                }
                flushEscapedTextChars(out, properties, buf, 0, chunkLen);
                pos += chunkLen;
            }
            return;
        }
        String method = properties.method();
        boolean isXml11 = "1.1".equals(properties.version());
        boolean isXml = "xml".equalsIgnoreCase(method) || "adaptive".equalsIgnoreCase(method);
        boolean isHtml = "html".equalsIgnoreCase(method);
        boolean hasCustomEncoder = this.charsetEncoder != null;
        int maxEnc = this.maxEncodableChar;

        int runStart = start;
        int i = start;
        while (i < end) {
            char c = s.charAt(i);
            if (c < 0x7F) {
                if ((c >= 0x20 && c != '<' && c != '>' && c != '&') || c == '\n' || c == '\t') {
                    if (!hasCustomEncoder || charsetEncoder.canEncode(c)) {
                        i++;
                        continue;
                    }
                }
            }

            int cp;
            int charCount;
            if (Character.isHighSurrogate(c) && i + 1 < end && Character.isLowSurrogate(s.charAt(i + 1))) {
                cp = Character.toCodePoint(c, s.charAt(i + 1));
                charCount = 2;
            } else {
                cp = c;
                charCount = 1;
            }

            if (isHtml && cp >= 0x7F && cp <= 0x9F) {
                if (!HtmlSerializationSupport.isHtml5(properties)) {
                    throw new DynamicError("SERE0014", "HTML output method does not allow characters in range 0x7F-0x9F: 0x" + Integer.toHexString(cp));
                }
                if (i > runStart) {
                    out.append(s, runStart, i);
                }
                appendHexCharRef(out, cp, HEX_UPPER);
                i += charCount;
                runStart = i;
                continue;
            } else if (isXml && isXmlControlCharHandled(cp, isXml11)) {
                if (i > runStart) {
                    out.append(s, runStart, i);
                }
                appendDecimalCharRef(out, cp);
                i += charCount;
                runStart = i;
                continue;
            }

            switch (cp) {
                case '<' -> {
                    if (i > runStart) out.append(s, runStart, i);
                    out.append("&lt;");
                    runStart = i + 1;
                }
                case '>' -> {
                    if (i > runStart) out.append(s, runStart, i);
                    out.append("&gt;");
                    runStart = i + 1;
                }
                case '&' -> {
                    if (i > runStart) out.append(s, runStart, i);
                    out.append("&amp;");
                    runStart = i + 1;
                }
                case 13 -> {
                    if (i > runStart) out.append(s, runStart, i);
                    out.append("&#xD;");
                    runStart = i + 1;
                }
                default -> {
                    if (cp > maxEnc || (hasCustomEncoder && !canEncodeWithEncoder(cp))) {
                        if (i > runStart) out.append(s, runStart, i);
                        appendHexCharRef(out, cp, HEX_UPPER);
                        runStart = i + charCount;
                    } else if (cp < 0x20 && cp != 9 && cp != 10) {
                        if (i > runStart) out.append(s, runStart, i);
                        appendDecimalCharRef(out, cp);
                        runStart = i + charCount;
                    }
                }
            }
            i += charCount;
        }
        if (runStart < end) {
            out.append(s, runStart, end);
        }
    }

    private void flushEscapedTextChars(Appendable out, OutputProperties properties, char[] buf, int start, int end)
            throws IOException {
        String method = properties.method();
        boolean isXml11 = "1.1".equals(properties.version());
        boolean isXml = "xml".equalsIgnoreCase(method) || "adaptive".equalsIgnoreCase(method);
        boolean isHtml = "html".equalsIgnoreCase(method);
        boolean hasCustomEncoder = this.charsetEncoder != null;
        int maxEnc = this.maxEncodableChar;

        int runStart = start;
        int i = start;
        while (i < end) {
            char c = buf[i];
            if (c < 0x7F && ((c >= 0x20 && c != '<' && c != '>' && c != '&') || c == '\n' || c == '\t')
                    && (!hasCustomEncoder || charsetEncoder.canEncode(c))) {
                i++;
                continue;
            }
            int cp;
            int charCount;
            if (Character.isHighSurrogate(c) && i + 1 < end && Character.isLowSurrogate(buf[i + 1])) {
                cp = Character.toCodePoint(c, buf[i + 1]);
                charCount = 2;
            } else {
                cp = c;
                charCount = 1;
            }
            if (isHtml && cp >= 0x7F && cp <= 0x9F) {
                if (!HtmlSerializationSupport.isHtml5(properties)) {
                    throw new DynamicError("SERE0014", "HTML output method does not allow characters in range 0x7F-0x9F: 0x" + Integer.toHexString(cp));
                }
                writeChars(out, buf, runStart, i - runStart);
                appendHexCharRef(out, cp, HEX_UPPER);
                i += charCount;
                runStart = i;
                continue;
            } else if (isXml && isXmlControlCharHandled(cp, isXml11)) {
                writeChars(out, buf, runStart, i - runStart);
                appendDecimalCharRef(out, cp);
                i += charCount;
                runStart = i;
                continue;
            }
            switch (cp) {
                case '<' -> { writeChars(out, buf, runStart, i - runStart); out.append("&lt;"); runStart = i + 1; }
                case '>' -> { writeChars(out, buf, runStart, i - runStart); out.append("&gt;"); runStart = i + 1; }
                case '&' -> { writeChars(out, buf, runStart, i - runStart); out.append("&amp;"); runStart = i + 1; }
                case 13 -> { writeChars(out, buf, runStart, i - runStart); out.append("&#xD;"); runStart = i + 1; }
                default -> {
                    if (cp > maxEnc || (hasCustomEncoder && !canEncodeWithEncoder(cp))) {
                        writeChars(out, buf, runStart, i - runStart);
                        appendHexCharRef(out, cp, HEX_UPPER);
                        runStart = i + charCount;
                    } else if (cp < 0x20 && cp != 9 && cp != 10) {
                        writeChars(out, buf, runStart, i - runStart);
                        appendDecimalCharRef(out, cp);
                        runStart = i + charCount;
                    }
                }
            }
            i += charCount;
        }
        writeChars(out, buf, runStart, end - runStart);
    }

    private void flushAttributeUnmapped(Appendable out, OutputProperties properties, CharSequence s, int start, int end)
            throws IOException {
        if (s instanceof CharSequenceSlice slice) {
            flushAttributeChars(out, properties, slice.buffer(), slice.offset() + start, slice.offset() + end);
            return;
        }
        if (s instanceof OffHeapCharSequenceSlice offHeap) {
            char[] buf = scratchBuffer();
            int pos = start;
            while (pos < end) {
                int chunkLen = Math.min(end - pos, buf.length);
                offHeap.copyChars(pos, buf, 0, chunkLen);
                if (chunkLen > 1 && pos + chunkLen < end && Character.isHighSurrogate(buf[chunkLen - 1])) {
                    chunkLen--;
                }
                flushAttributeChars(out, properties, buf, 0, chunkLen);
                pos += chunkLen;
            }
            return;
        }
        String method = properties.method();
        boolean isXml11 = "1.1".equals(properties.version());
        boolean isXml = "xml".equalsIgnoreCase(method) || "adaptive".equalsIgnoreCase(method);
        boolean isHtmlOrXhtml = HtmlSerializationSupport.isHtmlOrXhtml(properties);
        boolean hasCustomEncoder = this.charsetEncoder != null;
        int maxEnc = this.maxEncodableChar;

        int runStart = start;
        int i = start;
        while (i < end) {
            char c = s.charAt(i);
            if (c >= 0x20 && c < 0x7F && c != '<' && c != '>' && c != '&' && c != '"') {
                if (!hasCustomEncoder || charsetEncoder.canEncode(c)) {
                    i++;
                    continue;
                }
            }

            int cp;
            int charCount;
            if (Character.isHighSurrogate(c) && i + 1 < end && Character.isLowSurrogate(s.charAt(i + 1))) {
                cp = Character.toCodePoint(c, s.charAt(i + 1));
                charCount = 2;
            } else {
                cp = c;
                charCount = 1;
            }

            if (isXml && isXmlControlCharHandled(cp, isXml11)) {
                if (i > runStart) {
                    out.append(s, runStart, i);
                }
                appendDecimalCharRef(out, cp);
                i += charCount;
                runStart = i;
                continue;
            }

            switch (cp) {
                case '<' -> {
                    if (i > runStart) out.append(s, runStart, i);
                    out.append("&lt;");
                    runStart = i + 1;
                }
                case '>' -> {
                    if (i > runStart) out.append(s, runStart, i);
                    out.append("&gt;");
                    runStart = i + 1;
                }
                case '&' -> {
                    if (i > runStart) out.append(s, runStart, i);
                    out.append("&amp;");
                    runStart = i + 1;
                }
                case '"' -> {
                    if (i > runStart) out.append(s, runStart, i);
                    out.append(isHtmlOrXhtml ? "&#34;" : "&quot;");
                    runStart = i + 1;
                }
                case 13 -> {
                    if (i > runStart) out.append(s, runStart, i);
                    out.append("&#xD;");
                    runStart = i + 1;
                }
                case 10 -> {
                    if (i > runStart) out.append(s, runStart, i);
                    out.append("&#xA;");
                    runStart = i + 1;
                }
                case 9 -> {
                    if (i > runStart) out.append(s, runStart, i);
                    out.append("&#x9;");
                    runStart = i + 1;
                }
                default -> {
                    if (cp > maxEnc || (hasCustomEncoder && !canEncodeWithEncoder(cp))) {
                        if (i > runStart) out.append(s, runStart, i);
                        appendHexCharRef(out, cp, HEX_UPPER);
                        runStart = i + charCount;
                    } else if (cp < 0x20 || (cp >= 0x7F && cp <= 0x9F)) {
                        if (i > runStart) out.append(s, runStart, i);
                        appendDecimalCharRef(out, cp);
                        runStart = i + charCount;
                    }
                }
            }
            i += charCount;
        }
        if (runStart < end) {
            out.append(s, runStart, end);
        }
    }

    private void flushAttributeChars(Appendable out, OutputProperties properties, char[] buf, int start, int end)
            throws IOException {
        String method = properties.method();
        boolean isXml11 = "1.1".equals(properties.version());
        boolean isXml = "xml".equalsIgnoreCase(method) || "adaptive".equalsIgnoreCase(method);
        boolean isHtmlOrXhtml = HtmlSerializationSupport.isHtmlOrXhtml(properties);
        boolean hasCustomEncoder = this.charsetEncoder != null;
        int maxEnc = this.maxEncodableChar;

        int runStart = start;
        int i = start;
        while (i < end) {
            char c = buf[i];
            if (c >= 0x20 && c < 0x7F && c != '<' && c != '>' && c != '&' && c != '"'
                    && (!hasCustomEncoder || charsetEncoder.canEncode(c))) {
                i++;
                continue;
            }
            int cp;
            int charCount;
            if (Character.isHighSurrogate(c) && i + 1 < end && Character.isLowSurrogate(buf[i + 1])) {
                cp = Character.toCodePoint(c, buf[i + 1]);
                charCount = 2;
            } else {
                cp = c;
                charCount = 1;
            }
            if (isXml && isXmlControlCharHandled(cp, isXml11)) {
                writeChars(out, buf, runStart, i - runStart);
                appendDecimalCharRef(out, cp);
                i += charCount;
                runStart = i;
                continue;
            }
            switch (cp) {
                case '<' -> { writeChars(out, buf, runStart, i - runStart); out.append("&lt;"); runStart = i + 1; }
                case '>' -> { writeChars(out, buf, runStart, i - runStart); out.append("&gt;"); runStart = i + 1; }
                case '&' -> { writeChars(out, buf, runStart, i - runStart); out.append("&amp;"); runStart = i + 1; }
                case '"' -> { writeChars(out, buf, runStart, i - runStart); out.append(isHtmlOrXhtml ? "&#34;" : "&quot;"); runStart = i + 1; }
                case 13 -> { writeChars(out, buf, runStart, i - runStart); out.append("&#xD;"); runStart = i + 1; }
                case 10 -> { writeChars(out, buf, runStart, i - runStart); out.append("&#xA;"); runStart = i + 1; }
                case 9 -> { writeChars(out, buf, runStart, i - runStart); out.append("&#x9;"); runStart = i + 1; }
                default -> {
                    if (cp > maxEnc || (hasCustomEncoder && !canEncodeWithEncoder(cp))) {
                        writeChars(out, buf, runStart, i - runStart);
                        appendHexCharRef(out, cp, HEX_UPPER);
                        runStart = i + charCount;
                    } else if (cp < 0x20 || (cp >= 0x7F && cp <= 0x9F)) {
                        writeChars(out, buf, runStart, i - runStart);
                        appendDecimalCharRef(out, cp);
                        runStart = i + charCount;
                    }
                }
            }
            i += charCount;
        }
        writeChars(out, buf, runStart, end - runStart);
    }

    private static boolean isXmlControlCharHandled(int cp, boolean isXml11) {
        if (!isXml11) {
            if (cp < 0x20 && cp != 9 && cp != 10 && cp != 13) {
                throw new DynamicError("SERE0006", "Character 0x" + Integer.toHexString(cp) + " is not allowed in XML 1.0");
            }
            return false;
        }
        return (cp >= 1 && cp <= 0x1F && cp != 9 && cp != 10 && cp != 13)
                || (cp >= 0x7F && cp <= 0x84) || cp == 0x85
                || (cp >= 0x86 && cp <= 0x9F) || cp == 0x2028;
    }

    static boolean isPureAscii(CharSequence cs, int start, int end) {
        if (cs instanceof CharSequenceSlice slice) {
            char[] buf = slice.buffer();
            int off = slice.offset();
            for (int i = off + start, lim = off + end; i < lim; i++) {
                if (buf[i] >= 0x80) {
                    return false;
                }
            }
            return true;
        }
        for (int i = start; i < end; i++) {
            if (cs.charAt(i) >= 0x80) {
                return false;
            }
        }
        return true;
    }

    static void appendHexCharRef(Appendable out, int cp, char[] hexDigits) throws IOException {
        out.append("&#x");
        if (cp == 0) {
            out.append('0');
        } else {
            int shift = (31 - Integer.numberOfLeadingZeros(cp)) & ~3;
            for (; shift >= 0; shift -= 4) {
                out.append(hexDigits[(cp >>> shift) & 0xF]);
            }
        }
        out.append(';');
    }

    static void appendDecimalCharRef(Appendable out, int cp) throws IOException {
        out.append("&#");
        if (cp < 10) {
            out.append((char) ('0' + cp));
        } else if (cp < 100) {
            out.append((char) ('0' + (cp / 10)));
            out.append((char) ('0' + (cp % 10)));
        } else if (cp < 1000) {
            out.append((char) ('0' + (cp / 100)));
            out.append((char) ('0' + ((cp / 10) % 10)));
            out.append((char) ('0' + (cp % 10)));
        } else {
            int div = 1000;
            while (div <= cp / 10) {
                div *= 10;
            }
            int rem = cp;
            while (div > 0) {
                out.append((char) ('0' + (rem / div)));
                rem %= div;
                div /= 10;
            }
        }
        out.append(';');
    }
}
