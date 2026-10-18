package de.lyca.dagny.jaxp;

import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.transform.AccumulatorDefinition;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.Executable;
import de.lyca.dagny.runtime.transform.FunctionDefinition;
import de.lyca.dagny.runtime.transform.KeyDefinition;
import de.lyca.dagny.runtime.transform.RuleBook;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.transform.TemplateRule;
import de.lyca.dagny.runtime.xdm.Sequence;

import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Stylesheet stylesheet, Properties outputProperties, Map<String, Sequence> staticParameters, NamePool namePool) {
        this.compiledStylesheet = compiledStylesheet;
        this.stylesheet = stylesheet;
        this.outputProperties = outputProperties != null ? outputProperties : new Properties();
        this.staticParameters = staticParameters != null ? new HashMap<>(staticParameters) : Map.of();
        this.namePool = namePool != null ? namePool : NamePool.getDefault();
        this.executable = buildExecutable(stylesheet);
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Stylesheet stylesheet, Properties outputProperties, Map<String, Sequence> staticParameters) {
        this(compiledStylesheet, stylesheet, outputProperties, staticParameters, NamePool.getDefault());
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Properties outputProperties, Map<String, Sequence> staticParameters) {
        this(compiledStylesheet, null, outputProperties, staticParameters, NamePool.getDefault());
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Properties outputProperties) {
        this(compiledStylesheet, null, outputProperties, Map.of(), NamePool.getDefault());
    }

    private static Executable buildExecutable(Stylesheet stylesheet) {
        if (stylesheet == null) {
            return Executable.empty();
        }
        StaticContext staticContext = new StaticContext(
                stylesheet.baseUri(),
                stylesheet.defaultCollation(),
                null,
                null,
                stylesheet.namespaces(),
                stylesheet.isBackwardsCompatible()
        );
        List<FunctionDefinition> functions = stylesheet.functions() != null ? new ArrayList<>(stylesheet.functions()) : List.of();
        Map<StructuredQName, KeyDefinition> keys = new HashMap<>();
        if (stylesheet.keys() != null) {
            for (var k : stylesheet.keys()) {
                keys.put(new StructuredQName("", "", k.name()), k);
            }
        }
        Map<StructuredQName, AccumulatorDefinition> accumulators = new HashMap<>();
        if (stylesheet.accumulators() != null) {
            for (var a : stylesheet.accumulators()) {
                accumulators.put(new StructuredQName("", "", a.name()), a);
            }
        }
        RuleBook rules = mode -> {
            if (stylesheet.templates() == null) return List.of();
            List<TemplateRule> list = new ArrayList<>();
            for (var t : stylesheet.templates()) {
                if (Objects.equals(t.mode(), mode) || ("#default".equals(mode) && t.mode() == null)) {
                    list.add(t);
                }
            }
            return list;
        };
        return new Executable(staticContext, functions, keys, accumulators, rules);
    }

    @Override
    public Transformer newTransformer() throws TransformerConfigurationException {
        Controller controller = new Controller(executable);
        controller.setNamePool(namePool);
        DagnyTransformer transformer = new DagnyTransformer(compiledStylesheet, stylesheet, (Properties) outputProperties.clone(), controller, namePool);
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

    public NamePool getNamePool() {
        return namePool;
    }

    public NamePool namePool() {
        return namePool;
    }
}
