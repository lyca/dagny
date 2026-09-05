package de.lyca.dagny.jaxp;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;

import javax.xml.transform.*;
import javax.xml.transform.stream.StreamSource;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * Standard JAXP {@link TransformerFactory} implementation for the Dagný XSLT 3.0 compiler & engine.
 */
public final class DagnyTransformerFactory extends TransformerFactory {

    private final XsltLoader xsltLoader = new XsltLoader();
    private final BytecodeCompiler bytecodeCompiler = new BytecodeCompiler();
    private URIResolver uriResolver;
    private ErrorListener errorListener;

    public DagnyTransformerFactory() {
    }

    @Override
    public Transformer newTransformer() throws TransformerConfigurationException {
        // Identity transformer
        String identityXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="@*|node()">
                        <xsl:copy>
                            <xsl:apply-templates select="@*|node()"/>
                        </xsl:copy>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        return newTransformer(new StreamSource(new java.io.StringReader(identityXslt)));
    }

    @Override
    public Transformer newTransformer(Source source) throws TransformerConfigurationException {
        return newTemplates(source).newTransformer();
    }

    @Override
    public Templates newTemplates(Source source) throws TransformerConfigurationException {
        try {
            Reader reader = getSourceReader(source);
            String systemId = source != null ? source.getSystemId() : null;
            Stylesheet stylesheet = xsltLoader.load(reader, systemId);
            CompiledStylesheet compiled = bytecodeCompiler.compile(stylesheet);
            return new DagnyTemplates(compiled, new Properties());
        } catch (Exception e) {
            if (errorListener != null) {
                try {
                    errorListener.fatalError(new TransformerException(e));
                } catch (TransformerException ignored) {}
            }
            throw new TransformerConfigurationException("Failed to compile stylesheet: " + e.getMessage(), e);
        }
    }

    private Reader getSourceReader(Source source) throws Exception {
        if (source instanceof StreamSource streamSource) {
            if (streamSource.getReader() != null) {
                return streamSource.getReader();
            }
            if (streamSource.getInputStream() != null) {
                return new InputStreamReader(streamSource.getInputStream(), StandardCharsets.UTF_8);
            }
            if (streamSource.getSystemId() != null) {
                return new InputStreamReader(new FileInputStream(new File(streamSource.getSystemId())), StandardCharsets.UTF_8);
            }
        }
        throw new UnsupportedOperationException("Unsupported JAXP Source type: " + (source != null ? source.getClass().getName() : "null"));
    }

    @Override
    public Source getAssociatedStylesheet(Source source, String media, String title, String charset)
            throws TransformerConfigurationException {
        throw new UnsupportedOperationException("getAssociatedStylesheet is not yet supported");
    }

    @Override
    public void setURIResolver(URIResolver resolver) {
        this.uriResolver = resolver;
        this.xsltLoader.setURIResolver(resolver);
    }

    @Override
    public URIResolver getURIResolver() {
        return uriResolver;
    }

    @Override
    public void setFeature(String name, boolean value) throws TransformerConfigurationException {
        // Feature configuration
    }

    @Override
    public boolean getFeature(String name) {
        return false;
    }

    @Override
    public void setAttribute(String name, Object value) throws IllegalArgumentException {
        // Custom attributes
    }

    @Override
    public Object getAttribute(String name) throws IllegalArgumentException {
        return null;
    }

    @Override
    public void setErrorListener(ErrorListener listener) throws IllegalArgumentException {
        this.errorListener = listener;
    }

    @Override
    public ErrorListener getErrorListener() {
        return errorListener;
    }
}
