// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.analyzer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.Occurrence;
import de.lyca.dagny.runtime.type.SequenceType;
import org.junit.jupiter.api.Test;

import java.util.Map;

class StaticTypeInferencerTest {

    private XPathNode parseAndInfer(String xpath) {
        XPathNode rawAst = XPathParser.parse(xpath);
        XPathNode resolved = new StaticNameResolver().resolve(rawAst, new StaticVariableScope());
        return StaticTypeInferencer.inferTypes(resolved);
    }

    private XPathNode parseAndInfer(String xpath, StaticTypeScope typeScope, StaticVariableScope varScope) {
        XPathNode rawAst = XPathParser.parse(xpath);
        XPathNode resolved = new StaticNameResolver().resolve(rawAst, varScope);
        return StaticTypeInferencer.inferTypes(resolved, typeScope);
    }

    // --- Literals ---

    @Test
    void testLiteralInference() {
        assertThat(parseAndInfer("42").staticType()).isEqualTo(SequenceType.INTEGER);
        assertThat(parseAndInfer("3.14").staticType()).isEqualTo(SequenceType.DECIMAL);
        assertThat(parseAndInfer("1.5e3").staticType()).isEqualTo(SequenceType.DOUBLE);
        assertThat(parseAndInfer("'hello'").staticType()).isEqualTo(SequenceType.STRING);
        assertThat(parseAndInfer("()").staticType()).isEqualTo(SequenceType.EMPTY);
    }

    // --- Arithmetic Promotion (B.1) ---

    @Test
    void testArithmeticIntegerPromotion() {
        assertThat(parseAndInfer("1 + 2").staticType()).isEqualTo(SequenceType.INTEGER);
        assertThat(parseAndInfer("5 - 3").staticType()).isEqualTo(SequenceType.INTEGER);
        assertThat(parseAndInfer("4 * 2").staticType()).isEqualTo(SequenceType.INTEGER);
        assertThat(parseAndInfer("10 mod 3").staticType()).isEqualTo(SequenceType.INTEGER);
        assertThat(parseAndInfer("10 idiv 3").staticType()).isEqualTo(SequenceType.INTEGER);
        // Integer div integer -> xs:decimal
        assertThat(parseAndInfer("10 div 2").staticType()).isEqualTo(SequenceType.DECIMAL);
    }

    @Test
    void testArithmeticFloatingPromotion() {
        assertThat(parseAndInfer("1 + 2.5").staticType()).isEqualTo(SequenceType.DECIMAL);
        assertThat(parseAndInfer("1.5 + 2.5e0").staticType()).isEqualTo(SequenceType.DOUBLE);
        assertThat(parseAndInfer("10 div 2.5").staticType()).isEqualTo(SequenceType.DECIMAL);
        assertThat(parseAndInfer("10.5 idiv 2").staticType()).isEqualTo(SequenceType.INTEGER);
    }

    // --- Date / Time / Duration Arithmetic ---

    @Test
    void testDateTimeDurationArithmetic() {
        assertThat(parseAndInfer("xs:date('2020-01-01') + xs:dayTimeDuration('P1D')").staticType().itemType())
                .isEqualTo(AtomicItemType.DATE);
        assertThat(parseAndInfer("xs:date('2020-01-02') - xs:date('2020-01-01')").staticType().itemType())
                .isEqualTo(AtomicItemType.DAY_TIME_DURATION);
        assertThat(parseAndInfer("xs:dateTime('2020-01-01T00:00:00') - xs:dateTime('2020-01-01T00:00:00')").staticType().itemType())
                .isEqualTo(AtomicItemType.DAY_TIME_DURATION);
        assertThat(parseAndInfer("xs:dayTimeDuration('PT1H') * 2").staticType().itemType())
                .isEqualTo(AtomicItemType.DAY_TIME_DURATION);
        assertThat(parseAndInfer("xs:dayTimeDuration('PT2H') div 2").staticType().itemType())
                .isEqualTo(AtomicItemType.DAY_TIME_DURATION);
        assertThat(parseAndInfer("xs:dayTimeDuration('PT2H') div xs:dayTimeDuration('PT1H')").staticType().itemType())
                .isEqualTo(AtomicItemType.DECIMAL);
    }

    @Test
    void testIncompatibleDateArithmeticThrowsXPTY0004() {
        // Adding two dates is invalid
        TypeError err1 = assertThrows(TypeError.class, () ->
                parseAndInfer("xs:date('2020-01-01') + xs:date('2020-01-02')")
        );
        assertEquals("XPTY0004", err1.errorCode());

        // Multiplying date by number is invalid
        TypeError err2 = assertThrows(TypeError.class, () ->
                parseAndInfer("xs:date('2020-01-01') * 2")
        );
        assertEquals("XPTY0004", err2.errorCode());
    }

    // --- Unary Operations ---

    @Test
    void testUnaryArithmetic() {
        assertThat(parseAndInfer("+42").staticType()).isEqualTo(SequenceType.INTEGER);
        assertThat(parseAndInfer("-3.14").staticType()).isEqualTo(SequenceType.DECIMAL);
    }

    @Test
    void testUnaryNonNumericThrowsXPTY0004() {
        TypeError err1 = assertThrows(TypeError.class, () -> parseAndInfer("-'hello'"));
        assertEquals("XPTY0004", err1.errorCode());

        TypeError err2 = assertThrows(TypeError.class, () -> parseAndInfer("+true()"));
        assertEquals("XPTY0004", err2.errorCode());
    }

    // --- Early Error Detection (XPTY0004) ---

    @Test
    void testIncompatibleArithmeticOperandsThrowXPTY0004() {
        TypeError err1 = assertThrows(TypeError.class, () -> parseAndInfer("'abc' + 5"));
        assertEquals("XPTY0004", err1.errorCode());

        TypeError err2 = assertThrows(TypeError.class, () -> parseAndInfer("true() + 5"));
        assertEquals("XPTY0004", err2.errorCode());

        TypeError err3 = assertThrows(TypeError.class, () -> parseAndInfer("5 * 'foo'"));
        assertEquals("XPTY0004", err3.errorCode());

        TypeError err4 = assertThrows(TypeError.class, () -> parseAndInfer("10 div 'bar'"));
        assertEquals("XPTY0004", err4.errorCode());
    }

    @Test
    void testToOperatorNonIntegerThrowsXPTY0004() {
        TypeError err1 = assertThrows(TypeError.class, () -> parseAndInfer("'a' to 5"));
        assertEquals("XPTY0004", err1.errorCode());

        TypeError err2 = assertThrows(TypeError.class, () -> parseAndInfer("1 to 'b'"));
        assertEquals("XPTY0004", err2.errorCode());
    }

    // --- Comparisons ---

    @Test
    void testComparisons() {
        assertThat(parseAndInfer("1 = 2").staticType()).isEqualTo(SequenceType.BOOLEAN);
        assertThat(parseAndInfer("1 < 2").staticType()).isEqualTo(SequenceType.BOOLEAN);
        assertThat(parseAndInfer("1 eq 2").staticType()).isEqualTo(SequenceType.BOOLEAN);
        assertThat(parseAndInfer("1 lt 2").staticType()).isEqualTo(SequenceType.BOOLEAN);
        assertThat(parseAndInfer("true() < false()").staticType()).isEqualTo(SequenceType.BOOLEAN);
        assertThat(parseAndInfer("true() lt false()").staticType()).isEqualTo(SequenceType.BOOLEAN);
    }

    @Test
    void testUnorderedTypesInRelationalComparisonThrowXPTY0004() {
        TypeError err1 = assertThrows(TypeError.class, () -> parseAndInfer("xs:QName('a') < xs:QName('b')"));
        assertEquals("XPTY0004", err1.errorCode());

        TypeError err2 = assertThrows(TypeError.class, () -> parseAndInfer("xs:QName('a') lt xs:QName('b')"));
        assertEquals("XPTY0004", err2.errorCode());
    }

    @Test
    void testIncomparableTypesThrowXPTY0004() {
        TypeError err = assertThrows(TypeError.class, () -> parseAndInfer("'foo' < 5"));
        assertEquals("XPTY0004", err.errorCode());
    }

    @Test
    void testNodeComparisonsNonNodesThrowXPTY0004() {
        TypeError err1 = assertThrows(TypeError.class, () -> parseAndInfer("1 is 2"));
        assertEquals("XPTY0004", err1.errorCode());

        TypeError err2 = assertThrows(TypeError.class, () -> parseAndInfer("1 union 2"));
        assertEquals("XPTY0004", err2.errorCode());

        TypeError err3 = assertThrows(TypeError.class, () -> parseAndInfer("'a' intersect 'b'"));
        assertEquals("XPTY0004", err3.errorCode());

        TypeError err4 = assertThrows(TypeError.class, () -> parseAndInfer("1 except 2"));
        assertEquals("XPTY0004", err4.errorCode());
    }

    // --- Dynamic Function Call & Lookup Validation ---

    @Test
    void testDynamicFunctionCallOnNonCallableThrowsXPTY0004() {
        TypeError err = assertThrows(TypeError.class, () -> parseAndInfer("123(456)"));
        assertEquals("XPTY0004", err.errorCode());
    }

    @Test
    void testLookupOnNonMapOrArrayThrowsXPTY0004() {
        TypeError err = assertThrows(TypeError.class, () -> parseAndInfer("'hello'?key"));
        assertEquals("XPTY0004", err.errorCode());

        assertThat(parseAndInfer("(function($f as function(*)) { $f?a })(map { 'a': 1 })").staticType()).isNotNull();
        assertThat(parseAndInfer("(function($f as function(xs:integer) as item()*) { $f?2 })([10, 20])").staticType()).isNotNull();
        assertThat(parseAndInfer("(function($x as xs:integer?) { $x?a })(())").staticType()).isNotNull();
    }

    // --- Path Expressions & Early XPTY0019 ---

    @Test
    void testPathStartingWithNonNodeThrowsXPTY0019() {
        TypeError err1 = assertThrows(TypeError.class, () -> parseAndInfer("'abc'/child::foo"));
        assertEquals("XPTY0019", err1.errorCode());

        TypeError err2 = assertThrows(TypeError.class, () -> parseAndInfer("123/bar"));
        assertEquals("XPTY0019", err2.errorCode());
    }

    @Test
    void testStepInference() {
        assertThat(parseAndInfer("child::foo").staticType()).isEqualTo(SequenceType.ELEMENT_STAR);
        assertThat(parseAndInfer("@bar").staticType()).isEqualTo(SequenceType.ATTRIBUTE_STAR);
        assertThat(parseAndInfer("text()").staticType().itemType().typeName()).isEqualTo("text()");
        assertThat(parseAndInfer("comment()").staticType().itemType().typeName()).isEqualTo("comment()");
    }

    // --- Standard Functions ---

    @Test
    void testStandardFunctions() {
        assertThat(parseAndInfer("count((1, 2, 3))").staticType()).isEqualTo(SequenceType.INTEGER);
        assertThat(parseAndInfer("string-length('abc')").staticType()).isEqualTo(SequenceType.INTEGER);
        assertThat(parseAndInfer("not(true())").staticType()).isEqualTo(SequenceType.BOOLEAN);
        assertThat(parseAndInfer("concat('a', 'b')").staticType()).isEqualTo(SequenceType.STRING);
        assertThat(parseAndInfer("xs:integer('42')").staticType()).isEqualTo(SequenceType.INTEGER_OPTIONAL);
        assertThat(parseAndInfer("xs:string(42)").staticType()).isEqualTo(SequenceType.STRING_OPTIONAL);
    }

    @Test
    void testInvalidStandardFunctionArgThrowsXPTY0004() {
        TypeError err = assertThrows(TypeError.class, () -> parseAndInfer("abs('invalid')"));
        assertEquals("XPTY0004", err.errorCode());
    }

    // --- Map & Array Expressions ---

    @Test
    void testMapAndArrayConstructors() {
        assertThat(parseAndInfer("[1, 2, 3]").staticType()).isEqualTo(SequenceType.ARRAY);
        assertThat(parseAndInfer("map { 'a': 1, 'b': 2 }").staticType()).isEqualTo(SequenceType.MAP);
    }

    @Test
    void testInvalidMapKeyThrowsXPTY0004() {
        TypeError err1 = assertThrows(TypeError.class, () -> parseAndInfer("map { (): 1 }"));
        assertEquals("XPTY0004", err1.errorCode());

        TypeError err2 = assertThrows(TypeError.class, () -> parseAndInfer("map { [1]: 1 }"));
        assertEquals("XPTY0004", err2.errorCode());
    }

    // --- Let & For Expressions with Type Propagation ---

    @Test
    void testLetExprTypeInference() {
        XPathNode node = parseAndInfer("let $x := 10 return $x * 2");
        assertThat(node.staticType()).isEqualTo(SequenceType.INTEGER);
    }

    @Test
    void testForExprTypeInference() {
        XPathNode node = parseAndInfer("for $x in (1, 2, 3) return $x * 2");
        assertThat(node.staticType().itemType()).isEqualTo(AtomicItemType.INTEGER);
        assertThat(node.staticType().occurrence()).isEqualTo(Occurrence.ZERO_OR_MORE);
    }

    @Test
    void testQuantifiedExprTypeInference() {
        XPathNode node = parseAndInfer("some $x in (1, 2) satisfies $x > 0");
        assertThat(node.staticType()).isEqualTo(SequenceType.BOOLEAN);
    }

    // --- Inline Function Return Type Checking ---

    @Test
    void testInlineFunctionDeclaredReturnTypeIncompatibleThrowsXPTY0004() {
        TypeError err = assertThrows(TypeError.class, () ->
                parseAndInfer("function() as xs:integer { 'string' }")
        );
        assertEquals("XPTY0004", err.errorCode());
    }

    // --- External Scope Bindings ---

    @Test
    void testExternalVariableBinding() {
        StaticVariableScope varScope = new StaticVariableScope();
        int slot = varScope.declareVariable("score");
        StaticTypeScope typeScope = new StaticTypeScope();
        typeScope.bindVariable(slot, SequenceType.DOUBLE);

        XPathNode node = parseAndInfer("$score + 1", typeScope, varScope);
        assertThat(node.staticType()).isEqualTo(SequenceType.DOUBLE);
    }

    // --- Step 3.2 Edge Cases ---

    @Test
    void testTreatExprDefersCheckToRuntimeXPDY0050() {
        XPathNode node = parseAndInfer("23.5 treat as xs:integer");
        assertThat(node).isInstanceOf(TreatExpr.class);
        assertThat(node.staticType()).isEqualTo(SequenceType.INTEGER);
    }

    @Test
    void testArrowOperatorPreservesArityAndInfersReturnType() {
        XPathNode node = parseAndInfer("'abc' => upper-case()");
        assertThat(node).isInstanceOf(ArrowExpr.class);
        ArrowExpr arrow = (ArrowExpr) node;
        assertThat(arrow.functionCall().arguments()).isEmpty();
        assertThat(arrow.staticType()).isEqualTo(SequenceType.STRING);
    }

    @Test
    void testFilterWithUnaryLookupPredicateUsesItemContextType() {
        XPathNode node = parseAndInfer("([map { 'dept': 'IT' }]?*)[?dept = 'IT']");
        assertThat(node.staticType()).isNotNull();
    }

    @Test
    void testBackwardsCompatibleModeRelaxesStaticTypeErrors() {
        StaticContext bcCtx = new StaticContext(null, null, null, null, Map.of(), true);
        StaticTypeInferencer inferencer = new StaticTypeInferencer(FunctionRegistry.standard(), SequenceType.NODE_STAR, true);

        XPathNode resolved1 = new StaticNameResolver(bcCtx).resolve(XPathParser.parse("'abc' + 5"), new StaticVariableScope());
        assertThat(inferencer.infer(resolved1).staticType()).isNotNull();

        XPathNode resolved2 = new StaticNameResolver(bcCtx).resolve(XPathParser.parse("true() < false()"), new StaticVariableScope());
        assertThat(inferencer.infer(resolved2).staticType()).isEqualTo(SequenceType.BOOLEAN);
    }

    @Test
    void testComparisonAndConcatWithFunctionOrMapDefersAtomizationError() {
        assertThat(parseAndInfer("upper-case#1 eq 3").staticType()).isEqualTo(SequenceType.BOOLEAN);
        assertThat(parseAndInfer("map { 'a': 1 } eq 3").staticType()).isEqualTo(SequenceType.BOOLEAN);
        assertThat(parseAndInfer("upper-case#1 || 'x'").staticType()).isEqualTo(SequenceType.STRING);
    }

    @Test
    void testDatePlusAnyAtomicTypeDoesNotThrowStaticXPTY0004() {
        XPathNode node = parseAndInfer("xs:date('2004-03-01') + (xs:dayTimeDuration('P1D') * .)");
        assertThat(node.staticType()).isEqualTo(SequenceType.ANY_ATOMIC_TYPE_OPTIONAL);
    }
}
