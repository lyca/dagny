// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.loader.SafeHttpLoader;
import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

final class SourceDocumentLoader {

    private SourceDocumentLoader() {
    }

    static NodeStore doLoadSourceDocument(Controller ctrl, NodeStore currentStore, String href, String baseUri) {
        if (href == null || href.isEmpty()) {
            throw new DynamicError("FODC0002", "Empty href for xsl:source-document");
        }
        if (href.contains("\\")) {
            throw new DynamicError("FODC0005", "Invalid URI containing backslashes: " + href);
        }
        if (href.contains("#")) {
            throw new DynamicError("FODC0005", "URI must not contain fragment identifier: " + href);
        }
        URI uri;
        try {
            URI rawUri = new URI(href);
            if (!rawUri.isAbsolute()) {
                if (baseUri != null && !baseUri.isEmpty()) {
                    URI base = new URI(baseUri);
                    uri = base.resolve(rawUri);
                } else {
                    String curBase = DocumentRuntime.currentBaseUri(ctrl);
                    if (curBase != null && !curBase.isEmpty()) {
                        uri = new URI(curBase).resolve(rawUri);
                    } else {
                        uri = rawUri;
                    }
                }
            } else {
                uri = rawUri;
            }
        } catch (DynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new DynamicError("FODC0005", "Invalid URI: " + href, e);
        }

        if (ctrl != null) {
            String earlyUriKey = uri.toString();
            NodeStore earlyCachedDoc = null;
            if (ctrl.hasDocumentCache()) {
                earlyCachedDoc = ctrl.getDocument(earlyUriKey);
                if (earlyCachedDoc == null) {
                    earlyCachedDoc = ctrl.getDocument(uri.toASCIIString());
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
            }
            if (earlyCachedDoc != null) {
                ctrl.recordReadUri(earlyUriKey);
                return earlyCachedDoc;
            }
            ctrl.checkReadUriAllowed(earlyUriKey);
        }

        XmlSecurityPolicy policy = ctrl != null ? ctrl.xmlSecurityPolicy() : XmlSecurityPolicy.DEFAULT;
        Path filePath = null;
        InputStream in = null;
        String systemId = uri.toString();
        try {
            Controller.ResourceMapping mapped = UnparsedTextRuntime.findResourceMapping(ctrl, uri, href);
            if (mapped != null && mapped.filePath() != null) {
                Path rp = mapped.filePath();
                if (!Files.exists(rp) || !Files.isReadable(rp) || Files.isDirectory(rp)) throw new DynamicError("FODC0002", "Resource not found: " + rp);
                filePath = rp;
                systemId = rp.toUri().toASCIIString();
            } else {
                String scheme = uri.getScheme();
                String effectiveScheme = (scheme == null || scheme.isEmpty()) ? "file" : scheme;
                if (!policy.allowsExternalResource(effectiveScheme)) {
                    throw new DynamicError("FODC0002",
                            "External resource access with protocol '" + effectiveScheme + "' is disallowed by security policy: " + uri);
                }
                if (scheme == null || "file".equalsIgnoreCase(scheme)) {
                    File file = "file".equalsIgnoreCase(scheme) ? new File(uri) : new File(uri.getPath() != null ? uri.getPath() : uri.toString());
                    if (!file.exists() || !file.canRead() || file.isDirectory()) throw new DynamicError("FODC0002", "Resource not found or cannot be read: " + file.getAbsolutePath());
                    filePath = file.toPath();
                    systemId = file.toURI().toASCIIString();
                } else if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    in = SafeHttpLoader.openStream(uri, policy);
                } else {
                    throw new DynamicError("FODC0002", "Unsupported URI scheme: " + scheme);
                }
            }
        } catch (DynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new DynamicError("FODC0002", "Error retrieving resource: " + href, e);
        }

        String uriKey = uri.toString();
        if (ctrl != null && ctrl.hasDocumentCache()) {
            NodeStore cachedDoc = ctrl.getDocument(uriKey);
            if (cachedDoc != null) {
                if (in != null) {
                    try {
                        in.close();
                    } catch (Exception ignored) {}
                }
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

        XmlTreeLoader loader = new XmlTreeLoader(resolveNamePool(ctrl, currentStore), policy).setSharedOffheapArena(ctrl != null);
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
            throw new DynamicError("FODC0002", "Failed to parse document: " + href, e);
        }
    }

    static Sequence doc(Controller ctrl, String uri, NodeStore currentStore, String explicitBaseUri) {
        if (uri == null) return Sequence.empty();
        if (ctrl == null) ctrl = Controller.current();
        try {
            URI baseUri = null;
            String curBase = (explicitBaseUri != null && !explicitBaseUri.isEmpty()) ? explicitBaseUri : DocumentRuntime.currentBaseUri(ctrl);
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
                NodeStore cached = null;
                if (ctrl.hasDocumentCache()) {
                    cached = ctrl.getDocument(cacheKey);
                    if (cached == null) {
                        cached = ctrl.getDocument(targetUri.toASCIIString());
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
            XmlSecurityPolicy policy = ctrl != null ? ctrl.xmlSecurityPolicy() : XmlSecurityPolicy.DEFAULT;
            XmlTreeLoader loader = new XmlTreeLoader(resolveNamePool(ctrl, currentStore), policy).setSharedOffheapArena(ctrl != null);
            Controller.ResourceMapping mapped = UnparsedTextRuntime.findResourceMapping(ctrl, targetUri, uri);
            if (mapped != null && mapped.filePath() != null) {
                loaded = loader.loadNodeStore(mapped.filePath(), filter);
            } else {
                String scheme = targetUri.getScheme();
                String effectiveScheme = (scheme == null || scheme.isEmpty()) ? "file" : scheme;
                if (!policy.allowsExternalResource(effectiveScheme)) {
                    throw new DynamicError("FODC0002",
                            "External resource access with protocol '" + effectiveScheme + "' is disallowed by security policy: " + targetUri);
                }
                if ("file".equalsIgnoreCase(scheme)) {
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
                } else if (scheme == null) {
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
                } else if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    try (InputStream stream = SafeHttpLoader.openStream(targetUri, policy)) {
                        loaded = loader.loadNodeStore(stream, filter, targetUri.toString());
                    }
                } else {
                    throw new DynamicError("FODC0002", "Unsupported URI scheme: " + scheme);
                }
            }
            if (ctrl != null) {
                ctrl.trackResource(loaded); ctrl.documentCache().put(cacheKey, loaded); ctrl.recordReadUri(cacheKey);
            }
            return NodeItem.of(loaded, loaded.getDocumentNode());
        } catch (Exception e) {
            if (e instanceof DynamicError xde) {
                throw xde;
            }
            throw new DynamicError("FODC0002", "Error retrieving resource: " + uri, e);
        }
    }

    static NamePool resolveNamePool(Controller ctrl, NodeStore store) {
        NamePool cp = ctrl != null ? ctrl.namePool() : null;
        if (cp != null && cp != NamePool.getDefault() && !cp.isFrozen()) return cp;
        if (store != null && store.getNamePool() != null && !store.getNamePool().isFrozen()) return store.getNamePool();
        NodeStore init = ctrl != null ? ctrl.initialDocument() : null;
        if (init != null && init.getNamePool() != null && !init.getNamePool().isFrozen()) return init.getNamePool();
        return cp != null ? cp : NamePool.getDefault();
    }
}
