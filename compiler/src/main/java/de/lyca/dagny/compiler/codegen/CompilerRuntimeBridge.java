package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.PatternMatcher;
import de.lyca.dagny.compiler.xslt.eval.AstInstructionEvaluator;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import de.lyca.dagny.jaxp.DagnyTransformer;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.compiler.xslt.loader.PackageRegistry;
import de.lyca.dagny.runtime.error.XsltException;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler;
import de.lyca.dagny.runtime.transform.DocumentRuntime;
import de.lyca.dagny.runtime.xdm.*;

import javax.xml.transform.Source;
import javax.xml.transform.Transformer;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.File;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.URI;

public final class CompilerRuntimeBridge {
    private static volatile boolean initialized = false;

    public static synchronized void initialize() {
        if (initialized) return;
        Controller.setDefaultXPathEvaluatorBridge(new Controller.XPathEvaluatorBridge() {
            @Override
            public Sequence evaluate(Object ast, NodeStore store, int node, int pos, int last, Map<String, Sequence> vars) {
                if (ast instanceof List<?> instructions) {
                    List<Item> items = new ArrayList<>();
                    Controller ctrl = Controller.current() != null ? Controller.current() : TransformRuntime.getController();
                    if (ctrl != null) {
                        ctrl.pushIteration(pos, last);
                    }
                    try {
                        de.lyca.dagny.compiler.xslt.eval.AstInstructionEvaluator.evaluateFunctionInstructions(store, node, (List<de.lyca.dagny.compiler.xslt.model.XsltInstruction>) instructions, items);
                    } finally {
                        if (ctrl != null) {
                            ctrl.popIteration();
                        }
                    }
                    return Sequence.of(items.toArray(Item[]::new));
                }
                return XPathEvaluator.eval((XPathNode) ast, new XPathEvaluator.DynamicContext(Controller.current(), store, node, pos, last, vars != null ? vars : Collections.emptyMap()));
            }

            @Override
            public Sequence evaluateItem(Controller controller, Object ast, Item item, int pos, int last, Map<String, Sequence> vars) {
                if (ast instanceof List<?> instructions) {
                    NodeStore store = item instanceof de.lyca.dagny.runtime.xdm.NodeItem ni ? ni.nodeStore() : null;
                    int node = item instanceof de.lyca.dagny.runtime.xdm.NodeItem ni ? ni.nodeId() : NodeStore.NULL_NODE;
                    List<Item> items = new ArrayList<>();
                    Controller ctrl = controller != null ? controller : (Controller.current() != null ? Controller.current() : TransformRuntime.getController());
                    if (ctrl != null) {
                        ctrl.pushIteration(pos, last, item);
                    }
                    try {
                        de.lyca.dagny.compiler.xslt.eval.AstInstructionEvaluator.evaluateFunctionInstructions(store, node, (List<de.lyca.dagny.compiler.xslt.model.XsltInstruction>) instructions, items);
                    } finally {
                        if (ctrl != null) {
                            ctrl.popIteration();
                        }
                    }
                    return Sequence.of(items.toArray(Item[]::new));
                }
                return XPathEvaluator.eval((XPathNode) ast, new XPathEvaluator.DynamicContext(controller != null ? controller : Controller.current(), item, pos, last, vars != null ? vars : Collections.emptyMap()));
            }
        });

        Controller.setDefaultPatternMatcherBridge(new Controller.PatternMatcherBridge() {
            @Override
            public boolean matches(Object ast, NodeStore store, int node) {
                return matches(ast, store, node, null);
            }

            @Override
            public boolean matches(Object ast, NodeStore store, int node, Item current) {
                return PatternMatcher.matches((XPathNode) ast, Controller.current(), store, node, Collections.emptyMap(), current);
            }

            @Override
            public boolean matchesItem(Controller controller, Object ast, Item item) {
                return PatternMatcher.matches((XPathNode) ast, controller != null ? controller : Controller.current(), null, -1, Collections.emptyMap(), item);
            }
        });

        Controller.setDefaultAvtEvaluator(new Controller.AvtEvaluator() {
            @Override
            public String evaluate(NodeStore store, int contextNode, Object avt) {
                return AstInstructionEvaluator.evaluateAvtObject(store, contextNode, avt);
            }

            @Override
            public String evaluateItem(Controller controller, Item item, Object avt) {
                return AstInstructionEvaluator.evaluateAvtItem(controller, item, avt);
            }
        });

        Controller.setDefaultOutputPropertiesResolver((ctrl, format, inScopeNs, useCharacterMaps) -> {
            Stylesheet stylesheet = null;
            if (ctrl != null && ctrl.currentPackageStylesheet() instanceof Stylesheet pkgSs) {
                stylesheet = pkgSs;
            }
            if (stylesheet == null && ctrl != null) {
                stylesheet = ctrl.getAttachment("stylesheet");
            }
            if (stylesheet == null) {
                stylesheet = AstInstructionEvaluator.getCurrentStylesheet();
            }
            if (format != null && !format.isEmpty() && stylesheet != null) {
                String resolvedFormat = stylesheet.resolveNamedOutputFormat(format, inScopeNs);
                if (resolvedFormat == null) {
                    throw new XsltDynamicError("XTDE1460", "Unknown output format: " + format);
                }
                format = resolvedFormat;
            }
            OutputProperties baseProps = stylesheet != null ? stylesheet.effectiveOutputProperties(format) : OutputProperties.DEFAULT;
            Map<String, String> mergedCharMaps = AstInstructionEvaluator.resolveMergedCharMaps(baseProps.characterMaps(), useCharacterMaps, stylesheet);
            return baseProps.withCharacterMaps(mergedCharMaps);
        });
        Controller.setDefaultStreamingNavigatorBridge(de.lyca.dagny.compiler.streaming.StreamingPathNavigator.INSTANCE);

        Controller.setDefaultTransformBridge((ctrl, opt) -> {
            if (!(opt instanceof MapItem map)) {
                throw new XsltTypeError("XPTY0004", "Option argument for fn:transform must be a map");
            }

            Sequence locSeq = map.get(StringValue.of("stylesheet-location"));
            Sequence textSeq = map.get(StringValue.of("stylesheet-text"));
            Sequence nodeSeq = map.get(StringValue.of("stylesheet-node"));
            Sequence pkgNameSeq = map.get(StringValue.of("package-name"));
            Sequence pkgVerSeq = map.get(StringValue.of("package-version"));

            String pkgName = (pkgNameSeq != null && !pkgNameSeq.isEmpty()) ? pkgNameSeq.head().stringValue() : null;
            String pkgVer = (pkgVerSeq != null && !pkgVerSeq.isEmpty()) ? pkgVerSeq.head().stringValue() : null;

            DagnyTransformerFactory factory = new DagnyTransformerFactory();
            Source xslSource = null;

            if (pkgName != null) {
                PackageRegistry.Entry entry = PackageRegistry.getDefault().find(pkgName, pkgVer);
                if (entry == null) {
                    throw new XsltDynamicError("FOXT0002", "Package not found: " + pkgName);
                }
                Object src = entry.source();
                if (src instanceof File f) {
                    xslSource = new StreamSource(f);
                } else if (src instanceof String s) {
                    xslSource = new StreamSource(new StringReader(s));
                } else if (src instanceof Source s) {
                    xslSource = s;
                } else {
                    throw new XsltDynamicError("FOXT0002", "Unsupported package source: " + src);
                }
            } else if (locSeq != null && !locSeq.isEmpty()) {
                String loc = locSeq.head().stringValue();
                URI resolvedUri;
                try {
                    String baseUriStr = DocumentRuntime.currentBaseUri(ctrl);
                    if (baseUriStr != null && !baseUriStr.isEmpty()) {
                        resolvedUri = new URI(baseUriStr).resolve(loc);
                    } else {
                        resolvedUri = new URI(loc);
                    }
                } catch (Exception e) {
                    throw new XsltDynamicError("FOXT0002", "Invalid stylesheet location: " + loc, e);
                }
                File f = null;
                try {
                    if ("file".equalsIgnoreCase(resolvedUri.getScheme())) {
                        f = new File(resolvedUri);
                    } else if (resolvedUri.getScheme() == null) {
                        f = new File(loc);
                    }
                } catch (Exception ignored) {}
                if (f != null && !f.exists()) {
                    throw new XsltDynamicError("FOXT0002", "Stylesheet file does not exist: " + loc);
                }
                xslSource = new StreamSource(resolvedUri.toString());
            } else if (textSeq != null && !textSeq.isEmpty()) {
                xslSource = new StreamSource(new StringReader(textSeq.head().stringValue()));
            } else if (nodeSeq != null && !nodeSeq.isEmpty()) {
                Item ni = nodeSeq.head();
                xslSource = new StreamSource(new StringReader(ni.stringValue()));
            } else {
                throw new XsltDynamicError("FOXT0002", "No stylesheet or package specified in fn:transform");
            }

            Transformer trans;
            try {
                trans = factory.newTransformer(xslSource);
            } catch (XsltException e) {
                throw e;
            } catch (Exception e) {
                if (e.getCause() instanceof XsltDynamicError de) throw de;
                throw new XsltDynamicError("FOXT0002", "Failed to compile stylesheet: " + e.getMessage(), e);
            }

            if (!(trans instanceof DagnyTransformer dt)) {
                throw new XsltDynamicError("FOXT0001", "Expected DagnyTransformer");
            }

            Sequence itSeq = map.get(StringValue.of("initial-template"));
            if (itSeq != null && !itSeq.isEmpty()) {
                Item itItem = itSeq.head();
                dt.setParameter("initial-template", itItem instanceof QNameValue qv ? qv.toEQName() : itItem.stringValue());
            }

            Sequence imSeq = map.get(StringValue.of("initial-mode"));
            if (imSeq != null && !imSeq.isEmpty()) {
                Item imItem = imSeq.head();
                dt.setParameter("initial-mode", imItem instanceof QNameValue qv ? qv.toEQName() : imItem.stringValue());
            }

            Sequence imsSeq = map.get(StringValue.of("initial-match-selection"));
            if (imsSeq != null && !imsSeq.isEmpty()) {
                dt.setParameter("initial-match-selection", imsSeq);
            }

            Sequence snSeq = map.get(StringValue.of("source-node"));
            Source xmlSource = null;
            if (snSeq != null && !snSeq.isEmpty()) {
                Item sn = snSeq.head();
                if (sn instanceof NodeItem ni) {
                    xmlSource = new StreamSource(new StringReader(ni.nodeStore().getStringValue(ni.nodeId())));
                }
            } else {
                Sequence slSeq = map.get(StringValue.of("source-location"));
                if (slSeq != null && !slSeq.isEmpty()) {
                    xmlSource = new StreamSource(slSeq.head().stringValue());
                }
            }

            Sequence spSeq = map.get(StringValue.of("stylesheet-params"));
            if (spSeq != null && !spSeq.isEmpty() && spSeq.head() instanceof MapItem pMap) {
                for (var entry : pMap.asMap().entrySet()) {
                    dt.setParameter(entry.getKey().stringValue(), entry.getValue());
                }
            }

            Sequence tpSeq = map.get(StringValue.of("template-params"));
            if (tpSeq != null && !tpSeq.isEmpty() && tpSeq.head() instanceof MapItem pMap) {
                for (var entry : pMap.asMap().entrySet()) {
                    dt.setParameter("initial-template-params", Collections.singletonMap(entry.getKey().stringValue(), entry.getValue()));
                }
            }

            Sequence tunnelSeq = map.get(StringValue.of("tunnel-params"));
            if (tunnelSeq != null && !tunnelSeq.isEmpty() && tunnelSeq.head() instanceof MapItem pMap) {
                for (var entry : pMap.asMap().entrySet()) {
                    dt.setParameter("initial-template-tunnel-params", Collections.singletonMap(entry.getKey().stringValue(), entry.getValue()));
                }
            }

            Sequence dfSeq = map.get(StringValue.of("delivery-format"));
            String deliveryFormat = (dfSeq != null && !dfSeq.isEmpty()) ? dfSeq.head().stringValue() : "document";

            InMemoryResultDocumentHandler secHandler = new InMemoryResultDocumentHandler();
            dt.controller().setResultDocumentHandler(secHandler);

            StringWriter sw = new StringWriter();
            StreamResult res = new StreamResult(sw);
            try {
                dt.transform(xmlSource, res);
            } catch (XsltException e) {
                throw e;
            } catch (Exception e) {
                if (e.getCause() instanceof XsltDynamicError de) throw de;
                throw new XsltDynamicError("FOXT0001", "Transformation failed: " + e.getMessage(), e);
            }

            Sequence primaryOutput;
            if ("raw".equals(deliveryFormat)) {
                primaryOutput = dt.getLastRawResult();
                if (primaryOutput == null) {
                    String str = sw.toString();
                    if (!str.isEmpty()) {
                        try {
                            FlatNodeStore store = new XmlTreeLoader(dt.getNamePool()).load(new StringReader(str), null, null);
                            primaryOutput = NodeItem.of(store, store.getDocumentNode());
                        } catch (Exception e) {
                            primaryOutput = StringValue.of(str);
                        }
                    } else {
                        primaryOutput = Sequence.empty();
                    }
                }
            } else if ("serialized".equals(deliveryFormat)) {
                primaryOutput = StringValue.of(sw.toString());
            } else {
                String str = sw.toString();
                if (!str.isEmpty()) {
                    try {
                        FlatNodeStore store = new XmlTreeLoader(dt.getNamePool()).load(new StringReader(str), null, null);
                        primaryOutput = NodeItem.of(store, store.getDocumentNode());
                    } catch (Exception e) {
                        primaryOutput = StringValue.of(str);
                    }
                } else if (dt.getLastRawResult() instanceof NodeItem ni) {
                    primaryOutput = ni;
                } else {
                    primaryOutput = Sequence.empty();
                }
            }

            MapItem.Builder mb = MapItem.builder();
            mb.put(StringValue.of("output"), primaryOutput);
            for (var entry : secHandler.getResults().entrySet()) {
                String uri = entry.getKey();
                String content = entry.getValue();
                Sequence secVal;
                if ("serialized".equals(deliveryFormat)) {
                    secVal = StringValue.of(content);
                } else {
                    try {
                        FlatNodeStore store = new XmlTreeLoader(dt.getNamePool()).load(new StringReader(content), null, uri);
                        secVal = NodeItem.of(store, store.getDocumentNode());
                    } catch (Exception e) {
                        secVal = StringValue.of(content);
                    }
                }
                mb.put(StringValue.of(uri), secVal);
            }

            return mb.build();
        });
        initialized = true;
    }

    static {
        initialize();
    }

    private CompilerRuntimeBridge() {}
}
