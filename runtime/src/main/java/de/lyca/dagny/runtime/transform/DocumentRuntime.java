package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.ResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.io.File;
import java.io.InputStream;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
        if (ctrl != null && uri != null && !uri.isEmpty()) {
            ctrl.pushBaseUri(uri);
        }
    }

    public static void popBaseUri(String uri) {
        popBaseUri(Controller.current(), uri);
    }

    public static void popBaseUri(Controller ctrl, String uri) {
        if (ctrl != null && uri != null && !uri.isEmpty()) {
            ctrl.popBaseUri(uri);
        }
    }

    public static String currentBaseUri() {
        return currentBaseUri(Controller.current());
    }

    public static String currentBaseUri(Controller ctrl) {
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        if (ctrl != null) {
            String base = ctrl.currentBaseUri();
            if (base != null && !base.isEmpty()) {
                return base;
            }
            CompiledStylesheet sheet = ctrl.activeCompiledStylesheet();
            if (sheet != null && sheet.baseUri() != null && !sheet.baseUri().isEmpty()) {
                return sheet.baseUri();
            }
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
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        String href = ctrl != null ? ctrl.evaluateAvt(currentStore, currentContextNode, hrefAvt) : hrefAvt;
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
                return earlyCachedDoc;
            }
        }

        Path filePath = null;
        InputStream in = null;
        String systemId = uri.toString();
        try {
            if (uri.getScheme() == null || "file".equalsIgnoreCase(uri.getScheme())) {
                File file;
                if ("file".equalsIgnoreCase(uri.getScheme())) {
                    file = new File(uri);
                } else {
                    file = new File(uri.getPath() != null ? uri.getPath() : uri.toString());
                }
                if (!file.exists() || !file.canRead() || file.isDirectory()) {
                    throw new XsltDynamicError("FODC0002", "Resource not found or cannot be read: " + file.getAbsolutePath());
                }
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

        XmlTreeLoader loader = new XmlTreeLoader(resolveNamePool(ctrl, currentStore));
        try {
            NodeStore loadedDoc;
            if (filePath != null) {
                loadedDoc = loader.load(filePath, filter);
            } else {
                try (InputStream stream = in) {
                    loadedDoc = loader.load(stream, filter, systemId);
                }
            }
            if (ctrl != null) {
                ctrl.documentCache().put(uriKey, loadedDoc);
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
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        try {
            URI baseUri = null;
            String curBase = (explicitBaseUri != null && !explicitBaseUri.isEmpty()) ? explicitBaseUri : currentBaseUri(ctrl);
            if (curBase != null && !curBase.isEmpty()) {
                baseUri = new URI(curBase);
            }
            URI targetUri;
            if (uri.isEmpty()) {
                if (baseUri != null) {
                    targetUri = baseUri;
                } else {
                    if (ctrl != null) {
                        NodeStore sheetStore = ctrl.stylesheetStore();
                        if (sheetStore instanceof FlatNodeStore fns) {
                            return NodeItem.of(fns, fns.getDocumentNode());
                        }
                    }
                    FlatNodeStore fallbackStore = TransformRuntime.getCurrentStylesheetStore();
                    if (fallbackStore != null) {
                        return NodeItem.of(fallbackStore, fallbackStore.getDocumentNode());
                    }
                    if (currentStore instanceof FlatNodeStore fns) {
                        return NodeItem.of(fns, fns.getDocumentNode());
                    }
                    return Sequence.empty();
                }
            } else {
                targetUri = baseUri != null ? baseUri.resolve(uri) : new URI(uri);
                if (targetUri.getRawFragment() != null) {
                    String s = targetUri.toString();
                    int hashIdx = s.indexOf('#');
                    if (hashIdx >= 0) {
                        targetUri = new URI(s.substring(0, hashIdx));
                    }
                }
            }
            if (currentStore instanceof FlatNodeStore fns && fns.getDocumentUri() != null) {
                if (targetUri.toString().equals(fns.getDocumentUri()) || targetUri.toASCIIString().equals(fns.getDocumentUri())) {
                    return NodeItem.of(fns, fns.getDocumentNode());
                }
                try {
                    if (Paths.get(targetUri).equals(Paths.get(new URI(fns.getDocumentUri())))) {
                        return NodeItem.of(fns, fns.getDocumentNode());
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
                if (cached instanceof FlatNodeStore fns) {
                    return NodeItem.of(fns, fns.getDocumentNode());
                }
            }

            Path path;
            FlatNodeStore loaded;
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
            XmlTreeLoader loader = new XmlTreeLoader(resolveNamePool(ctrl, currentStore));
            if ("file".equalsIgnoreCase(targetUri.getScheme())) {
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
                loaded = loader.load(path, filter);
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
                loaded = loader.load(path, filter);
            } else {
                loaded = loader.load(targetUri.toURL().openStream(), filter, targetUri.toString());
            }
            if (ctrl != null) {
                ctrl.documentCache().put(cacheKey, loaded);
            }
            return NodeItem.of(loaded, loaded.getDocumentNode());
        } catch (Exception e) {
            if (e instanceof XsltDynamicError xde) {
                throw xde;
            }
            throw new XsltDynamicError("FODC0002", "Error retrieving resource: " + uri, e);
        }
    }

    public static NodeStore loadXmlFragment(String xmlFragment) throws Exception {
        return loadXmlFragment(Controller.current(), xmlFragment);
    }

    public static NodeStore loadXmlFragment(Controller ctrl, String xmlFragment) throws Exception {
        if (ctrl == null) {
            ctrl = Controller.current();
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
        String baseUri = currentBaseUri(ctrl);
        String xml = xmlFragment.startsWith("<?xml") ? xmlFragment : "<?xml version=\"1.1\" encoding=\"UTF-8\"?>\n" + xmlFragment;
        XmlTreeLoader fragLoader = new XmlTreeLoader(resolveNamePool(ctrl, null));
        try {
            return fragLoader.load(new StringReader(xml), filter, null, baseUri);
        } catch (Exception e) {
            String wrapped = "<?xml version=\"1.1\" encoding=\"UTF-8\"?>\n<_dagny_wrap>" + xmlFragment + "</_dagny_wrap>";
            NodeStore wrapStore = fragLoader.load(new StringReader(wrapped), filter, null, baseUri);
            int wrapElem = wrapStore.getFirstChild(wrapStore.getDocumentNode());
            while (wrapElem != -1 && wrapStore.getNodeKind(wrapElem) != NodeKind.ELEMENT) {
                wrapElem = wrapStore.getNextSibling(wrapElem);
            }
            if (wrapElem == -1) return wrapStore;

            FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(wrapStore.getNamePool());
            if (baseUri != null) {
                builder.setBaseUri(baseUri);
            }
            builder.startDocument();
            for (int child = wrapStore.getFirstChild(wrapElem); child != -1; child = wrapStore.getNextSibling(child)) {
                CopyRuntime.copyNodeToBuilder(wrapStore, child, builder);
            }
            builder.endDocument();
            return builder.build();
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
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        if (currentSerializer != null && currentSerializer.hasAsType() || isTemporaryOutputState(ctrl)) {
            throw new XsltDynamicError("XTDE1480", "Cannot evaluate xsl:result-document in temporary output state");
        }

        String href = evalAvtOpt(ctrl, store, contextNode, hrefAvt);
        if (href != null) href = href.trim();

        String format = evalAvtOpt(ctrl, store, contextNode, formatAvt);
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

        String method = evalAvtOpt(ctrl, store, contextNode, methodAvt);
        String indent = evalAvtOpt(ctrl, store, contextNode, indentAvt);
        String omitXmlDecl = evalAvtOpt(ctrl, store, contextNode, omitXmlDeclAvt);
        String encoding = evalAvtOpt(ctrl, store, contextNode, encodingAvt);
        String byteOrderMark = evalAvtOpt(ctrl, store, contextNode, byteOrderMarkAvt);
        String cdataElementsStr = evalAvtOpt(ctrl, store, contextNode, cdataSectionElementsAvt);
        String doctypePublic = evalAvtOpt(ctrl, store, contextNode, doctypePublicAvt);
        String doctypeSystem = evalAvtOpt(ctrl, store, contextNode, doctypeSystemAvt);
        String mediaType = evalAvtOpt(ctrl, store, contextNode, mediaTypeAvt);
        String standalone = evalAvtOpt(ctrl, store, contextNode, standaloneAvt);
        String outputVersion = evalAvtOpt(ctrl, store, contextNode, outputVersionAvt);

        Set<String> cdataElements = baseProps.cdataSectionElements();
        if (cdataElementsStr != null && !cdataElementsStr.isBlank()) {
            cdataElements = new HashSet<>(cdataElements);
            for (String qn : cdataElementsStr.trim().split("\\s+")) {
                if (!qn.isEmpty()) {
                    String resolved = resolveCdataQNameRuntime(qn, inScopeNs);
                    cdataElements.add(resolved);
                    if (qn.contains(":")) {
                        cdataElements.add(qn);
                    }
                }
            }
        }

        if (indent != null && !isValidBoolean(indent)) {
            throw new XsltDynamicError("SEPM0016", "Invalid boolean value for indent: " + indent);
        }
        if (omitXmlDecl != null && !isValidBoolean(omitXmlDecl)) {
            throw new XsltDynamicError("SEPM0016", "Invalid boolean value for omit-xml-declaration: " + omitXmlDecl);
        }
        if (byteOrderMark != null && !isValidBoolean(byteOrderMark)) {
            throw new XsltDynamicError("SEPM0016", "Invalid boolean value for byte-order-mark: " + byteOrderMark);
        }
        if (doctypePublic != null && !XmlSerializer.isValidPubid(doctypePublic)) {
            throw new XsltDynamicError("SEPM0016", "Invalid doctype-public in result-document: " + doctypePublic);
        }

        String htmlVersion = evalAvtOpt(ctrl, store, contextNode, htmlVersionAvt);
        if (htmlVersion != null) {
            htmlVersion = htmlVersion.trim();
            try {
                new java.math.BigDecimal(htmlVersion);
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("XTSE0020", "Invalid html-version: " + htmlVersion);
            }
        } else {
            htmlVersion = baseProps.htmlVersion();
        }

        String allowDuplicateNames = evalAvtOpt(ctrl, store, contextNode, allowDuplicateNamesAvt);
        boolean allowDup;
        if (allowDuplicateNames != null) {
            if (!isValidBoolean(allowDuplicateNames)) {
                throw new XsltDynamicError("SEPM0016", "Invalid boolean value for allow-duplicate-names: " + allowDuplicateNames);
            }
            allowDup = isTruthy(allowDuplicateNames);
        } else {
            allowDup = baseProps.allowDuplicateNames();
        }

        String undeclarePrefixes = evalAvtOpt(ctrl, store, contextNode, undeclarePrefixesAvt);
        boolean undecl;
        if (undeclarePrefixes != null) {
            if (!isValidBoolean(undeclarePrefixes)) {
                throw new XsltDynamicError("SEPM0016", "Invalid boolean value for undeclare-prefixes: " + undeclarePrefixes);
            }
            undecl = isTruthy(undeclarePrefixes);
        } else {
            undecl = baseProps.undeclarePrefixes();
        }

        String normalizationForm = evalAvtOpt(ctrl, store, contextNode, normalizationFormAvt);
        if (normalizationForm != null) {
            normalizationForm = normalizationForm.trim();
            if (!"NFC".equalsIgnoreCase(normalizationForm) && !"NFD".equalsIgnoreCase(normalizationForm) && !"NFKC".equalsIgnoreCase(normalizationForm) && !"NFKD".equalsIgnoreCase(normalizationForm) && !"none".equalsIgnoreCase(normalizationForm)) {
                throw new XsltDynamicError("SESU0011", "Unsupported normalization-form: " + normalizationForm);
            }
        } else {
            normalizationForm = baseProps.normalizationForm();
        }

        String escapeUri = evalAvtOpt(ctrl, store, contextNode, escapeUriAttributesAvt);
        boolean effEscapeUri;
        if (escapeUri != null) {
            if (!isValidBoolean(escapeUri)) {
                throw new XsltDynamicError("SEPM0016", "Invalid boolean value for escape-uri-attributes: " + escapeUri);
            }
            effEscapeUri = isTruthy(escapeUri);
        } else {
            effEscapeUri = baseProps.escapeUriAttributes();
        }

        String includeContentType = evalAvtOpt(ctrl, store, contextNode, includeContentTypeAvt);
        boolean effIncludeContentType;
        if (includeContentType != null) {
            if (!isValidBoolean(includeContentType)) {
                throw new XsltDynamicError("SEPM0016", "Invalid boolean value for include-content-type: " + includeContentType);
            }
            effIncludeContentType = isTruthy(includeContentType);
        } else {
            effIncludeContentType = baseProps.includeContentType();
        }

        String effMethod = method != null && !method.isBlank() ? method.trim() : baseProps.method();
        String effVersion = outputVersion != null ? outputVersion.trim() : baseProps.version();
        if (undecl && "1.0".equals(effVersion) && "xml".equalsIgnoreCase(effMethod)) {
            throw new XsltDynamicError("SEPM0010", "undeclare-prefixes='yes' cannot be used with version='1.0'");
        }

        String effItemSeparator = itemSeparatorAvt != null ? evalAvtOpt(ctrl, store, contextNode, itemSeparatorAvt) : baseProps.itemSeparator();
        Set<String> effSuppressIndentation = baseProps.suppressIndentation();
        String suppressIndentationStr = suppressIndentationAvt != null ? evalAvtOpt(ctrl, store, contextNode, suppressIndentationAvt) : null;
        if (suppressIndentationStr != null && !suppressIndentationStr.isBlank()) {
            effSuppressIndentation = new HashSet<>(effSuppressIndentation);
            for (String qn : suppressIndentationStr.trim().split("\\s+")) {
                if (!qn.isEmpty()) {
                    String resolved = resolveCdataQNameRuntime(qn, inScopeNs);
                    effSuppressIndentation.add(resolved);
                    if (qn.contains(":")) {
                        effSuppressIndentation.add(qn);
                    }
                }
            }
        }

        OutputProperties effectiveProps = new OutputProperties(
                effMethod,
                byteOrderMark != null ? isTruthy(byteOrderMark) : baseProps.byteOrderMark(),
                cdataElements,
                doctypePublic != null ? doctypePublic : baseProps.doctypePublic(),
                doctypeSystem != null ? doctypeSystem : baseProps.doctypeSystem(),
                encoding != null && !encoding.isBlank() ? encoding.trim() : baseProps.encoding(),
                indent != null ? isTruthy(indent) : baseProps.indent(),
                mediaType != null ? mediaType.trim() : baseProps.mediaType(),
                omitXmlDecl != null ? isTruthy(omitXmlDecl) : (format != null ? baseProps.omitXmlDeclaration() : false),
                standalone != null ? normalizeStandalone(standalone.trim()) : baseProps.standalone(),
                effVersion,
                baseProps.characterMaps(),
                effEscapeUri,
                method != null || baseProps.isMethodExplicit(),
                effIncludeContentType,
                htmlVersion,
                allowDup,
                undecl,
                normalizationForm,
                effItemSeparator,
                effSuppressIndentation
        );

        if (ctrl != null) {
            ctrl.serializerStack().push(currentSerializer);
        }

        if (href == null || href.isEmpty()) {
            XmlSerializer primary = ctrl != null ? ctrl.serializer() : null;
            if (primary == null) {
                primary = currentSerializer;
            }
            if ((ctrl != null && ctrl.primaryWrittenByResultDoc()) || (primary != null && primary.hasWrittenContent())) {
                throw new XsltDynamicError("XTDE1490", "Primary result destination has already received output or an xsl:result-document instruction has already written to it");
            }
            if (ctrl != null) {
                ctrl.setPrimaryWrittenByResultDoc(true);
            }
            if (primary != null) {
                primary.setProperties(effectiveProps);
            }
            if (ctrl != null) {
                ctrl.resultDocUriStack().push("");
            }
            return primary;
        } else {
            ResultDocumentHandler handler = ctrl != null ? ctrl.resultDocumentHandler() : null;
            if (handler == null) {
                handler = new InMemoryResultDocumentHandler();
                if (ctrl != null) {
                    ctrl.setResultDocumentHandler(handler);
                }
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

                XmlSerializer secondary = handler.openResultDocument(effectiveUri, effectiveProps);
                if (ctrl != null) {
                    ctrl.resultDocUriStack().push(effectiveUri);
                    if (ctrl.currentTryScope() != null) {
                        ctrl.currentTryScope().recordOpenedResultDocument(effectiveUri);
                    }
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
        if (ctrl == null) {
            ctrl = Controller.current();
        }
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
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        String href = ctrl != null ? ctrl.evaluateAvt(store, contextNode, hrefAvt) : hrefAvt;
        OutputProperties baseProps = ctrl != null
                ? ctrl.resolveOutputProperties(format, Map.of(), null)
                : OutputProperties.DEFAULT;

        OutputProperties effectiveProps = new OutputProperties(
                method != null ? method : baseProps.method(),
                baseProps.byteOrderMark(),
                baseProps.cdataSectionElements(),
                baseProps.doctypePublic(),
                baseProps.doctypeSystem(),
                encoding != null ? encoding : baseProps.encoding(),
                indent != null ? "yes".equalsIgnoreCase(indent) : baseProps.indent(),
                baseProps.mediaType(),
                omitXmlDecl != null ? "yes".equalsIgnoreCase(omitXmlDecl) : (format != null ? baseProps.omitXmlDeclaration() : false),
                baseProps.standalone(),
                baseProps.version(),
                baseProps.characterMaps(),
                baseProps.escapeUriAttributes(),
                method != null || baseProps.isMethodExplicit(),
                baseProps.includeContentType(),
                baseProps.htmlVersion(),
                baseProps.allowDuplicateNames()
        );

        ResultDocumentHandler handler = ctrl != null ? ctrl.resultDocumentHandler() : null;
        if (handler == null) {
            handler = new InMemoryResultDocumentHandler();
            if (ctrl != null) {
                ctrl.setResultDocumentHandler(handler);
            }
        }
        if (ctrl != null && ctrl.currentTryScope() != null) {
            ctrl.currentTryScope().recordOpenedResultDocument(href);
        }
        try {
            return handler.openResultDocument(href, effectiveProps);
        } catch (java.io.IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // --- Unparsed Text Functions ---

    public static Sequence unparsedText(String href, String encoding) {
        return unparsedText(Controller.current(), href, encoding);
    }

    public static Sequence unparsedText(Controller ctrl, String href, String encoding) {
        if (href == null) return Sequence.empty();
        String content = readUnparsedText(ctrl, href, encoding);
        return StringValue.of(content);
    }

    public static Sequence unparsedTextLines(String href, String encoding) {
        return unparsedTextLines(Controller.current(), href, encoding);
    }

    public static Sequence unparsedTextLines(Controller ctrl, String href, String encoding) {
        if (href == null) return Sequence.empty();
        String content = readUnparsedText(ctrl, href, encoding);
        if (content.isEmpty()) {
            return Sequence.empty();
        }
        String[] lines = content.split("\\r\\n|\\r|\\n", -1);
        if (lines.length > 0 && lines[lines.length - 1].isEmpty() && (content.endsWith("\n") || content.endsWith("\r"))) {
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
        if (href == null) return BooleanValue.FALSE;
        try {
            readUnparsedText(ctrl, href, encoding);
            return BooleanValue.TRUE;
        } catch (Throwable t) {
            return BooleanValue.FALSE;
        }
    }

    private static String readUnparsedText(Controller ctrl, String href, String encoding) {
        if (href.contains("#")) {
            throw new XsltDynamicError("FOUT1170", "href contains fragment identifier: " + href);
        }
        URI uri;
        try {
            URI rawUri = URI.create(href);
            if (!rawUri.isAbsolute()) {
                String base = currentBaseUri(ctrl);
                if (base != null) {
                    uri = URI.create(base).resolve(rawUri);
                } else {
                    uri = rawUri;
                }
            } else {
                uri = rawUri;
            }
        } catch (Exception e) {
            throw new XsltDynamicError("FOUT1170", "Invalid URI: " + href, e);
        }

        Charset charset = StandardCharsets.UTF_8;
        if (encoding != null && !encoding.isBlank()) {
            try {
                charset = Charset.forName(encoding);
            } catch (Exception e) {
                throw new XsltDynamicError("FOUT1190", "Unsupported encoding: " + encoding, e);
            }
        }

        byte[] rawBytes;
        try {
            if (uri.getScheme() != null && (uri.getScheme().equalsIgnoreCase("http") || uri.getScheme().equalsIgnoreCase("https"))) {
                try (InputStream in = uri.toURL().openStream()) {
                    rawBytes = in.readAllBytes();
                } catch (Exception e) {
                    throw new XsltDynamicError("FOUT1170", "Cannot read resource from URL: " + uri, e);
                }
            } else {
                File file;
                if ("file".equalsIgnoreCase(uri.getScheme())) {
                    file = new File(uri);
                } else {
                    file = new File(uri.getPath() != null ? uri.getPath() : uri.toString());
                }
                if (!file.exists() || !file.canRead()) {
                    throw new XsltDynamicError("FOUT1170", "File not found or cannot be read: " + file.getAbsolutePath());
                }
                rawBytes = Files.readAllBytes(file.toPath());
            }
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FOUT1170", "Error reading resource: " + href, e);
        }

        if (encoding == null || encoding.isBlank()) {
            if (rawBytes.length >= 2 && rawBytes[0] == (byte) 0xFE && rawBytes[1] == (byte) 0xFF) {
                charset = StandardCharsets.UTF_16BE;
            } else if (rawBytes.length >= 2 && rawBytes[0] == (byte) 0xFF && rawBytes[1] == (byte) 0xFE) {
                charset = StandardCharsets.UTF_16LE;
            } else if (rawBytes.length >= 3 && rawBytes[0] == (byte) 0xEF && rawBytes[1] == (byte) 0xBB && rawBytes[2] == (byte) 0xBF) {
                charset = StandardCharsets.UTF_8;
            } else {
                String prefix = new String(rawBytes, 0, Math.min(rawBytes.length, 200), StandardCharsets.ISO_8859_1);
                Matcher m = Pattern.compile("<\\?xml[^>]+encoding=[\"']([^\"']+)[\"']").matcher(prefix);
                if (m.find()) {
                    try {
                        charset = Charset.forName(m.group(1));
                    } catch (Exception ignored) {
                        charset = StandardCharsets.UTF_8;
                    }
                } else {
                    charset = StandardCharsets.UTF_8;
                }
            }
        }

        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);

        String text;
        try {
            text = decoder.decode(ByteBuffer.wrap(rawBytes)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            throw new XsltDynamicError("FOUT1190", "Character decoding error with charset " + charset.name(), e);
        }

        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }

        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == 0) {
                throw new XsltDynamicError("FOUT1190", "String contains NUL character");
            }
            if (ch < 0x20 && ch != 0x9 && ch != 0xA && ch != 0xD) {
                throw new XsltDynamicError("FOUT1190", "Illegal XML character: code point " + (int) ch);
            }
        }

        return text;
    }

    // --- Helpers ---

    private static String evalAvtOpt(Controller ctrl, NodeStore store, int contextNode, Object avtPattern) {
        if (avtPattern == null) return null;
        return ctrl != null ? ctrl.evaluateAvt(store, contextNode, avtPattern) : avtPattern.toString();
    }

    private static String resolveCdataQNameRuntime(String qname, Map<String, String> inScopeNs) {
        if (qname == null || qname.isEmpty()) {
            throw new XsltDynamicError("SEPM0016", "Empty QName in cdata-section-elements");
        }
        qname = qname.trim();
        if (qname.startsWith("Q{")) {
            int close = qname.indexOf('}');
            if (close >= 0) {
                String uri = qname.substring(2, close);
                String local = qname.substring(close + 1).trim();
                if (!TypeValidator.isValidNCName(local)) {
                    throw new XsltDynamicError("SEPM0016", "Invalid local name in EQName: '" + local + "'");
                }
                if (uri.isEmpty()) {
                    return local;
                }
                return "Q{" + uri + "}" + local;
            }
            throw new XsltDynamicError("SEPM0016", "Invalid EQName: '" + qname + "'");
        }
        int colon = qname.indexOf(':');
        if (colon > 0) {
            String prefix = qname.substring(0, colon);
            String local = qname.substring(colon + 1);
            if (!TypeValidator.isValidNCName(prefix) || !TypeValidator.isValidNCName(local) || local.contains(":")) {
                throw new XsltDynamicError("SEPM0016", "Invalid QName: '" + qname + "'");
            }
            String uri = inScopeNs != null ? inScopeNs.get(prefix) : null;
            if (uri != null) {
                return "Q{" + uri + "}" + local;
            } else {
                throw new XsltDynamicError("SEPM0016", "Undeclared prefix '" + prefix + "' in QName '" + qname + "'");
            }
        }
        if (colon == 0 || !TypeValidator.isValidNCName(qname)) {
            throw new XsltDynamicError("SEPM0016", "Invalid NCName/QName: '" + qname + "'");
        }
        String defaultNs = inScopeNs != null ? inScopeNs.get("") : null;
        if (defaultNs != null && !defaultNs.isEmpty()) {
            return "Q{" + defaultNs + "}" + qname;
        }
        return qname;
    }

    private static boolean isValidBoolean(String s) {
        if (s == null) return false;
        String t = s.trim();
        return "yes".equalsIgnoreCase(t) || "no".equalsIgnoreCase(t) || "true".equalsIgnoreCase(t) || "false".equalsIgnoreCase(t) || "1".equals(t) || "0".equals(t);
    }

    private static boolean isTruthy(String s) {
        if (s == null) return false;
        String t = s.trim();
        return "yes".equalsIgnoreCase(t) || "true".equalsIgnoreCase(t) || "1".equals(t);
    }

    private static String normalizeStandalone(String s) {
        if (s == null) return null;
        String t = s.trim();
        if ("yes".equals(t) || "true".equals(t) || "1".equals(t)) return "yes";
        if ("no".equals(t) || "false".equals(t) || "0".equals(t)) return "no";
        if ("omit".equals(t)) return "omit";
        throw new XsltDynamicError("SEPM0016", "Invalid standalone value: " + s);
    }

    private static NamePool resolveNamePool(Controller ctrl, NodeStore store) {
        if (store != null && store.getNamePool() != null) {
            return store.getNamePool();
        }
        if (ctrl != null && ctrl.initialDocument() != null && ctrl.initialDocument().getNamePool() != null) {
            return ctrl.initialDocument().getNamePool();
        }
        if (ctrl != null && ctrl.namePool() != null) {
            return ctrl.namePool();
        }
        return NamePool.getDefault();
    }
}
