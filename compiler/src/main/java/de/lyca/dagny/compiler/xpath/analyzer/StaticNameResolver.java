// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.analyzer;

import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.Axis;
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
import de.lyca.dagny.compiler.xpath.ast.KindTest;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.MapEntry;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.NodeTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.SingleType;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardTest;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.fn.FunctionIntrospectionHelper;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.transform.StaticContext;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Pass 1 of the static analysis pipeline: Resolves lexical QNames to StructuredQName,
 * binds variable references to lexical scope slots (throwing XPST0008 if undeclared),
 * and validates function calls against FunctionRegistry and stylesheet functions (throwing XPST0017).
 */
public final class StaticNameResolver {

    @FunctionalInterface
    public interface FunctionChecker {
        boolean isFunctionAvailable(StructuredQName qname, int arity);
    }

    private static final Set<String> XSLT_BUILTIN_FUNCTIONS_NO_URI = Set.of(
            "key", "doc", "doc-available", "document", "document-uri", "root", "path",
            "current-result-document", "current-output-uri", "escape-html-uri", "encode-for-uri",
            "iri-to-uri", "serialize", "accumulator-before", "accumulator-after", "node-name",
            "nilled", "unparsed-entity-uri", "unparsed-entity-public-id", "regex-group", "current",
            "unparsed-text", "unparsed-text-lines", "unparsed-text-available", "id", "idref",
            "element-with-id", "current-group", "current-grouping-key", "current-merge-group",
            "current-merge-key", "resolve-uri", "json-doc", "stream-available", "copy-of",
            "snapshot", "has-children", "innermost", "outermost", "default-collation", "data",
            "base-uri", "static-base-uri", "system-property", "type-available", "function-available",
            "element-available", "available-system-properties", "function-lookup", "load-xquery-module", "default-language",
            "random-number-generator", "parse-xml", "parse-xml-fragment", "parse-json", "json-to-xml",
            "xml-to-json", "transform", "lang", "position", "last", "collection", "uri-collection"
    );

    private final StaticContext staticContext;
    private final FunctionRegistry functionRegistry;
    private final FunctionChecker userFunctionChecker;

    public StaticNameResolver() {
        this(StaticContext.empty(), FunctionRegistry.standardShared(), null);
    }

    public StaticNameResolver(StaticContext staticContext) {
        this(staticContext, FunctionRegistry.standardShared(), null);
    }

    public StaticNameResolver(StaticContext staticContext, FunctionChecker userFunctionChecker) {
        this(staticContext, FunctionRegistry.standardShared(), userFunctionChecker);
    }

    public StaticNameResolver(StaticContext staticContext, FunctionRegistry functionRegistry, FunctionChecker userFunctionChecker) {
        this.staticContext = staticContext != null ? staticContext : StaticContext.empty();
        this.functionRegistry = functionRegistry != null ? functionRegistry : FunctionRegistry.standardShared();
        this.userFunctionChecker = userFunctionChecker;
    }

    public static XPathNode resolve(XPathNode node, StaticContext staticContext, StaticVariableScope scope) {
        return new StaticNameResolver(staticContext).resolve(node, scope);
    }

    public XPathNode resolve(XPathNode node) {
        return resolve(node, new StaticVariableScope());
    }

    public XPathNode resolve(XPathNode node, StaticVariableScope scope) {
        if (node == null) return null;
        return switch (node) {
            case ArgumentPlaceholder aph -> aph;
            case LiteralExpr lit -> lit;
            case ContextItemExpr ci -> ci;
            case EmptySequenceExpr es -> es;
            case WildcardExpr wc -> wc;
            case VariableRefExpr vr -> resolveVariableRef(vr, scope);
            case FunctionCallExpr fn -> resolveFunctionCall(fn, scope);
            case NamedFunctionRefExpr nfr -> resolveNamedFunctionRef(nfr);
            case ForExpr fe -> resolveForExpr(fe, scope);
            case LetExpr le -> resolveLetExpr(le, scope);
            case QuantifiedExpr qe -> resolveQuantifiedExpr(qe, scope);
            case InlineFunctionExpr ife -> resolveInlineFunctionExpr(ife, scope);
            case BinaryExpr bin -> resolveBinaryExpr(bin, scope);
            case UnaryExpr un -> resolveUnaryExpr(un, scope);
            case IfExpr ife -> resolveIfExpr(ife, scope);
            case PathExpr pe -> resolvePathExpr(pe, scope);
            case StepExpr se -> resolveStepExpr(se, scope);
            case FilterExpr fe -> resolveFilterExpr(fe, scope);
            case ArrowExpr ae -> resolveArrowExpr(ae, scope);
            case DynamicFunctionCallExpr dfc -> resolveDynamicFunctionCall(dfc, scope);
            case MapConstructorExpr mce -> resolveMapConstructor(mce, scope);
            case ArrayConstructorExpr ace -> resolveArrayConstructor(ace, scope);
            case SequenceConstructorExpr sce -> resolveSequenceConstructor(sce, scope);
            case SimpleMapExpr sme -> resolveSimpleMapExpr(sme, scope);
            case CastExpr ce -> resolveCastExpr(ce, scope);
            case CastableExpr ce -> resolveCastableExpr(ce, scope);
            case TreatExpr te -> resolveTreatExpr(te, scope);
            case InstanceOfExpr ioe -> resolveInstanceOfExpr(ioe, scope);
            case LookupExpr lke -> resolveLookupExpr(lke, scope);
        };
    }

    private VariableRefExpr resolveVariableRef(VariableRefExpr vr, StaticVariableScope scope) {
        StructuredQName varQName = resolveVariableRefQName(vr);
        OptionalInt slot = scope.lookupSlot(varQName);
        if (slot.isEmpty()) {
            throw new StaticError(StaticError.XPST0008, vr.location(), "Variable $" + varQName.lexicalName() + " has not been declared");
        }
        return new VariableRefExpr(varQName, slot.getAsInt(), vr.location(), vr.staticType());
    }

    private FunctionCallExpr resolveFunctionCall(FunctionCallExpr fn, StaticVariableScope scope) {
        List<XPathNode> resolvedArgs = new ArrayList<>(fn.arguments().size());
        for (XPathNode arg : fn.arguments()) {
            resolvedArgs.add(resolve(arg, scope));
        }

        StructuredQName fnQName = resolveFunctionQName(fn.prefix(), fn.localName(), fn.namespaceUri(), fn.location());
        int arity = fn.arguments().size();
        if (!isFunctionKnown(fnQName, arity)) {
            if (!(staticContext.backwardsCompatible() && isExtensionFunctionUri(fnQName.uri()))) {
                throw new StaticError(StaticError.XPST0017, fn.location(), "Unknown function: " + fnQName.lexicalName() + "#" + arity);
            }
        }

        return new FunctionCallExpr(fnQName, resolvedArgs, fn.location(), fn.staticType(), fn.inScopeNamespaces());
    }

    private NamedFunctionRefExpr resolveNamedFunctionRef(NamedFunctionRefExpr nfr) {
        String funcName = nfr.functionName();
        StructuredQName fnQName;
        if (funcName.startsWith("Q{")) {
            int close = funcName.indexOf('}');
            String uri = funcName.substring(2, close);
            String local = funcName.substring(close + 1);
            fnQName = StructuredQName.of("", uri, local);
        } else {
            int colon = funcName.indexOf(':');
            if (colon > 0) {
                String prefix = funcName.substring(0, colon);
                String local = funcName.substring(colon + 1);
                String uri = resolvePrefix(prefix, nfr.location());
                fnQName = StructuredQName.of(prefix, uri, local);
            } else {
                String defaultFnNs = staticContext.defaultFunctionNamespace() != null && !staticContext.defaultFunctionNamespace().isEmpty()
                        ? staticContext.defaultFunctionNamespace()
                        : FunctionRegistry.FN_URI;
                fnQName = StructuredQName.of("", defaultFnNs, funcName);
            }
        }

        if (!isFunctionKnown(fnQName, nfr.arity())) {
            if (!(staticContext.backwardsCompatible() && isExtensionFunctionUri(fnQName.uri()))) {
                throw new StaticError(StaticError.XPST0017, nfr.location(), "Unknown function reference: " + fnQName.lexicalName() + "#" + nfr.arity());
            }
        }

        return new NamedFunctionRefExpr(fnQName.eqName(), nfr.arity(), nfr.location(), nfr.staticType(), nfr.inScopeNamespaces());
    }

    private ArrowExpr resolveArrowExpr(ArrowExpr ae, StaticVariableScope scope) {
        XPathNode resolvedTarget = resolve(ae.target(), scope);

        FunctionCallExpr fn = ae.functionCall();
        List<XPathNode> resolvedArgs = new ArrayList<>(fn.arguments().size());
        for (XPathNode arg : fn.arguments()) {
            resolvedArgs.add(resolve(arg, scope));
        }

        StructuredQName fnQName = resolveFunctionQName(fn.prefix(), fn.localName(), fn.namespaceUri(), fn.location());
        int effectiveArity = fn.arguments().size() + 1;
        if (!isFunctionKnown(fnQName, effectiveArity)) {
            if (!(staticContext.backwardsCompatible() && isExtensionFunctionUri(fnQName.uri()))) {
                throw new StaticError(StaticError.XPST0017, fn.location(), "Unknown function in arrow expression: " + fnQName.lexicalName() + "#" + effectiveArity);
            }
        }

        FunctionCallExpr resolvedCall = new FunctionCallExpr(fnQName, resolvedArgs, fn.location(), fn.staticType(), fn.inScopeNamespaces());
        return new ArrowExpr(resolvedTarget, resolvedCall, ae.location(), ae.staticType());
    }

    private ForExpr resolveForExpr(ForExpr fe, StaticVariableScope scope) {
        StaticVariableScope childScope = scope.createChildScope();
        List<ForExpr.ForBinding> resolvedBindings = new ArrayList<>(fe.bindings().size());
        for (ForExpr.ForBinding b : fe.bindings()) {
            XPathNode resolvedIn = resolve(b.inExpr(), childScope);
            StructuredQName varQName = parseBindingVarName(b.varName(), fe.location());
            int slot = childScope.declareVariable(varQName);
            resolvedBindings.add(new ForExpr.ForBinding(b.varName(), resolvedIn, varQName, slot));
        }
        XPathNode resolvedReturn = resolve(fe.returnExpr(), childScope);
        return new ForExpr(resolvedBindings, resolvedReturn, fe.location(), fe.staticType());
    }

    private LetExpr resolveLetExpr(LetExpr le, StaticVariableScope scope) {
        StaticVariableScope childScope = scope.createChildScope();
        List<LetExpr.LetBinding> resolvedBindings = new ArrayList<>(le.bindings().size());
        for (LetExpr.LetBinding b : le.bindings()) {
            XPathNode resolvedAssign = resolve(b.assignExpr(), childScope);
            StructuredQName varQName = parseBindingVarName(b.varName(), le.location());
            int slot = childScope.declareVariable(varQName);
            resolvedBindings.add(new LetExpr.LetBinding(b.varName(), resolvedAssign, varQName, slot));
        }
        XPathNode resolvedReturn = resolve(le.returnExpr(), childScope);
        return new LetExpr(resolvedBindings, resolvedReturn, le.location(), le.staticType());
    }

    private QuantifiedExpr resolveQuantifiedExpr(QuantifiedExpr qe, StaticVariableScope scope) {
        StaticVariableScope childScope = scope.createChildScope();
        List<QuantifiedExpr.QuantBinding> resolvedBindings = new ArrayList<>(qe.bindings().size());
        for (QuantifiedExpr.QuantBinding b : qe.bindings()) {
            XPathNode resolvedIn = resolve(b.inExpr(), childScope);
            StructuredQName varQName = parseBindingVarName(b.varName(), qe.location());
            int slot = childScope.declareVariable(varQName);
            resolvedBindings.add(new QuantifiedExpr.QuantBinding(b.varName(), resolvedIn, varQName, slot));
        }
        XPathNode resolvedSatisfies = resolve(qe.satisfiesExpr(), childScope);
        return new QuantifiedExpr(qe.isEvery(), resolvedBindings, resolvedSatisfies, qe.location(), qe.staticType());
    }

    private InlineFunctionExpr resolveInlineFunctionExpr(InlineFunctionExpr ife, StaticVariableScope scope) {
        StaticVariableScope childScope = scope.createChildScope();
        List<Integer> paramSlots = new ArrayList<>(ife.paramNames().size());
        Set<StructuredQName> seenParams = new HashSet<>();
        for (String param : ife.paramNames()) {
            StructuredQName paramQName = parseBindingVarName(param, ife.location());
            if (!seenParams.add(paramQName)) {
                throw new StaticError("XQST0039", ife.location(),
                        "Duplicate parameter name '$" + param + "' in inline function expression");
            }
            int slot = childScope.declareVariable(paramQName);
            paramSlots.add(slot);
        }
        XPathNode resolvedBody = resolve(ife.body(), childScope);
        return new InlineFunctionExpr(ife.paramNames(), ife.paramTypes(), ife.returnType(), resolvedBody, ife.location(), ife.staticType(), paramSlots);
    }

    private BinaryExpr resolveBinaryExpr(BinaryExpr bin, StaticVariableScope scope) {
        XPathNode left = resolve(bin.left(), scope);
        XPathNode right = resolve(bin.right(), scope);
        return new BinaryExpr(bin.op(), left, right, bin.location(), bin.staticType(), bin.inScopeNamespaces());
    }

    private UnaryExpr resolveUnaryExpr(UnaryExpr un, StaticVariableScope scope) {
        XPathNode operand = resolve(un.operand(), scope);
        return new UnaryExpr(un.op(), operand, un.location(), un.staticType());
    }

    private IfExpr resolveIfExpr(IfExpr ife, StaticVariableScope scope) {
        XPathNode cond = resolve(ife.condition(), scope);
        XPathNode thenE = resolve(ife.thenExpr(), scope);
        XPathNode elseE = resolve(ife.elseExpr(), scope);
        return new IfExpr(cond, thenE, elseE, ife.location(), ife.staticType());
    }

    private PathExpr resolvePathExpr(PathExpr pe, StaticVariableScope scope) {
        XPathNode init = pe.initialExpr() != null ? resolve(pe.initialExpr(), scope) : null;
        List<StepExpr> resolvedSteps = new ArrayList<>(pe.steps().size());
        for (StepExpr step : pe.steps()) {
            resolvedSteps.add((StepExpr) resolve(step, scope));
        }
        return new PathExpr(pe.isAbsolute(), init, resolvedSteps, pe.location(), pe.staticType());
    }

    private StepExpr resolveStepExpr(StepExpr se, StaticVariableScope scope) {
        if (se.axis() == Axis.NAMESPACE
                && !(se.nodeTest() instanceof KindTest kt && kt.kind() == NodeKind.NAMESPACE)
                && !FunctionIntrospectionHelper.currentCapabilities().namespaceAxisEnabled()) {
            throw new StaticError(StaticError.XPST0010, se.location(), "The namespace axis is not supported");
        }
        List<XPathNode> resolvedPreds = new ArrayList<>(se.predicates().size());
        for (XPathNode pred : se.predicates()) {
            resolvedPreds.add(resolve(pred, scope));
        }
        NodeTest resolvedTest = se.nodeTest();
        StructuredQName resolvedName = se.resolvedName();
        if (se.nodeTest() instanceof NameTest nt) {
            String pfx = nt.prefix() != null ? nt.prefix() : "";
            String resolvedUri;
            if (se.axis() == Axis.NAMESPACE) {
                resolvedUri = !pfx.isEmpty() ? resolvePrefix(pfx, se.location()) : "";
            } else if (se.axis() == Axis.ATTRIBUTE) {
                if (!pfx.isEmpty()) {
                    resolvedUri = (nt.uri() != null && !nt.uri().isEmpty()) ? nt.uri() : resolvePrefix(pfx, se.location());
                } else {
                    resolvedUri = nt.uri() != null ? nt.uri() : "";
                }
            } else {
                if (!pfx.isEmpty()) {
                    resolvedUri = (nt.uri() != null && !nt.uri().isEmpty()) ? nt.uri() : resolvePrefix(pfx, se.location());
                } else if (nt.uri() != null) {
                    resolvedUri = nt.uri();
                } else {
                    resolvedUri = staticContext.defaultElementNamespace() != null ? staticContext.defaultElementNamespace() : "";
                }
            }
            resolvedName = StructuredQName.of(pfx, resolvedUri, nt.localName());
            if (!resolvedUri.isEmpty() && (nt.uri() == null || !nt.uri().equals(resolvedUri))) {
                resolvedTest = new NameTest(nt.prefix(), nt.localName(), resolvedUri);
            }
        } else if (se.nodeTest() instanceof WildcardTest wt) {
            if (wt.prefix() != null && !wt.prefix().isEmpty() && (wt.uri() == null || wt.uri().isEmpty())) {
                String uri = resolvePrefix(wt.prefix(), se.location());
                resolvedTest = new WildcardTest(wt.prefix(), wt.localName(), uri);
            }
        } else if (se.nodeTest() instanceof KindTest kt) {
            if (kt.isSchema() || (kt.elementTest() != null && kt.elementTest().isSchema())) {
                throw new StaticError(StaticError.XPST0008, se.location(),
                        "Unknown schema declaration: " + (kt.name() != null ? kt.name() : ""));
            }
            resolvedTest = resolveKindTest(kt, se.location());
        }
        return new StepExpr(se.axis(), resolvedTest, resolvedPreds, se.location(), se.staticType(), resolvedName);
    }

    private KindTest resolveKindTest(KindTest kt, SourceLocation loc) {
        if (kt.kind() == NodeKind.DOCUMENT && kt.elementTest() != null) {
            KindTest resolvedElem = resolveKindTest(kt.elementTest(), loc);
            return resolvedElem == kt.elementTest() ? kt : new KindTest(NodeKind.DOCUMENT, resolvedElem);
        }
        if (kt.kind() != NodeKind.ELEMENT && kt.kind() != NodeKind.ATTRIBUTE) {
            return kt;
        }
        String defaultElemNs = staticContext.defaultElementNamespace() != null ? staticContext.defaultElementNamespace() : "";
        String defaultNameNs = kt.kind() == NodeKind.ELEMENT ? defaultElemNs : "";
        String resolvedName = resolveKindQName(kt.name(), defaultNameNs, loc);
        String resolvedType = resolveKindQName(kt.typeName(), defaultElemNs, loc);
        if (Objects.equals(resolvedName, kt.name()) && Objects.equals(resolvedType, kt.typeName())) {
            return kt;
        }
        return new KindTest(kt.kind(), resolvedName, resolvedType, kt.elementTest(), kt.isSchema());
    }

    private String resolveKindQName(String raw, String defaultNs, SourceLocation loc) {
        if (raw == null || raw.isEmpty() || raw.equals("*") || raw.startsWith("Q{")) {
            return raw;
        }
        int colon = raw.indexOf(':');
        if (colon > 0) {
            String uri = resolvePrefix(raw.substring(0, colon), loc);
            return "Q{" + uri + "}" + raw.substring(colon + 1);
        }
        return "Q{" + defaultNs + "}" + raw;
    }

    private FilterExpr resolveFilterExpr(FilterExpr fe, StaticVariableScope scope) {
        XPathNode expr = resolve(fe.expr(), scope);
        List<XPathNode> resolvedPreds = new ArrayList<>(fe.predicates().size());
        for (XPathNode pred : fe.predicates()) {
            resolvedPreds.add(resolve(pred, scope));
        }
        return new FilterExpr(expr, resolvedPreds, fe.location(), fe.staticType());
    }

    private DynamicFunctionCallExpr resolveDynamicFunctionCall(DynamicFunctionCallExpr dfc, StaticVariableScope scope) {
        XPathNode fnExpr = resolve(dfc.functionExpr(), scope);
        List<XPathNode> resolvedArgs = new ArrayList<>(dfc.arguments().size());
        for (XPathNode arg : dfc.arguments()) {
            resolvedArgs.add(resolve(arg, scope));
        }
        return new DynamicFunctionCallExpr(fnExpr, resolvedArgs, dfc.location(), dfc.staticType());
    }

    private MapConstructorExpr resolveMapConstructor(MapConstructorExpr mce, StaticVariableScope scope) {
        List<MapEntry> resolvedEntries = new ArrayList<>(mce.entries().size());
        for (MapEntry entry : mce.entries()) {
            XPathNode k = resolve(entry.key(), scope);
            XPathNode v = resolve(entry.value(), scope);
            resolvedEntries.add(new MapEntry(k, v));
        }
        return new MapConstructorExpr(resolvedEntries, mce.location(), mce.staticType());
    }

    private ArrayConstructorExpr resolveArrayConstructor(ArrayConstructorExpr ace, StaticVariableScope scope) {
        List<XPathNode> resolvedItems = new ArrayList<>(ace.items().size());
        for (XPathNode item : ace.items()) {
            resolvedItems.add(resolve(item, scope));
        }
        return new ArrayConstructorExpr(resolvedItems, ace.isCurly(), ace.location(), ace.staticType());
    }

    private SequenceConstructorExpr resolveSequenceConstructor(SequenceConstructorExpr sce, StaticVariableScope scope) {
        List<XPathNode> resolvedItems = new ArrayList<>(sce.items().size());
        for (XPathNode item : sce.items()) {
            resolvedItems.add(resolve(item, scope));
        }
        return new SequenceConstructorExpr(resolvedItems, sce.location(), sce.staticType());
    }

    private SimpleMapExpr resolveSimpleMapExpr(SimpleMapExpr sme, StaticVariableScope scope) {
        XPathNode left = resolve(sme.left(), scope);
        XPathNode right = resolve(sme.right(), scope);
        return new SimpleMapExpr(left, right, sme.isSlash(), sme.location(), sme.staticType());
    }

    private CastExpr resolveCastExpr(CastExpr ce, StaticVariableScope scope) {
        XPathNode expr = resolve(ce.expr(), scope);
        SingleType singleType = ce.singleType().resolve(staticContext.namespaces(), staticContext.defaultElementNamespace());
        return new CastExpr(expr, singleType, ce.location(), ce.staticType());
    }

    private CastableExpr resolveCastableExpr(CastableExpr ce, StaticVariableScope scope) {
        XPathNode expr = resolve(ce.expr(), scope);
        SingleType singleType = ce.singleType().resolve(staticContext.namespaces(), staticContext.defaultElementNamespace());
        return new CastableExpr(expr, singleType, ce.location(), ce.staticType());
    }

    private TreatExpr resolveTreatExpr(TreatExpr te, StaticVariableScope scope) {
        XPathNode expr = resolve(te.expr(), scope);
        return new TreatExpr(expr, te.sequenceType(), te.location(), te.staticType());
    }

    private InstanceOfExpr resolveInstanceOfExpr(InstanceOfExpr ioe, StaticVariableScope scope) {
        XPathNode expr = resolve(ioe.expr(), scope);
        return new InstanceOfExpr(expr, ioe.sequenceType(), ioe.location(), ioe.staticType());
    }

    private LookupExpr resolveLookupExpr(LookupExpr lke, StaticVariableScope scope) {
        XPathNode target = resolve(lke.target(), scope);
        XPathNode key = lke.keySpecifier() != null ? resolve(lke.keySpecifier(), scope) : null;
        return new LookupExpr(target, key, lke.location(), lke.staticType());
    }

    public boolean isFunctionKnown(StructuredQName qname, int arity) {
        String uri = qname.uri();
        String local = qname.localName();

        if (functionRegistry.contains(uri, local, arity)) {
            return true;
        }

        if (isBuiltinXsltFunction(uri, local, arity)) {
            return true;
        }

        if (userFunctionChecker != null && userFunctionChecker.isFunctionAvailable(qname, arity)) {
            return true;
        }

        return false;
    }

    private boolean isBuiltinXsltFunction(String uri, String local, int arity) {
        if (uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri)) {
            if ("concat".equals(local) && arity >= 2) return true;
            if (XSLT_BUILTIN_FUNCTIONS_NO_URI.contains(local)) {
                return isValidBuiltinArity(local, arity);
            }
        }
        return false;
    }

    private boolean isValidBuiltinArity(String local, int arity) {
        return switch (local) {
            case "doc", "doc-available", "accumulator-before", "accumulator-after", "regex-group",
                 "stream-available", "innermost", "outermost", "system-property", "type-available",
                 "element-available", "parse-xml", "parse-xml-fragment", "transform", "escape-html-uri",
                 "encode-for-uri", "iri-to-uri" -> arity == 1;
            case "document", "unparsed-text", "unparsed-text-lines", "unparsed-text-available",
                 "unparsed-entity-uri", "unparsed-entity-public-id", "json-doc", "function-available",
                 "load-xquery-module", "parse-json", "json-to-xml", "xml-to-json", "id", "idref",
                 "element-with-id", "lang", "serialize", "resolve-uri" -> arity == 1 || arity == 2;
            case "key" -> arity == 2 || arity == 3;
            case "function-lookup" -> arity == 2;
            case "current-merge-group", "collection", "uri-collection" -> arity == 0 || arity == 1;
            case "root", "path", "node-name", "nilled", "copy-of", "snapshot", "has-children",
                 "data", "base-uri", "document-uri", "random-number-generator", "generate-id",
                 "string", "number", "name", "local-name", "namespace-uri", "normalize-space",
                 "string-length" -> arity == 0 || arity == 1;
            case "current", "current-result-document", "current-output-uri", "current-group",
                 "current-grouping-key", "current-merge-key", "default-collation", "static-base-uri",
                 "available-system-properties", "default-language", "position", "last", "true", "false" -> arity == 0;
            case "boolean", "not" -> arity == 1;
            default -> true;
        };
    }

    private StructuredQName resolveVariableRefQName(VariableRefExpr vr) {
        if (vr.qname() != null && !vr.qname().uri().isEmpty()) {
            return vr.qname();
        }
        String pfx = vr.prefix();
        String local = vr.localName();
        if (pfx == null || pfx.isEmpty()) {
            return StructuredQName.of("", "", local);
        }
        String uri = resolvePrefix(pfx, vr.location());
        return StructuredQName.of(pfx, uri, local);
    }

    private StructuredQName resolveFunctionQName(String prefix, String localName, String namespaceUri, SourceLocation location) {
        if (namespaceUri != null && !namespaceUri.isEmpty()) {
            return StructuredQName.of(prefix != null ? prefix : "", namespaceUri, localName);
        }
        if (prefix == null || prefix.isEmpty()) {
            String defaultFnNs = staticContext.defaultFunctionNamespace() != null && !staticContext.defaultFunctionNamespace().isEmpty()
                    ? staticContext.defaultFunctionNamespace()
                    : FunctionRegistry.FN_URI;
            return StructuredQName.of("", defaultFnNs, localName);
        }
        String uri = resolvePrefix(prefix, location);
        return StructuredQName.of(prefix, uri, localName);
    }

    private StructuredQName parseBindingVarName(String rawName, SourceLocation location) {
        String name = rawName.startsWith("$") ? rawName.substring(1) : rawName;
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close != -1) {
                return StructuredQName.of("", name.substring(2, close), name.substring(close + 1));
            }
        }
        int colon = name.indexOf(':');
        if (colon > 0) {
            String prefix = name.substring(0, colon);
            String local = name.substring(colon + 1);
            String uri = resolvePrefix(prefix, location);
            return StructuredQName.of(prefix, uri, local);
        }
        return StructuredQName.of("", "", name);
    }

    private String resolvePrefix(String prefix, SourceLocation location) {
        if (staticContext.namespaces() != null && staticContext.namespaces().containsKey(prefix)) {
            String uri = staticContext.namespaces().get(prefix);
            if (uri != null) {
                return uri;
            }
        }
        if ("xml".equals(prefix)) return "http://www.w3.org/XML/1998/namespace";
        boolean inXslt = staticContext.namespaces() != null
                && staticContext.namespaces().containsValue("http://www.w3.org/1999/XSL/Transform");
        if (!inXslt) {
            if ("fn".equals(prefix)) return FunctionRegistry.FN_URI;
            if ("math".equals(prefix)) return FunctionRegistry.MATH_URI;
            if ("map".equals(prefix)) return FunctionRegistry.MAP_URI;
            if ("array".equals(prefix)) return FunctionRegistry.ARRAY_URI;
            if ("xs".equals(prefix) || "xsd".equals(prefix)) return FunctionRegistry.XS_URI;
            if ("xsl".equals(prefix)) return "http://www.w3.org/1999/XSL/Transform";
        }
        throw new StaticError(StaticError.XPST0081, location, "Undeclared namespace prefix: " + prefix);
    }

    private static boolean isExtensionFunctionUri(String uri) {
        return uri != null && !uri.isEmpty()
                && !FunctionRegistry.FN_URI.equals(uri)
                && !FunctionRegistry.MATH_URI.equals(uri)
                && !FunctionRegistry.MAP_URI.equals(uri)
                && !FunctionRegistry.ARRAY_URI.equals(uri)
                && !FunctionRegistry.XS_URI.equals(uri)
                && !"http://www.w3.org/1999/XSL/Transform".equals(uri);
    }

    public static FunctionChecker fromVisibleFunctions(Set<String> visibleFunctions) {
        if (visibleFunctions == null) return null;
        return (qname, arity) -> {
            String local = qname.localName();
            String eq = qname.eqName() + "#" + arity;
            String lex = qname.lexicalName() + "#" + arity;
            String localArity = local + "#" + arity;
            for (String vf : visibleFunctions) {
                if (vf.equals(eq) || vf.equals(lex) || vf.equals(localArity) ||
                    vf.equals(qname.eqName()) || vf.equals(qname.lexicalName()) || vf.equals(local)) {
                    return true;
                }

            }
            return false;
        };
    }

    public static FunctionChecker fromFunctionDefinitions(Collection<FunctionDefinition> functions) {
        if (functions == null) return null;
        return (qname, arity) -> {
            for (FunctionDefinition fd : functions) {
                int fdArity = fd.params() != null ? fd.params().size() : 0;
                if (fdArity == arity) {
                    if (Objects.equals(fd.name(), qname.lexicalName()) || Objects.equals(fd.name(), qname.localName()) || Objects.equals(fd.name(), qname.eqName())) {
                        return true;
                    }
                    String fdName = fd.name() != null ? fd.name() : "";
                    String fdUri = fd.namespaceUri() != null ? fd.namespaceUri() : "";
                    String fdLocal = fdName;
                    if (fdName.startsWith("Q{")) {
                        int close = fdName.indexOf('}');
                        if (close > 1) {
                            if (fdUri.isEmpty()) {
                                fdUri = fdName.substring(2, close);
                            }
                            fdLocal = fdName.substring(close + 1);
                        }
                    } else {
                        int colon = fdName.indexOf(':');
                        if (colon > 0) {
                            fdLocal = fdName.substring(colon + 1);
                        }
                    }
                    if (Objects.equals(fdUri, qname.uri()) && Objects.equals(fdLocal, qname.localName())) {
                        return true;
                    }
                }
            }
            return false;
        };
    }
}
