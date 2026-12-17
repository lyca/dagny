// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.compiler.codegen.CompilerRuntimeBridge;
import de.lyca.dagny.jaxp.xpath.DagnyDomBridge;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.ExecutionEntry;
import de.lyca.dagny.runtime.transform.PackageLocator;
import de.lyca.dagny.runtime.transform.TransformResourceTracker;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

import javax.xml.transform.ErrorListener;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Result;
import javax.xml.transform.Source;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.URIResolver;
import javax.xml.transform.dom.DOMResult;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;

/**
 * Standard JAXP {@link Transformer} implementation delegating to a {@link CompiledStylesheet}.
 */
public final class DagnyTransformer extends Transformer {

    private final CompiledStylesheet compiledStylesheet;
    private final de.lyca.dagny.compiler.xslt.model.Stylesheet stylesheet;
    private final Map<String, String> defaultOutputProperties;
    private final OutputProperties cachedBaseOutputProperties;
    private final boolean cachedBaseOutputPropertiesValid;
    private Properties outputProperties;
    private boolean outputPropertiesModified;
    private final Map<String, Object> parameters = new HashMap<>();
    private URIResolver uriResolver;
    private ErrorListener errorListener;
    private final NamePool baseNamePool;
    private NamePool namePool;
    private boolean overlayUsedInTransform;
    private Sequence lastRawResult;
    private final Controller controller;
    private final TransformOptions defaultOptions;
    private TransformOptions options;
    private boolean primaryOutputWritten;

    public TransformOptions options() {
        return options;
    }

    public void setOptions(TransformOptions options) {
        this.options = Objects.requireNonNullElse(options, TransformOptions.DEFAULT);
    }

    public boolean isPrimaryOutputWritten() {
        return primaryOutputWritten;
    }

    public OutputProperties resolveEffectiveOutputProperties() {
        return resolveEffectiveOutputProperties(this.options);
    }

    private OutputProperties resolveEffectiveOutputProperties(TransformOptions currentOptions) {
        if (!outputPropertiesModified && currentOptions.securityPolicy() == defaultOptions.securityPolicy()) {
            return cachedBaseOutputProperties;
        }
        OutputProperties base = stylesheet != null
                ? stylesheet.effectiveOutputProperties(null, currentOptions.securityPolicy())
                : OutputProperties.DEFAULT;
        if (outputProperties != null) {
            return resolveOutputProperties(base, outputProperties);
        }
        return defaultOutputProperties.isEmpty()
                ? base
                : resolveOutputProperties(base, DagnyTemplates.toProperties(defaultOutputProperties));
    }

    public Sequence getLastRawResult() {
        return lastRawResult;
    }

    public Controller getController() {
        return controller;
    }

    public Controller controller() {
        return controller;
    }

    DagnyTransformer(
            CompiledStylesheet compiledStylesheet,
            de.lyca.dagny.compiler.xslt.model.Stylesheet stylesheet,
            Map<String, String> defaultOutputProperties,
            OutputProperties cachedBaseOutputProperties,
            boolean cachedBaseOutputPropertiesValid,
            Controller controller,
            NamePool namePool,
            TransformOptions defaultOptions
    ) {
        this.compiledStylesheet = compiledStylesheet;
        this.stylesheet = stylesheet;
        this.defaultOutputProperties = defaultOutputProperties != null ? defaultOutputProperties : Map.of();
        this.defaultOptions = defaultOptions != null ? defaultOptions : TransformOptions.DEFAULT;
        this.options = this.defaultOptions;
        this.cachedBaseOutputProperties = cachedBaseOutputProperties != null
                ? cachedBaseOutputProperties
                : DagnyTemplates.computeBaseOutputProperties(stylesheet, this.defaultOutputProperties, this.defaultOptions.securityPolicy());
        this.cachedBaseOutputPropertiesValid = cachedBaseOutputProperties != null
                ? cachedBaseOutputPropertiesValid
                : DagnyTemplates.isValidOutputProperties(this.cachedBaseOutputProperties);
        de.lyca.dagny.runtime.transform.Executable compiledExec = compiledStylesheet != null ? compiledStylesheet.getExecutable() : null;
        NamePool resolvedPool = namePool != null ? namePool
                : (compiledExec != null && compiledExec.namePool() != null
                        ? compiledExec.namePool()
                        : NamePool.getDefault().createChildPool());
        this.baseNamePool = (resolvedPool.isUnshared() && resolvedPool.getParent() != null)
                ? resolvedPool.getParent()
                : resolvedPool;
        this.namePool = resolvedPool.isUnshared() ? resolvedPool : null;
        this.controller = controller != null ? controller : new Controller(compiledExec, null, CompilerRuntimeBridge.SERVICES);
        if (compiledExec != null) {
            this.controller.bindExecutableIfAbsent(compiledExec);
        }
        if (this.namePool != null) {
            this.controller.setNamePool(this.namePool);
        }
        if (stylesheet != null) {
            if (stylesheet.namespaces() != null) {
                this.controller.setStylesheetNamespaces(stylesheet.namespaces());
            }
            if (stylesheet.stylesheetStore() != null) {
                this.controller.setStylesheetStore(stylesheet.stylesheetStore());
            }
        }
    }

    public DagnyTransformer(
            CompiledStylesheet compiledStylesheet, de.lyca.dagny.compiler.xslt.model.Stylesheet stylesheet,
            Properties outputProperties, Controller controller, NamePool namePool, TransformOptions defaultOptions) {
        this(compiledStylesheet, stylesheet, DagnyTemplates.toImmutablePropertyMap(outputProperties),
                null, false, controller, namePool, defaultOptions);
    }

    public DagnyTransformer(CompiledStylesheet compiledStylesheet, de.lyca.dagny.compiler.xslt.model.Stylesheet stylesheet, Properties outputProperties, Controller controller, NamePool namePool) {
        this(compiledStylesheet, stylesheet, outputProperties, controller, namePool, TransformOptions.DEFAULT);
    }

    public DagnyTransformer(CompiledStylesheet compiledStylesheet, de.lyca.dagny.compiler.xslt.model.Stylesheet stylesheet, Properties outputProperties, Controller controller) {
        this(compiledStylesheet, stylesheet, outputProperties, controller, null, TransformOptions.DEFAULT);
    }

    public DagnyTransformer(CompiledStylesheet compiledStylesheet, de.lyca.dagny.compiler.xslt.model.Stylesheet stylesheet, Properties outputProperties) {
        this(compiledStylesheet, stylesheet, outputProperties, null, null, TransformOptions.DEFAULT);
    }

    public DagnyTransformer(CompiledStylesheet compiledStylesheet, Properties outputProperties) {
        this(compiledStylesheet, null, outputProperties, null, null, TransformOptions.DEFAULT);
    }

    public CompiledStylesheet compiledStylesheet() {
        return compiledStylesheet;
    }

    public NamePool getNamePool() {
        if (namePool == null) {
            namePool = baseNamePool.createTransformOverlay();
            controller.setNamePool(namePool);
        }
        return namePool;
    }

    public NamePool namePool() {
        return getNamePool();
    }

    @Override
    public void reset() {
        parameters.clear();
        this.outputProperties = null;
        this.outputPropertiesModified = false;
        this.uriResolver = null;
        this.errorListener = null;
        this.lastRawResult = null;
        this.primaryOutputWritten = false;
        this.options = this.defaultOptions;
        this.namePool = null;
        this.overlayUsedInTransform = false;
        controller.reset();
    }

    @Override
    public void transform(Source xmlSource, Result xmlResult) throws TransformerException {
        try {
            ScopedValue.where(Controller.CURRENT, controller).run(() -> {
                try {
                    transformInternal(xmlSource, xmlResult);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        } catch (RuntimeException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (errorListener != null) {
                try {
                    errorListener.fatalError(new TransformerException(cause));
                } catch (TransformerException ignored) {}
            }
            if (cause instanceof TransformerException te) throw te;
            throw new TransformerException("Transformation failed: " + cause.getMessage(), cause);
        } catch (Exception e) {
            if (errorListener != null) {
                errorListener.fatalError(new TransformerException(e));
            }
            throw new TransformerException("Transformation failed: " + e.getMessage(), e);
        }
    }

    private void transformInternal(Source xmlSource, Result xmlResult) throws Exception {
        controller.reset();
        this.lastRawResult = null;
        boolean rawDelivery = this.options.rawDeliveryFormat();
        boolean completedNormally = false;
        try {
            executeTransform(xmlSource, xmlResult);
            completedNormally = true;
        } finally {
            if (controller.hasTrackedResources()) {
                Set<NodeStore> retained = completedNormally
                        ? TransformResourceTracker.collectNodeStores(this.lastRawResult, controller.rawResultSequence())
                        : Set.of();
                controller.closeTransformResources(retained);
            }
            if (!completedNormally || !rawDelivery) {
                this.namePool = null;
                this.overlayUsedInTransform = false;
                controller.setNamePool(null);
            }
        }
    }

    private void executeTransform(Source xmlSource, Result xmlResult) throws Exception {
        TransformOptions currentOptions = this.options;
        controller.setXmlSecurityPolicy(currentOptions.securityPolicy());
        if (currentOptions.defaultLanguage() != null) {
            controller.setDefaultLanguage(currentOptions.defaultLanguage());
        }
        if (currentOptions.collationResolver() != null) {
            controller.setCollationResolver(currentOptions.collationResolver());
        }
        if (currentOptions.messageListener() != null) {
            controller.setMessageListener(currentOptions.messageListener());
        }
        if (currentOptions.packageRegistry() != null) {
            controller.setPackageLocator(currentOptions.packageRegistry().snapshot());
        } else if (controller.packageLocator() == PackageLocator.EMPTY && this.defaultOptions.packageRegistry() != null) {
            controller.setPackageLocator(this.defaultOptions.packageRegistry().snapshot());
        }
        NamePool overlay = (!overlayUsedInTransform && this.namePool != null)
                ? this.namePool
                : baseNamePool.createTransformOverlay();
        this.namePool = overlay;
        this.overlayUsedInTransform = true;
        controller.setNamePool(overlay);
        controller.setActiveCompiledStylesheet(this.compiledStylesheet);
        this.primaryOutputWritten = false;
        NodeStore store;
        int defaultInitNode;
        if (currentOptions.initialSourceStore() != null) {
            store = currentOptions.initialSourceStore();
            int srcNode = currentOptions.initialSourceNode() >= 0 ? currentOptions.initialSourceNode() : store.getDocumentNode();
            defaultInitNode = srcNode;
        } else {
            store = loadSourceToStore(xmlSource, overlay, currentOptions.initialDocumentUri());
            defaultInitNode = (xmlSource != null && store != null) ? store.getDocumentNode() : -1;
        }
        controller.setInitialDocument(store);
        controller.setInitialContextNode(currentOptions.initialContextNode() != null ? currentOptions.initialContextNode() : defaultInitNode);
        if (currentOptions.resultDocumentHandler() != null) {
            controller.setResultDocumentHandler(currentOptions.resultDocumentHandler());
        }
        controller.setAssertionsEnabled(currentOptions.assertionsEnabled());
        controller.setDynamicEvaluationEnabled(currentOptions.dynamicEvaluationEnabled());
        controller.setStreamingEnabled(currentOptions.streamingEnabled());
        controller.setBackwardsCompatibilityEnabled(currentOptions.backwardsCompatibilityEnabled());
        controller.setStrictBytecodeOnly(currentOptions.strictBytecodeOnly());
        boolean useCachedBase = !outputPropertiesModified
                && currentOptions.securityPolicy() == defaultOptions.securityPolicy();
        OutputProperties effectiveProps = useCachedBase
                ? cachedBaseOutputProperties
                : resolveEffectiveOutputProperties(currentOptions);
        boolean rawDelivery = currentOptions.rawDeliveryFormat();
        DOMResult domResult = (!rawDelivery && xmlResult instanceof DOMResult dr) ? dr : null;
        OpenedWriter openedWriter = null;
        if (!rawDelivery) {
            if (!useCachedBase || !cachedBaseOutputPropertiesValid) {
                effectiveProps.validate();
            }
            if (domResult == null) {
                Charset charset = resolveCharset(effectiveProps.encoding());
                openedWriter = openResultWriter(xmlResult, charset);
            }
        }
        try (OpenedWriter managedWriter = openedWriter) {
            XmlSerializer serializer;
            CaptureSerializer rawCapture = null;
            CaptureSerializer domCapture = null;
            if (rawDelivery) {
                rawCapture = new CaptureSerializer(true);
                rawCapture.setTemporaryOutputState(false);
                serializer = rawCapture;
            } else if (domResult != null) {
                domCapture = new CaptureSerializer(null, false, effectiveProps, null);
                domCapture.setTemporaryOutputState(false);
                serializer = domCapture;
            } else {
                if (effectiveProps.byteOrderMark() && managedWriter.byteBacked() && needsExplicitBom(managedWriter.charset())) {
                    managedWriter.writer().write('\uFEFF');
                }
                serializer = new XmlSerializer(managedWriter.writer(), effectiveProps);
                if (stylesheet != null && "1.0".equals(stylesheet.version())) {
                    serializer.setSuppressImplicitXhtmlDefault(true);
                }
            }
            executeWithSerializer(xmlSource, xmlResult, currentOptions, store, serializer, rawCapture, domCapture, domResult, managedWriter);
        }
    }

    private void executeWithSerializer(
            Source xmlSource,
            Result xmlResult,
            TransformOptions currentOptions,
            NodeStore store,
            XmlSerializer serializer,
            CaptureSerializer rawCapture,
            CaptureSerializer domCapture,
            DOMResult domResult,
            OpenedWriter managedWriter
    ) throws Exception {
        boolean rawDelivery = rawCapture != null;
        controller.setSerializer(serializer);
        if (stylesheet != null) {
            controller.setAttachment("stylesheet", stylesheet);
            if (stylesheet.stylesheetStore() != null) {
                controller.setStylesheetStore(stylesheet.stylesheetStore());
            }
        }
        if (xmlResult != null && xmlResult.getSystemId() != null && !xmlResult.getSystemId().isEmpty()) {
            controller.setBaseOutputUri(xmlResult.getSystemId());
        } else if (parameters.get("base-output-uri") instanceof String bou) {
            controller.setBaseOutputUri(bou);
        }

        Map<String, Sequence> convertedParams = new HashMap<>();
        for (Map.Entry<String, Object> e : parameters.entrySet()) {
            convertedParams.put(e.getKey(), toSequence(e.getValue()));
        }
        controller.setSuppliedParameters(convertedParams);
        for (var entry : convertedParams.entrySet()) {
            controller.globalFrame().setVariable(entry.getKey(), entry.getValue());
        }

        Object itp = parameters.get("xsl:initial-template-params");
        if (itp == null) itp = parameters.get("initial-template-params");
        if (itp instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                Sequence s = toSequence(entry.getValue());
                controller.passParam(String.valueOf(entry.getKey()), s);
                if (!controller.pendingParamsStack().isEmpty()) {
                    controller.pendingParamsStack().peek().put(String.valueOf(entry.getKey()), s);
                }
            }
        }
        Object ittp = parameters.get("xsl:initial-template-tunnel-params");
        if (ittp == null) ittp = parameters.get("initial-template-tunnel-params");
        if (ittp instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                Sequence s = toSequence(entry.getValue());
                controller.passTunnelParam(String.valueOf(entry.getKey()), s);
                if (!controller.tunnelStack().isEmpty()) {
                    controller.tunnelStack().peek().put(String.valueOf(entry.getKey()), s);
                }
            }
        }
        Object imp = parameters.get("xsl:initial-mode-params");
        if (imp == null) imp = parameters.get("initial-mode-params");
        if (imp instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                Sequence s = toSequence(entry.getValue());
                controller.passParam(String.valueOf(entry.getKey()), s);
                if (!controller.pendingParamsStack().isEmpty()) {
                    controller.pendingParamsStack().peek().put(String.valueOf(entry.getKey()), s);
                }
            }
        }
        Object imtp = parameters.get("xsl:initial-mode-tunnel-params");
        if (imtp == null) imtp = parameters.get("initial-mode-tunnel-params");
        if (imtp instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                Sequence s = toSequence(entry.getValue());
                controller.passTunnelParam(String.valueOf(entry.getKey()), s);
                if (!controller.tunnelStack().isEmpty()) {
                    controller.tunnelStack().peek().put(String.valueOf(entry.getKey()), s);
                }
            }
        }

        String initialTemplate = (String) parameters.get("xsl:initial-template");
        if (initialTemplate == null) {
            initialTemplate = (String) parameters.get("initial-template");
        }
        String initialMode = (String) parameters.get("xsl:initial-mode");
        if (initialMode == null) {
            initialMode = (String) parameters.get("initial-mode");
        }
        String initialFunction = (String) parameters.get("xsl:initial-function");
        if (initialFunction == null) {
            initialFunction = (String) parameters.get("initial-function");
        }

        if (initialFunction != null) {
            compiledStylesheet.transform(controller, store, null, ExecutionEntry.INITIAL_FUNCTION, null, serializer);

            Object rawParams = parameters.get("initial-function-params");
            if (rawParams == null) {
                rawParams = parameters.get("xsl:initial-function-params");
            }
            List<Sequence> funcArgs = new ArrayList<>();
            if (rawParams instanceof List<?> list) {
                for (Object p : list) {
                    funcArgs.add(toSequence(p));
                }
            }

            int arity = funcArgs.size();
            String uri;
            String local;
            if (initialFunction.startsWith("Q{")) {
                int close = initialFunction.indexOf("}");
                uri = initialFunction.substring(2, close);
                local = initialFunction.substring(close + 1);
            } else if (initialFunction.contains(":")) {
                int colon = initialFunction.indexOf(":");
                String prefix = initialFunction.substring(0, colon);
                local = initialFunction.substring(colon + 1);
                uri = stylesheet != null && stylesheet.namespaces() != null ? stylesheet.namespaces().get(prefix) : null;
            } else {
                uri = "";
                local = initialFunction;
            }

            de.lyca.dagny.runtime.transform.FunctionDefinition func = TransformRuntime.getFunctionByQName(uri, local, arity);
            if (func == null) {
                throw new de.lyca.dagny.runtime.error.DynamicError("XTDE0041", "Initial function not found: " + initialFunction + "#" + arity);
            }
            String vis = func.declaredVisibility();
            if (!"public".equals(vis) && !"final".equals(vis)) {
                throw new de.lyca.dagny.runtime.error.DynamicError("XTDE0041", "Initial function must be declared public or final: " + initialFunction);
            }
            if ("abstract".equals(func.visibility())) {
                throw new de.lyca.dagny.runtime.error.DynamicError("XTDE3052", "Cannot invoke abstract function: " + initialFunction + "#" + arity);
            }

            Sequence result = func.invoke(store, -1, funcArgs, controller);
            this.lastRawResult = result;
            controller.setRawResultSequence(result);
            if (!rawDelivery) {
                TransformRuntime.emitSequence(result, serializer);
                if (domCapture != null) {
                    finishDomOutput(domCapture, domResult);
                } else {
                    serializer.ensureDocumentEnded();
                    managedWriter.flush();
                    this.primaryOutputWritten = serializer.hasWrittenContent() || controller.primaryWrittenByResultDoc();
                }
            } else {
                this.primaryOutputWritten = (result != null && !result.isEmpty()) || controller.primaryWrittenByResultDoc();
            }
            return;
        }

        Object initMatchSel = parameters.get("initial-match-selection");
        if (initMatchSel == null) {
            initMatchSel = parameters.get("xsl:initial-match-selection");
        }

        if (xmlSource == null && currentOptions.initialSourceStore() == null && initialTemplate == null && initMatchSel == null) {
            if (stylesheet != null && (stylesheet.findTemplateByName("xsl:initial-template") != null ||
                                       stylesheet.findTemplateByName("Q{http://www.w3.org/1999/XSL/Transform}initial-template") != null ||
                                       stylesheet.findTemplateByName("initial-template") != null)) {
                initialTemplate = "xsl:initial-template";
            } else {
                throw new de.lyca.dagny.runtime.error.DynamicError("XTDE0044", "Transformation invoked without an initial template and without an initial match selection");
            }
        }

        if (initMatchSel != null && initialTemplate == null) {
            compiledStylesheet.transform(controller, store, initialMode, ExecutionEntry.INIT_GLOBALS_ONLY, null, serializer);
            String effectiveMode = initialMode;
            if (effectiveMode == null || "#default".equals(effectiveMode)) {
                effectiveMode = (stylesheet != null && stylesheet.defaultMode() != null) ? stylesheet.defaultMode() : "#default";
            } else if ("#unnamed".equals(effectiveMode)) {
                effectiveMode = "#default";
            }
            Sequence selSeq = toSequence(initMatchSel);
            int total = selSeq.size();
            int pos = 1;
            var it = selSeq.iterate();
            while (it.hasNext()) {
                Item item = it.next();
                int synthId = controller.registerSyntheticItem(item);
                controller.pushIteration(pos++, total, item);
                try {
                    compiledStylesheet.applyTemplates(controller, store, synthId, effectiveMode, serializer);
                } finally {
                    controller.popIteration();
                    controller.removeSyntheticItem(synthId);
                }
            }
            finishTransformOutput(serializer, rawCapture, domCapture, domResult, managedWriter);
            return;
        }

        ExecutionEntry entry = (initialTemplate != null && !initialTemplate.isEmpty())
                ? ExecutionEntry.NAMED_TEMPLATE
                : ExecutionEntry.MATCH;
        compiledStylesheet.transform(controller, store, initialMode, entry, initialTemplate, serializer);
        finishTransformOutput(serializer, rawCapture, domCapture, domResult, managedWriter);
    }

    private void finishTransformOutput(
            XmlSerializer serializer,
            CaptureSerializer rawCapture,
            CaptureSerializer domCapture,
            DOMResult domResult,
            OpenedWriter managedWriter
    ) throws Exception {
        if (rawCapture != null) {
            Sequence captured = rawCapture.getCapturedSequence();
            if (captured == null || captured.isEmpty()) {
                captured = controller.rawResultSequence();
            }
            this.lastRawResult = captured != null ? captured : Sequence.empty();
            this.primaryOutputWritten = !this.lastRawResult.isEmpty() || controller.primaryWrittenByResultDoc();
        } else if (domCapture != null) {
            finishDomOutput(domCapture, domResult);
        } else {
            serializer.ensureDocumentEnded();
            managedWriter.flush();
            this.primaryOutputWritten = serializer.hasWrittenContent() || controller.primaryWrittenByResultDoc();
            this.lastRawResult = controller.rawResultSequence();
        }
    }

    private void finishDomOutput(CaptureSerializer domCapture, DOMResult domResult) throws Exception {
        NodeItem docItem = domCapture.constructComplexContentDocument();
        DomResultWriter.writeDocument(docItem.nodeStore(), docItem.nodeId(), domResult);
        this.primaryOutputWritten = !domCapture.getCapturedItems().isEmpty()
                || domCapture.contentMutationCount() > 0
                || controller.primaryWrittenByResultDoc();
        this.lastRawResult = controller.rawResultSequence();
    }

    private Sequence toSequence(Object val) {
        if (val == null) return Sequence.empty();
        if (val instanceof Sequence s) return s;
        if (val instanceof String s) return StringValue.of(s);
        if (val instanceof Integer i) return IntegerValue.of(i);
        if (val instanceof Long l) return IntegerValue.of(l);
        if (val instanceof Double d) return DoubleValue.of(d);
        if (val instanceof Boolean b) return BooleanValue.of(b);
        return StringValue.of(val.toString());
    }

    private NodeStore loadSourceToStore(Source source, NamePool overlay, String initialDocumentUri) throws Exception {
        if (source == null) {
            de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder b = FlatNodeStore.builder(overlay);
            b.startDocument();
            b.endDocument();
            return b.build();
        }
        de.lyca.dagny.runtime.loader.WhitespaceFilter filter = compiledStylesheet != null ? compiledStylesheet.getWhitespaceFilter() : null;
        XmlTreeLoader loader = new XmlTreeLoader(overlay, this.options.securityPolicy()).setSharedOffheapArena(true);
        if (source instanceof StreamSource streamSource) {
            NodeStore loaded;
            if (streamSource.getReader() != null) {
                loaded = loader.loadNodeStore(streamSource.getReader(), filter, streamSource.getSystemId());
            } else if (streamSource.getInputStream() != null) {
                loaded = loader.loadNodeStore(streamSource.getInputStream(), filter, streamSource.getSystemId());
            } else if (streamSource.getSystemId() != null) {
                String sysId = streamSource.getSystemId();
                java.nio.file.Path path = sysId.startsWith("file:") ? java.nio.file.Path.of(java.net.URI.create(sysId)) : java.nio.file.Path.of(sysId);
                loaded = initialDocumentUri != null
                        ? loader.loadNodeStore(path, filter, initialDocumentUri)
                        : loader.loadNodeStore(path, filter);
            } else {
                return FlatNodeStore.builder(overlay).build();
            }
            controller.trackResource(loaded);
            return loaded;
        } else if (source instanceof javax.xml.transform.sax.SAXSource saxSource && saxSource.getInputSource() != null) {
            org.xml.sax.InputSource is = saxSource.getInputSource();
            NodeStore loaded;
            if (is.getCharacterStream() != null) {
                loaded = loader.loadNodeStore(is.getCharacterStream(), filter, is.getSystemId());
            } else if (is.getByteStream() != null) {
                loaded = loader.loadNodeStore(is.getByteStream(), filter, is.getSystemId());
            } else if (is.getSystemId() != null) {
                String sysId = is.getSystemId();
                java.nio.file.Path path = sysId.startsWith("file:") ? java.nio.file.Path.of(java.net.URI.create(sysId)) : java.nio.file.Path.of(sysId);
                loaded = loader.loadNodeStore(path, filter);
            } else {
                return FlatNodeStore.builder(overlay).build();
            }
            controller.trackResource(loaded);
            return loaded;
        } else if (source instanceof DOMSource domSource) {
            String effectiveUri = (initialDocumentUri != null && !initialDocumentUri.isEmpty())
                    ? initialDocumentUri
                    : domSource.getSystemId();
            NodeStore loaded = DagnyDomBridge.fromDomDocument(domSource.getNode(), overlay, filter, effectiveUri).store();
            controller.trackResource(loaded);
            return loaded;
        }
        throw new UnsupportedOperationException("Unsupported JAXP Source type: " + (source != null ? source.getClass().getName() : "null"));
    }

    private record OpenedWriter(Writer writer, boolean ownsResource, boolean byteBacked, Charset charset) implements AutoCloseable {
        void flush() throws IOException {
            if (writer != null) {
                writer.flush();
            }
        }

        @Override
        public void close() throws IOException {
            if (ownsResource && writer != null) {
                writer.close();
            }
        }
    }

    private static Charset resolveCharset(String encoding) {
        if (encoding == null || encoding.isEmpty() || "UTF-8".equalsIgnoreCase(encoding)) {
            return StandardCharsets.UTF_8;
        }
        String trimmed = encoding.trim();
        if (trimmed.isEmpty() || "UTF-8".equalsIgnoreCase(trimmed)) {
            return StandardCharsets.UTF_8;
        }
        try {
            return Charset.forName(trimmed);
        } catch (Exception e) {
            throw new de.lyca.dagny.runtime.error.DynamicError("SESU0007", "Unsupported encoding: " + encoding);
        }
    }

    private static boolean needsExplicitBom(Charset charset) {
        if (charset == null) {
            return false;
        }
        if (StandardCharsets.UTF_16.equals(charset) || "X-UTF-16LE-BOM".equalsIgnoreCase(charset.name())) {
            return false;
        }
        return charset.newEncoder().canEncode('\uFEFF');
    }

    private static Path resolveResultPath(String systemId) {
        if (systemId.regionMatches(true, 0, "file:", 0, 5)) {
            return Path.of(URI.create(systemId));
        }
        return Path.of(systemId);
    }

    private OpenedWriter openResultWriter(Result result, Charset charset) throws IOException {
        if (result instanceof StreamResult streamResult) {
            if (streamResult.getWriter() != null) {
                return new OpenedWriter(streamResult.getWriter(), false, false, charset);
            }
            if (streamResult.getOutputStream() != null) {
                return new OpenedWriter(new OutputStreamWriter(streamResult.getOutputStream(), charset), false, true, charset);
            }
            if (streamResult.getSystemId() != null && !streamResult.getSystemId().isEmpty()) {
                Path path = resolveResultPath(streamResult.getSystemId());
                return new OpenedWriter(Files.newBufferedWriter(path, charset), true, true, charset);
            }
            throw new IllegalArgumentException("StreamResult has no Writer, OutputStream, or systemId");
        }
        throw new UnsupportedOperationException("Unsupported JAXP Result type: " + (result != null ? result.getClass().getName() : "null"));
    }

    @Override
    public void setParameter(String name, Object value) {
        parameters.put(name, value);
    }

    @Override
    public Object getParameter(String name) {
        return parameters.get(name);
    }

    @Override
    public void clearParameters() {
        parameters.clear();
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
    public void setOutputProperties(Properties oformat) {
        if (oformat == null) {
            this.outputProperties = null;
            this.outputPropertiesModified = false;
        } else {
            this.outputProperties = (Properties) oformat.clone();
            this.outputPropertiesModified = true;
        }
    }

    @Override
    public Properties getOutputProperties() {
        return outputProperties != null
                ? (Properties) outputProperties.clone()
                : DagnyTemplates.toProperties(defaultOutputProperties);
    }

    @Override
    public void setOutputProperty(String name, String value) throws IllegalArgumentException {
        if (outputProperties == null) {
            outputProperties = DagnyTemplates.toProperties(defaultOutputProperties);
        }
        outputProperties.setProperty(name, value);
        outputPropertiesModified = true;
    }

    @Override
    public String getOutputProperty(String name) throws IllegalArgumentException {
        return outputProperties != null
                ? outputProperties.getProperty(name)
                : defaultOutputProperties.get(name);
    }

    @Override
    public void setErrorListener(ErrorListener listener) throws IllegalArgumentException {
        this.errorListener = listener;
    }

    @Override
    public ErrorListener getErrorListener() {
        return errorListener;
    }

    private static boolean parseTruthy(String raw, boolean fallback) {
        if (raw == null) return fallback;
        String t = raw.trim();
        return "yes".equalsIgnoreCase(t) || "true".equalsIgnoreCase(t) || "1".equals(t);
    }

    private static boolean parseNotFalsy(String raw, boolean fallback) {
        if (raw == null) return fallback;
        String t = raw.trim();
        return !"no".equalsIgnoreCase(t) && !"false".equalsIgnoreCase(t) && !"0".equals(t);
    }

    static OutputProperties resolveOutputProperties(OutputProperties base, Properties p) {
        if (p == null || p.isEmpty()) return base != null ? base : OutputProperties.DEFAULT;
        if (base == null) base = OutputProperties.DEFAULT;
        String indent = p.getProperty(OutputKeys.INDENT);
        String omit = p.getProperty(OutputKeys.OMIT_XML_DECLARATION);
        String version = p.getProperty(OutputKeys.VERSION, base.version());
        String buildTreeStr = p.getProperty("build-tree");
        return new OutputProperties(
                p.getProperty(OutputKeys.METHOD, base.method()),
                parseTruthy(p.getProperty("byte-order-mark"), base.byteOrderMark()),
                base.cdataSectionElements(),
                p.getProperty(OutputKeys.DOCTYPE_PUBLIC, base.doctypePublic()),
                p.getProperty(OutputKeys.DOCTYPE_SYSTEM, base.doctypeSystem()),
                p.getProperty(OutputKeys.ENCODING, base.encoding()),
                indent != null ? "yes".equalsIgnoreCase(indent) : base.indent(),
                p.getProperty(OutputKeys.MEDIA_TYPE, base.mediaType()),
                omit != null ? "yes".equalsIgnoreCase(omit) : base.omitXmlDeclaration(),
                p.getProperty(OutputKeys.STANDALONE, base.standalone()),
                version != null ? version : base.version(),
                base.characterMaps(),
                parseNotFalsy(p.getProperty("escape-uri-attributes"), base.escapeUriAttributes()),
                base.isMethodExplicit() || p.containsKey(OutputKeys.METHOD),
                parseNotFalsy(p.getProperty("include-content-type"), base.includeContentType()),
                p.getProperty("html-version", base.htmlVersion()),
                parseTruthy(p.getProperty("allow-duplicate-names"), base.allowDuplicateNames()),
                parseTruthy(p.getProperty("undeclare-prefixes"), base.undeclarePrefixes()),
                p.getProperty("normalization-form", base.normalizationForm()),
                p.containsKey("item-separator") ? p.getProperty("item-separator") : base.itemSeparator(),
                base.suppressIndentation(),
                buildTreeStr != null ? Boolean.valueOf(parseTruthy(buildTreeStr, false)) : base.buildTree(),
                p.getProperty("json-node-output-method", base.jsonNodeOutputMethod())
        );
    }
}
