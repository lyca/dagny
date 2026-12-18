// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp.xpath;

import de.lyca.dagny.compiler.codegen.CompilerRuntimeBridge;
import de.lyca.dagny.compiler.codegen.XPathExpressionCompiler;
import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.analyzer.StaticNameResolver;
import de.lyca.dagny.compiler.xpath.analyzer.StaticVariableScope;
import de.lyca.dagny.compiler.xpath.analyzer.XPathStaticAnalyzer;
import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.InlineFunctionExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.MapEntry;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xpath.parser.XPath31Lexer;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.CompilerServices;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.FunctionDefinition;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.Token;
import org.w3c.dom.Node;

import javax.xml.namespace.NamespaceContext;
import javax.xml.namespace.QName;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFunction;
import javax.xml.xpath.XPathFunctionResolver;
import javax.xml.xpath.XPathVariableResolver;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles a standalone XPath 3.1 expression into a {@link CompiledPlan} backed by JEP 484 bytecode,
 * resolving static namespaces, free external variables, and custom JAXP {@link XPathFunction} bindings.
 */
public final class DagnyXPathCompiler {

    public static final String DOM_NODES_ATTACHMENT = "dagny.xpath.domNodes";

    public record CompiledPlan(
            CompiledStylesheet stylesheet,
            Map<String, String> namespaces,
            List<StructuredQName> externalVariables,
            Map<String, FunctionDefinition> externalFunctions,
            CompilerServices compilerServices
    ) {}

    private DagnyXPathCompiler() {}

    public static CompiledPlan compile(
            String expression,
            NamespaceContext namespaceContext,
            XPathFunctionResolver functionResolver,
            XPathVariableResolver variableResolver,
            NamePool namePool
    ) throws XPathExpressionException {
        if (expression == null) {
            throw new NullPointerException("expression must not be null");
        }
        try {
            Map<String, String> namespaces = collectNamespaces(expression, namespaceContext);
            XPathNode parsed = XPathParser.parse(expression, null, namespaces);

            Set<StructuredQName> freeVariables = new LinkedHashSet<>();
            collectFreeVariables(parsed, new HashSet<>(), namespaces, freeVariables);

            StaticVariableScope varScope = new StaticVariableScope();
            for (StructuredQName varQName : freeVariables) {
                varScope.declareNamedVariable(varQName);
            }

            Map<String, FunctionDefinition> externalFunctions = new LinkedHashMap<>();
            StaticNameResolver.FunctionChecker fnChecker = (functionResolver == null) ? null : (qname, arity) -> {
                QName jaxpQName = new QName(qname.uri(), qname.localName(), qname.prefix());
                XPathFunction fn = functionResolver.resolveFunction(jaxpQName, arity);
                if (fn == null) {
                    return false;
                }
                FunctionDefinition adapter = wrapXPathFunction(qname, arity, fn, namePool);
                registerFunctionKeys(externalFunctions, qname, arity, adapter);
                return true;
            };

            StaticContext staticContext = new StaticContext(null, null, null, null, namespaces, false);
            XPathStaticAnalyzer analyzer = new XPathStaticAnalyzer(
                    staticContext, FunctionRegistry.standardShared(), fnChecker, SequenceType.ITEM);
            XPathNode analyzed = analyzer.analyze(parsed, varScope);
            CompiledStylesheet compiled = XPathExpressionCompiler.compile(analyzed);
            return new CompiledPlan(compiled, namespaces, List.copyOf(freeVariables), Collections.unmodifiableMap(externalFunctions), CompilerRuntimeBridge.SERVICES);
        } catch (RuntimeException e) {
            throw new XPathExpressionException(e);
        }
    }

    private static FunctionDefinition wrapXPathFunction(
            StructuredQName qname, int arity, XPathFunction fn, NamePool namePool) {
        return new FunctionDefinition() {
            @Override public String name() { return qname.lexicalName(); }
            @Override public String namespaceUri() { return qname.uri(); }
            @Override public int arity() { return arity; }
            @Override public String visibility() { return "public"; }
            @Override public String declaredVisibility() { return "public"; }
            @Override
            public Sequence invoke(NodeStore store, int contextNode, List<Sequence> args, Controller ctrl) {
                try {
                    Map<Integer, Node> domNodes = ctrl != null ? ctrl.getAttachment(DOM_NODES_ATTACHMENT) : null;
                    List<Object> javaArgs = DagnyXPathResultConverter.toXPathFunctionArgs(
                            args, domNodes != null ? domNodes : Map.of());
                    Object res = fn.evaluate(javaArgs);
                    return DagnyXPathResultConverter.toSequence(res, namePool);
                } catch (XPathExpressionException e) {
                    throw new de.lyca.dagny.runtime.error.DynamicError("FOER0000", e.getMessage(), e);
                }
            }
        };
    }

    private static void registerFunctionKeys(
            Map<String, FunctionDefinition> map, StructuredQName qname, int arity, FunctionDefinition def) {
        String uri = qname.uri() != null ? qname.uri() : "";
        String local = qname.localName();
        map.put("Q{" + uri + "}" + local + "#" + arity, def);
        if (qname.prefix() != null && !qname.prefix().isEmpty()) {
            map.put(qname.prefix() + ":" + local + "#" + arity, def);
        }
        if (uri.isEmpty()) {
            map.put(local + "#" + arity, def);
        }
    }

    private static Map<String, String> collectNamespaces(String expression, NamespaceContext nsCtx) {
        if (nsCtx == null) {
            return Map.of();
        }
        Map<String, String> namespaces = new LinkedHashMap<>();
        String stripped = XPathParser.stripComments(expression);
        XPath31Lexer lexer = new XPath31Lexer(CharStreams.fromString(stripped));
        lexer.removeErrorListeners();
        List<? extends Token> tokens = lexer.getAllTokens();
        for (int i = 1; i < tokens.size(); i++) {
            Token tok = tokens.get(i);
            if (tok.getType() == XPath31Lexer.COLON) {
                Token prev = tokens.get(i - 1);
                String prefix = prev.getText();
                if (prefix != null && !prefix.isEmpty() && !"xmlns".equals(prefix) && !namespaces.containsKey(prefix)) {
                    String uri = nsCtx.getNamespaceURI(prefix);
                    if (uri != null && !uri.isEmpty()) {
                        namespaces.put(prefix, uri);
                    }
                }
            }
        }
        return namespaces.isEmpty() ? Map.of() : Collections.unmodifiableMap(namespaces);
    }

    private static void collectFreeVariables(
            XPathNode node, Set<StructuredQName> bound, Map<String, String> ns, Set<StructuredQName> free) {
        if (node == null) {
            return;
        }
        switch (node) {
            case ArgumentPlaceholder _, LiteralExpr _, ContextItemExpr _, EmptySequenceExpr _, WildcardExpr _,
                 NamedFunctionRefExpr _ -> {}
            case VariableRefExpr vr -> {
                StructuredQName q = resolveVarQName(vr, ns);
                if (!bound.contains(q)) {
                    free.add(q);
                }
            }
            case ForExpr fe -> {
                Set<StructuredQName> child = new HashSet<>(bound);
                for (ForExpr.ForBinding b : fe.bindings()) {
                    collectFreeVariables(b.inExpr(), child, ns, free);
                    child.add(parseBindingName(b.varName(), ns));
                }
                collectFreeVariables(fe.returnExpr(), child, ns, free);
            }
            case LetExpr le -> {
                Set<StructuredQName> child = new HashSet<>(bound);
                for (LetExpr.LetBinding b : le.bindings()) {
                    collectFreeVariables(b.assignExpr(), child, ns, free);
                    child.add(parseBindingName(b.varName(), ns));
                }
                collectFreeVariables(le.returnExpr(), child, ns, free);
            }
            case QuantifiedExpr qe -> {
                Set<StructuredQName> child = new HashSet<>(bound);
                for (QuantifiedExpr.QuantBinding b : qe.bindings()) {
                    collectFreeVariables(b.inExpr(), child, ns, free);
                    child.add(parseBindingName(b.varName(), ns));
                }
                collectFreeVariables(qe.satisfiesExpr(), child, ns, free);
            }
            case InlineFunctionExpr ife -> {
                Set<StructuredQName> child = new HashSet<>(bound);
                for (String p : ife.paramNames()) {
                    child.add(parseBindingName(p, ns));
                }
                collectFreeVariables(ife.body(), child, ns, free);
            }
            case FunctionCallExpr fn -> collectAll(fn.arguments(), bound, ns, free);
            case ArrowExpr ae -> {
                collectFreeVariables(ae.target(), bound, ns, free);
                if (ae.functionCall() != null) collectAll(ae.functionCall().arguments(), bound, ns, free);
            }
            case DynamicFunctionCallExpr dfc -> {
                collectFreeVariables(dfc.functionExpr(), bound, ns, free);
                collectAll(dfc.arguments(), bound, ns, free);
            }
            case BinaryExpr b -> {
                collectFreeVariables(b.left(), bound, ns, free);
                collectFreeVariables(b.right(), bound, ns, free);
            }
            case UnaryExpr u -> collectFreeVariables(u.operand(), bound, ns, free);
            case IfExpr i -> {
                collectFreeVariables(i.condition(), bound, ns, free);
                collectFreeVariables(i.thenExpr(), bound, ns, free);
                collectFreeVariables(i.elseExpr(), bound, ns, free);
            }
            case PathExpr p -> {
                collectFreeVariables(p.initialExpr(), bound, ns, free);
                collectAll(p.steps(), bound, ns, free);
            }
            case StepExpr s -> collectAll(s.predicates(), bound, ns, free);
            case FilterExpr f -> {
                collectFreeVariables(f.expr(), bound, ns, free);
                collectAll(f.predicates(), bound, ns, free);
            }
            case MapConstructorExpr m -> {
                for (MapEntry e : m.entries()) {
                    collectFreeVariables(e.key(), bound, ns, free);
                    collectFreeVariables(e.value(), bound, ns, free);
                }
            }
            case ArrayConstructorExpr a -> collectAll(a.items(), bound, ns, free);
            case SequenceConstructorExpr s -> collectAll(s.items(), bound, ns, free);
            case SimpleMapExpr s -> {
                collectFreeVariables(s.left(), bound, ns, free);
                collectFreeVariables(s.right(), bound, ns, free);
            }
            case CastExpr c -> collectFreeVariables(c.expr(), bound, ns, free);
            case CastableExpr c -> collectFreeVariables(c.expr(), bound, ns, free);
            case TreatExpr t -> collectFreeVariables(t.expr(), bound, ns, free);
            case InstanceOfExpr io -> collectFreeVariables(io.expr(), bound, ns, free);
            case LookupExpr l -> {
                collectFreeVariables(l.target(), bound, ns, free);
                collectFreeVariables(l.keySpecifier(), bound, ns, free);
            }
        }
    }

    private static void collectAll(List<? extends XPathNode> nodes, Set<StructuredQName> bound, Map<String, String> ns, Set<StructuredQName> free) {
        if (nodes != null) {
            for (XPathNode n : nodes) {
                collectFreeVariables(n, bound, ns, free);
            }
        }
    }

    private static StructuredQName resolveVarQName(VariableRefExpr vr, Map<String, String> ns) {
        if (vr.qname() != null && !vr.qname().uri().isEmpty()) {
            return vr.qname();
        }
        String pfx = vr.prefix() != null ? vr.prefix() : "";
        String local = vr.localName();
        if (pfx.isEmpty()) {
            return StructuredQName.of("", "", local);
        }
        String uri = lookupUri(pfx, ns);
        return StructuredQName.of(pfx, uri != null ? uri : "", local);
    }

    private static StructuredQName parseBindingName(String rawName, Map<String, String> ns) {
        String name = rawName.startsWith("$") ? rawName.substring(1) : rawName;
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close != -1) {
                return StructuredQName.of("", name.substring(2, close), name.substring(close + 1));
            }
        }
        int colon = name.indexOf(':');
        if (colon > 0) {
            String pfx = name.substring(0, colon);
            String uri = lookupUri(pfx, ns);
            return StructuredQName.of(pfx, uri != null ? uri : "", name.substring(colon + 1));
        }
        return StructuredQName.of("", "", name);
    }

    private static String lookupUri(String prefix, Map<String, String> ns) {
        if (ns != null && ns.containsKey(prefix)) {
            return ns.get(prefix);
        }
        return switch (prefix) {
            case "xml" -> "http://www.w3.org/XML/1998/namespace";
            case "fn" -> FunctionRegistry.FN_URI;
            case "math" -> FunctionRegistry.MATH_URI;
            case "map" -> FunctionRegistry.MAP_URI;
            case "array" -> FunctionRegistry.ARRAY_URI;
            case "xs", "xsd" -> FunctionRegistry.XS_URI;
            case "xsl" -> "http://www.w3.org/1999/XSL/Transform";
            default -> null;
        };
    }
}
