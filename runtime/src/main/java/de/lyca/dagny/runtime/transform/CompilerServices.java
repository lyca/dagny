// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import java.util.ServiceLoader;

/**
 * Immutable bundle of compiler-provided runtime bridge services bound to an {@link Executable}
 * or {@link Controller}, eliminating mutable global bridge fields.
 *
 * @param xpathEvaluatorBridge     Bridge for AST XPath evaluation fallbacks.
 * @param patternMatcherBridge     Bridge for XSLT match pattern evaluation fallbacks.
 * @param avtEvaluator             Bridge for attribute value template evaluation fallbacks.
 * @param outputPropertiesResolver Resolver for named output formats and character maps.
 * @param streamingNavigatorBridge Bridge for streaming path navigation.
 * @param transformBridge          Bridge for dynamic {@code fn:transform()} invocation.
 */
public record CompilerServices(
        Controller.XPathEvaluatorBridge xpathEvaluatorBridge,
        Controller.PatternMatcherBridge patternMatcherBridge,
        Controller.AvtEvaluator avtEvaluator,
        Controller.OutputPropertiesResolver outputPropertiesResolver,
        Controller.StreamingNavigatorBridge streamingNavigatorBridge,
        Controller.TransformBridge transformBridge
) {

    public static final CompilerServices EMPTY = new CompilerServices(null, null, null, null, null, null);

    /**
     * Service-provider interface registered by {@code :compiler} via {@link ServiceLoader}
     * to supply default {@link CompilerServices} when a {@link Controller} is created without
     * an explicit {@link Executable} binding.
     */
    @FunctionalInterface
    public interface Provider {
        CompilerServices compilerServices();
    }

    private static final class DefaultsHolder {
        private static final CompilerServices DEFAULTS = loadDefaults();

        private static CompilerServices loadDefaults() {
            for (Provider provider : ServiceLoader.load(Provider.class, CompilerServices.class.getClassLoader())) {
                CompilerServices services = provider.compilerServices();
                if (services != null && !services.isEmpty()) {
                    return services;
                }
            }
            for (Provider provider : ServiceLoader.load(Provider.class)) {
                CompilerServices services = provider.compilerServices();
                if (services != null && !services.isEmpty()) {
                    return services;
                }
            }
            return EMPTY;
        }
    }

    public static CompilerServices defaults() {
        return DefaultsHolder.DEFAULTS;
    }

    public boolean isEmpty() {
        return xpathEvaluatorBridge == null
                && patternMatcherBridge == null
                && avtEvaluator == null
                && outputPropertiesResolver == null
                && streamingNavigatorBridge == null
                && transformBridge == null;
    }
}
