package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.PatternMatcher;
import de.lyca.dagny.compiler.xslt.eval.AstInstructionEvaluator;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TransformRuntime;

import java.util.Map;

public final class CompilerRuntimeBridge {
    private static volatile boolean initialized = false;

    public static synchronized void initialize() {
        if (initialized) return;
        Controller.setDefaultXPathEvaluatorBridge((ast, store, node, pos, last, vars) ->
                XPathEvaluator.eval((XPathNode) ast, new XPathEvaluator.DynamicContext(Controller.current(), store, node, pos, last, vars != null ? vars : AstInstructionEvaluator.currentVariables())));
        Controller.setDefaultPatternMatcherBridge((ast, store, node) ->
                PatternMatcher.matches((XPathNode) ast, store, node, AstInstructionEvaluator.currentVariables()));
        Controller.setDefaultAvtEvaluator(AstInstructionEvaluator::evaluateAvtObject);
        Controller.setDefaultOutputPropertiesResolver((ctrl, format, inScopeNs, useCharacterMaps) -> {
            Stylesheet stylesheet = AstInstructionEvaluator.getCurrentStylesheet();
            if (format != null && !format.isEmpty() && stylesheet != null) {
                String resolvedFormat = stylesheet.resolveNamedOutputFormat(format, inScopeNs);
                if (resolvedFormat == null) {
                    throw new XsltDynamicError("XTSE1460", "Unknown output format: " + format);
                }
                format = resolvedFormat;
            }
            OutputProperties baseProps = stylesheet != null ? stylesheet.effectiveOutputProperties(format) : OutputProperties.DEFAULT;
            Map<String, String> mergedCharMaps = AstInstructionEvaluator.resolveMergedCharMaps(baseProps.characterMaps(), useCharacterMaps, stylesheet);
            return baseProps.withCharacterMaps(mergedCharMaps);
        });
        initialized = true;
    }

    static {
        initialize();
    }

    private CompilerRuntimeBridge() {}
}
