// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.jaxp.xpath.DagnyXPathCompiler;
import de.lyca.dagny.jaxp.xpath.DagnyXPathCompiler.CompiledPlan;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.NamePool;
import org.xml.sax.InputSource;

import javax.xml.namespace.NamespaceContext;
import javax.xml.namespace.QName;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathEvaluationResult;
import javax.xml.xpath.XPathExpression;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFunctionResolver;
import javax.xml.xpath.XPathVariableResolver;
import java.util.Objects;

/**
 * JAXP {@link XPath} implementation compiling XPath 3.1 expressions into
 * thread-safe {@link DagnyXPathExpression} instances.
 */
public final class DagnyXPath implements XPath {

    private final NamePool namePool;
    private final XPathVariableResolver initialVariableResolver;
    private final XPathFunctionResolver initialFunctionResolver;
    private final XmlSecurityPolicy securityPolicy;

    private XPathVariableResolver variableResolver;
    private XPathFunctionResolver functionResolver;
    private NamespaceContext namespaceContext;

    DagnyXPath(
            NamePool namePool,
            XPathVariableResolver initialVariableResolver,
            XPathFunctionResolver initialFunctionResolver
    ) {
        this(namePool, initialVariableResolver, initialFunctionResolver, XmlSecurityPolicy.DEFAULT);
    }

    DagnyXPath(
            NamePool namePool,
            XPathVariableResolver initialVariableResolver,
            XPathFunctionResolver initialFunctionResolver,
            XmlSecurityPolicy securityPolicy
    ) {
        this.namePool = Objects.requireNonNull(namePool, "namePool must not be null");
        this.initialVariableResolver = initialVariableResolver;
        this.initialFunctionResolver = initialFunctionResolver;
        this.securityPolicy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
        this.variableResolver = initialVariableResolver;
        this.functionResolver = initialFunctionResolver;
    }

    @Override
    public void reset() {
        this.variableResolver = initialVariableResolver;
        this.functionResolver = initialFunctionResolver;
        this.namespaceContext = null;
    }

    @Override
    public void setXPathVariableResolver(XPathVariableResolver resolver) {
        this.variableResolver = Objects.requireNonNull(resolver, "resolver must not be null");
    }

    @Override
    public XPathVariableResolver getXPathVariableResolver() {
        return variableResolver;
    }

    @Override
    public void setXPathFunctionResolver(XPathFunctionResolver resolver) {
        this.functionResolver = Objects.requireNonNull(resolver, "resolver must not be null");
    }

    @Override
    public XPathFunctionResolver getXPathFunctionResolver() {
        return functionResolver;
    }

    @Override
    public void setNamespaceContext(NamespaceContext nsContext) {
        this.namespaceContext = Objects.requireNonNull(nsContext, "nsContext must not be null");
    }

    @Override
    public NamespaceContext getNamespaceContext() {
        return namespaceContext;
    }

    @Override
    public XPathExpression compile(String expression) throws XPathExpressionException {
        Objects.requireNonNull(expression, "expression must not be null");
        CompiledPlan plan = DagnyXPathCompiler.compile(
                expression,
                namespaceContext,
                functionResolver,
                variableResolver,
                namePool
        );
        return new DagnyXPathExpression(plan, variableResolver, namePool, securityPolicy);
    }

    @Override
    public Object evaluate(String expression, Object item, QName returnType) throws XPathExpressionException {
        Objects.requireNonNull(expression, "expression must not be null");
        Objects.requireNonNull(returnType, "returnType must not be null");
        return compile(expression).evaluate(item, returnType);
    }

    @Override
    public String evaluate(String expression, Object item) throws XPathExpressionException {
        return (String) evaluate(expression, item, XPathConstants.STRING);
    }

    @Override
    public Object evaluate(String expression, InputSource source, QName returnType) throws XPathExpressionException {
        Objects.requireNonNull(expression, "expression must not be null");
        Objects.requireNonNull(source, "source must not be null");
        Objects.requireNonNull(returnType, "returnType must not be null");
        return compile(expression).evaluate(source, returnType);
    }

    @Override
    public String evaluate(String expression, InputSource source) throws XPathExpressionException {
        return (String) evaluate(expression, source, XPathConstants.STRING);
    }

    @Override
    public <T> T evaluateExpression(String expression, Object item, Class<T> type) throws XPathExpressionException {
        Objects.requireNonNull(expression, "expression must not be null");
        Objects.requireNonNull(type, "type must not be null");
        return compile(expression).evaluateExpression(item, type);
    }

    @Override
    public XPathEvaluationResult<?> evaluateExpression(String expression, Object item) throws XPathExpressionException {
        Objects.requireNonNull(expression, "expression must not be null");
        return compile(expression).evaluateExpression(item);
    }

    @Override
    public <T> T evaluateExpression(String expression, InputSource source, Class<T> type) throws XPathExpressionException {
        Objects.requireNonNull(expression, "expression must not be null");
        Objects.requireNonNull(source, "source must not be null");
        Objects.requireNonNull(type, "type must not be null");
        return compile(expression).evaluateExpression(source, type);
    }

    @Override
    public XPathEvaluationResult<?> evaluateExpression(String expression, InputSource source) throws XPathExpressionException {
        Objects.requireNonNull(expression, "expression must not be null");
        Objects.requireNonNull(source, "source must not be null");
        return compile(expression).evaluateExpression(source);
    }
}
