// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.ResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.SerializationParameterParser;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.io.File;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

/**
 * Runtime execution logic for source documents (xsl:source-document, fn:doc),
 * result documents (xsl:result-document), and unparsed text functions.
 */
public final class DocumentRuntime {

    private DocumentRuntime() {}

    // --- Base URI Stack ---

    public static void pushBaseUri(String uri) {
        pushBaseUri(Controller.current(), uri);
    }

    public static void pushBaseUri(Controller ctrl, String uri) {
        if (ctrl != null && uri != null && !uri.isEmpty()) ctrl.pushBaseUri(uri);
    }

    public static void popBaseUri(String uri) {
        popBaseUri(Controller.current(), uri);
    }

    public static void popBaseUri(Controller ctrl, String uri) {
        if (ctrl != null && uri != null && !uri.isEmpty()) ctrl.popBaseUri(uri);
    }

    public static String currentBaseUri() {
        return currentBaseUri(Controller.current());
    }

    public static String currentBaseUri(Controller ctrl) {
        if (ctrl == null) ctrl = Controller.current();
        if (ctrl != null) {
            String base = ctrl.currentBaseUri();
            if (base != null && !base.isEmpty()) return base;
            CompiledStylesheet sheet = ctrl.activeCompiledStylesheet();
            if (sheet != null && sheet.baseUri() != null && !sheet.baseUri().isEmpty()) return sheet.baseUri();
        }
        return null;
    }

    // --- Source Document Loading & fn:doc ---

    public static NodeStore loadSourceDocument(String href) {
        return loadSourceDocument(Controller.current(), null, -1, href, null);
    }

    public static NodeStore loadSourceDocument(NodeStore currentStore, int currentContextNode, String hrefAvt, String baseUri) {
        return loadSourceDocument(Controller.current(), currentStore, currentContextNode, hrefAvt, baseUri);
    }

    public static NodeStore loadSourceDocument(Controller ctrl, NodeStore currentStore, int currentContextNode, String hrefAvt, String baseUri) {
        if (ctrl == null) ctrl = Controller.current();
        String href = ctrl != null ? ctrl.evaluateAvt(currentStore, currentContextNode, hrefAvt) : hrefAvt;
        return doLoadSourceDocument(ctrl, currentStore, href, baseUri);
    }

    public static NodeStore loadSourceDocumentResolved(NodeStore currentStore, int currentContextNode, String href, String baseUri) {
        return loadSourceDocumentResolved(Controller.current(), currentStore, href, baseUri);
    }

    public static NodeStore loadSourceDocumentResolved(Controller ctrl, NodeStore currentStore, String href, String baseUri) {
        return doLoadSourceDocument(ctrl != null ? ctrl : Controller.current(), currentStore, href, baseUri);
    }

    private static NodeStore doLoadSourceDocument(Controller ctrl, NodeStore currentStore, String href, String baseUri) {
        if (href == null || href.isEmpty()) {
            throw new XsltDynamicError("FODC0002", "Empty href for xsl:source-document");
        }
        if (href.contains("\\")) {
            throw new XsltDynamicError("FODC0005", "Invalid URI containing backslashes: " + href);
        }
        if (href.contains("#")) {
            throw new XsltDynamicError("FODC0005", "URI must not contain fragment identifier: " + href);
        }
        URI uri;
        try {
            URI rawUri = new URI(href);
            if (!rawUri.isAbsolute()) {
                if (baseUri != null && !baseUri.isEmpty()) {
                    URI base = new URI(baseUri);
                    uri = base.resolve(rawUri);
                } else {
                    String curBase = currentBaseUri(ctrl);
                    if (curBase != null && !curBase.isEmpty()) {
                        uri = new URI(curBase).resolve(rawUri);
                    } else {
                        uri = rawUri;
                    }
                }
            } else {
                uri = rawUri;
            }
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FODC0005", "Invalid URI: " + href, e);
        }

        if (ctrl != null) {
            String earlyUriKey = uri.toString();
            NodeStore earlyCachedDoc = ctrl.documentCache().get(earlyUriKey);
            if (earlyCachedDoc == null) {
                earlyCachedDoc = ctrl.documentCache().get(uri.toASCIIString());
            }
            if (earlyCachedDoc == null) {
                for (Map.Entry<String, NodeStore> entry : ctrl.documentCache().entrySet()) {
                    try {
                        if (Paths.get(uri).equals(Paths.get(new URI(entry.getKey())))) {
                            earlyCachedDoc = entry.getValue();
                            break;
                        }
                    } catch (Exception ignored) {}
                }
            }
            if (earlyCachedDoc != null) {
                ctrl.recordReadUri(earlyUriKey);
                return earlyCachedDoc;
            }
            ctrl.checkReadUriAllowed(earlyUriKey);
        }

        Path filePath = null;
        InputStream in = null;
        String systemId = uri.toString();
        try {
            Controller.ResourceMapping mapped = UnparsedTextRuntime.findResourceMapping(ctrl, uri, href);
            if (mapped != null && mapped.filePath() != null) {
                Path rp = mapped.filePath();
                if (!Files.exists(rp) || !Files.isReadable(rp) || Files.isDirectory(rp)) throw new XsltDynamicError("FODC0002", "Resource not found: " + rp);
                filePath = rp;
                systemId = rp.toUri().toASCIIString();
            } else if (uri.getScheme() == null || "file".equalsIgnoreCase(uri.getScheme())) {
                File file = "file".equalsIgnoreCase(uri.getScheme()) ? new File(uri) : new File(uri.getPath() != null ? uri.getPath() : uri.toString());
                if (!file.exists() || !file.canRead() || file.isDirectory()) throw new XsltDynamicError("FODC0002", "Resource not found or cannot be read: " + file.getAbsolutePath());
                filePath = file.toPath();
                systemId = file.toURI().toASCIIString();
            } else if ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) {
                in = uri.toURL().openStream();
            } else {
                throw new XsltDynamicError("FODC0002", "Unsupported URI scheme: " + uri.getScheme());
            }
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FODC0002", "Error retrieving resource: " + href, e);
        }

        String uriKey = uri.toString();
        if (ctrl != null) {
            NodeStore cachedDoc = ctrl.documentCache().get(uriKey);
            if (cachedDoc != null) {
                ctrl.recordReadUri(uriKey);
                return cachedDoc;
            }
        }

        WhitespaceFilter filter = null;
        if (ctrl != null) {
            CompiledStylesheet sheet = ctrl.activeCompiledStylesheet();
            if (sheet != null) {
                filter = sheet.getWhitespaceFilter();
            }
            if (filter == null) {
                filter = ctrl.getAttachment("whitespaceFilter");
            }
        }

        XmlTreeLoader loader = new XmlTreeLoader(resolveNamePool(ctrl, currentStore)).setSharedOffheapArena(ctrl != null);
        try {
            NodeStore loadedDoc;
            if (filePath != null) {
                loadedDoc = loader.loadNodeStore(filePath, filter);
            } else {
                try (InputStream stream = in) {
                    loadedDoc = loader.loadNodeStore(stream, filter, systemId);
                }
            }
            if (ctrl != null) {
                ctrl.trackResource(loadedDoc); ctrl.documentCache().put(uriKey, loadedDoc); ctrl.recordReadUri(uriKey);
            }
            return loadedDoc;
        } catch (Exception e) {
            throw new XsltDynamicError("FODC0002", "Failed to parse document: " + href, e);
        }
    }

    public static Sequence doc(String uri, NodeStore currentStore) {
        return doc(Controller.current(), uri, currentStore);
    }

    public static Sequence doc(Controller ctrl, String uri, NodeStore currentStore) {
        return doc(ctrl, uri, currentStore, null);
    }

    public static Sequence doc(Controller ctrl, String uri, NodeStore currentStore, String explicitBaseUri) {
        if (uri == null) return Sequence.empty();
        if (ctrl == null) ctrl = Controller.current();
        try {
            URI baseUri = null;
            String curBase = (explicitBaseUri != null && !explicitBaseUri.isEmpty()) ? explicitBaseUri : currentBaseUri(ctrl);
            if (curBase != null && !curBase.isEmpty()) {
                baseUri = DocumentUriHelper.resolveDocumentUri(null, curBase);
            }
            URI targetUri;
            if (uri.isEmpty()) {
                if (baseUri != null) {
                    targetUri = baseUri;
                } else {
                    if (ctrl != null) {
                        NodeStore sheetStore = ctrl.stylesheetStore();
                        if (sheetStore != null) {
                            return NodeItem.of(sheetStore, sheetStore.getDocumentNode());
                        }
                    }
                    NodeStore fallbackStore = TransformRuntime.getCurrentStylesheetStore();
                    if (fallbackStore != null) {
                        return NodeItem.of(fallbackStore, fallbackStore.getDocumentNode());
                    }
                    if (currentStore != null) {
                        return NodeItem.of(currentStore, currentStore.getDocumentNode());
                    }
                    return Sequence.empty();
                }
            } else {
                targetUri = DocumentUriHelper.stripFragment(DocumentUriHelper.resolveDocumentUri(baseUri, uri));
            }
            if (currentStore != null && currentStore.getDocumentUri() != null) {
                String curDocUri = currentStore.getDocumentUri();
                if (targetUri.toString().equals(curDocUri) || targetUri.toASCIIString().equals(curDocUri)) {
                    if (ctrl != null) ctrl.recordReadUri(targetUri.toString());
                    return NodeItem.of(currentStore, currentStore.getDocumentNode());
                }
                try {
                    if (Paths.get(targetUri).equals(Paths.get(new URI(curDocUri)))) {
                        if (ctrl != null) ctrl.recordReadUri(targetUri.toString());
                        return NodeItem.of(currentStore, currentStore.getDocumentNode());
                    }
                } catch (Exception ignored) {}
            }
            String cacheKey = targetUri.toString();
            if (ctrl != null) {
                NodeStore cached = ctrl.documentCache().get(cacheKey);
                if (cached == null) {
                    cached = ctrl.documentCache().get(targetUri.toASCIIString());
                }
                if (cached == null) {
                    for (Map.Entry<String, NodeStore> entry : ctrl.documentCache().entrySet()) {
                        try {
                            if (Paths.get(targetUri).equals(Paths.get(new URI(entry.getKey())))) {
                                cached = entry.getValue();
                                break;
                            }
                        } catch (Exception ignored) {}
                    }
                }
                if (cached != null) {
                    ctrl.recordReadUri(cacheKey);
                    return NodeItem.of(cached, cached.getDocumentNode());
                }
                ctrl.checkReadUriAllowed(cacheKey);
            }

            Path path;
            NodeStore loaded;
            WhitespaceFilter filter = ctrl != null && ctrl.activeCompiledStylesheet() != null
                    ? ctrl.activeCompiledStylesheet().getWhitespaceFilter() : null;
            if (filter == null && ctrl != null) filter = ctrl.getAttachment("whitespaceFilter");
            XmlTreeLoader loader = new XmlTreeLoader(resolveNamePool(ctrl, currentStore)).setSharedOffheapArena(ctrl != null);
            Controller.ResourceMapping mapped = UnparsedTextRuntime.findResourceMapping(ctrl, targetUri, uri);
            if (mapped != null && mapped.filePath() != null) {
                loaded = loader.loadNodeStore(mapped.filePath(), filter);
            } else if ("file".equalsIgnoreCase(targetUri.getScheme())) {
                path = Path.of(targetUri);
                if (!Files.exists(path)) {
                    String raw = targetUri.toString();
                    int pctHashIdx = raw.indexOf("%23");
                    if (pctHashIdx >= 0) {
                        Path altPath = Path.of(new URI(raw.substring(0, pctHashIdx)));
                        if (Files.exists(altPath)) {
                            path = altPath;
                        }
                    }
                }
                loaded = loader.loadNodeStore(path, filter);
            } else if (targetUri.getScheme() == null) {
                path = Path.of(targetUri.getPath());
                if (!Files.exists(path)) {
                    String p = targetUri.getPath();
                    int hashIdx = p.indexOf('#');
                    if (hashIdx >= 0) {
                        Path altPath = Path.of(p.substring(0, hashIdx));
                        if (Files.exists(altPath)) {
                            path = altPath;
                        }
                    }
                }
                loaded = loader.loadNodeStore(path, filter);
            } else {
                loaded = loader.loadNodeStore(targetUri.toURL().openStream(), filter, targetUri.toString());
            }
            if (ctrl != null) {
                ctrl.trackResource(loaded); ctrl.documentCache().put(cacheKey, loaded); ctrl.recordReadUri(cacheKey);
            }
            return NodeItem.of(loaded, loaded.getDocumentNode());
        } catch (Exception e) {
            if (e instanceof XsltDynamicError xde) {
                throw xde;
            }
            throw new XsltDynamicError("FODC0002", "Error retrieving resource: " + uri, e);
        }
    }

    // --- Result Document Management ---

    public static boolean isTemporaryOutputState() {
        return isTemporaryOutputState(Controller.current());
    }

    public static boolean isTemporaryOutputState(Controller ctrl) {
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        return ctrl != null && ctrl.temporaryOutputDepth() > 0;
    }

    public static Sequence currentResultDocument() {
        return currentResultDocument(Controller.current());
    }

    public static Sequence currentResultDocument(Controller ctrl) {
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        if (isTemporaryOutputState(ctrl)) {
            return Sequence.empty();
        }
        if (ctrl == null || ctrl.resultDocUriStack().isEmpty()) {
            String base = ctrl != null ? ctrl.baseOutputUri() : null;
            return base != null && !base.isEmpty() ? StringValue.of(base) : Sequence.empty();
        }
        String uri = ctrl.resultDocUriStack().peek();
        if (uri == null || uri.isEmpty()) {
            return Sequence.empty();
        }
        return StringValue.of(uri);
    }

    public static XmlSerializer pushResultDocument(
            XmlSerializer currentSerializer,
            NodeStore store,
            int contextNode,
            Object hrefAvt,
            String formatAvt,
            String methodAvt,
            String indentAvt,
            String omitXmlDeclAvt,
            String encodingAvt,
            String byteOrderMarkAvt,
            String cdataSectionElementsAvt,
            String doctypePublicAvt,
            String doctypeSystemAvt,
            String mediaTypeAvt,
            String standaloneAvt,
            String outputVersionAvt,
            String useCharacterMaps,
            String inScopeNsStr
    ) {
        return pushResultDocument(Controller.current(), currentSerializer, store, contextNode, hrefAvt, formatAvt, methodAvt, indentAvt,
                omitXmlDeclAvt, encodingAvt, byteOrderMarkAvt, cdataSectionElementsAvt, doctypePublicAvt, doctypeSystemAvt,
                mediaTypeAvt, standaloneAvt, outputVersionAvt, useCharacterMaps, inScopeNsStr, null, null);
    }

    public static XmlSerializer pushResultDocument(
            XmlSerializer currentSerializer,
            NodeStore store,
            int contextNode,
            Object hrefAvt,
            String formatAvt,
            String methodAvt,
            String indentAvt,
            String omitXmlDeclAvt,
            String encodingAvt,
            String byteOrderMarkAvt,
            String cdataSectionElementsAvt,
            String doctypePublicAvt,
            String doctypeSystemAvt,
            String mediaTypeAvt,
            String standaloneAvt,
            String outputVersionAvt,
            String useCharacterMaps,
            String inScopeNsStr,
            String htmlVersionAvt,
            String allowDuplicateNamesAvt
    ) {
        return pushResultDocument(Controller.current(), currentSerializer, store, contextNode, hrefAvt, formatAvt, methodAvt, indentAvt,
                omitXmlDeclAvt, encodingAvt, byteOrderMarkAvt, cdataSectionElementsAvt, doctypePublicAvt, doctypeSystemAvt,
                mediaTypeAvt, standaloneAvt, outputVersionAvt, useCharacterMaps, inScopeNsStr, htmlVersionAvt, allowDuplicateNamesAvt, null, null);
    }

    public static XmlSerializer pushResultDocument(
            XmlSerializer currentSerializer,
            NodeStore store,
            int contextNode,
            Object hrefAvt,
            String formatAvt,
            String methodAvt,
            String indentAvt,
            String omitXmlDeclAvt,
            String encodingAvt,
            String byteOrderMarkAvt,
            String cdataSectionElementsAvt,
            String doctypePublicAvt,
            String doctypeSystemAvt,
            String mediaTypeAvt,
            String standaloneAvt,
            String outputVersionAvt,
            String useCharacterMaps,
            String inScopeNsStr,
            String htmlVersionAvt,
            String allowDuplicateNamesAvt,
            String undeclarePrefixesAvt,
            String normalizationFormAvt
    ) {
        return pushResultDocument(Controller.current(), currentSerializer, store, contextNode, hrefAvt, formatAvt, methodAvt, indentAvt,
                omitXmlDeclAvt, encodingAvt, byteOrderMarkAvt, cdataSectionElementsAvt, doctypePublicAvt, doctypeSystemAvt,
                mediaTypeAvt, standaloneAvt, outputVersionAvt, useCharacterMaps, inScopeNsStr, htmlVersionAvt,
                allowDuplicateNamesAvt, undeclarePrefixesAvt, normalizationFormAvt, null, null);
    }

    public static XmlSerializer pushResultDocument(
            XmlSerializer currentSerializer,
            NodeStore store,
            int contextNode,
            String hrefAvt,
            String formatAvt,
            String methodAvt,
            String indentAvt,
            String omitXmlDeclAvt,
            String encodingAvt,
            String byteOrderMarkAvt,
            String cdataSectionElementsAvt,
            String doctypePublicAvt,
            String doctypeSystemAvt,
            String mediaTypeAvt,
            String standaloneAvt,
            String outputVersionAvt,
            String useCharacterMaps,
            String inScopeNsStr,
            String htmlVersionAvt,
            String allowDuplicateNamesAvt,
            String undeclarePrefixesAvt,
            String normalizationFormAvt,
            String escapeUriAttributesAvt,
            String includeContentTypeAvt
    ) {
        return pushResultDocument(currentSerializer, store, contextNode, (Object) hrefAvt, formatAvt, methodAvt, indentAvt,
                omitXmlDeclAvt, encodingAvt, byteOrderMarkAvt, cdataSectionElementsAvt, doctypePublicAvt, doctypeSystemAvt,
                mediaTypeAvt, standaloneAvt, outputVersionAvt, useCharacterMaps, inScopeNsStr, htmlVersionAvt,
                allowDuplicateNamesAvt, undeclarePrefixesAvt, normalizationFormAvt, escapeUriAttributesAvt, includeContentTypeAvt);
    }

    public static XmlSerializer pushResultDocument(
            XmlSerializer currentSerializer,
            NodeStore store,
            int contextNode,
            Object hrefAvt,
            String formatAvt,
            String methodAvt,
            String indentAvt,
            String omitXmlDeclAvt,
            String encodingAvt,
            String byteOrderMarkAvt,
            String cdataSectionElementsAvt,
            String doctypePublicAvt,
            String doctypeSystemAvt,
            String mediaTypeAvt,
            String standaloneAvt,
            String outputVersionAvt,
            String useCharacterMaps,
            String inScopeNsStr,
            String htmlVersionAvt,
            String allowDuplicateNamesAvt,
            String undeclarePrefixesAvt,
            String normalizationFormAvt,
            String escapeUriAttributesAvt,
            String includeContentTypeAvt
    ) {
        return pushResultDocument(Controller.current(), currentSerializer, store, contextNode, hrefAvt, formatAvt, methodAvt, indentAvt,
                omitXmlDeclAvt, encodingAvt, byteOrderMarkAvt, cdataSectionElementsAvt, doctypePublicAvt, doctypeSystemAvt,
                mediaTypeAvt, standaloneAvt, outputVersionAvt, useCharacterMaps, inScopeNsStr, htmlVersionAvt,
                allowDuplicateNamesAvt, undeclarePrefixesAvt, normalizationFormAvt, escapeUriAttributesAvt, includeContentTypeAvt, null, null);
    }

    public static XmlSerializer pushResultDocument(
            XmlSerializer currentSerializer,
            NodeStore store,
            int contextNode,
            Object hrefAvt,
            String formatAvt,
            String methodAvt,
            String indentAvt,
            String omitXmlDeclAvt,
            String encodingAvt,
            String byteOrderMarkAvt,
            String cdataSectionElementsAvt,
            String doctypePublicAvt,
            String doctypeSystemAvt,
            String mediaTypeAvt,
            String standaloneAvt,
            String outputVersionAvt,
            String useCharacterMaps,
            String inScopeNsStr,
            String htmlVersionAvt,
            String allowDuplicateNamesAvt,
            String undeclarePrefixesAvt,
            String normalizationFormAvt,
            String escapeUriAttributesAvt,
            String includeContentTypeAvt,
            String itemSeparatorAvt,
            String suppressIndentationAvt
    ) {
        return pushResultDocument(Controller.current(), currentSerializer, store, contextNode, hrefAvt, formatAvt, methodAvt, indentAvt,
                omitXmlDeclAvt, encodingAvt, byteOrderMarkAvt, cdataSectionElementsAvt, doctypePublicAvt, doctypeSystemAvt,
                mediaTypeAvt, standaloneAvt, outputVersionAvt, useCharacterMaps, inScopeNsStr, htmlVersionAvt,
                allowDuplicateNamesAvt, undeclarePrefixesAvt, normalizationFormAvt, escapeUriAttributesAvt, includeContentTypeAvt,
                itemSeparatorAvt, suppressIndentationAvt);
    }

    public static XmlSerializer pushResultDocument(
            Controller ctrl,
            XmlSerializer currentSerializer,
            NodeStore store,
            int contextNode,
            Object hrefAvt,
            String formatAvt,
            String methodAvt,
            String indentAvt,
            String omitXmlDeclAvt,
            String encodingAvt,
            String byteOrderMarkAvt,
            String cdataSectionElementsAvt,
            String doctypePublicAvt,
            String doctypeSystemAvt,
            String mediaTypeAvt,
            String standaloneAvt,
            String outputVersionAvt,
            String useCharacterMaps,
            String inScopeNsStr,
            String htmlVersionAvt,
            String allowDuplicateNamesAvt
    ) {
        return pushResultDocument(ctrl, currentSerializer, store, contextNode, hrefAvt, formatAvt, methodAvt, indentAvt,
                omitXmlDeclAvt, encodingAvt, byteOrderMarkAvt, cdataSectionElementsAvt, doctypePublicAvt, doctypeSystemAvt,
                mediaTypeAvt, standaloneAvt, outputVersionAvt, useCharacterMaps, inScopeNsStr, htmlVersionAvt, allowDuplicateNamesAvt, null, null);
    }

    public static XmlSerializer pushResultDocument(
            Controller ctrl,
            XmlSerializer currentSerializer,
            NodeStore store,
            int contextNode,
            Object hrefAvt,
            String formatAvt,
            String methodAvt,
            String indentAvt,
            String omitXmlDeclAvt,
            String encodingAvt,
            String byteOrderMarkAvt,
            String cdataSectionElementsAvt,
            String doctypePublicAvt,
            String doctypeSystemAvt,
            String mediaTypeAvt,
            String standaloneAvt,
            String outputVersionAvt,
            String useCharacterMaps,
            String inScopeNsStr,
            String htmlVersionAvt,
            String allowDuplicateNamesAvt,
            String undeclarePrefixesAvt,
            String normalizationFormAvt
    ) {
        return pushResultDocument(ctrl, currentSerializer, store, contextNode, hrefAvt, formatAvt, methodAvt, indentAvt,
                omitXmlDeclAvt, encodingAvt, byteOrderMarkAvt, cdataSectionElementsAvt, doctypePublicAvt, doctypeSystemAvt,
                mediaTypeAvt, standaloneAvt, outputVersionAvt, useCharacterMaps, inScopeNsStr, htmlVersionAvt,
                allowDuplicateNamesAvt, undeclarePrefixesAvt, normalizationFormAvt, null, null);
    }

    public static XmlSerializer pushResultDocument(
            Controller ctrl,
            XmlSerializer currentSerializer,
            NodeStore store,
            int contextNode,
            Object hrefAvt,
            String formatAvt,
            String methodAvt,
            String indentAvt,
            String omitXmlDeclAvt,
            String encodingAvt,
            String byteOrderMarkAvt,
            String cdataSectionElementsAvt,
            String doctypePublicAvt,
            String doctypeSystemAvt,
            String mediaTypeAvt,
            String standaloneAvt,
            String outputVersionAvt,
            String useCharacterMaps,
            String inScopeNsStr,
            String htmlVersionAvt,
            String allowDuplicateNamesAvt,
            String undeclarePrefixesAvt,
            String normalizationFormAvt,
            String escapeUriAttributesAvt,
            String includeContentTypeAvt
    ) {
        return pushResultDocument(ctrl, currentSerializer, store, contextNode, hrefAvt, formatAvt, methodAvt, indentAvt,
                omitXmlDeclAvt, encodingAvt, byteOrderMarkAvt, cdataSectionElementsAvt, doctypePublicAvt, doctypeSystemAvt,
                mediaTypeAvt, standaloneAvt, outputVersionAvt, useCharacterMaps, inScopeNsStr, htmlVersionAvt,
                allowDuplicateNamesAvt, undeclarePrefixesAvt, normalizationFormAvt, escapeUriAttributesAvt, includeContentTypeAvt,
                null, null);
    }

    public static XmlSerializer pushResultDocument(
            Controller ctrl,
            XmlSerializer currentSerializer,
            NodeStore store,
            int contextNode,
            Object hrefAvt,
            String formatAvt,
            String methodAvt,
            String indentAvt,
            String omitXmlDeclAvt,
            String encodingAvt,
            String byteOrderMarkAvt,
            String cdataSectionElementsAvt,
            String doctypePublicAvt,
            String doctypeSystemAvt,
            String mediaTypeAvt,
            String standaloneAvt,
            String outputVersionAvt,
            String useCharacterMaps,
            String inScopeNsStr,
            String htmlVersionAvt,
            String allowDuplicateNamesAvt,
            String undeclarePrefixesAvt,
            String normalizationFormAvt,
            String escapeUriAttributesAvt,
            String includeContentTypeAvt,
            String itemSeparatorAvt,
            String suppressIndentationAvt
    ) {
        Controller c = ctrl != null ? ctrl : Controller.current();
        return pushResultDocumentResolved(
                c,
                currentSerializer,
                evalAvtOpt(c, store, contextNode, hrefAvt),
                evalAvtOpt(c, store, contextNode, formatAvt),
                evalAvtOpt(c, store, contextNode, methodAvt),
                evalAvtOpt(c, store, contextNode, indentAvt),
                evalAvtOpt(c, store, contextNode, omitXmlDeclAvt),
                evalAvtOpt(c, store, contextNode, encodingAvt),
                evalAvtOpt(c, store, contextNode, byteOrderMarkAvt),
                evalAvtOpt(c, store, contextNode, cdataSectionElementsAvt),
                evalAvtOpt(c, store, contextNode, doctypePublicAvt),
                evalAvtOpt(c, store, contextNode, doctypeSystemAvt),
                evalAvtOpt(c, store, contextNode, mediaTypeAvt),
                evalAvtOpt(c, store, contextNode, standaloneAvt),
                evalAvtOpt(c, store, contextNode, outputVersionAvt),
                useCharacterMaps,
                inScopeNsStr,
                evalAvtOpt(c, store, contextNode, htmlVersionAvt),
                evalAvtOpt(c, store, contextNode, allowDuplicateNamesAvt),
                evalAvtOpt(c, store, contextNode, undeclarePrefixesAvt),
                evalAvtOpt(c, store, contextNode, normalizationFormAvt),
                evalAvtOpt(c, store, contextNode, escapeUriAttributesAvt),
                evalAvtOpt(c, store, contextNode, includeContentTypeAvt),
                itemSeparatorAvt != null ? evalAvtOpt(c, store, contextNode, itemSeparatorAvt) : null,
                suppressIndentationAvt != null ? evalAvtOpt(c, store, contextNode, suppressIndentationAvt) : null
        );
    }

    public static XmlSerializer pushResultDocumentResolved(
            Controller ctrl, XmlSerializer currentSerializer,
            String href, String format, String method, String indent, String omitXmlDecl,
            String encoding, String byteOrderMark, String cdataElementsStr, String doctypePublic,
            String doctypeSystem, String mediaType, String standalone, String outputVersion,
            String useCharacterMaps, String inScopeNsStr, String htmlVersion,
            String allowDuplicateNames, String undeclarePrefixes, String normalizationForm,
            String escapeUri, String includeContentType, String itemSeparator,
            String suppressIndentationStr
    ) {
        return pushResultDocumentResolved(ctrl, currentSerializer, href, format, method, indent, omitXmlDecl,
                encoding, byteOrderMark, cdataElementsStr, doctypePublic, doctypeSystem, mediaType, standalone,
                outputVersion, useCharacterMaps, inScopeNsStr, htmlVersion, allowDuplicateNames, undeclarePrefixes,
                normalizationForm, escapeUri, includeContentType, itemSeparator, suppressIndentationStr, null);
    }

    public static XmlSerializer pushResultDocumentResolved(
            Controller ctrl, XmlSerializer currentSerializer,
            String href, String format, String method, String indent, String omitXmlDecl,
            String encoding, String byteOrderMark, String cdataElementsStr, String doctypePublic,
            String doctypeSystem, String mediaType, String standalone, String outputVersion,
            String useCharacterMaps, String inScopeNsStr, String htmlVersion,
            String allowDuplicateNames, String undeclarePrefixes, String normalizationForm,
            String escapeUri, String includeContentType, String itemSeparator,
            String suppressIndentationStr, String[] extraOptions
    ) {
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        if ((currentSerializer != null && currentSerializer.isTemporaryOutputState()) || isTemporaryOutputState(ctrl)) {
            throw new XsltDynamicError("XTDE1480", "Cannot evaluate xsl:result-document in temporary output state");
        }
        if (href != null) href = href.trim();
        if (format != null) format = format.trim();

        Map<String, String> inScopeNs = new HashMap<>();
        if (inScopeNsStr != null && !inScopeNsStr.isBlank()) {
            for (String pair : inScopeNsStr.split(" ")) {
                int eq = pair.indexOf('=');
                if (eq >= 0) {
                    inScopeNs.put(pair.substring(0, eq), pair.substring(eq + 1));
                }
            }
        }

        OutputProperties baseProps = ctrl != null
                ? ctrl.resolveOutputProperties(format, inScopeNs, useCharacterMaps)
                : OutputProperties.DEFAULT;

        String paramDoc = extraOptions != null && extraOptions.length > 0 ? extraOptions[0] : null;
        String buildTree = extraOptions != null && extraOptions.length > 1 ? extraOptions[1] : null;
        String jsonNodeMethod = extraOptions != null && extraOptions.length > 2 ? extraOptions[2] : null;
        String staticBaseUri = extraOptions != null && extraOptions.length > 3 ? extraOptions[3] : null;
        OutputProperties effectiveProps = SerializationParameterParser.resolveResultDocumentProperties(
                ctrl, baseProps, format, inScopeNs,
                method, indent, omitXmlDecl, encoding, byteOrderMark, cdataElementsStr,
                doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, htmlVersion,
                allowDuplicateNames, undeclarePrefixes, normalizationForm, escapeUri, includeContentType,
                itemSeparator, suppressIndentationStr, paramDoc, buildTree, jsonNodeMethod, staticBaseUri
        );

        if (ctrl != null) {
            ctrl.serializerStack().push(currentSerializer);
        }
        if (href == null || href.isEmpty()) {
            XmlSerializer primary = ctrl != null ? ctrl.serializer() : null;
            if (primary == null) primary = currentSerializer;
            if ((ctrl != null && ctrl.primaryWrittenByResultDoc()) || (primary != null && primary.hasWrittenContent())) {
                throw new XsltDynamicError("XTDE1490", "Primary result destination has already received output or an xsl:result-document instruction has already written to it");
            }
            if (ctrl != null) ctrl.setPrimaryWrittenByResultDoc(true);
            if (primary != null) primary.setProperties(effectiveProps);
            if (ctrl != null) ctrl.resultDocUriStack().push("");
            return primary;
        } else {
            ResultDocumentHandler handler = ctrl != null ? ctrl.resultDocumentHandler() : null;
            if (handler == null) {
                handler = new InMemoryResultDocumentHandler();
                if (ctrl != null) ctrl.setResultDocumentHandler(handler);
            }
            try {
                String effectiveUri = href;
                try {
                    URI u = URI.create(href);
                    if (!u.isAbsolute()) {
                        String base = ctrl != null ? ctrl.baseOutputUri() : null;
                        if (base != null && !base.isEmpty()) {
                            effectiveUri = URI.create(base).resolve(u).toString();
                        }
                    }
                } catch (Exception ignored) {}

                if (ctrl != null) ctrl.recordWriteUri(effectiveUri);
                XmlSerializer secondary = handler.openResultDocument(effectiveUri, effectiveProps);
                if (ctrl != null) {
                    ctrl.resultDocUriStack().push(effectiveUri);
                    if (ctrl.currentTryScope() != null) ctrl.currentTryScope().recordOpenedResultDocument(effectiveUri);
                }
                return secondary;
            } catch (java.io.IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    public static XmlSerializer popResultDocument(XmlSerializer currentSerializer, NodeStore store, int contextNode, Object hrefAvt) {
        return popResultDocument(Controller.current(), currentSerializer, store, contextNode, hrefAvt);
    }

    public static XmlSerializer popResultDocument(Controller ctrl, XmlSerializer currentSerializer, NodeStore store, int contextNode, Object hrefAvt) {
        if (ctrl == null) ctrl = Controller.current();
        String uri = (ctrl != null && !ctrl.resultDocUriStack().isEmpty()) ? ctrl.resultDocUriStack().pop() : "";
        if (uri != null && !uri.isEmpty()) {
            ResultDocumentHandler handler = ctrl != null ? ctrl.resultDocumentHandler() : null;
            if (handler != null) {
                try {
                    handler.closeResultDocument(uri, currentSerializer);
                } catch (java.io.IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        } else {
            if (currentSerializer != null) {
                currentSerializer.ensureDocumentEnded();
                currentSerializer.setClosed(true);
            }
        }
        return (ctrl != null && !ctrl.serializerStack().isEmpty()) ? ctrl.serializerStack().pop() : currentSerializer;
    }

    public static XmlSerializer openResultDocument(NodeStore store, int contextNode, String hrefAvt, String format, String method, String indent, String omitXmlDecl, String encoding) {
        return openResultDocument(Controller.current(), store, contextNode, hrefAvt, format, method, indent, omitXmlDecl, encoding);
    }

    public static XmlSerializer openResultDocument(Controller ctrl, NodeStore store, int contextNode, String hrefAvt, String format, String method, String indent, String omitXmlDecl, String encoding) {
        if (ctrl == null) ctrl = Controller.current();
        String href = ctrl != null ? ctrl.evaluateAvt(store, contextNode, hrefAvt) : hrefAvt;
        OutputProperties baseProps = ctrl != null
                ? ctrl.resolveOutputProperties(format, Map.of(), null)
                : OutputProperties.DEFAULT;

        OutputProperties effectiveProps = SerializationParameterParser.resolveResultDocumentProperties(
                ctrl, baseProps, format, Map.of(), method, indent, omitXmlDecl, encoding,
                null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null);

        ResultDocumentHandler handler = ctrl != null ? ctrl.resultDocumentHandler() : null;
        if (handler == null) {
            handler = new InMemoryResultDocumentHandler();
            if (ctrl != null) ctrl.setResultDocumentHandler(handler);
        }
        String effectiveUri = href;
        try {
            URI u = URI.create(href);
            if (!u.isAbsolute() && ctrl != null && ctrl.baseOutputUri() != null && !ctrl.baseOutputUri().isEmpty()) {
                effectiveUri = URI.create(ctrl.baseOutputUri()).resolve(u).toString();
            }
        } catch (Exception ignored) {}
        if (ctrl != null) {
            ctrl.recordWriteUri(effectiveUri);
            if (ctrl.currentTryScope() != null) ctrl.currentTryScope().recordOpenedResultDocument(href);
        }
        try {
            return handler.openResultDocument(href, effectiveProps);
        } catch (java.io.IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // --- Helpers ---

    private static String evalAvtOpt(Controller ctrl, NodeStore store, int contextNode, Object avtPattern) {
        if (avtPattern == null) return null;
        return ctrl != null ? ctrl.evaluateAvt(store, contextNode, avtPattern) : avtPattern.toString();
    }

    private static NamePool resolveNamePool(Controller ctrl, NodeStore store) {
        NamePool cp = ctrl != null ? ctrl.namePool() : null;
        if (cp != null && cp != NamePool.getDefault() && !cp.isFrozen()) return cp;
        if (store != null && store.getNamePool() != null && !store.getNamePool().isFrozen()) return store.getNamePool();
        NodeStore init = ctrl != null ? ctrl.initialDocument() : null;
        if (init != null && init.getNamePool() != null && !init.getNamePool().isFrozen()) return init.getNamePool();
        return cp != null ? cp : NamePool.getDefault();
    }
}
