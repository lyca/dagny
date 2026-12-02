// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;

import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runtime execution logic for {@code fn:unparsed-text}, {@code fn:unparsed-text-lines},
 * and {@code fn:unparsed-text-available}.
 */
public final class UnparsedTextRuntime {

    private static final Pattern XML_DECL_ENCODING = Pattern.compile("<\\?xml[^>]+encoding=[\"']([^\"']+)[\"']");
    private static final int HTTP_CONNECT_TIMEOUT_MS = 3000;
    private static final int HTTP_READ_TIMEOUT_MS = 5000;
    private static final int MAX_HTTP_REDIRECTS = 5;

    private UnparsedTextRuntime() {}

    public static String requireOptionalStringArg(Sequence seq, String fnName) {
        if (seq == null || seq.isEmpty()) {
            return null;
        }
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Expected at most one xs:string item for " + fnName);
        }
        return requireStringCompatible(seq.head(), fnName);
    }

    public static String requireEncodingArg(Sequence seq, String fnName) {
        if (seq == null || seq.size() != 1) {
            throw new XsltTypeError("XPTY0004", "Encoding argument to " + fnName + " must be a single xs:string");
        }
        return requireStringCompatible(seq.head(), fnName);
    }

    private static String requireStringCompatible(Item item, String fnName) {
        if (item instanceof StringValue || item instanceof UntypedAtomic || item instanceof AnyUriValue
                || item instanceof NodeItem || item instanceof StreamedNodeItem) {
            return item.stringValue();
        }
        throw new XsltTypeError("XPTY0004", "Expected xs:string argument for " + fnName + ", found " + item.getClass().getSimpleName());
    }

    public static Sequence unparsedText(String href, String encoding) {
        return unparsedText(Controller.current(), href, encoding);
    }

    public static Sequence unparsedText(Controller ctrl, String href, String encoding) {
        if (href == null) {
            return Sequence.empty();
        }
        return StringValue.of(readUnparsedText(ctrl, href, encoding));
    }

    public static Sequence unparsedTextLines(String href, String encoding) {
        return unparsedTextLines(Controller.current(), href, encoding);
    }

    public static Sequence unparsedTextLines(Controller ctrl, String href, String encoding) {
        if (href == null) {
            return Sequence.empty();
        }
        String content = readUnparsedText(ctrl, href, encoding);
        if (content.isEmpty()) {
            return Sequence.empty();
        }
        String[] lines = content.split("\\r\\n|\\r|\\n", -1);
        if (lines.length > 0 && lines[lines.length - 1].isEmpty()
                && (content.endsWith("\n") || content.endsWith("\r"))) {
            lines = Arrays.copyOf(lines, lines.length - 1);
        }
        Item[] items = new Item[lines.length];
        for (int i = 0; i < lines.length; i++) {
            items[i] = StringValue.of(lines[i]);
        }
        return Sequence.of(items);
    }

    public static Sequence unparsedTextAvailable(String href, String encoding) {
        return unparsedTextAvailable(Controller.current(), href, encoding);
    }

    public static Sequence unparsedTextAvailable(Controller ctrl, String href, String encoding) {
        if (href == null) {
            return BooleanValue.FALSE;
        }
        try {
            readUnparsedText(ctrl, href, encoding);
            return BooleanValue.TRUE;
        } catch (XsltDynamicError e) {
            return BooleanValue.FALSE;
        }
    }

    public static String readUnparsedText(Controller ctrl, String href, String encoding) {
        if (href.contains("#")) {
            throw new XsltDynamicError("FOUT1170", "href contains fragment identifier: " + href);
        }

        URI uri = resolveUri(ctrl, href);

        Charset explicitCharset = null;
        if (encoding != null) {
            if (encoding.isBlank()) {
                throw new XsltDynamicError("FOUT1190", "Unsupported encoding: " + encoding);
            }
            try {
                explicitCharset = Charset.forName(encoding);
            } catch (Exception e) {
                throw new XsltDynamicError("FOUT1190", "Unsupported encoding: " + encoding, e);
            }
        }

        if (ctrl != null) ctrl.checkReadUriAllowed(uri.toString());
        LoadedResource loaded = loadBytes(ctrl, href, uri);
        if (ctrl != null) ctrl.recordReadUri(uri.toString());
        Charset charset = explicitCharset != null ? explicitCharset : detectCharset(loaded.bytes(), loaded.externalEncoding());

        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);

        String text;
        try {
            text = decoder.decode(ByteBuffer.wrap(loaded.bytes())).toString();
        } catch (CharacterCodingException e) {
            throw new XsltDynamicError("FOUT1190", "Character decoding error with charset " + charset.name(), e);
        }

        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }

        validateXml10Characters(text);
        return text;
    }

    private static URI resolveUri(Controller ctrl, String href) {
        try {
            if (href.isEmpty()) {
                String base = DocumentRuntime.currentBaseUri(ctrl);
                if (base == null || base.isEmpty()) {
                    throw new XsltDynamicError("FOUT1170", "Empty href with undefined base URI");
                }
                int hash = base.indexOf('#');
                String cleanBase = hash >= 0 ? base.substring(0, hash) : base;
                return URI.create(cleanBase);
            }
            URI rawUri = URI.create(href);
            if (!rawUri.isAbsolute()) {
                String base = DocumentRuntime.currentBaseUri(ctrl);
                if (base != null && !base.isEmpty()) {
                    return URI.create(base).resolve(rawUri);
                }
            }
            return rawUri;
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FOUT1170", "Invalid URI: " + href, e);
        }
    }

    private record LoadedResource(byte[] bytes, String externalEncoding) {}

    private static LoadedResource loadBytes(Controller ctrl, String href, URI uri) {
        Controller.ResourceMapping mapping = findResourceMapping(ctrl, uri, href);
        try {
            if (mapping != null && mapping.filePath() != null) {
                Path path = mapping.filePath();
                if (!Files.exists(path) || !Files.isRegularFile(path) || !Files.isReadable(path)) {
                    throw new XsltDynamicError("FOUT1170", "Mapped resource file not found or unreadable: " + path);
                }
                return new LoadedResource(Files.readAllBytes(path), mapping.encoding());
            }
            String scheme = uri.getScheme();
            if (scheme != null && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
                return loadHttpBytes(uri);
            }
            File file = "file".equalsIgnoreCase(scheme)
                    ? new File(uri)
                    : new File(uri.getPath() != null ? uri.getPath() : uri.toString());
            if (!file.exists() || !file.isFile() || !file.canRead()) {
                throw new XsltDynamicError("FOUT1170", "File not found or cannot be read: " + file.getAbsolutePath());
            }
            return new LoadedResource(Files.readAllBytes(file.toPath()), null);
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FOUT1170", "Error reading resource: " + href, e);
        }
    }

    private static LoadedResource loadHttpBytes(URI startUri) {
        URI current = startUri;
        for (int i = 0; i < MAX_HTTP_REDIRECTS; i++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) current.toURL().openConnection();
                conn.setConnectTimeout(HTTP_CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(HTTP_READ_TIMEOUT_MS);
                conn.setInstanceFollowRedirects(false);
                int status = conn.getResponseCode();
                if (status >= 300 && status < 400) {
                    String location = conn.getHeaderField("Location");
                    if (location == null || location.isBlank()) {
                        throw new XsltDynamicError("FOUT1170", "HTTP redirect without Location: " + current);
                    }
                    current = current.resolve(location);
                    String nextScheme = current.getScheme();
                    if (nextScheme == null || (!nextScheme.equalsIgnoreCase("http") && !nextScheme.equalsIgnoreCase("https"))) {
                        throw new XsltDynamicError("FOUT1170", "Unsupported redirect scheme: " + current);
                    }
                    continue;
                }
                if (status < 200 || status >= 300) {
                    throw new XsltDynamicError("FOUT1170", "HTTP " + status + " reading resource: " + current);
                }
                String contentTypeEncoding = extractCharsetFromContentType(conn.getContentType());
                try (InputStream in = conn.getInputStream()) {
                    return new LoadedResource(in.readAllBytes(), contentTypeEncoding);
                }
            } catch (XsltDynamicError e) {
                throw e;
            } catch (Exception e) {
                throw new XsltDynamicError("FOUT1170", "Cannot read resource from URL: " + current, e);
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        throw new XsltDynamicError("FOUT1170", "Too many HTTP redirects reading resource: " + startUri);
    }

    public static Controller.ResourceMapping findResourceMapping(Controller ctrl, URI resolvedUri, String rawHref) {
        if (ctrl == null) {
            return null;
        }
        Controller.ResourceMapping m = ctrl.getResource(resolvedUri.toString());
        if (m != null) {
            return m;
        }
        String ascii = resolvedUri.toASCIIString();
        if (!ascii.equals(resolvedUri.toString())) {
            m = ctrl.getResource(ascii);
            if (m != null) {
                return m;
            }
        }
        return ctrl.getResource(rawHref);
    }

    private static String extractCharsetFromContentType(String contentType) {
        if (contentType == null) {
            return null;
        }
        for (String part : contentType.split(";")) {
            String trimmed = part.trim();
            if (trimmed.toLowerCase().startsWith("charset=")) {
                String cs = trimmed.substring("charset=".length()).trim();
                if (cs.startsWith("\"") && cs.endsWith("\"") && cs.length() >= 2) {
                    cs = cs.substring(1, cs.length() - 1);
                }
                return cs.isEmpty() ? null : cs;
            }
        }
        return null;
    }

    private static Charset detectCharset(byte[] rawBytes, String externalEncoding) {
        if (rawBytes.length >= 2 && rawBytes[0] == (byte) 0xFE && rawBytes[1] == (byte) 0xFF) {
            return StandardCharsets.UTF_16BE;
        }
        if (rawBytes.length >= 2 && rawBytes[0] == (byte) 0xFF && rawBytes[1] == (byte) 0xFE) {
            return StandardCharsets.UTF_16LE;
        }
        if (rawBytes.length >= 3 && rawBytes[0] == (byte) 0xEF && rawBytes[1] == (byte) 0xBB && rawBytes[2] == (byte) 0xBF) {
            return StandardCharsets.UTF_8;
        }
        if (externalEncoding != null && !externalEncoding.isBlank()) {
            try {
                return Charset.forName(externalEncoding);
            } catch (Exception e) {
                throw new XsltDynamicError("FOUT1190", "Unsupported external encoding: " + externalEncoding, e);
            }
        }
        String prefix = new String(rawBytes, 0, Math.min(rawBytes.length, 200), StandardCharsets.ISO_8859_1);
        Matcher m = XML_DECL_ENCODING.matcher(prefix);
        if (m.find()) {
            try {
                return Charset.forName(m.group(1));
            } catch (Exception e) {
                throw new XsltDynamicError("FOUT1190", "Unsupported declared XML encoding: " + m.group(1), e);
            }
        }
        return StandardCharsets.UTF_8;
    }

    private static void validateXml10Characters(String text) {
        int len = text.length();
        for (int i = 0; i < len; ) {
            char ch = text.charAt(i);
            int cp;
            if (Character.isHighSurrogate(ch)) {
                if (i + 1 >= len || !Character.isLowSurrogate(text.charAt(i + 1))) {
                    throw new XsltDynamicError("FOUT1190", "Illegal unpaired high surrogate in unparsed text");
                }
                cp = Character.toCodePoint(ch, text.charAt(i + 1));
                i += 2;
            } else if (Character.isLowSurrogate(ch)) {
                throw new XsltDynamicError("FOUT1190", "Illegal unpaired low surrogate in unparsed text");
            } else {
                cp = ch;
                i++;
            }
            if (!isValidXml10(cp)) {
                throw new XsltDynamicError("FOUT1190", "Illegal XML 1.0 character: code point U+" + Integer.toHexString(cp).toUpperCase());
            }
        }
    }

    private static boolean isValidXml10(int cp) {
        return cp == 0x9 || cp == 0xA || cp == 0xD
                || (cp >= 0x20 && cp <= 0xD7FF)
                || (cp >= 0xE000 && cp <= 0xFFFD)
                || (cp >= 0x10000 && cp <= 0x10FFFF);
    }
}
