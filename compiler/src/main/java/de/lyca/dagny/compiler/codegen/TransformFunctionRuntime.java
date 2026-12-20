// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.PackageRegistry;
import de.lyca.dagny.jaxp.DagnyTransformer;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.jaxp.TransformOptions;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.XPathException;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.loader.SafeHttpLoader;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.fn.NodePathFunctions;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.CopyRuntime;
import de.lyca.dagny.runtime.transform.DocumentRuntime;
import de.lyca.dagny.runtime.transform.PackageLocator;
import de.lyca.dagny.runtime.transform.UnparsedTextRuntime;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;

import javax.xml.transform.Source;
import javax.xml.transform.Transformer;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Spec-compliant runtime implementation of XPath 3.1 / XSLT 3.0 {@code fn:transform($options)}.
 */
public final class TransformFunctionRuntime {

    private static final Set<String> VALID_DELIVERY_FORMATS = Set.of("document", "serialized", "raw", "saved");

    private TransformFunctionRuntime() {}

    public static Sequence transform(Controller ctrl, Item opt, String staticBaseUri) {
        if (!(opt instanceof MapItem map)) {
            throw new TypeError("XPTY0004", "Option argument for fn:transform must be a map");
        }
        String effectiveBaseUri = (staticBaseUri != null && !staticBaseUri.isEmpty())
                ? staticBaseUri
                : DocumentRuntime.currentBaseUri(ctrl);

        String deliveryFormat = optString(map, "delivery-format");
        if (deliveryFormat == null) deliveryFormat = "document";
        else if (!VALID_DELIVERY_FORMATS.contains(deliveryFormat)) {
            throw new DynamicError("FOXT0002", "Unsupported delivery-format in fn:transform: " + deliveryFormat);
        }

        String baseOutputUri = optString(map, "base-output-uri");
        if (baseOutputUri != null) {
            baseOutputUri = resolveAbsoluteUriOrThrow(baseOutputUri);
        }

        String stylesheetBaseUri = optString(map, "stylesheet-base-uri");
        if (stylesheetBaseUri != null && effectiveBaseUri != null && !effectiveBaseUri.isEmpty()) {
            try {
                URI u = URI.create(stylesheetBaseUri);
                if (!u.isAbsolute()) stylesheetBaseUri = URI.create(effectiveBaseUri).resolve(u).toString();
            } catch (Exception e) {
                throw new DynamicError("FOXT0002", "Invalid stylesheet-base-uri: " + stylesheetBaseUri, e);
            }
        }

        PackageRegistry activePackages = resolveActivePackageRegistry(ctrl);
        XmlSecurityPolicy securityPolicy = ctrl != null ? ctrl.xmlSecurityPolicy() : XmlSecurityPolicy.DEFAULT;
        Source xslSource = resolveStylesheetSource(ctrl, map, effectiveBaseUri, stylesheetBaseUri, activePackages, securityPolicy);
        NodeItem sourceNode = optNode(map, "source-node");
        String sourceLoc = optString(map, "source-location");
        if (sourceNode != null && sourceLoc != null) {
            throw new DynamicError("FOXT0002", "Cannot specify both source-node and source-location");
        }
        Source xmlSource = sourceLoc != null ? resolveStreamSource(ctrl, sourceLoc, effectiveBaseUri, "FOXT0002", securityPolicy, false) : null;
        Sequence imsSeq = map.get(StringValue.of("initial-match-selection"));

        DagnyTransformerFactory factory = new DagnyTransformerFactory(chooseNamePool(ctrl, sourceNode, imsSeq), activePackages);
        factory.setSecurityPolicy(securityPolicy);
        factory.setURIResolver((href, base) -> resolveUriToSource(ctrl, href, base != null ? base : effectiveBaseUri));
        applyStaticParams(factory, map);

        Transformer trans;
        try {
            trans = factory.newTransformer(xslSource);
        } catch (XPathException e) {
            throw e;
        } catch (Exception e) {
            if (e.getCause() instanceof XPathException xe) throw xe;
            throw new DynamicError("FOXT0002", "Failed to compile stylesheet: " + e.getMessage(), e);
        }
        if (!(trans instanceof DagnyTransformer dt)) {
            throw new DynamicError("FOXT0001", "Expected DagnyTransformer");
        }

        copyEnvironmentToController(ctrl, dt.controller());
        InMemoryResultDocumentHandler secHandler = new InMemoryResultDocumentHandler();
        configureTransformerOptions(dt, map, sourceNode, imsSeq, baseOutputUri, deliveryFormat, secHandler);

        StringWriter sw = new StringWriter();
        StreamResult res = new StreamResult(sw);
        if (baseOutputUri != null) res.setSystemId(baseOutputUri);
        try {
            dt.transform(xmlSource, res);
        } catch (XPathException e) {
            throw e;
        } catch (Exception e) {
            if (e.getCause() instanceof XPathException xe) throw xe;
            throw new DynamicError("FOXT0001", "Transformation failed: " + e.getMessage(), e);
        }
        return buildResultMap(dt, sw.toString(), secHandler, baseOutputUri, deliveryFormat);
    }

    private static NamePool chooseNamePool(Controller ctrl, NodeItem sourceNode, Sequence imsSeq) {
        if (sourceNode != null && sourceNode.nodeStore() != null && sourceNode.nodeStore().getNamePool() != null) {
            return sourceNode.nodeStore().getNamePool();
        }
        if (imsSeq != null && !imsSeq.isEmpty()) {
            SequenceIterator it = imsSeq.iterate();
            while (it.hasNext()) {
                if (it.next() instanceof NodeItem ni && ni.nodeStore() != null && ni.nodeStore().getNamePool() != null) {
                    return ni.nodeStore().getNamePool();
                }
            }
        }
        return (ctrl != null && ctrl.namePool() != null) ? ctrl.namePool() : NamePool.getDefault().createChildPool();
    }

    private static void applyStaticParams(DagnyTransformerFactory factory, MapItem map) {
        Sequence spSeq = map.get(StringValue.of("static-params"));
        if (spSeq == null || spSeq.isEmpty()) return;
        if (!(spSeq.head() instanceof MapItem spMap)) {
            throw new TypeError("XPTY0004", "static-params option must be a map");
        }
        Map<String, Sequence> staticParams = new HashMap<>();
        for (var entry : spMap.asMap().entrySet()) {
            staticParams.put(keyToEQName(entry.getKey()), entry.getValue());
        }
        factory.setStaticParameters(staticParams);
    }

    private static Source resolveStylesheetSource(Controller ctrl, MapItem map, String effectiveBaseUri, String stylesheetBaseUri, PackageRegistry activePackages, XmlSecurityPolicy policy) {
        String loc = optString(map, "stylesheet-location");
        String text = optString(map, "stylesheet-text");
        NodeItem node = optNode(map, "stylesheet-node");
        String pkgLoc = optString(map, "package-location");
        String pkgText = optString(map, "package-text");
        NodeItem pkgNode = optNode(map, "package-node");
        String pkgName = optString(map, "package-name");
        String pkgVer = optString(map, "package-version");

        int count = (loc != null ? 1 : 0) + (text != null ? 1 : 0) + (node != null ? 1 : 0)
                + (pkgLoc != null ? 1 : 0) + (pkgText != null ? 1 : 0) + (pkgNode != null ? 1 : 0) + (pkgName != null ? 1 : 0);
        if (count == 0) throw new DynamicError("FOXT0002", "No stylesheet or package specified in fn:transform");
        if (count > 1) throw new DynamicError("FOXT0002", "Multiple mutually exclusive stylesheet or package options specified in fn:transform");

        if (pkgName != null) {
            return resolvePackageSource(activePackages, pkgName, pkgVer, effectiveBaseUri, stylesheetBaseUri);
        }

        String location = loc != null ? loc : pkgLoc;
        if (location != null) {
            StreamSource ss = resolveStreamSource(ctrl, location, effectiveBaseUri, "FOXT0002", policy, true);
            if (stylesheetBaseUri != null) ss.setSystemId(stylesheetBaseUri);
            return ss;
        }

        String inlineText = text != null ? text : pkgText;
        if (inlineText != null) {
            StreamSource ss = new StreamSource(new StringReader(inlineText));
            String sysId = stylesheetBaseUri != null ? stylesheetBaseUri : effectiveBaseUri;
            if (sysId != null) ss.setSystemId(sysId);
            return ss;
        }

        NodeItem ssNode = node != null ? node : pkgNode;
        String serialized = serializeNodeToXml(ssNode);
        String nodeBase = null;
        try {
            Sequence buSeq = NodePathFunctions.baseUri(Sequence.of(ssNode));
            if (buSeq != null && !buSeq.isEmpty()) nodeBase = buSeq.head().stringValue();
        } catch (Exception ignored) {}
        StreamSource ss = new StreamSource(new StringReader(serialized));
        String sysId = stylesheetBaseUri != null ? stylesheetBaseUri : (nodeBase != null && !nodeBase.isEmpty() ? nodeBase : effectiveBaseUri);
        if (sysId != null) ss.setSystemId(sysId);
        return ss;
    }

    private static Source resolvePackageSource(PackageRegistry activePackages, String pkgName, String pkgVer, String effectiveBaseUri, String stylesheetBaseUri) {
        PackageRegistry.Entry entry = activePackages.find(pkgName, pkgVer);
        if (entry == null) throw new DynamicError("FOXT0002", "Package not found: " + pkgName);
        Object src = entry.source();
        String fallbackSysId = stylesheetBaseUri != null ? stylesheetBaseUri : entry.systemId();
        if (src instanceof File f) {
            StreamSource ss = new StreamSource(f);
            ss.setSystemId(fallbackSysId != null ? fallbackSysId : f.toURI().toString());
            return ss;
        }
        if (src instanceof String s) {
            return new StreamSource(new StringReader(s), fallbackSysId != null ? fallbackSysId : effectiveBaseUri);
        }
        if (src instanceof Source s) return s;
        throw new DynamicError("FOXT0002", "Unsupported package source: " + src);
    }

    private static PackageRegistry resolveActivePackageRegistry(Controller ctrl) {
        if (ctrl != null && ctrl.packageLocator() instanceof PackageRegistry pr) {
            return pr;
        }
        if (ctrl != null && ctrl.exec() != null && ctrl.exec().packageLocator() instanceof PackageRegistry pr) {
            return pr;
        }
        if (PackageRegistry.CURRENT.isBound()) {
            PackageRegistry pr = PackageRegistry.CURRENT.get();
            if (pr != null) return pr;
        }
        return PackageRegistry.empty();
    }

    private static StreamSource resolveStreamSource(
            Controller ctrl, String href, String baseUri, String errCode, XmlSecurityPolicy policy, boolean isStylesheet) {
        try {
            URI raw = URI.create(href.trim());
            URI resolved = (!raw.isAbsolute() && baseUri != null && !baseUri.isEmpty()) ? URI.create(baseUri).resolve(raw) : raw;
            String logicalSysId = resolved.toString();
            Controller.ResourceMapping mapping = UnparsedTextRuntime.findResourceMapping(ctrl, resolved, href);
            if (mapping != null && mapping.filePath() != null && Files.exists(mapping.filePath())) {
                return new StreamSource(Files.newInputStream(mapping.filePath()), logicalSysId);
            }
            String scheme = resolved.getScheme();
            String effectiveScheme = (scheme == null || scheme.isEmpty()) ? "file" : scheme;
            boolean allowed = isStylesheet
                    ? policy.allowsExternalStylesheet(effectiveScheme)
                    : policy.allowsExternalResource(effectiveScheme);
            if (!allowed) {
                throw new DynamicError(errCode,
                        "External " + (isStylesheet ? "stylesheet" : "resource") + " access with protocol '" + effectiveScheme
                                + "' is disallowed by security policy: " + href);
            }
            if ("file".equalsIgnoreCase(scheme)) {
                Path p = Path.of(resolved);
                if (!Files.exists(p)) throw new DynamicError(errCode, "File does not exist: " + href);
                return new StreamSource(Files.newInputStream(p), logicalSysId);
            }
            if (!resolved.isAbsolute() && scheme == null) {
                File f = new File(href);
                if (!f.exists()) throw new DynamicError(errCode, "File does not exist: " + href);
                return new StreamSource(Files.newInputStream(f.toPath()), f.toURI().toString());
            }
            if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                return new StreamSource(
                        SafeHttpLoader.openStream(resolved, policy, isStylesheet ? policy::allowsExternalStylesheet : policy::allowsExternalResource),
                        logicalSysId);
            }
            throw new DynamicError(errCode, "Unsupported URI scheme: " + scheme);
        } catch (DynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new DynamicError(errCode, "Invalid URI or unreadable resource: " + href, e);
        }
    }

    private static Source resolveUriToSource(Controller ctrl, String href, String base) {
        if (href == null || href.isEmpty() || ctrl == null) return null;
        try {
            URI raw = URI.create(href.trim());
            URI resolved = (!raw.isAbsolute() && base != null && !base.isEmpty()) ? URI.create(base).resolve(raw) : raw;
            Controller.ResourceMapping mapping = UnparsedTextRuntime.findResourceMapping(ctrl, resolved, href);
            if (mapping != null && mapping.filePath() != null && Files.exists(mapping.filePath())) {
                return new StreamSource(Files.newInputStream(mapping.filePath()), resolved.toString());
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static void copyEnvironmentToController(Controller src, Controller dst) {
        if (src == null || dst == null || src == dst) return;
        dst.setXmlSecurityPolicy(src.xmlSecurityPolicy());
        if (dst.packageLocator() == PackageLocator.EMPTY
                && src.packageLocator() != null
                && src.packageLocator() != PackageLocator.EMPTY) {
            dst.setPackageLocator(src.packageLocator());
        }
        if (src.hasResources()) {
            for (var entry : src.resources().entrySet()) {
                Controller.ResourceMapping rm = entry.getValue();
                dst.registerResource(entry.getKey(), rm.filePath(), rm.encoding(), rm.mediaType());
            }
        }
        if (src.hasCollections()) {
            for (var entry : src.collections().entrySet()) {
                dst.registerCollection(entry.getKey(), entry.getValue());
            }
        }
    }

    private static void configureTransformerOptions(
            DagnyTransformer dt,
            MapItem map,
            NodeItem sourceNode,
            Sequence imsSeq,
            String baseOutputUri,
            String deliveryFormat,
            InMemoryResultDocumentHandler secHandler
    ) {
        TransformOptions.Builder optionsBuilder = dt.options().toBuilder()
                .resultDocumentHandler(secHandler)
                .rawDeliveryFormat("raw".equals(deliveryFormat));
        if (sourceNode != null) {
            optionsBuilder.initialSourceNode(sourceNode.nodeStore(), sourceNode.nodeId());
        }
        dt.setOptions(optionsBuilder.build());
        if (imsSeq != null && !imsSeq.isEmpty()) dt.setParameter("initial-match-selection", imsSeq);

        Sequence itSeq = map.get(StringValue.of("initial-template"));
        if (itSeq != null && !itSeq.isEmpty()) dt.setParameter("initial-template", keyToEQName(itSeq.head()));
        Sequence imSeq = map.get(StringValue.of("initial-mode"));
        if (imSeq != null && !imSeq.isEmpty()) dt.setParameter("initial-mode", keyToEQName(imSeq.head()));

        Sequence ifSeq = map.get(StringValue.of("initial-function"));
        if (ifSeq != null && !ifSeq.isEmpty()) {
            dt.setParameter("initial-function", keyToEQName(ifSeq.head()));
            Sequence fpSeq = map.get(StringValue.of("function-params"));
            if (fpSeq != null && !fpSeq.isEmpty()) {
                if (!(fpSeq.head() instanceof ArrayItem arr)) {
                    throw new TypeError("XPTY0004", "function-params option must be an array");
                }
                List<Sequence> args = new ArrayList<>(arr.arrayLength());
                for (int i = 1; i <= arr.arrayLength(); i++) args.add(arr.get(i));
                dt.setParameter("initial-function-params", args);
            }
        }

        Sequence spSeq = map.get(StringValue.of("stylesheet-params"));
        if (spSeq != null && !spSeq.isEmpty() && spSeq.head() instanceof MapItem pMap) {
            for (var e : pMap.asMap().entrySet()) dt.setParameter(keyToEQName(e.getKey()), e.getValue());
        }
        putParamMap(dt, map, "template-params", "initial-template-params");
        putParamMap(dt, map, "tunnel-params", "initial-template-tunnel-params");

        Sequence serSeq = map.get(StringValue.of("serialization-params"));
        if (serSeq != null && !serSeq.isEmpty() && serSeq.head() instanceof MapItem serMap) {
            for (var e : serMap.asMap().entrySet()) {
                String val = serializationParamValue(e.getValue());
                if (val != null) dt.setOutputProperty(serializationKeyName(e.getKey()), val);
            }
        }
        if (baseOutputUri != null) dt.setParameter("base-output-uri", baseOutputUri);
    }

    private static void putParamMap(DagnyTransformer dt, MapItem map, String optKey, String paramKey) {
        Sequence seq = map.get(StringValue.of(optKey));
        if (seq != null && !seq.isEmpty() && seq.head() instanceof MapItem pMap) {
            Map<String, Sequence> params = new HashMap<>();
            for (var e : pMap.asMap().entrySet()) params.put(keyToEQName(e.getKey()), e.getValue());
            dt.setParameter(paramKey, params);
        }
    }

    private static Sequence buildResultMap(
            DagnyTransformer dt, String primaryText, InMemoryResultDocumentHandler secHandler, String baseOutputUri, String deliveryFormat) {
        MapItem.Builder mb = MapItem.builder();
        Charset outCharset = resolveCharset(dt.resolveEffectiveOutputProperties().encoding());

        if (dt.isPrimaryOutputWritten()) {
            String primaryKey = baseOutputUri != null ? baseOutputUri : "output";
            switch (deliveryFormat) {
                case "raw" -> mb.put(StringValue.of(primaryKey), dt.getLastRawResult() != null ? dt.getLastRawResult() : Sequence.empty());
                case "serialized" -> mb.put(StringValue.of(primaryKey), StringValue.of(primaryText));
                case "saved" -> {
                    if (baseOutputUri == null) throw new DynamicError("FOXT0002", "base-output-uri is required for delivery-format 'saved'");
                    saveToFileUri(baseOutputUri, primaryText, outCharset);
                    mb.put(StringValue.of(baseOutputUri), StringValue.of(baseOutputUri));
                }
                default -> {
                    Sequence docVal = parseResultDocument(dt.getNamePool(), primaryText, baseOutputUri, dt.options().securityPolicy());
                    if (docVal == null && dt.getLastRawResult() instanceof NodeItem ni) docVal = ni;
                    mb.put(StringValue.of(primaryKey), docVal != null ? docVal : StringValue.of(primaryText));
                }
            }
        }

        for (var entry : secHandler.getResults().entrySet()) {
            String uri = entry.getKey();
            String content = entry.getValue();
            Sequence secVal = switch (deliveryFormat) {
                case "serialized" -> StringValue.of(content);
                case "saved" -> {
                    saveToFileUri(uri, content, StandardCharsets.UTF_8);
                    yield StringValue.of(uri);
                }
                default -> {
                    Sequence parsed = parseResultDocument(dt.getNamePool(), content, uri, dt.options().securityPolicy());
                    yield parsed != null ? parsed : StringValue.of(content);
                }
            };
            mb.put(StringValue.of(uri), secVal);
        }
        return mb.build();
    }

    private static Sequence parseResultDocument(NamePool pool, String xmlText, String systemUri, XmlSecurityPolicy policy) {
        if (xmlText == null || xmlText.isEmpty()) return null;
        try {
            FlatNodeStore store = new XmlTreeLoader(pool, policy).load(new StringReader(xmlText), null, systemUri, systemUri);
            return NodeItem.of(store, store.getDocumentNode());
        } catch (Exception e) {
            return null;
        }
    }

    private static void saveToFileUri(String uriStr, String content, Charset charset) {
        try {
            URI u = URI.create(uriStr);
            if (!u.isAbsolute() || !"file".equalsIgnoreCase(u.getScheme())) {
                throw new DynamicError("FOXT0002", "Cannot save result document to non-file URI: " + uriStr);
            }
            Path p = Path.of(u);
            if (p.getParent() != null) Files.createDirectories(p.getParent());
            Files.writeString(p, content != null ? content : "", charset);
        } catch (DynamicError e) {
            throw e;
        } catch (IOException e) {
            throw new DynamicError("FOXT0003", "Failed to save result document to " + uriStr + ": " + e.getMessage(), e);
        } catch (Exception e) {
            throw new DynamicError("FOXT0002", "Invalid output URI: " + uriStr, e);
        }
    }

    private static String serializeNodeToXml(NodeItem ni) {
        StringWriter sw = new StringWriter();
        XmlSerializer xs = new XmlSerializer(sw, OutputProperties.DEFAULT.withOmitXmlDeclarationForCapture());
        CopyRuntime.serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), true, xs);
        xs.ensureDocumentEnded();
        return sw.toString();
    }

    private static String optString(MapItem map, String key) {
        Sequence seq = map.get(StringValue.of(key));
        return (seq == null || seq.isEmpty()) ? null : seq.head().stringValue();
    }

    private static NodeItem optNode(MapItem map, String key) {
        Sequence seq = map.get(StringValue.of(key));
        if (seq == null || seq.isEmpty()) return null;
        if (seq.head() instanceof NodeItem ni) return ni;
        throw new TypeError("XPTY0004", "Option '" + key + "' must be a node");
    }

    private static String keyToEQName(Item key) {
        return key instanceof QNameValue qv ? qv.toEQName() : key.stringValue();
    }

    private static String serializationKeyName(Item key) {
        if (key instanceof QNameValue qv) {
            String ns = qv.namespaceUri();
            return (ns == null || ns.isEmpty()) ? qv.localName() : "{" + ns + "}" + qv.localName();
        }
        return key.stringValue();
    }

    private static String serializationParamValue(Sequence val) {
        if (val == null || val.isEmpty()) return null;
        if (val.size() == 1) {
            Item head = val.head();
            if (head instanceof BooleanValue bv) return bv.asBoolean() ? "yes" : "no";
            if (head instanceof QNameValue qv) {
                String ns = qv.namespaceUri();
                return (ns == null || ns.isEmpty()) ? qv.localName() : qv.toEQName();
            }
            return head.stringValue();
        }
        StringBuilder sb = new StringBuilder();
        SequenceIterator it = val.iterate();
        while (it.hasNext()) {
            if (!sb.isEmpty()) sb.append(' ');
            Item item = it.next();
            sb.append(item instanceof QNameValue qv ? qv.toEQName() : item.stringValue());
        }
        return sb.toString();
    }

    private static String resolveAbsoluteUriOrThrow(String uriStr) {
        try {
            URI u = URI.create(uriStr.trim());
            if (!u.isAbsolute()) throw new DynamicError("FOXT0002", "base-output-uri must be an absolute URI: " + uriStr);
            return u.toString();
        } catch (DynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new DynamicError("FOXT0002", "Invalid URI: " + uriStr, e);
        }
    }

    private static Charset resolveCharset(String encoding) {
        if (encoding != null && !encoding.isBlank()) {
            try {
                return Charset.forName(encoding.trim());
            } catch (Exception ignored) {}
        }
        return StandardCharsets.UTF_8;
    }
}
