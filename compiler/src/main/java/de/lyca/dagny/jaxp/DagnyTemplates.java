// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.compiler.xslt.loader.PackageRegistry;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.fn.FunctionIntrospectionHelper.ProcessorCapabilities;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.transform.CompilerServices;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.Executable;
import de.lyca.dagny.runtime.transform.PackageLocator;
import de.lyca.dagny.runtime.xdm.Sequence;

import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Objects;

/**
 * Thread-safe cached representation of a compiled stylesheet in the JAXP architecture.
 */
public final class DagnyTemplates implements Templates {

    private final CompiledStylesheet compiledStylesheet;
    private final Stylesheet stylesheet;
    private final Map<String, String> defaultOutputProperties;
    private final OutputProperties cachedBaseOutputProperties;
    private final boolean cachedBaseOutputPropertiesValid;
    private final Map<String, Sequence> staticParameters;
    private final Executable executable;
    private final NamePool namePool;
    private final ProcessorCapabilities capabilities;
    private final PackageRegistry packageRegistry;
    private final XmlSecurityPolicy securityPolicy;
    private final TransformOptions defaultOptions;

    DagnyTemplates(
            CompiledStylesheet compiledStylesheet,
            Stylesheet stylesheet,
            Map<String, String> defaultOutputProperties,
            OutputProperties precomputedBaseOutputProperties,
            Map<String, Sequence> staticParameters,
            NamePool namePool,
            ProcessorCapabilities capabilities,
            PackageRegistry packageRegistry,
            XmlSecurityPolicy securityPolicy
    ) {
        this.compiledStylesheet = compiledStylesheet;
        this.stylesheet = stylesheet;
        this.defaultOutputProperties = (defaultOutputProperties != null && !defaultOutputProperties.isEmpty())
                ? Map.copyOf(defaultOutputProperties)
                : Map.of();
        this.staticParameters = copyStaticParameters(staticParameters);
        Executable compiledExec = compiledStylesheet != null ? compiledStylesheet.getExecutable() : null;
        PackageRegistry resolvedPackages = packageRegistry != null
                ? packageRegistry.snapshot()
                : (compiledExec != null && compiledExec.packageLocator() instanceof PackageRegistry pr
                        ? pr.snapshot()
                        : PackageRegistry.empty());
        this.packageRegistry = resolvedPackages;
        NamePool basePool = namePool != null ? namePool
                : (compiledExec != null && compiledExec.namePool() != null
                        ? compiledExec.namePool()
                        : NamePool.getDefault().createChildPool());
        this.executable = (compiledExec != null && !compiledExec.isEmpty())
                ? compiledExec
                : buildExecutable(stylesheet, basePool, resolvedPackages);
        if (basePool != NamePool.getDefault() && !basePool.isFrozen()) {
            basePool.freeze();
        }
        this.namePool = basePool;
        this.capabilities = capabilities != null ? capabilities : ProcessorCapabilities.DEFAULT;
        this.securityPolicy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
        this.defaultOptions = TransformOptions.builder()
                .streamingEnabled(this.capabilities.streamingEnabled())
                .dynamicEvaluationEnabled(this.capabilities.dynamicEvaluationEnabled())
                .backwardsCompatibilityEnabled(this.capabilities.backwardsCompatibilityEnabled())
                .namespaceAxisEnabled(this.capabilities.namespaceAxisEnabled())
                .packageRegistry(this.packageRegistry)
                .securityPolicy(this.securityPolicy)
                .build();
        OutputProperties resolvedBase = precomputedBaseOutputProperties != null
                ? precomputedBaseOutputProperties
                : computeBaseOutputProperties(this.stylesheet, this.defaultOutputProperties, this.securityPolicy);
        this.cachedBaseOutputProperties = resolvedBase;
        this.cachedBaseOutputPropertiesValid = isValidOutputProperties(resolvedBase);
    }

    public DagnyTemplates(
            CompiledStylesheet compiledStylesheet,
            Stylesheet stylesheet,
            Properties outputProperties,
            Map<String, Sequence> staticParameters,
            NamePool namePool,
            ProcessorCapabilities capabilities,
            PackageRegistry packageRegistry
    ) {
        this(compiledStylesheet, stylesheet, outputProperties, staticParameters, namePool, capabilities, packageRegistry, XmlSecurityPolicy.DEFAULT);
    }

    public DagnyTemplates(
            CompiledStylesheet compiledStylesheet,
            Stylesheet stylesheet,
            Properties outputProperties,
            Map<String, Sequence> staticParameters,
            NamePool namePool,
            ProcessorCapabilities capabilities,
            PackageRegistry packageRegistry,
            XmlSecurityPolicy securityPolicy
    ) {
        this(
                compiledStylesheet,
                stylesheet,
                toImmutablePropertyMap(outputProperties),
                null,
                staticParameters,
                namePool,
                capabilities,
                packageRegistry,
                securityPolicy
        );
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Stylesheet stylesheet, Properties outputProperties, Map<String, Sequence> staticParameters, NamePool namePool, ProcessorCapabilities capabilities) {
        this(compiledStylesheet, stylesheet, outputProperties, staticParameters, namePool, capabilities, null);
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Stylesheet stylesheet, Properties outputProperties, Map<String, Sequence> staticParameters, NamePool namePool) {
        this(compiledStylesheet, stylesheet, outputProperties, staticParameters, namePool, ProcessorCapabilities.DEFAULT, null);
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Stylesheet stylesheet, Properties outputProperties, Map<String, Sequence> staticParameters) {
        this(compiledStylesheet, stylesheet, outputProperties, staticParameters, null, ProcessorCapabilities.DEFAULT, null);
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Properties outputProperties, Map<String, Sequence> staticParameters) {
        this(compiledStylesheet, null, outputProperties, staticParameters, null, ProcessorCapabilities.DEFAULT, null);
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Properties outputProperties) {
        this(compiledStylesheet, null, outputProperties, Map.of(), null, ProcessorCapabilities.DEFAULT, null);
    }

    private static Executable buildExecutable(Stylesheet stylesheet, NamePool namePool, PackageLocator packageLocator) {
        if (stylesheet == null) {
            return Executable.empty();
        }
        return de.lyca.dagny.compiler.codegen.BytecodeCompiler.buildExecutable(stylesheet, namePool, packageLocator);
    }

    static Map<String, String> toImmutablePropertyMap(Properties props) {
        if (props == null || props.isEmpty()) {
            return Map.of();
        }
        Map<String, String> copy = HashMap.newHashMap(props.size());
        for (String name : props.stringPropertyNames()) {
            String value = props.getProperty(name);
            if (value != null) {
                copy.put(name, value);
            }
        }
        return copy.isEmpty() ? Map.of() : Map.copyOf(copy);
    }

    static Properties toProperties(Map<String, String> map) {
        Properties props = new Properties();
        if (map != null && !map.isEmpty()) {
            props.putAll(map);
        }
        return props;
    }

    static OutputProperties computeBaseOutputProperties(
            Stylesheet stylesheet,
            Map<String, String> defaultOutputProperties,
            XmlSecurityPolicy securityPolicy
    ) {
        OutputProperties base = stylesheet != null
                ? stylesheet.effectiveOutputProperties(null, securityPolicy)
                : OutputProperties.DEFAULT;
        if (defaultOutputProperties == null || defaultOutputProperties.isEmpty()) {
            return base;
        }
        return DagnyTransformer.resolveOutputProperties(base, toProperties(defaultOutputProperties));
    }

    static boolean isValidOutputProperties(OutputProperties props) {
        if (props == null) {
            return false;
        }
        try {
            props.validate();
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static Map<String, Sequence> copyStaticParameters(Map<String, Sequence> params) {
        if (params == null || params.isEmpty()) {
            return Map.of();
        }
        Map<String, Sequence> copy = HashMap.newHashMap(params.size());
        for (var entry : params.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return copy.isEmpty() ? Map.of() : Map.copyOf(copy);
    }

    @Override
    public Transformer newTransformer() throws TransformerConfigurationException {
        Controller controller = new Controller(executable);
        if (packageRegistry != PackageRegistry.empty() && controller.packageLocator() == PackageLocator.EMPTY) {
            controller.setPackageLocator(packageRegistry);
        }
        controller.setXmlSecurityPolicy(securityPolicy);
        DagnyTransformer transformer = new DagnyTransformer(
                compiledStylesheet,
                stylesheet,
                defaultOutputProperties,
                cachedBaseOutputProperties,
                cachedBaseOutputPropertiesValid,
                controller,
                true,
                namePool,
                defaultOptions);
        if (!staticParameters.isEmpty()) {
            for (var entry : staticParameters.entrySet()) {
                transformer.setParameter(entry.getKey(), entry.getValue());
            }
        }
        return transformer;
    }

    @Override
    public Properties getOutputProperties() {
        return toProperties(defaultOutputProperties);
    }

    public CompiledStylesheet compiledStylesheet() {
        return compiledStylesheet;
    }

    public Stylesheet stylesheet() {
        return stylesheet;
    }

    public Executable executable() {
        return executable;
    }

    public Executable getExecutable() {
        return executable;
    }

    public CompilerServices compilerServices() {
        return executable.compilerServices();
    }

    public NamePool getNamePool() {
        return namePool;
    }

    public NamePool namePool() {
        return namePool;
    }

    public PackageRegistry packageRegistry() {
        return packageRegistry;
    }

    public XmlSecurityPolicy securityPolicy() {
        return securityPolicy;
    }
}
