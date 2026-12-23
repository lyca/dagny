// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.streaming.StreamingFallbackPolicy;
import de.lyca.dagny.compiler.xslt.loader.CompileOptions;
import de.lyca.dagny.compiler.xslt.loader.PackageRegistry;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.jaxp.xpath.DagnyDomBridge;
import de.lyca.dagny.runtime.fn.FunctionIntrospectionHelper;
import de.lyca.dagny.runtime.fn.FunctionIntrospectionHelper.ProcessorCapabilities;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.transform.ErrorListener;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Source;
import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.URIResolver;
import javax.xml.transform.dom.DOMResult;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.sax.SAXResult;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stax.StAXResult;
import javax.xml.transform.stax.StAXSource;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.File;
import java.io.Reader;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Standard JAXP {@link TransformerFactory} implementation for the Dagný XSLT 3.0 compiler &amp; engine.
 */
public final class DagnyTransformerFactory extends TransformerFactory {

    public static final String ACCESS_EXTERNAL_RESOURCES = "access-external-resources";

    private record SecurityState(
            boolean secureProcessing,
            String explicitAccessExternalDtd,
            String explicitAccessExternalStylesheet,
            String explicitAccessExternalResources,
            XmlSecurityPolicy policy
    ) {
        static final SecurityState DEFAULT = new SecurityState(false, null, null, null, XmlSecurityPolicy.DEFAULT);

        static SecurityState fromPolicy(XmlSecurityPolicy effective) {
            XmlSecurityPolicy preset = effective.secureProcessing() ? XmlSecurityPolicy.STRICT_SECURE : XmlSecurityPolicy.DEFAULT;
            String dtd = Objects.equals(effective.allowedExternalDtdProtocols(), preset.allowedExternalDtdProtocols())
                    ? null : effective.accessExternalDtd();
            String stylesheet = Objects.equals(effective.allowedExternalStylesheetProtocols(), preset.allowedExternalStylesheetProtocols())
                    ? null : effective.accessExternalStylesheet();
            String resources = Objects.equals(effective.allowedExternalResourceProtocols(), preset.allowedExternalResourceProtocols())
                    ? null : effective.accessExternalResources();
            return new SecurityState(effective.secureProcessing(), dtd, stylesheet, resources, effective);
        }

        SecurityState withSecureProcessing(boolean value) {
            return rebuild(value, explicitAccessExternalDtd, explicitAccessExternalStylesheet, explicitAccessExternalResources);
        }

        SecurityState withExplicitAccessExternalDtd(String value) {
            return rebuild(secureProcessing, value, explicitAccessExternalStylesheet, explicitAccessExternalResources);
        }

        SecurityState withExplicitAccessExternalStylesheet(String value) {
            return rebuild(secureProcessing, explicitAccessExternalDtd, value, explicitAccessExternalResources);
        }

        SecurityState withExplicitAccessExternalResources(String value) {
            return rebuild(secureProcessing, explicitAccessExternalDtd, explicitAccessExternalStylesheet, value);
        }

        private static SecurityState rebuild(
                boolean secureProcessing,
                String explicitAccessExternalDtd,
                String explicitAccessExternalStylesheet,
                String explicitAccessExternalResources) {
            XmlSecurityPolicy next = secureProcessing ? XmlSecurityPolicy.STRICT_SECURE : XmlSecurityPolicy.DEFAULT;
            if (explicitAccessExternalDtd != null) {
                next = next.withAllowedExternalDtd(explicitAccessExternalDtd);
            }
            if (explicitAccessExternalStylesheet != null) {
                next = next.withAllowedExternalStylesheet(explicitAccessExternalStylesheet);
            }
            if (explicitAccessExternalResources != null) {
                next = next.withAllowedExternalResources(explicitAccessExternalResources);
            }
            return new SecurityState(
                    secureProcessing,
                    explicitAccessExternalDtd,
                    explicitAccessExternalStylesheet,
                    explicitAccessExternalResources,
                    next);
        }
    }

    private final NamePool namePool;
    private final PackageRegistry packageRegistry;
    private final BytecodeCompiler bytecodeCompiler;
    private final AtomicReference<SecurityState> securityState = new AtomicReference<>(SecurityState.DEFAULT);
    private volatile ConcurrentHashMap<String, Sequence> staticParameters = new ConcurrentHashMap<>();
    private volatile URIResolver uriResolver;
    private volatile ErrorListener errorListener;
    private volatile StreamingFallbackPolicy streamingFallbackPolicy = StreamingFallbackPolicy.STRICT;
    private volatile boolean supportsStreaming = true;
    private volatile boolean supportsDynamicEvaluation = true;
    private volatile boolean supportsBackwardsCompatibility = true;
    private volatile boolean supportsNamespaceAxis = true;

    public DagnyTransformerFactory() {
        this(NamePool.getDefault().createChildPool(), null);
    }

    public DagnyTransformerFactory(NamePool namePool) {
        this(namePool, null);
    }

    public DagnyTransformerFactory(NamePool namePool, PackageRegistry packageRegistry) {
        this.namePool = Objects.requireNonNull(namePool, "namePool must not be null");
        this.packageRegistry = packageRegistry != null ? packageRegistry.copyMutable() : new PackageRegistry();
        this.bytecodeCompiler = new BytecodeCompiler(this.namePool);
    }

    public NamePool getNamePool() {
        return namePool;
    }

    public PackageRegistry packageRegistrySnapshot() {
        return packageRegistry.snapshot();
    }

    public void registerPackage(String uri, String version, File file) {
        String systemId = file != null ? file.toURI().toASCIIString() : null;
        this.packageRegistry.register(uri, version, file, systemId);
    }

    public void registerPackage(String uri, String version, String xmlContent, String systemId) {
        this.packageRegistry.register(uri, version, xmlContent, systemId);
    }

    public void setStaticParameters(Map<String, Sequence> params) {
        ConcurrentHashMap<String, Sequence> next = new ConcurrentHashMap<>();
        if (params != null) {
            for (var entry : params.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    next.put(entry.getKey(), entry.getValue());
                }
            }
        }
        this.staticParameters = next;
    }

    public void setStreamingFallbackPolicy(StreamingFallbackPolicy policy) {
        this.streamingFallbackPolicy = Objects.requireNonNullElse(policy, StreamingFallbackPolicy.STRICT);
    }

    public StreamingFallbackPolicy getStreamingFallbackPolicy() {
        return streamingFallbackPolicy;
    }

    public XmlSecurityPolicy getSecurityPolicy() {
        return securityState.get().policy();
    }

    public void setSecurityPolicy(XmlSecurityPolicy policy) {
        XmlSecurityPolicy effective = Objects.requireNonNullElse(policy, XmlSecurityPolicy.DEFAULT);
        securityState.set(SecurityState.fromPolicy(effective));
    }

    @Override
    public Transformer newTransformer() throws TransformerConfigurationException {
        String identityXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="@*|node()">
                        <xsl:copy>
                            <xsl:apply-templates select="@*|node()"/>
                        </xsl:copy>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        return newTransformer(new StreamSource(new java.io.StringReader(identityXslt)));
    }

    @Override
    public Transformer newTransformer(Source source) throws TransformerConfigurationException {
        return newTemplates(source).newTransformer();
    }

    @Override
    public Templates newTemplates(Source source) throws TransformerConfigurationException {
        try {
            NamePool compilePool = this.namePool.createChildPool();
            XmlSecurityPolicy activePolicy = this.securityState.get().policy();
            InputSource inputSource = toInputSource(source, compilePool, activePolicy);
            String systemId = source != null ? source.getSystemId() : null;
            if (inputSource.getSystemId() == null && systemId != null) {
                inputSource.setSystemId(systemId);
            }
            CompileOptions compileOptions = CompileOptions.builder()
                    .staticParameters(this.staticParameters)
                    .uriResolver(this.uriResolver)
                    .streamingFallbackPolicy(this.streamingFallbackPolicy)
                    .securityPolicy(activePolicy)
                    .build();
            ProcessorCapabilities caps = new ProcessorCapabilities(
                    this.supportsStreaming,
                    this.supportsDynamicEvaluation,
                    this.supportsBackwardsCompatibility,
                    this.supportsNamespaceAxis
            );
            PackageRegistry packageSnapshot = this.packageRegistry.snapshot();
            XsltLoader loader = new XsltLoader(this.packageRegistry, compileOptions.uriResolver(), compilePool);
            Stylesheet stylesheet = ScopedValue.where(FunctionIntrospectionHelper.CURRENT_CAPABILITIES, caps)
                    .where(PackageRegistry.CURRENT, packageSnapshot)
                    .call(() -> loader.load(inputSource, systemId, compileOptions, false, compilePool));
            CompiledStylesheet compiled = ScopedValue.where(FunctionIntrospectionHelper.CURRENT_CAPABILITIES, caps)
                    .where(PackageRegistry.CURRENT, packageSnapshot)
                    .call(() -> bytecodeCompiler.compile(stylesheet, compilePool, packageSnapshot));
            de.lyca.dagny.runtime.serializer.OutputProperties defaultProps = stylesheet.effectiveOutputProperties(null, activePolicy);
            Map<String, String> jaxpProps = toPropertyMap(defaultProps);
            return new DagnyTemplates(
                    compiled, stylesheet, jaxpProps, defaultProps,
                    compileOptions.staticParameters(), compilePool, caps, packageSnapshot, activePolicy);
        } catch (Exception e) {
            if (errorListener != null) {
                try {
                    errorListener.fatalError(new TransformerException(e));
                } catch (TransformerException ignored) {}
            }
            throw new TransformerConfigurationException("Failed to compile stylesheet: " + (e.getMessage() != null ? e.getMessage() : e.getClass().getName()), e);
        }
    }

    private InputSource toInputSource(Source source, NamePool compilePool, XmlSecurityPolicy securityPolicy) throws Exception {
        if (source instanceof StreamSource streamSource) {
            if (streamSource.getReader() != null) {
                return new InputSource(stripBom(streamSource.getReader()));
            }
            if (streamSource.getInputStream() != null) {
                InputSource is = new InputSource(streamSource.getInputStream());
                if (streamSource.getSystemId() != null) {
                    is.setSystemId(streamSource.getSystemId());
                }
                return is;
            }
            if (streamSource.getSystemId() != null) {
                return new InputSource(streamSource.getSystemId());
            }
        } else if (source instanceof SAXSource saxSource) {
            if (saxSource.getInputSource() != null) {
                return saxSource.getInputSource();
            }
            if (saxSource.getSystemId() != null) {
                return new InputSource(saxSource.getSystemId());
            }
        } else if (source instanceof DOMSource domSource) {
            return DagnyDomBridge.toInputSource(domSource, compilePool);
        } else if (source instanceof StAXSource staxSource) {
            return StaxSourceLoader.toInputSource(staxSource, compilePool, securityPolicy);
        }
        throw new UnsupportedOperationException("Unsupported JAXP Source type: " + (source != null ? source.getClass().getName() : "null"));
    }

    private static Reader stripBom(Reader reader) throws java.io.IOException {
        java.io.PushbackReader pbr = new java.io.PushbackReader(reader, 1);
        int ch = pbr.read();
        if (ch != 0xFEFF && ch != -1) {
            pbr.unread(ch);
        }
        return pbr;
    }

    @Override
    public Source getAssociatedStylesheet(Source source, String media, String title, String charset)
            throws TransformerConfigurationException {
        XmlSecurityPolicy activePolicy = this.securityState.get().policy();
        try {
            return AssociatedStylesheetResolver.resolve(source, media, title, charset, this.uriResolver, activePolicy);
        } catch (TransformerConfigurationException e) {
            if (errorListener != null) {
                try {
                    errorListener.fatalError(e);
                } catch (TransformerException ignored) {}
            }
            throw e;
        }
    }

    @Override
    public void setURIResolver(URIResolver resolver) {
        this.uriResolver = resolver;
    }

    @Override
    public URIResolver getURIResolver() {
        return uriResolver;
    }

    @Override
    public void setFeature(String name, boolean value) throws TransformerConfigurationException {
        if (name == null) {
            throw new NullPointerException("Feature name must not be null");
        }
        if (XMLConstants.FEATURE_SECURE_PROCESSING.equals(name)) {
            securityState.updateAndGet(s -> s.withSecureProcessing(value));
            return;
        }
        throw new TransformerConfigurationException("Unsupported TransformerFactory feature: " + name);
    }

    @Override
    public boolean getFeature(String name) {
        if (name == null) {
            throw new NullPointerException("Feature name must not be null");
        }
        return switch (name) {
            case StreamSource.FEATURE, StreamResult.FEATURE,
                 SAXSource.FEATURE, SAXResult.FEATURE,
                 DOMSource.FEATURE, DOMResult.FEATURE,
                 StAXSource.FEATURE, StAXResult.FEATURE -> true;
            case XMLConstants.FEATURE_SECURE_PROCESSING -> securityState.get().secureProcessing();
            default -> false;
        };
    }

    private static boolean parseBooleanAttribute(Object value) {
        if (value instanceof Boolean b) return b;
        String s = String.valueOf(value);
        return "true".equalsIgnoreCase(s) || "yes".equalsIgnoreCase(s) || "1".equals(s);
    }

    @Override
    public void setAttribute(String name, Object value) throws IllegalArgumentException {
        if (name == null) {
            throw new IllegalArgumentException("Attribute name must not be null");
        }
        if (XMLConstants.ACCESS_EXTERNAL_DTD.equals(name)) {
            if (value != null && !(value instanceof String)) {
                throw new IllegalArgumentException("ACCESS_EXTERNAL_DTD attribute must be a String");
            }
            securityState.updateAndGet(s -> s.withExplicitAccessExternalDtd((String) value));
        } else if (XMLConstants.ACCESS_EXTERNAL_STYLESHEET.equals(name)) {
            if (value != null && !(value instanceof String)) {
                throw new IllegalArgumentException("ACCESS_EXTERNAL_STYLESHEET attribute must be a String");
            }
            securityState.updateAndGet(s -> s.withExplicitAccessExternalStylesheet((String) value));
        } else if (ACCESS_EXTERNAL_RESOURCES.equals(name)) {
            if (value != null && !(value instanceof String)) {
                throw new IllegalArgumentException("access-external-resources attribute must be a String");
            }
            securityState.updateAndGet(s -> s.withExplicitAccessExternalResources((String) value));
        } else if ("static-parameters".equals(name) && value instanceof Map<?, ?> map) {
            ConcurrentHashMap<String, Sequence> next = new ConcurrentHashMap<>();
            for (var entry : map.entrySet()) {
                if (entry.getKey() != null && entry.getValue() instanceof Sequence seq) {
                    next.put(entry.getKey().toString(), seq);
                }
            }
            this.staticParameters = next;
        } else if ("streaming-fallback".equals(name)) {
            this.streamingFallbackPolicy = parseBooleanAttribute(value)
                    ? StreamingFallbackPolicy.FALLBACK_TO_NON_STREAMING
                    : StreamingFallbackPolicy.STRICT;
        } else if ("supports-streaming".equals(name)) {
            this.supportsStreaming = parseBooleanAttribute(value);
        } else if ("supports-dynamic-evaluation".equals(name)) {
            this.supportsDynamicEvaluation = parseBooleanAttribute(value);
        } else if ("supports-backwards-compatibility".equals(name)) {
            this.supportsBackwardsCompatibility = parseBooleanAttribute(value);
        } else if ("supports-namespace-axis".equals(name)) {
            this.supportsNamespaceAxis = parseBooleanAttribute(value);
        }
    }

    @Override
    public Object getAttribute(String name) throws IllegalArgumentException {
        if (name == null) {
            throw new IllegalArgumentException("Attribute name must not be null");
        }
        if (XMLConstants.ACCESS_EXTERNAL_DTD.equals(name)) {
            return securityState.get().policy().accessExternalDtd();
        } else if (XMLConstants.ACCESS_EXTERNAL_STYLESHEET.equals(name)) {
            return securityState.get().policy().accessExternalStylesheet();
        } else if (ACCESS_EXTERNAL_RESOURCES.equals(name)) {
            return securityState.get().policy().accessExternalResources();
        } else if ("static-parameters".equals(name)) {
            return Map.copyOf(this.staticParameters);
        } else if ("streaming-fallback".equals(name)) {
            return streamingFallbackPolicy == StreamingFallbackPolicy.FALLBACK_TO_NON_STREAMING;
        } else if ("supports-streaming".equals(name)) {
            return supportsStreaming;
        } else if ("supports-dynamic-evaluation".equals(name)) {
            return supportsDynamicEvaluation;
        } else if ("supports-backwards-compatibility".equals(name)) {
            return supportsBackwardsCompatibility;
        } else if ("supports-namespace-axis".equals(name)) {
            return supportsNamespaceAxis;
        }
        return null;
    }

    @Override
    public void setErrorListener(ErrorListener listener) throws IllegalArgumentException {
        this.errorListener = listener;
    }

    @Override
    public ErrorListener getErrorListener() {
        return errorListener;
    }

    private Map<String, String> toPropertyMap(de.lyca.dagny.runtime.serializer.OutputProperties props) {
        if (props == null) return Map.of();
        Map<String, String> p = new HashMap<>();
        if (props.isMethodExplicit() && props.method() != null) p.put(OutputKeys.METHOD, props.method());
        if (props.encoding() != null) p.put(OutputKeys.ENCODING, props.encoding());
        if (props.byteOrderMark()) p.put("byte-order-mark", "yes");
        p.put(OutputKeys.INDENT, props.indent() ? "yes" : "no");
        p.put(OutputKeys.OMIT_XML_DECLARATION, props.omitXmlDeclaration() ? "yes" : "no");
        if (props.standalone() != null) p.put(OutputKeys.STANDALONE, props.standalone());
        if (props.version() != null) p.put(OutputKeys.VERSION, props.version());
        if (props.doctypePublic() != null) p.put(OutputKeys.DOCTYPE_PUBLIC, props.doctypePublic());
        if (props.doctypeSystem() != null) p.put(OutputKeys.DOCTYPE_SYSTEM, props.doctypeSystem());
        if (props.mediaType() != null) p.put(OutputKeys.MEDIA_TYPE, props.mediaType());
        if (props.cdataSectionElements() != null && !props.cdataSectionElements().isEmpty()) {
            p.put(OutputKeys.CDATA_SECTION_ELEMENTS, String.join(" ", props.cdataSectionElements()));
        }
        if (props.normalizationForm() != null) p.put("normalization-form", props.normalizationForm());
        if (props.undeclarePrefixes()) p.put("undeclare-prefixes", "yes");
        if (props.htmlVersion() != null) p.put("html-version", props.htmlVersion());
        if (props.allowDuplicateNames()) p.put("allow-duplicate-names", "yes");
        if (props.itemSeparator() != null) p.put("item-separator", props.itemSeparator());
        if (props.suppressIndentation() != null && !props.suppressIndentation().isEmpty()) {
            p.put("suppress-indentation", String.join(" ", props.suppressIndentation()));
        }
        if (props.buildTree() != null) p.put("build-tree", props.buildTree() ? "yes" : "no");
        if (props.jsonNodeOutputMethod() != null) p.put("json-node-output-method", props.jsonNodeOutputMethod());
        return Map.copyOf(p);
    }
}
