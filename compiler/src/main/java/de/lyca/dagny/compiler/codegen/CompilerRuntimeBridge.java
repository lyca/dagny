// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.PatternMatcher;
import de.lyca.dagny.compiler.xslt.eval.AstAvtEvaluator;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.compiler.xslt.eval.XPathFunctionHelper;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.transform.CompilerServices;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public final class CompilerRuntimeBridge implements CompilerServices.Provider {

    public static final CompilerServices SERVICES = createServices();

    public CompilerRuntimeBridge() {}

    @Override
    public CompilerServices compilerServices() {
        return SERVICES;
    }

    private static CompilerServices createServices() {
        Controller.XPathEvaluatorBridge xpathEvaluatorBridge = new Controller.XPathEvaluatorBridge() {
            @Override
            public Sequence evaluate(Object ast, NodeStore store, int node, int pos, int last, Map<String, Sequence> vars) {
                return XPathEvaluator.eval((XPathNode) ast, new XPathEvaluator.DynamicContext(Controller.current(), store, node, pos, last, vars != null ? vars : Collections.emptyMap()));
            }

            @Override
            public Sequence evaluateItem(Controller controller, Object ast, Item item, int pos, int last, Map<String, Sequence> vars) {
                return XPathEvaluator.eval((XPathNode) ast, new XPathEvaluator.DynamicContext(controller != null ? controller : Controller.current(), item, pos, last, vars != null ? vars : Collections.emptyMap()));
            }
        };

        Controller.PatternMatcherBridge patternMatcherBridge = new Controller.PatternMatcherBridge() {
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
        };

        Controller.AvtEvaluator avtEvaluator = new Controller.AvtEvaluator() {
            @Override
            public String evaluate(NodeStore store, int contextNode, Object avt) {
                return AstAvtEvaluator.evaluateAvtObject(store, contextNode, avt);
            }

            @Override
            public String evaluateItem(Controller controller, Item item, Object avt) {
                return AstAvtEvaluator.evaluateAvtItem(controller, item, avt);
            }
        };

        Controller.OutputPropertiesResolver outputPropertiesResolver = (ctrl, format, inScopeNs, useCharacterMaps) -> {
            Stylesheet stylesheet = null;
            if (ctrl != null && ctrl.currentPackageStylesheet() instanceof Stylesheet pkgSs) {
                stylesheet = pkgSs;
            }
            if (stylesheet == null && ctrl != null) {
                stylesheet = ctrl.getAttachment("stylesheet");
            }
            if (stylesheet == null) {
                stylesheet = XPathFunctionHelper.getCurrentStylesheet();
            }
            if (format != null && !format.isEmpty() && stylesheet != null) {
                String resolvedFormat = stylesheet.resolveNamedOutputFormat(format, inScopeNs);
                if (resolvedFormat == null) {
                    throw new DynamicError("XTDE1460", "Unknown output format: " + format);
                }
                format = resolvedFormat;
            }
            XmlSecurityPolicy policy = ctrl != null ? ctrl.xmlSecurityPolicy() : XmlSecurityPolicy.DEFAULT;
            OutputProperties baseProps = stylesheet != null ? stylesheet.effectiveOutputProperties(format, policy) : OutputProperties.DEFAULT;
            Map<String, String> mergedCharMaps = resolveMergedCharMaps(baseProps.characterMaps(), useCharacterMaps, stylesheet);
            return baseProps.withCharacterMaps(mergedCharMaps);
        };

        return new CompilerServices(
                xpathEvaluatorBridge,
                patternMatcherBridge,
                avtEvaluator,
                outputPropertiesResolver,
                de.lyca.dagny.compiler.streaming.StreamingPathNavigator.INSTANCE,
                (ctrl, opt) -> TransformFunctionRuntime.transform(ctrl, opt, null)
        );
    }

    private static Map<String, String> resolveMergedCharMaps(Map<String, String> baseMaps, String useCharacterMaps, Stylesheet stylesheet) {
        if (useCharacterMaps == null || useCharacterMaps.isBlank() || stylesheet == null) {
            return baseMaps;
        }
        Map<String, String> extra = stylesheet.resolveCharacterMaps(Arrays.asList(useCharacterMaps.trim().split("\\s+")));
        if (extra == null || extra.isEmpty()) {
            return baseMaps;
        }
        Map<String, String> merged = new HashMap<>(baseMaps != null ? baseMaps : Map.of());
        merged.putAll(extra);
        return merged;
    }
}
