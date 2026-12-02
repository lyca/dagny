// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.analyzer;

import static org.assertj.core.api.Assertions.assertThat;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.LoaderUtils;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConstantFolderTest {

    private XPathNode parseAndAnalyze(String xpath) {
        XPathNode raw = XPathParser.parse(xpath);
        StaticVariableScope varScope = new StaticVariableScope();
        varScope.declareVariable("x");
        varScope.declareVariable("y");
        return new XPathStaticAnalyzer().analyze(raw, varScope);
    }

    private XPathNode fold(String xpath) {
        return parseAndAnalyze(xpath);
    }

    // --- Arithmetic ---

    @Test
    @DisplayName("Arithmetic on integer literals folds to integer literal")
    void testIntegerArithmeticFolding() {
        XPathNode n1 = fold("2 + 3");
        assertThat(n1).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n1).value()).isEqualTo(IntegerValue.of(5));

        XPathNode n2 = fold("10 - 4");
        assertThat(n2).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n2).value()).isEqualTo(IntegerValue.of(6));

        XPathNode n3 = fold("6 * 7");
        assertThat(n3).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n3).value()).isEqualTo(IntegerValue.of(42));

        XPathNode n4 = fold("10 idiv 3");
        assertThat(n4).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n4).value()).isEqualTo(IntegerValue.of(3));

        XPathNode n5 = fold("10 mod 3");
        assertThat(n5).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n5).value()).isEqualTo(IntegerValue.of(1));
    }

    @Test
    @DisplayName("Integer division 'div' produces decimal literal")
    void testDecimalDivisionFolding() {
        XPathNode node = fold("10 div 2");
        assertThat(node).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) node).value()).isEqualTo(DecimalValue.of("5"));
    }

    @Test
    @DisplayName("Unary plus and minus on literals")
    void testUnaryArithmeticFolding() {
        XPathNode pos = fold("+5");
        assertThat(pos).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) pos).value()).isEqualTo(IntegerValue.of(5));

        XPathNode neg = fold("-5");
        assertThat(neg).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) neg).value()).isEqualTo(IntegerValue.of(-5));
    }

    @Test
    @DisplayName("Nested arithmetic expressions are fully folded")
    void testNestedArithmetic() {
        XPathNode node = fold("(2 + 3) * (8 - 4)");
        assertThat(node).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) node).value()).isEqualTo(IntegerValue.of(20));
    }

    @Test
    @DisplayName("Division by zero remains unfolded at compile time")
    void testDivisionByZeroNotCrashing() {
        XPathNode node = fold("1 div 0");
        assertThat(node).isInstanceOf(BinaryExpr.class);
    }

    // --- String Operations ---

    @Test
    @DisplayName("String concatenation operator '||' folds string literals")
    void testStringConcatOperator() {
        XPathNode node = fold("'foo' || 'bar'");
        assertThat(node).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) node).value()).isEqualTo(StringValue.of("foobar"));

        XPathNode emptyLeft = fold("() || 'bar'");
        assertThat(emptyLeft).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) emptyLeft).value()).isEqualTo(StringValue.of("bar"));

        XPathNode emptyRight = fold("'foo' || ()");
        assertThat(emptyRight).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) emptyRight).value()).isEqualTo(StringValue.of("foo"));
    }

    @Test
    @DisplayName("fn:concat with literal arguments folds to single string")
    void testFnConcat() {
        XPathNode node = fold("concat('a', 'b', 'c')");
        assertThat(node).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) node).value()).isEqualTo(StringValue.of("abc"));
    }

    @Test
    @DisplayName("fn:string-length on literal string folds to integer")
    void testFnStringLength() {
        XPathNode node = fold("string-length('hello')");
        assertThat(node).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) node).value()).isEqualTo(IntegerValue.of(5));
    }

    @Test
    @DisplayName("fn:abs on numbers folds")
    void testFnAbs() {
        XPathNode node = fold("abs(-42)");
        assertThat(node).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) node).value()).isEqualTo(IntegerValue.of(42));
    }

    // --- Boolean Logic & Short-Circuiting ---

    @Test
    @DisplayName("fn:true(), fn:false(), fn:not(), and fn:boolean() fold correctly")
    void testBooleanFunctions() {
        XPathNode t = fold("true()");
        assertThat(t).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) t).value()).isEqualTo(BooleanValue.TRUE);

        XPathNode f = fold("false()");
        assertThat(f).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) f).value()).isEqualTo(BooleanValue.FALSE);

        XPathNode notT = fold("not(true())");
        assertThat(notT).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) notT).value()).isEqualTo(BooleanValue.FALSE);

        XPathNode bool1 = fold("boolean(1)");
        assertThat(bool1).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) bool1).value()).isEqualTo(BooleanValue.TRUE);

        XPathNode bool0 = fold("boolean(0)");
        assertThat(bool0).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) bool0).value()).isEqualTo(BooleanValue.FALSE);
    }

    @Test
    @DisplayName("Boolean and short-circuiting: false() and $x -> false(), true() and (1 < $x) -> 1 < $x, untyped retained")
    void testBooleanAndShortCircuit() {
        XPathNode n1 = fold("false() and $x");
        assertThat(n1).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n1).value()).isEqualTo(BooleanValue.FALSE);

        XPathNode n2 = fold("true() and $x");
        assertThat(n2).isInstanceOf(BinaryExpr.class);

        XPathNode n3 = fold("true() and count($x)");
        assertThat(n3).isInstanceOf(BinaryExpr.class);

        XPathNode n4 = fold("true() and (1 < $x)");
        assertThat(n4).isInstanceOf(BinaryExpr.class);
        assertThat(((BinaryExpr) n4).op()).isEqualTo(BinaryOp.LT);
    }

    @Test
    @DisplayName("Boolean or short-circuiting: true() or $x -> true(), false() or (1 < $x) -> 1 < $x, untyped retained")
    void testBooleanOrShortCircuit() {
        XPathNode n1 = fold("true() or $x");
        assertThat(n1).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n1).value()).isEqualTo(BooleanValue.TRUE);

        XPathNode n2 = fold("false() or $x");
        assertThat(n2).isInstanceOf(BinaryExpr.class);

        XPathNode n3 = fold("false() or count($x)");
        assertThat(n3).isInstanceOf(BinaryExpr.class);

        XPathNode n4 = fold("false() or (1 < $x)");
        assertThat(n4).isInstanceOf(BinaryExpr.class);
        assertThat(((BinaryExpr) n4).op()).isEqualTo(BinaryOp.LT);
    }

    // --- Comparisons ---

    @Test
    @DisplayName("Comparisons on constant values fold to booleans")
    void testConstantComparisons() {
        assertThat(((LiteralExpr) fold("1 < 2")).value()).isEqualTo(BooleanValue.TRUE);
        assertThat(((LiteralExpr) fold("2 < 1")).value()).isEqualTo(BooleanValue.FALSE);
        assertThat(((LiteralExpr) fold("5 = 5")).value()).isEqualTo(BooleanValue.TRUE);
        assertThat(((LiteralExpr) fold("5 != 5")).value()).isEqualTo(BooleanValue.FALSE);
        assertThat(((LiteralExpr) fold("'abc' = 'abc'")).value()).isEqualTo(BooleanValue.TRUE);
        assertThat(((LiteralExpr) fold("'abc' < 'abc'")).value()).isEqualTo(BooleanValue.FALSE);
        // Non-identical strings remain unfolded due to possible custom collations
        assertThat(fold("'abc' < 'def'")).isInstanceOf(BinaryExpr.class);
        // NaN comparison
        assertThat(((LiteralExpr) fold("(0 div 0e0) >= 0")).value()).isEqualTo(BooleanValue.FALSE);
        // Boolean logic with non-boolean operands
        assertThat(((LiteralExpr) fold("'11' and '00'")).value()).isEqualTo(BooleanValue.TRUE);
        // Boolean ordering comparisons (false < true)
        assertThat(((LiteralExpr) fold("false() < true()")).value()).isEqualTo(BooleanValue.TRUE);
        assertThat(((LiteralExpr) fold("false() lt true()")).value()).isEqualTo(BooleanValue.TRUE);
        assertThat(((LiteralExpr) fold("true() > false()")).value()).isEqualTo(BooleanValue.TRUE);
        assertThat(((LiteralExpr) fold("true() gt false()")).value()).isEqualTo(BooleanValue.TRUE);
        assertThat(((LiteralExpr) fold("true() <= false()")).value()).isEqualTo(BooleanValue.FALSE);
        assertThat(((LiteralExpr) fold("false() >= false()")).value()).isEqualTo(BooleanValue.TRUE);
    }

    // --- Dead-Branch Elimination ---

    @Test
    @DisplayName("if (true()) then A else B optimizes to A")
    void testIfTrueElimination() {
        XPathNode node = fold("if (true()) then 10 else 20");
        assertThat(node).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) node).value()).isEqualTo(IntegerValue.of(10));
    }

    @Test
    @DisplayName("if (false()) then A else B optimizes to B")
    void testIfFalseElimination() {
        XPathNode node = fold("if (false()) then 10 else 20");
        assertThat(node).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) node).value()).isEqualTo(IntegerValue.of(20));
    }

    @Test
    @DisplayName("if with constant comparison expression optimizes")
    void testIfComparisonElimination() {
        XPathNode node = fold("if (1 < 2) then 'yes' else 'no'");
        assertThat(node).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) node).value()).isEqualTo(StringValue.of("yes"));
    }

    @Test
    @DisplayName("if with variable condition is not eliminated")
    void testIfWithVariableConditionRetained() {
        XPathNode node = fold("if ($x) then 10 else 20");
        assertThat(node).isInstanceOf(IfExpr.class);
    }

    // --- Sequence Constructor Simplification ---

    @Test
    @DisplayName("Redundant sequence constructors and empty sequence items are flattened")
    void testSequenceConstructorSimplification() {
        // ((), 1, ()) -> 1
        XPathNode n1 = fold("((), 1, ())");
        assertThat(n1).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n1).value()).isEqualTo(IntegerValue.of(1));

        // ((), ()) -> ()
        XPathNode n2 = fold("((), ())");
        assertThat(n2).isInstanceOf(EmptySequenceExpr.class);

        // (1, 2, 3) retains constructor
        XPathNode n3 = fold("(1, 2, 3)");
        assertThat(n3).isInstanceOf(SequenceConstructorExpr.class);
        assertThat(((SequenceConstructorExpr) n3).items()).hasSize(3);
    }

    // --- Quantified & For Expressions with Empty Sequence ---

    @Test
    @DisplayName("Quantified expressions fold when in-sequence is empty")
    void testQuantifiedExprEmptySequenceFolding() {
        // every in () is vacuously true
        XPathNode everyNode = fold("every $x in () satisfies false()");
        assertThat(everyNode).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) everyNode).value()).isEqualTo(BooleanValue.TRUE);

        // some in () is always false
        XPathNode someNode = fold("some $x in () satisfies true()");
        assertThat(someNode).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) someNode).value()).isEqualTo(BooleanValue.FALSE);

        // Non-empty dynamic sequence must NOT ignore empty runtime input for every/some
        assertThat(fold("every $x in $y satisfies false()")).isInstanceOf(QuantifiedExpr.class);
        assertThat(fold("some $x in $y satisfies true()")).isInstanceOf(QuantifiedExpr.class);
    }

    @Test
    @DisplayName("For expression with empty in-sequence folds to ()")
    void testForExprEmptySequenceFolding() {
        XPathNode forNode = fold("for $x in () return $x + 1");
        assertThat(forNode).isInstanceOf(EmptySequenceExpr.class);
    }

    @Test
    @DisplayName("Let expression with constant return folds to constant")
    void testLetExprConstantReturnFolding() {
        XPathNode letNode = fold("let $x := 10 return 42");
        assertThat(letNode).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) letNode).value()).isEqualTo(IntegerValue.of(42));
    }

    // --- Filter Expressions ---

    @Test
    @DisplayName("Filter expressions with static boolean predicates are optimized")
    void testFilterSimplification() {
        // $x[true()] -> $x
        XPathNode n1 = fold("$x[true()]");
        assertThat(n1).isInstanceOf(VariableRefExpr.class);

        // $x[false()] -> ()
        XPathNode n2 = fold("$x[false()]");
        assertThat(n2).isInstanceOf(EmptySequenceExpr.class);

        // $x[1] -> positional predicate MUST be retained
        XPathNode n3 = fold("$x[1]");
        assertThat(n3).isInstanceOf(FilterExpr.class);
        assertThat(((FilterExpr) n3).predicates()).hasSize(1);
    }

    // --- Cast & Type Checks ---

    @Test
    @DisplayName("Constructor functions and cast expressions fold on constant literals")
    void testCastAndConstructorFolding() {
        XPathNode n1 = fold("xs:integer('42')");
        assertThat(n1).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n1).value()).isEqualTo(IntegerValue.of(42));

        XPathNode n2 = fold("'42' cast as xs:integer");
        assertThat(n2).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n2).value()).isEqualTo(IntegerValue.of(42));

        XPathNode n3 = fold("'42' castable as xs:integer");
        assertThat(n3).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n3).value()).isEqualTo(BooleanValue.TRUE);

        XPathNode n4 = fold("'abc' castable as xs:integer");
        assertThat(n4).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n4).value()).isEqualTo(BooleanValue.FALSE);

        XPathNode n5 = fold("() cast as xs:integer?");
        assertThat(n5).isInstanceOf(EmptySequenceExpr.class);

        XPathNode n6 = fold("() castable as xs:integer");
        assertThat(n6).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n6).value()).isEqualTo(BooleanValue.FALSE);

        XPathNode n7 = fold("() castable as xs:integer?");
        assertThat(n7).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n7).value()).isEqualTo(BooleanValue.TRUE);
    }

    @Test
    @DisplayName("instance of expressions fold on constant literals")
    void testInstanceOfFolding() {
        XPathNode n1 = fold("42 instance of xs:integer");
        assertThat(n1).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n1).value()).isEqualTo(BooleanValue.TRUE);

        XPathNode n2 = fold("'foo' instance of xs:integer");
        assertThat(n2).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n2).value()).isEqualTo(BooleanValue.FALSE);

        XPathNode n3 = fold("() instance of xs:integer");
        assertThat(n3).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n3).value()).isEqualTo(BooleanValue.FALSE);

        XPathNode n4 = fold("() instance of xs:integer?");
        assertThat(n4).isInstanceOf(LiteralExpr.class);
        assertThat(((LiteralExpr) n4).value()).isEqualTo(BooleanValue.TRUE);
    }

    // --- Static Sequence Evaluation Helper ---

    @Test
    @DisplayName("ConstantFolder.evaluateConstant correctly returns static sequences")
    void testEvaluateConstantHelper() {
        Sequence s1 = ConstantFolder.evaluateConstant(XPathParser.parse("2 + 3"));
        assertThat(s1).isNotNull();
        assertThat(s1).isEqualTo(IntegerValue.of(5));

        Sequence s2 = ConstantFolder.evaluateConstant(XPathParser.parse("()"));
        assertThat(s2).isNotNull();
        assertThat(s2.isEmpty()).isTrue();

        Sequence s3 = ConstantFolder.evaluateConstant(XPathParser.parse("(1, 2, 3)"));
        assertThat(s3).isNotNull();
        assertThat(s3.size()).isEqualTo(3);

        Sequence s4 = ConstantFolder.evaluateConstant(XPathParser.parse("$x + 1"));
        assertThat(s4).isNull();
    }

    @Test
    @DisplayName("LoaderUtils.inferStaticSequence delegates to ConstantFolder.evaluateConstant")
    void testLoaderUtilsIntegration() {
        Sequence seq = LoaderUtils.inferStaticSequence(XPathParser.parse("10 * 4 + 2"));
        assertThat(seq).isNotNull();
        assertThat(seq).isEqualTo(IntegerValue.of(42));
    }
}
