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

import java.util.Map;

public final class CompilerRuntimeBridge {
    private static volatile boolean initialized = false;

    public static synchronized void initialize() {
        if (initialized) return;
        Controller.setDefaultXPathEvaluatorBridge(new Controller.XPathEvaluatorBridge() {
            @Override
            public Sequence evaluate(Object ast, NodeStore store, int node, int pos, int last, Map<String, Sequence> vars) {
                return XPathEvaluator.eval((XPathNode) ast, new XPathEvaluator.DynamicContext(Controller.current(), store, node, pos, last, vars != null ? vars : AstInstructionEvaluator.currentVariables()));
            }

            @Override
            public Sequence evaluateItem(Controller controller, Object ast, Item item, int pos, int last, Map<String, Sequence> vars) {
                return XPathEvaluator.eval((XPathNode) ast, new XPathEvaluator.DynamicContext(controller != null ? controller : Controller.current(), item, pos, last, vars != null ? vars : AstInstructionEvaluator.currentVariables()));
            }
        });

        Controller.setDefaultPatternMatcherBridge(new Controller.PatternMatcherBridge() {
            @Override
            public boolean matches(Object ast, NodeStore store, int node) {
                return PatternMatcher.matches((XPathNode) ast, store, node, AstInstructionEvaluator.currentVariables());
            }

            @Override
            public boolean matchesItem(Controller controller, Object ast, Item item) {
                return PatternMatcher.matches((XPathNode) ast, controller != null ? controller : Controller.current(), null, -1, AstInstructionEvaluator.currentVariables(), item);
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
        initialized = true;
    }

    static {
        initialize();
    }

    private CompilerRuntimeBridge() {}
}
