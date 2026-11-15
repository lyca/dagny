package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.fn.DecimalFormatResolver;
import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable, thread-safe, shared representation of a compiled stylesheet.
 * Contains static context, functions, keys, accumulators, template rulebooks,
 * whitespace filters, attribute sets, dynamic element/attribute contexts, and metadata.
 *
 * @param staticContext         Static properties and in-scope declarations.
 * @param functions             List of stylesheet-defined functions.
 * @param keys                  Map of StructuredQName to KeyDefinition declarations.
 * @param accumulators          Map of StructuredQName to AccumulatorDefinition declarations.
 * @param rules                 RuleBook containing compiled template rules and dispatch tables.
 * @param whitespaceFilter      Compiled whitespace-stripping filter.
 * @param attributeSets         List of declared attribute-set definitions.
 * @param elementContexts       Dynamic in-scope namespace contexts for xsl:element by element ID.
 * @param attributeContexts     Dynamic in-scope namespace contexts for xsl:attribute by attribute ID.
 * @param modeConfig            Mode configuration declarations (on-no-match, on-multiple-match, etc.).
 * @param stylesheet            Compiled stylesheet AST object for evaluation.
 * @param functionIndices       Pre-indexed map for fast function arity resolution.
 * @param decimalFormatResolver Statically bound decimal format resolver.
 * @param namePool              NamePool associated with this compiled stylesheet.
 * @param templatePackages      Map of template index to declaring package Stylesheet object.
 * @param functionPackages      Map of function index to declaring package Stylesheet object.
 * @param stylesheetStore       NodeStore of the primary stylesheet module (for doc('') resolution).
 */
public record Executable(
        StaticContext staticContext,
        List<FunctionDefinition> functions,
        Map<StructuredQName, KeyDefinition> keys,
        Map<StructuredQName, AccumulatorDefinition> accumulators,
        RuleBook rules,
        WhitespaceFilter whitespaceFilter,
        List<AttributeSetDefinition> attributeSets,
        Map<Integer, TransformRuntime.DynamicElementContext> elementContexts,
        Map<Integer, Map<String, String>> attributeContexts,
        TransformRuntime.ModeConfig modeConfig,
        Object stylesheet,
        Map<String, Integer> functionIndices,
        DecimalFormatResolver decimalFormatResolver,
        NamePool namePool,
        Map<Integer, Object> templatePackages,
        Map<Integer, Object> functionPackages,
        NodeStore stylesheetStore
) {
    public Executable {
        staticContext = staticContext != null ? staticContext : StaticContext.empty();
        functions = functions != null ? List.copyOf(functions) : List.of();
        keys = keys != null ? Map.copyOf(keys) : Map.of();
        accumulators = accumulators != null ? Map.copyOf(accumulators) : Map.of();
        rules = rules != null ? rules : RuleBook.empty();
        attributeSets = attributeSets != null ? List.copyOf(attributeSets) : List.of();
        elementContexts = elementContexts != null ? Map.copyOf(elementContexts) : Map.of();
        attributeContexts = attributeContexts != null ? Map.copyOf(attributeContexts) : Map.of();
        functionIndices = functionIndices != null ? Map.copyOf(functionIndices) : buildFunctionIndices(functions);
        templatePackages = templatePackages != null ? Map.copyOf(templatePackages) : Map.of();
        functionPackages = functionPackages != null ? Map.copyOf(functionPackages) : Map.of();
    }

    public Executable(
            StaticContext staticContext,
            List<FunctionDefinition> functions,
            Map<StructuredQName, KeyDefinition> keys,
            Map<StructuredQName, AccumulatorDefinition> accumulators,
            RuleBook rules,
            WhitespaceFilter whitespaceFilter,
            List<AttributeSetDefinition> attributeSets,
            Map<Integer, TransformRuntime.DynamicElementContext> elementContexts,
            Map<Integer, Map<String, String>> attributeContexts,
            TransformRuntime.ModeConfig modeConfig,
            Object stylesheet,
            Map<String, Integer> functionIndices,
            DecimalFormatResolver decimalFormatResolver,
            NamePool namePool
    ) {
        this(staticContext, functions, keys, accumulators, rules, whitespaceFilter, attributeSets, elementContexts, attributeContexts, modeConfig, stylesheet, functionIndices, decimalFormatResolver, namePool, Map.of(), Map.of(), null);
    }

    public Executable(
            StaticContext staticContext,
            List<FunctionDefinition> functions,
            Map<StructuredQName, KeyDefinition> keys,
            Map<StructuredQName, AccumulatorDefinition> accumulators,
            RuleBook rules,
            WhitespaceFilter whitespaceFilter,
            List<AttributeSetDefinition> attributeSets,
            Map<Integer, TransformRuntime.DynamicElementContext> elementContexts,
            Map<Integer, Map<String, String>> attributeContexts,
            TransformRuntime.ModeConfig modeConfig,
            Object stylesheet,
            Map<String, Integer> functionIndices,
            DecimalFormatResolver decimalFormatResolver
    ) {
        this(staticContext, functions, keys, accumulators, rules, whitespaceFilter, attributeSets, elementContexts, attributeContexts, modeConfig, stylesheet, functionIndices, decimalFormatResolver, null, Map.of(), Map.of(), null);
    }

    public Executable(
            StaticContext staticContext,
            List<FunctionDefinition> functions,
            Map<StructuredQName, KeyDefinition> keys,
            Map<StructuredQName, AccumulatorDefinition> accumulators,
            RuleBook rules
    ) {
        this(staticContext, functions, keys, accumulators, rules, null, List.of(), Map.of(), Map.of(), null, null, null, null, null, Map.of(), Map.of(), null);
    }

    private static final Executable EMPTY = new Executable(StaticContext.empty(), List.of(), Map.of(), Map.of(), RuleBook.empty());

    public static Executable empty() {
        return EMPTY;
    }

    public boolean isEmpty() {
        return this == EMPTY || (functions.isEmpty() && keys.isEmpty() && accumulators.isEmpty() && attributeSets.isEmpty() && stylesheet == null);
    }

    public static Map<String, Integer> buildFunctionIndices(List<? extends FunctionDefinition> functions) {
        if (functions == null || functions.isEmpty()) return Map.of();
        Map<String, Integer> indexMap = new HashMap<>();
        for (int i = 0; i < functions.size(); i++) {
            FunctionDefinition f = functions.get(i);
            indexMap.put(f.name() + "#" + f.arity(), i);
            String local = TransformFunctionHelper.extractLocal(f.name());
            indexMap.putIfAbsent(local + "#" + f.arity(), i);
            if (f.namespaceUri() != null && !f.namespaceUri().isEmpty()) {
                indexMap.put("Q{" + f.namespaceUri() + "}" + local + "#" + f.arity(), i);
            } else {
                indexMap.put("Q{}" + local + "#" + f.arity(), i);
            }
        }
        return Map.copyOf(indexMap);
    }

    public Integer getFunctionIndex(String name, int arity) {
        if (functionIndices == null || name == null) return null;
        Integer idx = functionIndices.get(name + "#" + arity);
        if (idx == null) {
            String local = TransformFunctionHelper.extractLocal(name);
            if (!local.equals(name)) {
                idx = functionIndices.get(local + "#" + arity);
            }
        }
        return idx;
    }

    public void bindCompiledStylesheet(CompiledStylesheet compiled) {
        if (compiled == null) return;
        if (functions != null) {
            for (FunctionDefinition fn : functions) {
                if (fn instanceof ExecutableFunction ef) {
                    ef.bind(compiled);
                }
            }
        }
        if (keys != null) {
            for (KeyDefinition kd : keys.values()) {
                if (kd instanceof ExecutableKeyDefinition ekd) {
                    ekd.bind(compiled);
                }
            }
        }
    }

    public TransformRuntime.DynamicElementContext getElementContext(int elementId) {
        return elementContexts != null ? elementContexts.get(elementId) : null;
    }

    public Map<String, String> getAttributeContext(int attrId) {
        return attributeContexts != null ? attributeContexts.get(attrId) : null;
    }

    public Object getTemplatePackage(int templateIndex) {
        return templatePackages != null ? templatePackages.get(templateIndex) : null;
    }

    public Object getFunctionPackage(int functionIndex) {
        return functionPackages != null ? functionPackages.get(functionIndex) : null;
    }

    public WhitespaceFilter getWhitespaceFilter() {
        return whitespaceFilter;
    }

    public WhitespaceFilter whitespaceFilter() {
        return whitespaceFilter;
    }

    public List<AttributeSetDefinition> getAttributeSets() {
        return attributeSets;
    }
}
