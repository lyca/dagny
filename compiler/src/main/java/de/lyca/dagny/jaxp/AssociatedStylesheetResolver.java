// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.loader.SafeHttpLoader;
import de.lyca.dagny.runtime.loader.WoodstoxFactoryCache;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import org.codehaus.stax2.XMLInputFactory2;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

import javax.xml.stream.XMLEventReader;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import javax.xml.stream.events.ProcessingInstruction;
import javax.xml.stream.events.XMLEvent;
import javax.xml.transform.Source;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.URIResolver;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stax.StAXSource;
import javax.xml.transform.stream.StreamSource;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Resolves {@code <?xml-stylesheet ...?>} processing instructions in an XML document prolog
 * per W3C <em>Associating Style Sheets with XML documents 1.0</em> and JAXP
 * {@link javax.xml.transform.TransformerFactory#getAssociatedStylesheet}, enforcing
 * {@link XmlSecurityPolicy} and {@link URIResolver}.
 */
final class AssociatedStylesheetResolver {

    private static final String XML_STYLESHEET_TARGET = "xml-stylesheet";

    private AssociatedStylesheetResolver() {}

    static Source resolve(
            Source source, String media, String title, String charset,
            URIResolver uriResolver, XmlSecurityPolicy securityPolicy)
            throws TransformerConfigurationException {
        if (source == null) {
            throw new TransformerConfigurationException("Source must not be null");
        }
        XmlSecurityPolicy policy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
        List<String> rawPis = extractPrologStylesheetPis(source, policy);
        if (rawPis.isEmpty()) {
            return null;
        }
        List<String> matchedHrefs = filterMatchingHrefs(rawPis, media, title, charset);
        if (matchedHrefs.isEmpty()) {
            return null;
        }
        String baseUri = source.getSystemId();
        List<String> resolvedUris = new ArrayList<>(matchedHrefs.size());
        for (String href : matchedHrefs) {
            String resolved = resolveHref(href, baseUri);
            enforceStylesheetPolicy(resolved, policy);
            resolvedUris.add(resolved);
        }
        if (matchedHrefs.size() == 1) {
            if (uriResolver != null) {
                try {
                    Source custom = uriResolver.resolve(matchedHrefs.getFirst(), baseUri);
                    if (custom != null) return custom;
                } catch (Exception e) {
                    throw new TransformerConfigurationException(
                            "URIResolver failed for associated stylesheet '" + matchedHrefs.getFirst() + "'", e);
                }
            }
            return new StreamSource(resolvedUris.getFirst());
        }
        StringBuilder wrapper = new StringBuilder(256);
        wrapper.append("<xsl:stylesheet version=\"3.0\" xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\">\n");
        for (int i = 0; i < matchedHrefs.size(); i++) {
            String importHref = uriResolver != null ? matchedHrefs.get(i) : resolvedUris.get(i);
            wrapper.append("  <xsl:import href=\"").append(escapeXmlAttr(importHref)).append("\"/>\n");
        }
        wrapper.append("</xsl:stylesheet>\n");
        return new StreamSource(new StringReader(wrapper.toString()), baseUri);
    }

    private static List<String> filterMatchingHrefs(
            List<String> rawPis, String media, String title, String charset) {
        List<String> matched = new ArrayList<>();
        String preferredTitle = null;
        for (String data : rawPis) {
            Map<String, String> attrs = parsePseudoAttributes(data);
            if (attrs == null) continue;
            String href = attrs.get("href");
            if (href == null || href.isEmpty()) continue;
            String type = attrs.get("type");
            if (type != null && !isSupportedXsltType(type)) continue;
            String alternate = attrs.get("alternate");
            if (alternate != null && !"yes".equals(alternate) && !"no".equals(alternate)) continue;
            boolean isAlternate = "yes".equals(alternate);
            String piTitle = attrs.get("title");
            if (isAlternate && (piTitle == null || piTitle.isEmpty())) continue;
            if (media != null && !matchesMedia(attrs.get("media"), media)) continue;
            if (charset != null) {
                String piCharset = attrs.get("charset");
                if (piCharset == null || !piCharset.trim().equalsIgnoreCase(charset.trim())) continue;
            }
            if (title != null) {
                if (!title.equals(piTitle)) continue;
            } else {
                if (isAlternate) continue;
                if (piTitle != null && !piTitle.isEmpty()) {
                    if (preferredTitle == null) preferredTitle = piTitle;
                    else if (!preferredTitle.equals(piTitle)) continue;
                }
            }
            matched.add(href);
        }
        return matched;
    }

    private static List<String> extractPrologStylesheetPis(Source source, XmlSecurityPolicy policy)
            throws TransformerConfigurationException {
        try {
            if (source instanceof DOMSource domSource) {
                if (domSource.getNode() != null) return extractFromDom(domSource.getNode());
                return isNonEmpty(domSource.getSystemId()) ? extractFromSystemId(domSource.getSystemId(), policy) : List.of();
            }
            if (source instanceof StAXSource staxSource) {
                if (staxSource.getXMLStreamReader() != null) return extractFromStreamReader(staxSource.getXMLStreamReader(), policy);
                if (staxSource.getXMLEventReader() != null) return extractFromEventReader(staxSource.getXMLEventReader(), policy);
                throw new TransformerConfigurationException("StAXSource has no XMLStreamReader or XMLEventReader");
            }
            if (source instanceof StreamSource ss) {
                return extractFromStreamOrInput(ss.getReader(), ss.getInputStream(), ss.getSystemId(), policy);
            }
            if (source instanceof SAXSource sax) {
                InputSource is = sax.getInputSource();
                if (is != null) {
                    String sysId = is.getSystemId() != null ? is.getSystemId() : sax.getSystemId();
                    return extractFromStreamOrInput(is.getCharacterStream(), is.getByteStream(), sysId, policy);
                }
                return isNonEmpty(sax.getSystemId()) ? extractFromSystemId(sax.getSystemId(), policy) : List.of();
            }
            throw new TransformerConfigurationException("Unsupported JAXP Source type: " + source.getClass().getName());
        } catch (TransformerConfigurationException e) {
            throw e;
        } catch (Exception e) {
            throw new TransformerConfigurationException(
                    "Failed to read associated stylesheet processing instructions: " + e.getMessage(), e);
        }
    }

    private static List<String> extractFromDom(Node node) {
        if (!(node instanceof Document doc)) return List.of();
        List<String> pis = new ArrayList<>();
        for (Node child = doc.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getNodeType() == Node.ELEMENT_NODE) break;
            if (child.getNodeType() == Node.PROCESSING_INSTRUCTION_NODE && XML_STYLESHEET_TARGET.equals(child.getNodeName())) {
                pis.add(child.getNodeValue());
            }
        }
        return pis;
    }

    private static List<String> extractFromStreamOrInput(
            Reader reader, InputStream stream, String systemId, XmlSecurityPolicy policy) throws Exception {
        XMLInputFactory2 factory = WoodstoxFactoryCache.forTree(policy);
        if (reader != null) {
            XMLStreamReader sr = systemId != null
                    ? factory.createXMLStreamReader(systemId, reader) : factory.createXMLStreamReader(reader);
            return readPrologAndClose(sr, policy);
        }
        if (stream != null) {
            XMLStreamReader sr = systemId != null
                    ? factory.createXMLStreamReader(systemId, stream) : factory.createXMLStreamReader(stream);
            return readPrologAndClose(sr, policy);
        }
        return isNonEmpty(systemId) ? extractFromSystemId(systemId, policy) : List.of();
    }

    private static List<String> extractFromSystemId(String systemId, XmlSecurityPolicy policy) throws Exception {
        String scheme = extractScheme(systemId);
        if (!policy.allowsExternalResource(scheme)) {
            throw new TransformerConfigurationException(
                    "External resource access with protocol '" + scheme + "' is disallowed by XmlSecurityPolicy: " + systemId);
        }
        XMLInputFactory2 factory = WoodstoxFactoryCache.forTree(policy);
        if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
            try (InputStream in = SafeHttpLoader.openStream(URI.create(systemId), policy)) {
                return readPrologAndClose(factory.createXMLStreamReader(systemId, in), policy);
            }
        }
        if ("file".equalsIgnoreCase(scheme)) {
            Path path = systemId.regionMatches(true, 0, "file:", 0, 5) ? Path.of(URI.create(systemId)) : Path.of(systemId);
            try (InputStream in = Files.newInputStream(path)) {
                return readPrologAndClose(factory.createXMLStreamReader(path.toUri().toASCIIString(), in), policy);
            }
        }
        throw new TransformerConfigurationException("Unsupported URI scheme for XML source: " + scheme);
    }

    private static List<String> readPrologAndClose(XMLStreamReader sr, XmlSecurityPolicy policy) throws Exception {
        try {
            return extractFromStreamReader(sr, policy);
        } finally {
            try { sr.close(); } catch (XMLStreamException ignored) {}
        }
    }

    private static List<String> extractFromStreamReader(XMLStreamReader sr, XmlSecurityPolicy policy)
            throws XMLStreamException, TransformerConfigurationException {
        if (sr.getEventType() == XMLStreamConstants.START_ELEMENT) return List.of();
        List<String> pis = new ArrayList<>();
        while (sr.hasNext()) {
            int ev = sr.next();
            if (ev == XMLStreamConstants.START_ELEMENT || ev == XMLStreamConstants.END_DOCUMENT) break;
            if (ev == XMLStreamConstants.PROCESSING_INSTRUCTION && XML_STYLESHEET_TARGET.equals(sr.getPITarget())) {
                pis.add(sr.getPIData());
            } else if (ev == XMLStreamConstants.ENTITY_REFERENCE && !policy.allowsAnyExternalDtd()) {
                throw new TransformerConfigurationException(
                        "External entity reference '&" + sr.getLocalName() + ";' is disallowed by XmlSecurityPolicy");
            }
        }
        return pis;
    }

    private static List<String> extractFromEventReader(XMLEventReader er, XmlSecurityPolicy policy)
            throws XMLStreamException, TransformerConfigurationException {
        List<String> pis = new ArrayList<>();
        while (er.hasNext()) {
            XMLEvent peek = er.peek();
            if (peek == null || peek.isStartElement() || peek.isEndDocument()) break;
            XMLEvent ev = er.nextEvent();
            if (ev.isProcessingInstruction()) {
                ProcessingInstruction pi = (ProcessingInstruction) ev;
                if (XML_STYLESHEET_TARGET.equals(pi.getTarget())) pis.add(pi.getData());
            } else if (ev.isEntityReference() && !policy.allowsAnyExternalDtd()) {
                throw new TransformerConfigurationException("External entity reference is disallowed by XmlSecurityPolicy");
            }
        }
        return pis;
    }

    static Map<String, String> parsePseudoAttributes(String data) {
        if (data == null) return Map.of();
        int len = data.length();
        int i = skipWs(data, 0);
        Map<String, String> attrs = new LinkedHashMap<>();
        while (i < len) {
            int nameStart = i;
            if (!isNameStart(data.charAt(i))) return null;
            for (i++; i < len && isNameChar(data.charAt(i)); i++) {}
            String name = data.substring(nameStart, i);
            if (attrs.containsKey(name)) return null;
            i = skipWs(data, i);
            if (i >= len || data.charAt(i) != '=') return null;
            i = skipWs(data, i + 1);
            if (i >= len || (data.charAt(i) != '"' && data.charAt(i) != '\'')) return null;
            char quote = data.charAt(i++);
            StringBuilder value = new StringBuilder();
            boolean closed = false;
            while (i < len) {
                char c = data.charAt(i++);
                if (c == quote) { closed = true; break; }
                if (c == '<') return null;
                if (c == '&') {
                    int semi = data.indexOf(';', i);
                    if (semi < 0 || !appendEntityRef(data.substring(i, semi), value)) return null;
                    i = semi + 1;
                } else {
                    value.append(c);
                }
            }
            if (!closed) return null;
            attrs.put(name, value.toString());
            int afterWs = skipWs(data, i);
            if (afterWs < len && afterWs == i) return null;
            i = afterWs;
        }
        return attrs;
    }

    private static boolean appendEntityRef(String ref, StringBuilder out) {
        return switch (ref) {
            case "amp" -> { out.append('&'); yield true; }
            case "lt" -> { out.append('<'); yield true; }
            case "gt" -> { out.append('>'); yield true; }
            case "quot" -> { out.append('"'); yield true; }
            case "apos" -> { out.append('\''); yield true; }
            default -> {
                if (!ref.startsWith("#")) yield false;
                try {
                    int cp = (ref.length() > 1 && (ref.charAt(1) == 'x' || ref.charAt(1) == 'X'))
                            ? Integer.parseInt(ref.substring(2), 16) : Integer.parseInt(ref.substring(1), 10);
                    if (!isValidXmlChar(cp)) yield false;
                    out.appendCodePoint(cp);
                    yield true;
                } catch (NumberFormatException e) {
                    yield false;
                }
            }
        };
    }

    private static boolean isValidXmlChar(int cp) {
        return cp == 0x9 || cp == 0xA || cp == 0xD
                || (cp >= 0x20 && cp <= 0xD7FF)
                || (cp >= 0xE000 && cp <= 0xFFFD)
                || (cp >= 0x10000 && cp <= 0x10FFFF);
    }

    private static boolean isSupportedXsltType(String rawType) {
        int semi = rawType.indexOf(';');
        String base = (semi >= 0 ? rawType.substring(0, semi) : rawType).trim().toLowerCase(Locale.ROOT);
        return "text/xsl".equals(base) || "text/xml".equals(base)
                || "application/xml".equals(base) || "application/xslt+xml".equals(base);
    }

    private static boolean matchesMedia(String piMedia, String requestedMedia) {
        if (piMedia == null || piMedia.isBlank()) return false;
        String target = requestedMedia.trim().toLowerCase(Locale.ROOT);
        for (String part : piMedia.split(",")) {
            String trimmed = part.trim().toLowerCase(Locale.ROOT);
            int end = 0;
            while (end < trimmed.length() && !Character.isWhitespace(trimmed.charAt(end)) && trimmed.charAt(end) != '(') {
                end++;
            }
            String token = trimmed.substring(0, end);
            if ("all".equals(token) || target.equals(token)) return true;
        }
        return false;
    }

    private static String resolveHref(String href, String baseUri) {
        if (!isNonEmpty(baseUri)) return href;
        try {
            URI base = (baseUri.contains("://") || baseUri.startsWith("file:") || baseUri.startsWith("urn:"))
                    ? URI.create(baseUri) : Path.of(baseUri).toUri();
            return base.resolve(href).toString();
        } catch (Exception ignored) {
            return href;
        }
    }

    private static void enforceStylesheetPolicy(String uriStr, XmlSecurityPolicy policy)
            throws TransformerConfigurationException {
        String scheme = extractScheme(uriStr);
        if (!policy.allowsExternalStylesheet(scheme)) {
            throw new TransformerConfigurationException(
                    "External stylesheet access with protocol '" + scheme + "' is disallowed by XmlSecurityPolicy: " + uriStr);
        }
    }

    private static String extractScheme(String uriStr) {
        try {
            String scheme = URI.create(uriStr).getScheme();
            if (isNonEmpty(scheme)) return scheme.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ignored) {}
        return "file";
    }

    private static String escapeXmlAttr(String s) {
        return s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static int skipWs(String s, int i) {
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t' || s.charAt(i) == '\r' || s.charAt(i) == '\n')) {
            i++;
        }
        return i;
    }

    private static boolean isNonEmpty(String s) { return s != null && !s.isEmpty(); }
    private static boolean isNameStart(char c) { return Character.isLetter(c) || c == '_' || c == ':'; }
    private static boolean isNameChar(char c) { return Character.isLetterOrDigit(c) || c == '_' || c == ':' || c == '-' || c == '.'; }
}
