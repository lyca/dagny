package de.lyca.dagny.jaxp;

import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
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

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Stylesheet stylesheet, Properties outputProperties, Map<String, Sequence> staticParameters) {
        this.compiledStylesheet = compiledStylesheet;
        this.stylesheet = stylesheet;
        this.outputProperties = outputProperties != null ? outputProperties : new Properties();
        this.staticParameters = staticParameters != null ? new HashMap<>(staticParameters) : Map.of();
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Properties outputProperties, Map<String, Sequence> staticParameters) {
        this(compiledStylesheet, null, outputProperties, staticParameters);
    }

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Properties outputProperties) {
        this(compiledStylesheet, null, outputProperties, Map.of());
    }

    @Override
    public Transformer newTransformer() throws TransformerConfigurationException {
        DagnyTransformer transformer = new DagnyTransformer(compiledStylesheet, stylesheet, (Properties) outputProperties.clone());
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
}
