// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.NamePool;

import javax.xml.XMLConstants;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathFactory;
import javax.xml.xpath.XPathFactoryConfigurationException;
import javax.xml.xpath.XPathFunctionResolver;
import javax.xml.xpath.XPathVariableResolver;
import java.util.Objects;

/**
 * Standard JAXP {@link XPathFactory} implementation for the Dagný XPath 3.1 bytecode compiler &amp; engine.
 *
 * <p>Supports both the standard JAXP DOM object model ({@link XPathFactory#DEFAULT_OBJECT_MODEL_URI})
 * and the native Dagný zero-copy object model ({@link #DAGNY_OBJECT_MODEL_URI}).</p>
 */
public final class DagnyXPathFactory extends XPathFactory {

    /**
     * Native Dagný object model URI supporting zero-copy {@code NodeStore}, {@code NodeItem},
     * {@code Item}, and {@code Sequence} context inputs and results.
     */
    public static final String DAGNY_OBJECT_MODEL_URI = "https://lyca.de/dagny/xpath/nodestore";

    private final NamePool namePool;
    private volatile boolean secureProcessing;
    private volatile XPathVariableResolver variableResolver;
    private volatile XPathFunctionResolver functionResolver;

    public DagnyXPathFactory() {
        this(NamePool.getDefault().createChildPool());
    }

    public DagnyXPathFactory(NamePool namePool) {
        this.namePool = Objects.requireNonNull(namePool, "namePool must not be null");
    }

    public NamePool getNamePool() {
        return namePool;
    }

    public XmlSecurityPolicy getSecurityPolicy() {
        return secureProcessing ? XmlSecurityPolicy.STRICT_SECURE : XmlSecurityPolicy.DEFAULT;
    }

    @Override
    public boolean isObjectModelSupported(String objectModel) {
        if (objectModel == null) {
            throw new NullPointerException("objectModel must not be null");
        }
        if (objectModel.isEmpty()) {
            throw new IllegalArgumentException("objectModel must not be empty");
        }
        return DEFAULT_OBJECT_MODEL_URI.equals(objectModel) || DAGNY_OBJECT_MODEL_URI.equals(objectModel);
    }

    @Override
    public void setFeature(String name, boolean value) throws XPathFactoryConfigurationException {
        if (name == null) {
            throw new NullPointerException("feature name must not be null");
        }
        if (XMLConstants.FEATURE_SECURE_PROCESSING.equals(name)) {
            this.secureProcessing = value;
            return;
        }
        throw new XPathFactoryConfigurationException("Unsupported XPathFactory feature: " + name);
    }

    @Override
    public boolean getFeature(String name) throws XPathFactoryConfigurationException {
        if (name == null) {
            throw new NullPointerException("feature name must not be null");
        }
        if (XMLConstants.FEATURE_SECURE_PROCESSING.equals(name)) {
            return secureProcessing;
        }
        throw new XPathFactoryConfigurationException("Unsupported XPathFactory feature: " + name);
    }

    @Override
    public void setXPathVariableResolver(XPathVariableResolver resolver) {
        this.variableResolver = Objects.requireNonNull(resolver, "resolver must not be null");
    }

    @Override
    public void setXPathFunctionResolver(XPathFunctionResolver resolver) {
        this.functionResolver = Objects.requireNonNull(resolver, "resolver must not be null");
    }

    @Override
    public XPath newXPath() {
        return new DagnyXPath(namePool, variableResolver, functionResolver, getSecurityPolicy());
    }
}
