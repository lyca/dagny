package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.transform.CompiledStylesheet;

import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import java.util.Properties;

/**
 * Thread-safe cached representation of a compiled stylesheet in the JAXP architecture.
 */
public final class DagnyTemplates implements Templates {

    private final CompiledStylesheet compiledStylesheet;
    private final Properties outputProperties;

    public DagnyTemplates(CompiledStylesheet compiledStylesheet, Properties outputProperties) {
        this.compiledStylesheet = compiledStylesheet;
        this.outputProperties = outputProperties != null ? outputProperties : new Properties();
    }

    @Override
    public Transformer newTransformer() throws TransformerConfigurationException {
        return new DagnyTransformer(compiledStylesheet, (Properties) outputProperties.clone());
    }

    @Override
    public Properties getOutputProperties() {
        return (Properties) outputProperties.clone();
    }

    public CompiledStylesheet compiledStylesheet() {
        return compiledStylesheet;
    }
}
