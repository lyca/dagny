// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.fn.FunctionIntrospectionHelper.ProcessorCapabilities;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.transform.CompilerServices;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.Executable;
import de.lyca.dagny.runtime.xdm.Sequence;

import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/**
 * Thread-safe cached representation of a compiled stylesheet in the JAXP architecture.
 */
public final class DagnyTemplates implements Templates {

    private final CompiledStylesheet compiledStylesheet;
    private final Stylesheet stylesheet;
    private final Properties outputProperties;
    private final Map<String, Sequence> staticParameters;
    private final Executable executable;
    private final NamePool namePool;
    private final ProcessorCapabilities capabilities;

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Stylesheet stylesheet, Properties outputProperties, Map<String, Sequence> staticParameters, NamePool namePool, ProcessorCapabilities capabilities) {
        this.compiledStylesheet = compiledStylesheet;
        this.stylesheet = stylesheet;
        this.outputProperties = outputProperties != null ? outputProperties : new Properties();
        this.staticParameters = staticParameters != null ? new HashMap<>(staticParameters) : Map.of();
        Executable compiledExec = compiledStylesheet != null ? compiledStylesheet.getExecutable() : null;
        NamePool basePool = namePool != null ? namePool
                : (compiledExec != null && compiledExec.namePool() != null
                        ? compiledExec.namePool()
                        : NamePool.getDefault().createChildPool());
        this.executable = (compiledExec != null && !compiledExec.isEmpty())
                ? compiledExec
                : buildExecutable(stylesheet, basePool);
        if (basePool != NamePool.getDefault() && !basePool.isFrozen()) {
            basePool.freeze();
        }
        this.namePool = basePool;
        this.capabilities = capabilities != null ? capabilities : ProcessorCapabilities.DEFAULT;
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Stylesheet stylesheet, Properties outputProperties, Map<String, Sequence> staticParameters, NamePool namePool) {
        this(compiledStylesheet, stylesheet, outputProperties, staticParameters, namePool, ProcessorCapabilities.DEFAULT);
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Stylesheet stylesheet, Properties outputProperties, Map<String, Sequence> staticParameters) {
        this(compiledStylesheet, stylesheet, outputProperties, staticParameters, null, ProcessorCapabilities.DEFAULT);
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Properties outputProperties, Map<String, Sequence> staticParameters) {
        this(compiledStylesheet, null, outputProperties, staticParameters, null, ProcessorCapabilities.DEFAULT);
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Properties outputProperties) {
        this(compiledStylesheet, null, outputProperties, Map.of(), null, ProcessorCapabilities.DEFAULT);
    }

    private static Executable buildExecutable(Stylesheet stylesheet, NamePool namePool) {
        if (stylesheet == null) {
            return Executable.empty();
        }
        return de.lyca.dagny.compiler.codegen.BytecodeCompiler.buildExecutable(stylesheet, namePool);
    }

    @Override
    public Transformer newTransformer() throws TransformerConfigurationException {
        Controller controller = new Controller(executable);
        TransformOptions defaultOptions = TransformOptions.builder()
                .streamingEnabled(capabilities.streamingEnabled())
                .dynamicEvaluationEnabled(capabilities.dynamicEvaluationEnabled())
                .backwardsCompatibilityEnabled(capabilities.backwardsCompatibilityEnabled())
                .build();
        DagnyTransformer transformer = new DagnyTransformer(
                compiledStylesheet, stylesheet, (Properties) outputProperties.clone(), controller, namePool, defaultOptions);
        for (var entry : staticParameters.entrySet()) {
            transformer.setParameter(entry.getKey(), entry.getValue());
        }
        return transformer;
    }

    @Override
    public Properties getOutputProperties() {
        return (Properties) outputProperties.clone();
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
}
