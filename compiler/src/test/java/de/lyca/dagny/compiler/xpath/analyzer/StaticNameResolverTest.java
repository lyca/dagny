// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.analyzer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.InlineFunctionExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.transform.StaticContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

class StaticNameResolverTest {

    @Test
    void testUndeclaredVariableThrowsXPST0008() {
        XPathNode ast = XPathParser.parse("$foo + 1");
        StaticError err = assertThrows(StaticError.class, () ->
                new StaticNameResolver().resolve(ast, new StaticVariableScope())
        );
        assertEquals("XPST0008", err.errorCode());
    }

    @Test
    void testDeclaredVariableBindsSlot() {
        XPathNode ast = XPathParser.parse("$foo + 1");
        StaticVariableScope scope = new StaticVariableScope();
        int slot = scope.declareVariable("foo");

        XPathNode resolved = new StaticNameResolver().resolve(ast, scope);
        assertThat(resolved).isInstanceOf(BinaryExpr.class);

        BinaryExpr bin = (BinaryExpr) resolved;
        assertThat(bin.left()).isInstanceOf(VariableRefExpr.class);

        VariableRefExpr var = (VariableRefExpr) bin.left();
        assertThat(var.slotIndex()).isEqualTo(slot);
        assertThat(var.localName()).isEqualTo("foo");
        assertThat(var.qname().localName()).isEqualTo("foo");
    }

    @Test
    void testLetExprBindsLocalVariable() {
        XPathNode ast = XPathParser.parse("let $x := 10 return $x * 2");
        XPathNode resolved = new StaticNameResolver().resolve(ast, new StaticVariableScope());

        assertThat(resolved).isInstanceOf(LetExpr.class);
        LetExpr let = (LetExpr) resolved;
        assertThat(let.bindings()).hasSize(1);
        assertThat(let.bindings().get(0).slotIndex()).isEqualTo(0);

        BinaryExpr returnExpr = (BinaryExpr) let.returnExpr();
        VariableRefExpr varRef = (VariableRefExpr) returnExpr.left();
        assertThat(varRef.slotIndex()).isEqualTo(0);
        assertThat(varRef.localName()).isEqualTo("x");
    }

    @Test
    void testLetExprSequentialBinding() {
        XPathNode ast = XPathParser.parse("let $x := 10, $y := $x + 5 return $y * 2");
        XPathNode resolved = new StaticNameResolver().resolve(ast, new StaticVariableScope());

        assertThat(resolved).isInstanceOf(LetExpr.class);
        LetExpr let = (LetExpr) resolved;
        assertThat(let.bindings()).hasSize(2);

        LetExpr.LetBinding bindingX = let.bindings().get(0);
        assertThat(bindingX.slotIndex()).isEqualTo(0);

        LetExpr.LetBinding bindingY = let.bindings().get(1);
        assertThat(bindingY.slotIndex()).isEqualTo(1);

        BinaryExpr assignY = (BinaryExpr) bindingY.assignExpr();
        VariableRefExpr refX = (VariableRefExpr) assignY.left();
        assertThat(refX.slotIndex()).isEqualTo(0);

        BinaryExpr ret = (BinaryExpr) let.returnExpr();
        VariableRefExpr refY = (VariableRefExpr) ret.left();
        assertThat(refY.slotIndex()).isEqualTo(1);
    }

    @Test
    void testShadowedVariableInInnerScope() {
        XPathNode ast = XPathParser.parse("let $x := 10 return let $x := 20 return $x");
        XPathNode resolved = new StaticNameResolver().resolve(ast, new StaticVariableScope());

        assertThat(resolved).isInstanceOf(LetExpr.class);
        LetExpr outer = (LetExpr) resolved;
        assertThat(outer.bindings().get(0).slotIndex()).isEqualTo(0);

        LetExpr inner = (LetExpr) outer.returnExpr();
        assertThat(inner.bindings().get(0).slotIndex()).isEqualTo(1);

        VariableRefExpr refInner = (VariableRefExpr) inner.returnExpr();
        assertThat(refInner.slotIndex()).isEqualTo(1);
    }

    @Test
    void testForExprBindsLocalVariable() {
        XPathNode ast = XPathParser.parse("for $x in (1, 2, 3) return $x * 2");
        XPathNode resolved = new StaticNameResolver().resolve(ast, new StaticVariableScope());

        assertThat(resolved).isInstanceOf(ForExpr.class);
        ForExpr forExpr = (ForExpr) resolved;
        assertThat(forExpr.bindings().get(0).slotIndex()).isEqualTo(0);

        BinaryExpr ret = (BinaryExpr) forExpr.returnExpr();
        VariableRefExpr refX = (VariableRefExpr) ret.left();
        assertThat(refX.slotIndex()).isEqualTo(0);
    }

    @Test
    void testQuantifiedExprBindsLocalVariable() {
        XPathNode ast = XPathParser.parse("some $x in (1, 2) satisfies $x > 1");
        XPathNode resolved = new StaticNameResolver().resolve(ast, new StaticVariableScope());

        assertThat(resolved).isInstanceOf(QuantifiedExpr.class);
        QuantifiedExpr quant = (QuantifiedExpr) resolved;
        assertThat(quant.bindings().get(0).slotIndex()).isEqualTo(0);

        BinaryExpr satisfies = (BinaryExpr) quant.satisfiesExpr();
        VariableRefExpr refX = (VariableRefExpr) satisfies.left();
        assertThat(refX.slotIndex()).isEqualTo(0);
    }

    @Test
    void testInlineFunctionBindsParams() {
        XPathNode ast = XPathParser.parse("function($x, $y) { $x + $y }");
        XPathNode resolved = new StaticNameResolver().resolve(ast, new StaticVariableScope());

        assertThat(resolved).isInstanceOf(InlineFunctionExpr.class);
        InlineFunctionExpr ife = (InlineFunctionExpr) resolved;
        assertThat(ife.paramSlots()).containsExactly(0, 1);

        BinaryExpr body = (BinaryExpr) ife.body();
        VariableRefExpr refX = (VariableRefExpr) body.left();
        VariableRefExpr refY = (VariableRefExpr) body.right();

        assertThat(refX.slotIndex()).isEqualTo(0);
        assertThat(refY.slotIndex()).isEqualTo(1);
    }

    @Test
    void testOutOfScopeVariableThrowsXPST0008() {
        XPathNode ast = XPathParser.parse("(let $x := 1 return $x) + $x");
        StaticError err = assertThrows(StaticError.class, () ->
                new StaticNameResolver().resolve(ast, new StaticVariableScope())
        );
        assertEquals("XPST0008", err.errorCode());
    }

    @Test
    void testUndeclaredVariableInFilterThrowsXPST0008() {
        XPathNode ast = XPathParser.parse("child::foo[$bar]");
        StaticError err = assertThrows(StaticError.class, () ->
                new StaticNameResolver().resolve(ast, new StaticVariableScope())
        );
        assertEquals("XPST0008", err.errorCode());
    }

    @Test
    void testUnknownFunctionThrowsXPST0017() {
        XPathNode ast = XPathParser.parse("nonExistentFunction(1, 2)");
        StaticError err = assertThrows(StaticError.class, () ->
                new StaticNameResolver().resolve(ast, new StaticVariableScope())
        );
        assertEquals("XPST0017", err.errorCode());
    }

    @Test
    void testWrongFunctionArityThrowsXPST0017() {
        XPathNode ast = XPathParser.parse("count(1, 2)");
        StaticError err = assertThrows(StaticError.class, () ->
                new StaticNameResolver().resolve(ast, new StaticVariableScope())
        );
        assertEquals("XPST0017", err.errorCode());
    }

    @Test
    void testXsltBuiltinInvalidArityThrowsXPST0017() {
        XPathNode astPos = XPathParser.parse("position(1)");
        StaticError err1 = assertThrows(StaticError.class, () ->
                new StaticNameResolver().resolve(astPos, new StaticVariableScope())
        );
        assertEquals("XPST0017", err1.errorCode());

        XPathNode astCurr = XPathParser.parse("current(1)");
        StaticError err2 = assertThrows(StaticError.class, () ->
                new StaticNameResolver().resolve(astCurr, new StaticVariableScope())
        );
        assertEquals("XPST0017", err2.errorCode());

        XPathNode astKey = XPathParser.parse("key('singleArg')");
        StaticError err3 = assertThrows(StaticError.class, () ->
                new StaticNameResolver().resolve(astKey, new StaticVariableScope())
        );
        assertEquals("XPST0017", err3.errorCode());
    }

    @Test
    void testStandardFunctionsRecognized() {
        XPathNode ast = XPathParser.parse("count((1, 2, 3)) + string-length('hello')");
        XPathNode resolved = new StaticNameResolver().resolve(ast, new StaticVariableScope());
        assertThat(resolved).isNotNull();
    }

    @Test
    void testConstructorFunctionsRecognized() {
        XPathNode ast = XPathParser.parse("xs:integer('123') + xs:double('45.6')");
        XPathNode resolved = new StaticNameResolver().resolve(ast, new StaticVariableScope());
        assertThat(resolved).isNotNull();
    }

    @Test
    void testArrowExprChecksEffectiveArity() {
        XPathNode ast = XPathParser.parse("'hello' => string-length()");
        XPathNode resolved = new StaticNameResolver().resolve(ast, new StaticVariableScope());
        assertThat(resolved).isNotNull();
        assertThat(resolved).isInstanceOf(ArrowExpr.class);
    }

    @Test
    void testArrowExprWrongArityThrowsXPST0017() {
        XPathNode ast = XPathParser.parse("'hello' => string-length(1, 2)");
        StaticError err = assertThrows(StaticError.class, () ->
                new StaticNameResolver().resolve(ast, new StaticVariableScope())
        );
        assertEquals("XPST0017", err.errorCode());
    }

    @Test
    void testNamedFunctionRefResolvedAndValidated() {
        XPathNode valid = XPathParser.parse("fn:concat#2");
        XPathNode resolved = new StaticNameResolver().resolve(valid, new StaticVariableScope());
        assertThat(resolved).isNotNull();

        XPathNode invalid = XPathParser.parse("fn:nonExistentFunc#2");
        StaticError err = assertThrows(StaticError.class, () ->
                new StaticNameResolver().resolve(invalid, new StaticVariableScope())
        );
        assertEquals("XPST0017", err.errorCode());
    }

    @Test
    void testUndeclaredPrefixInFunctionThrowsXPST0081() {
        XPathNode ast = XPathParser.parse("undeclaredPrefix:testFunc(1)");
        StaticError err = assertThrows(StaticError.class, () ->
                new StaticNameResolver().resolve(ast, new StaticVariableScope())
        );
        assertEquals("XPST0081", err.errorCode());
    }

    @Test
    void testUndeclaredPrefixInVariableThrowsXPST0081() {
        XPathNode ast = XPathParser.parse("$undeclaredPrefix:var + 1");
        StaticError err = assertThrows(StaticError.class, () ->
                new StaticNameResolver().resolve(ast, new StaticVariableScope())
        );
        assertEquals("XPST0081", err.errorCode());
    }

    @Test
    void testDeclaredPrefixInVariableBinds() {
        XPathNode ast = XPathParser.parse("$my:var + 1");
        StaticContext ctx = new StaticContext(null, Map.of("my", "http://example.com/ns"));
        StaticVariableScope scope = new StaticVariableScope();
        StructuredQName expectedQName = StructuredQName.of("my", "http://example.com/ns", "var");
        int slot = scope.declareVariable(expectedQName);

        XPathNode resolved = new StaticNameResolver(ctx).resolve(ast, scope);
        assertThat(resolved).isInstanceOf(BinaryExpr.class);

        BinaryExpr bin = (BinaryExpr) resolved;
        VariableRefExpr var = (VariableRefExpr) bin.left();
        assertThat(var.slotIndex()).isEqualTo(slot);
        assertThat(var.qname()).isEqualTo(expectedQName);
    }

    @Test
    void testUserFunctionChecker() {
        XPathNode ast = XPathParser.parse("my:custom(1, 2)");
        StaticContext ctx = new StaticContext(null, Map.of("my", "http://example.com/my"));

        StaticNameResolver.FunctionChecker checker = (qname, arity) ->
                "http://example.com/my".equals(qname.uri()) && "custom".equals(qname.localName()) && arity == 2;

        StaticNameResolver resolver = new StaticNameResolver(ctx, checker);
        XPathNode resolved = resolver.resolve(ast, new StaticVariableScope());
        assertThat(resolved).isNotNull();
    }

    @Test
    void testFromVisibleFunctionsChecker() {
        StaticNameResolver.FunctionChecker checker = StaticNameResolver.fromVisibleFunctions(Set.of("custom#1", "Q{http://example.com}fn#2"));
        assertThat(checker.isFunctionAvailable(StructuredQName.of("", "", "custom"), 1)).isTrue();
        assertThat(checker.isFunctionAvailable(StructuredQName.of("", "", "custom"), 2)).isFalse();
        assertThat(checker.isFunctionAvailable(StructuredQName.of("", "http://example.com", "fn"), 2)).isTrue();
        assertThat(checker.isFunctionAvailable(StructuredQName.of("", "http://example.com", "fn"), 3)).isFalse();
    }

    @Test
    void testStepExprResolvedNameForElementAttributeAndNamespace() {
        StaticContext ctx = new StaticContext(
                null, null, "http://example.com/default", null,
                Map.of("p", "http://example.com/pref"), false);
        StaticNameResolver resolver = new StaticNameResolver(ctx);

        StepExpr elemStep = ((PathExpr) resolver.resolve(XPathParser.parse("child::elem"))).steps().get(0);
        assertThat(elemStep.resolvedName()).isEqualTo(StructuredQName.of("", "http://example.com/default", "elem"));

        StepExpr attrStep = ((PathExpr) resolver.resolve(XPathParser.parse("attribute::attr"))).steps().get(0);
        assertThat(attrStep.resolvedName()).isEqualTo(StructuredQName.of("", "", "attr"));

        StepExpr nsStep = ((PathExpr) resolver.resolve(XPathParser.parse("namespace::p"))).steps().get(0);
        assertThat(nsStep.resolvedName().uri()).isEmpty();
        assertThat(nsStep.resolvedName().localName()).isEqualTo("p");

        StepExpr eqEmpty = ((PathExpr) resolver.resolve(XPathParser.parse("Q{}local"))).steps().get(0);
        assertThat(eqEmpty.resolvedName()).isEqualTo(StructuredQName.of("", "", "local"));

        StepExpr prefStep = ((PathExpr) resolver.resolve(XPathParser.parse("p:item"))).steps().get(0);
        assertThat(prefStep.resolvedName()).isEqualTo(StructuredQName.of("p", "http://example.com/pref", "item"));
    }

    @Test
    void testFromFunctionDefinitionsMatchesUriIndependentOfPrefix() {
        FunctionDefinition fd = new FunctionDefinition(
                "ext:compute", "http://example.com/ext", null, "public",
                List.of(new ParamInstruction("x", null, null, false, false, null, null)),
                List.of(), null, "public", false, null, null, null);
        StaticNameResolver.FunctionChecker checker = StaticNameResolver.fromFunctionDefinitions(List.of(fd));

        StaticContext ctx = new StaticContext(null, Map.of("alt", "http://example.com/ext"));
        XPathNode resolved = new StaticNameResolver(ctx, checker).resolve(XPathParser.parse("alt:compute(42)"));
        assertThat(resolved).isInstanceOf(FunctionCallExpr.class);
        FunctionCallExpr fn = (FunctionCallExpr) resolved;
        assertThat(fn.namespaceUri()).isEqualTo("http://example.com/ext");
        assertThat(fn.localName()).isEqualTo("compute");
    }

    @Test
    void testBackwardsCompatibleAllowsUnknownExtensionFunctionOnly() {
        StaticContext bcCtx = new StaticContext(null, null, null, null, Map.of("ext", "http://example.com/ext"), true);
        StaticNameResolver resolver = new StaticNameResolver(bcCtx);

        XPathNode resolvedExt = resolver.resolve(XPathParser.parse("ext:futureFunc(1)"));
        assertThat(resolvedExt).isInstanceOf(FunctionCallExpr.class);

        StaticError errStd = assertThrows(StaticError.class, () ->
                resolver.resolve(XPathParser.parse("fn:notARealFunction(1)"))
        );
        assertEquals("XPST0017", errStd.errorCode());
    }

    @Test
    void testSchemaElementAndAttributeInStepThrowXPST0008() {
        StaticNameResolver resolver = new StaticNameResolver();
        for (String expr : List.of("schema-element(book)", "attribute::schema-attribute(id)", "document-node(schema-element(book))")) {
            XPathNode ast = XPathParser.parse(expr);
            StaticError err = assertThrows(StaticError.class, () -> resolver.resolve(ast, new StaticVariableScope()));
            assertEquals("XPST0008", err.errorCode());
        }
    }

    @Test
    void testInlineFunctionDuplicateParamsThrowXQST0039() {
        StaticNameResolver resolver = new StaticNameResolver();
        for (String expr : List.of("function($x, $x) { $x }", "function($x, $y, $x) { 1 }")) {
            XPathNode ast = XPathParser.parse(expr);
            StaticError err = assertThrows(StaticError.class, () -> resolver.resolve(ast, new StaticVariableScope()));
            assertEquals("XQST0039", err.errorCode());
        }
        XPathNode valid = resolver.resolve(XPathParser.parse("function($x, $y) { $x + $y }"), new StaticVariableScope());
        assertThat(valid).isInstanceOf(InlineFunctionExpr.class);
    }
}
