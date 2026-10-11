package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.StructuredQName;
import java.util.List;
import java.util.Map;

/**
 * Immutable, thread-safe, shared representation of a compiled stylesheet.
 * Contains static context, functions, keys, accumulators, and template rulebooks.
 *
 * @param staticContext Static properties and in-scope declarations.
 * @param functions     List of stylesheet-defined functions.
 * @param keys          Map of StructuredQName to KeyDefinition declarations.
 * @param accumulators  Map of StructuredQName to AccumulatorDefinition declarations.
 * @param rules         RuleBook containing compiled template rules and dispatch tables.
 */
public record Executable(
        StaticContext staticContext,
        List<FunctionDefinition> functions,
        Map<StructuredQName, KeyDefinition> keys,
        Map<StructuredQName, AccumulatorDefinition> accumulators,
        RuleBook rules
) {
    public Executable {
        staticContext = staticContext != null ? staticContext : StaticContext.empty();
        functions = functions != null ? List.copyOf(functions) : List.of();
        keys = keys != null ? Map.copyOf(keys) : Map.of();
        accumulators = accumulators != null ? Map.copyOf(accumulators) : Map.of();
        rules = rules != null ? rules : RuleBook.empty();
    }

    public static Executable empty() {
        return new Executable(StaticContext.empty(), List.of(), Map.of(), Map.of(), RuleBook.empty());
    }
}
