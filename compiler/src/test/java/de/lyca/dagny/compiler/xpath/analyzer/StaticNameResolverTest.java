package de.lyca.dagny.compiler.xpath.analyzer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.transform.StaticContext;
import org.junit.jupiter.api.Test;

import java.util.Map;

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
    void testUndeclaredPrefixThrowsXPST0081() {
        XPathNode ast = XPathParser.parse("undeclaredPrefix:testFunc(1)");
        StaticError err = assertThrows(StaticError.class, () ->
                new StaticNameResolver().resolve(ast, new StaticVariableScope())
        );
        assertEquals("XPST0081", err.errorCode());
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
}
