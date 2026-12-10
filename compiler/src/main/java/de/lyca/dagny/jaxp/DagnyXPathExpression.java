// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.jaxp.xpath.DagnyXPathCompiler;
import de.lyca.dagny.jaxp.xpath.DagnyXPathCompiler.CompiledPlan;
import de.lyca.dagny.jaxp.xpath.DagnyXPathInputResolver;
import de.lyca.dagny.jaxp.xpath.DagnyXPathInputResolver.ResolvedInput;
import de.lyca.dagny.jaxp.xpath.DagnyXPathResultConverter;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.CompilerServices;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.xml.sax.InputSource;

import javax.xml.namespace.QName;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathEvaluationResult;
import javax.xml.xpath.XPathExpression;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathVariableResolver;
import java.util.Objects;

/**
 * Thread-safe, immutable compiled XPath 3.1 expression backed by JEP 484 JVM bytecode.
 *
 * <p>Each evaluation allocates a confined {@link Controller} bound via {@link ScopedValue}
 * (zero {@code ThreadLocal} usage, safe for concurrent virtual threads and shared {@code FlatNodeStore}s).</p>
 */
public final class DagnyXPathExpression implements XPathExpression {

    private final CompiledPlan plan;
    private final XPathVariableResolver variableResolver;
    private final NamePool namePool;
    private final XmlSecurityPolicy securityPolicy;

    DagnyXPathExpression(CompiledPlan plan, XPathVariableResolver variableResolver, NamePool namePool) {
        this(plan, variableResolver, namePool, XmlSecurityPolicy.DEFAULT);
    }

    DagnyXPathExpression(CompiledPlan plan, XPathVariableResolver variableResolver, NamePool namePool, XmlSecurityPolicy securityPolicy) {
        this.plan = Objects.requireNonNull(plan, "plan must not be null");
        this.variableResolver = variableResolver;
        this.namePool = Objects.requireNonNull(namePool, "namePool must not be null");
        this.securityPolicy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
    }

    @Override
    public Object evaluate(Object item, QName returnType) throws XPathExpressionException {
        Objects.requireNonNull(returnType, "returnType must not be null");
        ResolvedInput input = DagnyXPathInputResolver.resolveObject(item, namePool, securityPolicy);
        Sequence result = execute(input);
        return DagnyXPathResultConverter.toJaxpQNameResult(result, returnType, input.domNodes());
    }

    @Override
    public String evaluate(Object item) throws XPathExpressionException {
        return (String) evaluate(item, XPathConstants.STRING);
    }

    @Override
    public Object evaluate(InputSource source, QName returnType) throws XPathExpressionException {
        Objects.requireNonNull(source, "source must not be null");
        Objects.requireNonNull(returnType, "returnType must not be null");
        ResolvedInput input = DagnyXPathInputResolver.resolveInputSource(source, namePool, securityPolicy);
        Sequence result = execute(input);
        return DagnyXPathResultConverter.toJaxpQNameResult(result, returnType, input.domNodes());
    }

    @Override
    public String evaluate(InputSource source) throws XPathExpressionException {
        return (String) evaluate(source, XPathConstants.STRING);
    }

    @Override
    public <T> T evaluateExpression(Object item, Class<T> type) throws XPathExpressionException {
        Objects.requireNonNull(type, "type must not be null");
        ResolvedInput input = DagnyXPathInputResolver.resolveObject(item, namePool, securityPolicy);
        Sequence result = execute(input);
        return DagnyXPathResultConverter.toTypedResult(result, type, input.domNodes());
    }

    @Override
    public XPathEvaluationResult<?> evaluateExpression(Object item) throws XPathExpressionException {
        ResolvedInput input = DagnyXPathInputResolver.resolveObject(item, namePool, securityPolicy);
        Sequence result = execute(input);
        return DagnyXPathResultConverter.toEvaluationResult(result, input.domNodes());
    }

    @Override
    public <T> T evaluateExpression(InputSource source, Class<T> type) throws XPathExpressionException {
        Objects.requireNonNull(source, "source must not be null");
        Objects.requireNonNull(type, "type must not be null");
        ResolvedInput input = DagnyXPathInputResolver.resolveInputSource(source, namePool, securityPolicy);
        Sequence result = execute(input);
        return DagnyXPathResultConverter.toTypedResult(result, type, input.domNodes());
    }

    @Override
    public XPathEvaluationResult<?> evaluateExpression(InputSource source) throws XPathExpressionException {
        Objects.requireNonNull(source, "source must not be null");
        ResolvedInput input = DagnyXPathInputResolver.resolveInputSource(source, namePool, securityPolicy);
        Sequence result = execute(input);
        return DagnyXPathResultConverter.toEvaluationResult(result, input.domNodes());
    }

    /**
     * Evaluates this compiled expression directly to a zero-copy XDM 3.1 {@link Sequence}.
     */
    public Sequence evaluateSequence(Object item) throws XPathExpressionException {
        ResolvedInput input = DagnyXPathInputResolver.resolveObject(item, namePool, securityPolicy);
        return execute(input);
    }

    public CompilerServices compilerServices() {
        return plan.compilerServices();
    }

    private Sequence execute(ResolvedInput input) throws XPathExpressionException {
        Controller controller = new Controller(plan.compilerServices());
        controller.setNamePool(namePool);
        controller.setXmlSecurityPolicy(securityPolicy);
        controller.setActiveCompiledStylesheet(plan.stylesheet());
        if (!plan.namespaces().isEmpty()) {
            controller.setStylesheetNamespaces(plan.namespaces());
        }
        if (!plan.externalFunctions().isEmpty()) {
            controller.activeFunctions().putAll(plan.externalFunctions());
        }
        if (!input.domNodes().isEmpty()) {
            controller.setAttachment(DagnyXPathCompiler.DOM_NODES_ATTACHMENT, input.domNodes());
        }
        bindExternalVariables(controller);

        NodeStore store = input.store();
        int contextNode = input.contextNode();
        boolean syntheticRegistered = false;
        boolean iterationPushed = false;
        if (input.syntheticContextItem() != null) {
            contextNode = controller.registerSyntheticItem(input.syntheticContextItem());
            controller.pushIteration(1, 1, input.syntheticContextItem());
            syntheticRegistered = true;
            iterationPushed = true;
        } else if (store != null && contextNode >= 0) {
            controller.setInitialDocument(store);
            controller.setInitialContextNode(contextNode);
            controller.pushIteration(1, 1, NodeItem.of(store, contextNode));
            iterationPushed = true;
        }

        final NodeStore effectiveStore = store;
        final int effectiveContextNode = contextNode;
        try {
            Sequence raw = ScopedValue.where(Controller.CURRENT, controller)
                    .call(() -> plan.stylesheet().invokeCompiledBody(0, controller, effectiveStore, effectiveContextNode));
            return raw != null ? raw : Sequence.empty();
        } catch (RuntimeException e) {
            if (e.getCause() instanceof XPathExpressionException xee) {
                throw xee;
            }
            throw new XPathExpressionException(e);
        } finally {
            if (iterationPushed) {
                controller.popIteration();
            }
            if (syntheticRegistered) {
                controller.removeSyntheticItem(effectiveContextNode);
            }
        }
    }

    private void bindExternalVariables(Controller controller) throws XPathExpressionException {
        if (plan.externalVariables().isEmpty()) {
            return;
        }
        if (variableResolver == null) {
            StructuredQName first = plan.externalVariables().getFirst();
            throw new XPathExpressionException(
                    "Unresolved variable $" + first.lexicalName() + ": no XPathVariableResolver set");
        }
        for (StructuredQName varQName : plan.externalVariables()) {
            QName jaxpQName = new QName(varQName.uri(), varQName.localName(), varQName.prefix());
            Object val = variableResolver.resolveVariable(jaxpQName);
            if (val == null) {
                throw new XPathExpressionException("Variable $" + varQName.lexicalName() + " resolved to null");
            }
            Sequence seq = DagnyXPathResultConverter.toSequence(val, namePool);
            controller.globalFrame().setVariable(varQName.eqName(), seq);
            if (!varQName.prefix().isEmpty()) {
                controller.globalFrame().setVariable(varQName.lexicalName(), seq);
            }
        }
    }
}
