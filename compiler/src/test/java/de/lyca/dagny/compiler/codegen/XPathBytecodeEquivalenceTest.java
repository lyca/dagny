// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.compiler.xpath.analyzer.StaticNameResolver;
import de.lyca.dagny.compiler.xpath.analyzer.StaticVariableScope;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.StringReader;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class XPathBytecodeEquivalenceTest {

    private static final AtomicInteger CLASS_COUNTER = new AtomicInteger();
    private Controller controller;
    private FlatNodeStore store;
    private int rootElem;

    @BeforeEach
    void setUp() throws Exception {
        controller = new Controller();
        String xml = """
                <order id="ord-42" category="books" status="active">
                    <item id="i1">Item One</item>
                    <item id="i2">Item Two</item>
                    <total>100</total>
                    <discount>15</discount>
                </order>
                """;
        store = new XmlTreeLoader().load(new StringReader(xml));
        rootElem = store.getDocumentElement();
    }

    private Sequence evalInterpreter(XPathNode ast, NodeStore s, int ctxNode) {
        XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(
                controller, s, ctxNode, 1, 1, java.util.Collections.emptyMap()
        );
        return ScopedValue.where(Controller.CURRENT, controller).call(() -> XPathEvaluator.eval(ast, ctx));
    }

    private Sequence evalBytecode(XPathNode ast, NodeStore s, int ctxNode) throws Throwable {
        String simpleName = "GeneratedBytecodeTest_" + CLASS_COUNTER.incrementAndGet();
        String className = "de.lyca.dagny.compiler.codegen." + simpleName;
        ClassDesc cdTest = ClassDesc.of("de.lyca.dagny.compiler.codegen", simpleName);

        ClassFile cf = ClassFile.of();
        byte[] bytes = cf.build(cdTest, clb -> {
            clb.withMethod("eval", MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE,
                    XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int),
                    java.lang.reflect.Modifier.PUBLIC | java.lang.reflect.Modifier.STATIC, mb -> {
                        mb.withCode(cob -> {
                            boolean emitted = XPathBytecodeCompiler.tryEmitDirect(cob, ast, 0, 1, 2);
                            assertThat(emitted).as("Expression should be directly compilable: " + ast).isTrue();
                            cob.areturn();
                        });
                    });
        });

        MethodHandles.Lookup lookup = MethodHandles.lookup();
        Class<?> clazz = lookup.defineClass(bytes);
        var handle = lookup.findStatic(clazz, "eval",
                MethodType.methodType(Sequence.class, Controller.class, NodeStore.class, int.class));
        return (Sequence) handle.invokeExact(controller, s, ctxNode);
    }

    private void assertEquivalent(String xpathExpr) throws Throwable {
        XPathNode ast = XPathParser.parse(xpathExpr);

        Sequence expected = evalInterpreter(ast, store, rootElem);
        Sequence actual = evalBytecode(ast, store, rootElem);

        assertSequencesEqual(expected, actual, xpathExpr);
    }

    private void assertResolvedEquivalent(String xpathExpr) throws Throwable {
        XPathNode ast = new StaticNameResolver(StaticContext.empty())
                .resolve(XPathParser.parse(xpathExpr), new StaticVariableScope());
        Sequence expected = evalInterpreter(ast, store, rootElem);
        Sequence actual = evalBytecode(ast, store, rootElem);
        assertSequencesEqual(expected, actual, xpathExpr);
    }

    private void assertSequencesEqual(Sequence expected, Sequence actual, String expr) {
        if (expected == null || expected.isEmpty()) {
            assertThat(actual == null || actual.isEmpty())
                    .as("Expected empty sequence for [" + expr + "] but got: " + actual).isTrue();
            return;
        }

        assertThat(actual).as("Actual sequence should not be null for [" + expr + "]").isNotNull();
        assertThat(actual.isEmpty()).as("Actual sequence should not be empty for [" + expr + "]").isFalse();
        assertThat(actual.size()).as("Sequence sizes should match for [" + expr + "]").isEqualTo(expected.size());

        List<Item> expList = toList(expected);
        List<Item> actList = toList(actual);

        for (int i = 0; i < expList.size(); i++) {
            Item expItem = expList.get(i);
            Item actItem = actList.get(i);

            if (expItem instanceof NodeItem expNode && actItem instanceof NodeItem actNode) {
                assertThat(actNode.nodeId()).as("Node ID at index " + i + " for [" + expr + "]").isEqualTo(expNode.nodeId());
                assertThat(actNode.nodeStore()).as("NodeStore at index " + i + " for [" + expr + "]").isSameAs(expNode.nodeStore());
            } else if (expItem instanceof AtomicItem expAtomic && actItem instanceof AtomicItem actAtomic) {
                assertThat(actAtomic.stringValue()).as("Atomic stringValue at index " + i + " for [" + expr + "]").isEqualTo(expAtomic.stringValue());
                assertThat(actAtomic.atomicType()).as("AtomicType at index " + i + " for [" + expr + "]").isEqualTo(expAtomic.atomicType());
            } else if (expItem instanceof MapItem expMap && actItem instanceof MapItem actMap) {
                assertThat(actMap.mapSize()).as("Map size at index " + i + " for [" + expr + "]").isEqualTo(expMap.mapSize());
                var expEntries = expMap.getEntries();
                var actEntries = actMap.getEntries();
                for (var entry : expEntries.entrySet()) {
                    assertThat(actEntries).as("Map key " + entry.getKey() + " for [" + expr + "]").containsKey(entry.getKey());
                    assertSequencesEqual(entry.getValue(), actEntries.get(entry.getKey()), expr);
                }
            } else if (expItem instanceof ArrayItem expArr && actItem instanceof ArrayItem actArr) {
                assertThat(actArr.arrayLength()).as("Array length at index " + i + " for [" + expr + "]").isEqualTo(expArr.arrayLength());
                for (int j = 0; j < expArr.arrayLength(); j++) {
                    assertSequencesEqual(expArr.members().get(j), actArr.members().get(j), expr);
                }
            } else {
                assertThat(actItem).as("Item at index " + i + " for [" + expr + "]").isEqualTo(expItem);
            }
        }
    }

    private static List<Item> toList(Sequence seq) {
        List<Item> list = new ArrayList<>();
        if (seq == null) return list;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            list.add(it.next());
        }
        return list;
    }

    // --- Arithmetic Equivalence Tests ---

    @ParameterizedTest
    @ValueSource(strings = {
            "1 + 2",
            "100 - 37",
            "6 * 7",
            "20 div 4",
            "1 + 2 + 3 + 4",
            "100 - 50 - 25",
            "2 * 3 * 4",
            "100 div 2 div 2",
            "10 + 5 * 2",
            "20 - 4 div 2",
            "2.5 + 3.5",
            "10.5 - 2.5",
            "1.5 * 4.0",
            "15.0 div 2.0",
            "0 + 0",
            "0 * 100",
            "100 - 0"
            , "9223372036854775807 + 1"
            , "(-9223372036854775807 - 1) - 1"
            , "(-9223372036854775807 - 1) * -1"
            , "-(-9223372036854775807 - 1)"
            , "(-9223372036854775807 - 1) idiv -1"
            , "(-9223372036854775807 - 1) mod -1"
            , "9223372036854775807 * 2"
            , "9223372036854775807 + 1 = 9223372036854775808"
            , "(9223372036854775807 + 1) > 9223372036854775807"
    })
    @DisplayName("Arithmetic expressions produce identical results between bytecode and interpreter")
    void testArithmeticEquivalence(String expr) throws Throwable {
        assertEquivalent(expr);
    }

    @Test
    @DisplayName("Integer overflow via variable matches direct literal arithmetic")
    void testIntegerOverflowVariableEquivalence() throws Throwable {
        assertResolvedEquivalent("let $max := 9223372036854775807 return $max + 1");
    }

    // --- Comparison Equivalence Tests ---

    @ParameterizedTest
    @ValueSource(strings = {
            // General equality (=)
            "1 = 1",
            "1 = 2",
            "42 = 42",
            "'apple' = 'apple'",
            "'apple' = 'banana'",
            "true() = true()",
            "true() = false()",
            "false() = false()",

            // General inequality (!=)
            "1 != 2",
            "1 != 1",
            "'apple' != 'banana'",
            "'apple' != 'apple'",
            "true() != false()",
            "true() != true()",

            // Value comparison (eq)
            "1 eq 1",
            "1 eq 2",
            "42 eq 42",
            "'hello' eq 'hello'",
            "'hello' eq 'world'",
            "true() eq true()",
            "true() eq false()",

            // Value comparison (ne)
            "1 ne 2",
            "1 ne 1",
            "'hello' ne 'world'",
            "'hello' ne 'hello'",
            "true() ne false()",
            "true() ne true()",

            // Numeric comparisons with different numeric types
            "1 = 1.0",
            "1.0 = 1",
            "1 eq 1.0",
            "2 != 2.5",
            "2 ne 2.5"
    })
    @DisplayName("Comparison expressions produce identical results between bytecode and interpreter")
    void testComparisonEquivalence(String expr) throws Throwable {
        assertEquivalent(expr);
    }

    // --- Path Step Equivalence Tests ---

    @ParameterizedTest
    @ValueSource(strings = {
            "child::*",
            "child::item",
            "child::total",
            "child::discount",
            "child::nonexistent",
            "item",
            "total",
            "discount",
            "@id",
            "@category",
            "@status",
            "@nonexistent",
            "@*",
            "./item",
            "./total",
            "./@id",
            "./@category"
    })
    @DisplayName("Path step expressions produce identical results between bytecode and interpreter")
    void testPathStepEquivalence(String expr) throws Throwable {
        assertEquivalent(expr);
    }

    // --- Compound Expressions (Path Steps + Arithmetic + Comparisons) ---

    @ParameterizedTest
    @ValueSource(strings = {
            "@id = 'ord-42'",
            "@id != 'wrong'",
            "@id eq 'ord-42'",
            "@id ne 'wrong'",
            "@category = 'books'",
            "@category eq 'books'",
            "@status = 'active'",
            "@status eq 'active'",
            "1 + 1 = 2",
            "2 * 3 = 6",
            "10 - 5 eq 5",
            "20 div 4 eq 5"
    })
    @DisplayName("Compound expressions produce identical results between bytecode and interpreter")
    void testCompoundEquivalence(String expr) throws Throwable {
        assertEquivalent(expr);
    }

    // --- Conditionals, Unary, and Remaining Binary Operators ---

    @ParameterizedTest
    @ValueSource(strings = {
            // IfExpr
            "if (true()) then 'yes' else 'no'",
            "if (false()) then 10 else 20",
            "if (@id = 'ord-42') then 10 + 5 else 0",
            "if (item[@id = 'i2']) then 'found' else 'missing'",
            "if (@status = 'inactive') then 'bad' else if (@category = 'books') then 'book-ok' else 'other'",

            // UnaryExpr
            "+42",
            "-42",
            "-(-5)",
            "+(10 - 3)",
            "-total",
            "+discount",

            // Relational comparisons (general + value)
            "1 < 2", "2 < 1", "2 <= 2", "3 <= 2",
            "3 > 2", "2 > 3", "2 >= 2", "1 >= 2",
            "1 lt 2", "2 lt 1", "2 le 2", "3 le 2",
            "3 gt 2", "2 gt 3", "2 ge 2", "1 ge 2",
            "'a' lt 'b'", "'b' gt 'a'",
            "total > discount",
            "discount < total",

            // idiv, mod, concat (||), range (to)
            "17 idiv 5",
            "-17 idiv 5",
            "17 mod 5",
            "10.5 mod 3.0",
            "'hello' || ' ' || 'world'",
            "@id || ':' || @category",
            "1 to 5",
            "5 to 1",
            "3 to 3",

            // Short-circuit logical and / or
            "true() and false()",
            "true() and true()",
            "false() and (1 div 0 = 0)",
            "false() or true()",
            "true() or (1 div 0 = 0)",
            "false() or false()",
            "@id = 'ord-42' and @status = 'active'",
            "@id = 'none' or @category = 'books'",

            // Set & node-comparison operators
            "item | total",
            "item | item",
            "child::* intersect item",
            "child::* except total",
            "item[1] is item[1]",
            "item[1] is item[2]",
            "item[1] << item[2]",
            "item[2] << item[1]",
            "item[2] >> item[1]",
            "item[1] >> item[2]"
    })
    @DisplayName("Conditionals, unary, relational, logical, range, and set operators match interpreter")
    void testOperatorsAndConditionalsEquivalence(String expr) throws Throwable {
        assertEquivalent(expr);
    }

    // --- Multi-step Paths, Axes, Predicates, and FilterExpr ---

    @ParameterizedTest
    @ValueSource(strings = {
            // Multi-step and root paths
            "item/@id",
            "/order/item",
            "/order/item/@id",
            "/order/item/text()",
            "./item/node()",
            "descendant::item",
            "descendant-or-self::*",
            "self::order",

            // Reverse & sibling axes
            "item[1]/following-sibling::*",
            "total/preceding-sibling::item",
            "item[1]/parent::order",
            "item[1]/ancestor::*",
            "item[1]/ancestor-or-self::order",
            "item[1]/following::*",
            "total/preceding::*",

            // Step predicates (positional & general)
            "item[1]",
            "item[2]",
            "item[last()]",
            "item[99]",
            "item[@id = 'i2']",
            "item[@id != 'i1']",
            "item[. = 'Item Two']",
            "child::*[. = '100']",

            // FilterExpr with positional & general predicates
            "(item)[1]",
            "(item)[last()]",
            "(item)[@id = 'i2']",
            "(10 to 20)[3]",
            "(1 to 10)[. mod 2 = 0]"
    })
    @DisplayName("Multi-step paths, all axes, predicates, and filter expressions match interpreter")
    void testMultiStepPathsAndPredicatesEquivalence(String expr) throws Throwable {
        assertEquivalent(expr);
    }

    // --- Built-in Function Calls Equivalence ---

    @ParameterizedTest
    @ValueSource(strings = {
            "true()",
            "false()",
            "position()",
            "last()",
            "string()",
            "number(total)",
            "string-length()",
            "normalize-space()",
            "string-length(@id)",
            "normalize-space('  hello   world  ')",
            "count(item)",
            "count(nonexistent)",
            "empty(nonexistent)",
            "empty(item)",
            "exists(item)",
            "exists(nonexistent)",
            "not(false())",
            "not(item)",
            "boolean(item)",
            "boolean(nonexistent)",
            "head(item)/@id",
            "tail(item)/@id",
            "concat('prefix-', @id, '-', total)",
            "upper-case(@category)",
            "lower-case('HELLO')",
            "substring(@id, 1, 3)",
            "substring-after(@id, '-')",
            "contains(@category, 'book')",
            "starts-with(@id, 'ord')",
            "string-join(('a', 'b', 'c'), ':')",
            "sum((1, 2, 3, 4))",
            "avg((10, 20, 30))",
            "min((5, 2, 9))",
            "max((5, 2, 9))",
            "abs(-7)",
            "round(3.6)",
            "floor(3.9)",
            "ceiling(3.1)",
            "reverse((1, 2, 3))",
            "subsequence((10, 20, 30, 40), 2, 2)",
            "distinct-values(('a', 'b', 'a', 'c'))",
            "math:sqrt(16)",
            "math:pow(2, 10)",
            "xs:integer('42')",
            "xs:double('2.5')",
            "xs:boolean('true')",
            "map:size(map:entry('k', 123))",
            "map:get(map:entry('k', 'v'), 'k')"
    })
    @DisplayName("Built-in function calls produce identical results between bytecode and interpreter")
    void testBuiltInFunctionsEquivalence(String expr) throws Throwable {
        assertEquivalent(expr);
    }

    // --- FLWOR Expressions (LetExpr and ForExpr) Equivalence ---

    @ParameterizedTest
    @ValueSource(strings = {
            "let $x := 10 return $x + 5",
            "let $x := 10, $y := $x * 2 return $x + $y",
            "let $x := 5 return let $x := $x + 10 return $x * 2",
            "let $items := item return count($items)",
            "(let $x := 3 return $x) + (let $x := 4 return $x)",
            "for $i in 1 to 4 return $i * $i",
            "for $x in (1, 2), $y in (10, 20) return $x + $y",
            "for $i in nonexistent return $i",
            "for $i in item return concat($i/@id, '=', $i)",
            "for $x in (1 to 3) return let $sq := $x * $x return if ($sq > 4) then $sq else ()",
            "let $n := count(item) return for $i in item return concat($i/@id, '/', $n)",
            "item[let $len := string-length(@id) return $len = 2]",
            "(1 to 6)[let $m := . mod 2 return $m = 0]"
    })
    @DisplayName("FLWOR let and for expressions produce identical results between bytecode and interpreter")
    void testFlworEquivalence(String expr) throws Throwable {
        assertResolvedEquivalent(expr);
    }

    // --- Type Expressions (instance of, treat as, cast as, castable as) ---

    @ParameterizedTest
    @ValueSource(strings = {
            "total instance of node()",
            "total instance of element()",
            "total instance of element(total)",
            "total instance of xs:integer",
            "42 instance of xs:integer",
            "nonexistent instance of empty-sequence()",
            "item instance of element()+",
            "item instance of element()?",
            "(1, 2, 3) instance of xs:integer+",
            "if (42 instance of xs:integer) then 'int' else 'other'",
            "if (item instance of element(item)+) then 'elems' else 'no'",
            "total treat as node()",
            "item treat as element(item)+",
            "nonexistent treat as element()?",
            "total cast as xs:integer",
            "total cast as xs:double",
            "discount cast as xs:decimal",
            "nonexistent cast as xs:integer?",
            "@id cast as xs:string",
            "total castable as xs:integer",
            "@id castable as xs:integer",
            "nonexistent castable as xs:integer",
            "nonexistent castable as xs:integer?",
            "if (@id castable as xs:integer) then 'num' else 'str'",
            "if (total castable as xs:integer) then (total cast as xs:integer) + 1 else 0"
    })
    @DisplayName("Type expressions (instance of, treat as, cast as, castable as) match interpreter")
    void testTypeExpressionsEquivalence(String expr) throws Throwable {
        assertEquivalent(expr);
    }

    @Test
    @DisplayName("Type expressions raise matching dynamic errors in bytecode and interpreter")
    void testTypeExpressionErrors() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> evalBytecode(XPathParser.parse("total treat as xs:integer"), store, rootElem))
                .hasMessageContaining("XPDY0050");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> evalBytecode(XPathParser.parse("nonexistent cast as xs:integer"), store, rootElem))
                .hasMessageContaining("XPTY0004");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> evalBytecode(XPathParser.parse("@id cast as xs:integer"), store, rootElem))
                .hasMessageContaining("FORG0001");
    }

    // --- Quantified Expressions (some / every) ---

    @ParameterizedTest
    @ValueSource(strings = {
            "some $i in item satisfies $i/@id = 'i2'",
            "some $i in item satisfies $i/@id = 'missing'",
            "every $i in item satisfies starts-with($i/@id, 'i')",
            "every $i in item satisfies $i/@id = 'i1'",
            "some $x in nonexistent satisfies $x = 1",
            "every $x in nonexistent satisfies $x = 1",
            "some $x in (1, 2), $y in (10, 20) satisfies $x + $y = 22",
            "every $x in (1, 2), $y in (10, 20) satisfies $x < $y",
            "some $x in (1, 0) satisfies $x = 1 or (1 idiv $x = 0)",
            "every $x in (1, 0) satisfies $x = 0 and (1 idiv $x = 0)",
            "let $x := 99 return (some $x in (1, 2) satisfies $x = 2, $x)",
            "if (some $i in item satisfies $i = 'Item Two') then 'yes' else 'no'",
            "item[some $a in @id satisfies $a = 'i2']"
    })
    @DisplayName("Quantified expressions (some / every) produce identical results between bytecode and interpreter")
    void testQuantifiedEquivalence(String expr) throws Throwable {
        assertResolvedEquivalent(expr);
    }

    // --- Arrow (=>), Simple Map (!), Map/Array Constructors, and Lookup (?) ---

    @ParameterizedTest
    @ValueSource(strings = {
            "'  dagny xslt  ' => normalize-space() => upper-case()",
            "'a,b,c' => tokenize(',') => count()",
            "'hello' => substring(2, 3)",
            "(1, 2, 3) ! (. * 10)",
            "(10, 20, 30) ! concat(., ':', position(), '/', last())",
            "item ! string(@id)",
            "item ! (let $id := @id return concat($id, '=', .))",
            "(1, 2) ! ((10, 20) ! (. + position()))",
            "item/(concat(@id, ':', .))",
            "order/item/(if (@id = 'i1') then 'first' else 'second')",
            "map {}",
            "map { 'a': 1, 'b': ('x', 'y') }",
            "map { 'k': total cast as xs:integer }?k",
            "map { 'a': 10, 'b': 20 }?('b', 'a', 'missing')",
            "map:size(map { 1: 'one', 2.0: 'two' })",
            "map { 'outer': map { 'inner': [10, 20, 30] } }?outer?inner?2",
            "[]",
            "[1, (2, 3), ()]",
            "array {}",
            "array { 1 to 4 }",
            "array { 'a', 1 to 3 }",
            "array { item ! string(@id), total }?*",
            "array { item ! string(@id) }?*",
            "[10, 20, 30]?2",
            "([1, 2], [3, 4])?2",
            "(map { 'a': 1, 'b': 2 })?*",
            "(map { 'a': 1 }, map { 'a': 2 }) ! ?a",
            "(nonexistent)?(1 idiv 0)",
            "([10, 20], [30, 40])[?2 = 40]?1",
            "(map { 'a': 1 }, map { 'a': 2 })[?a = 2]?a",
            "(map { 'a': 10, 'b': 20 }) ! ?('b', 'a')",
            "([['x', 'y'], ['z', 'w']]?*) ! ?2",
            "(map { 'k': [100, 200] })?k?2"
    })
    @DisplayName("Arrow, simple map, map/array constructors, and lookup expressions match interpreter")
    void testMapArrayArrowLookupEquivalence(String expr) throws Throwable {
        assertResolvedEquivalent(expr);
    }

    @Test
    @DisplayName("Map/array/lookup expressions raise matching errors in bytecode and interpreter")
    void testMapArrayLookupErrors() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> evalBytecode(XPathParser.parse("map { 'a': 1, 'a': 2 }"), store, rootElem))
                .hasMessageContaining("XQDY0137");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> evalBytecode(XPathParser.parse("map { (1, 2): 'x' }"), store, rootElem))
                .hasMessageContaining("XPTY0004");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> evalBytecode(XPathParser.parse("[10, 20]?3"), store, rootElem))
                .hasMessageContaining("FOAY0001");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> evalBytecode(XPathParser.parse("42?k"), store, rootElem))
                .hasMessageContaining("XPTY0004");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> evalBytecode(XPathParser.parse("(1, 2) ! b"), store, rootElem))
                .hasMessageContaining("XPTY0020");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> evalBytecode(XPathParser.parse("(1, 2)/(.)"), store, rootElem))
                .hasMessageContaining("XPTY0019");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> evalBytecode(XPathParser.parse("item/(., 1)"), store, rootElem))
                .hasMessageContaining("XPTY0018");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> evalBytecode(XPathParser.parse("/?a"), store, rootElem))
                .hasMessageContaining("XPTY0004");
    }

    // --- Context-Dependent & XSLT Built-in Functions (Step 8.3) ---

    @ParameterizedTest
    @ValueSource(strings = {
            "name()",
            "item[1]/name()",
            "local-name()",
            "item[2]/local-name()",
            "namespace-uri()",
            "node-name()",
            "node-name(item[1])",
            "base-uri()",
            "document-uri()",
            "nilled()",
            "nilled(item[1])",
            "has-children()",
            "item[1]/has-children()",
            "generate-id()",
            "item[1]/generate-id()",
            "root() is /",
            "item[1]/path()",
            "current()/@id",
            "item[@id = current()/@id]/@id",
            "item[1]/(@id ! current()/@id)",
            "serialize(item[1])",
            "serialize(map { 'k': 42 })",
            "lang('en')",
            "item[1]/lang('de')",
            "default-collation()",
            "static-base-uri()",
            "system-property('xsl:version')",
            "count(available-system-properties()) > 0",
            "function-available('upper-case', 1)",
            "function-available('fn:nonexistent')",
            "element-available('xsl:for-each')",
            "type-available('xs:integer')",
            "count(id('missing'))",
            "count(idref('missing'))",
            "count(element-with-id('missing'))",
            "exists(function-lookup(QName('http://www.w3.org/2005/xpath-functions', 'upper-case'), 1))",
            "copy-of()/name()",
            "string(item[1]/copy-of()/@id)",
            "snapshot()/name()",
            "item[1]/snapshot()/../name()"
    })
    @DisplayName("Context-dependent built-in functions match interpreter")
    void testContextDependentBuiltInFunctionsEquivalence(String expr) throws Throwable {
        controller.pushBaseUri("https://example.org/base/doc.xml");
        assertResolvedEquivalent(expr);
    }

    // --- Higher-Order Functions (Step 8.4) ---

    @ParameterizedTest
    @ValueSource(strings = {
            "(fn:upper-case#1)('dagny')",
            "(concat#2)('a', 'b')",
            "(math:sqrt#1)(81)",
            "(xs:integer#1)('42')",
            "upper-case#1 => function-arity()",
            "string(function-name(fn:concat#2))",
            "(map { 'a': 10, 'b': 20 })('b')",
            "([100, 200, 300])(2)",
            "let $m := map { 'k': 7 } return $m('k')",
            "let $f := upper-case#1 return $f('abc')",
            "concat(?, '!')('hi')",
            "concat('pre-', ?, '-post')('mid')",
            "substring(?, 2, 3)('abcdef')",
            "let $p := concat('hi-', ?) return $p('world')",
            "for-each((1, 2, 3), concat('v', ?))",
            "let $f := concat#2 return $f(?, '!')('yo')"
    })
    @DisplayName("Named function refs, dynamic function calls, and partial application match interpreter")
    void testHigherOrderFunctionsEquivalence(String expr) throws Throwable {
        assertResolvedEquivalent(expr);
    }

    @Test
    @DisplayName("Constant-folded derived atomic literals preserve schemaTypeName in bytecode")
    void testTypedLiteralPreservesSchemaSubtypeInBytecode() throws Throwable {
        var folder = new de.lyca.dagny.compiler.xpath.analyzer.ConstantFolder();
        var longExpr = folder.fold(XPathParser.parse("Q{http://www.w3.org/2001/XMLSchema}long(5) instance of xs:long"));
        var normExpr = folder.fold(XPathParser.parse("Q{http://www.w3.org/2001/XMLSchema}normalizedString('abc') instance of xs:normalizedString"));
        assertSequencesEqual(evalInterpreter(longExpr, store, rootElem),
                evalBytecode(longExpr, store, rootElem), "xs:long(5) instance of xs:long");
        assertThat(evalBytecode(longExpr, store, rootElem).head().stringValue()).isEqualTo("true");
        assertSequencesEqual(evalInterpreter(normExpr, store, rootElem),
                evalBytecode(normExpr, store, rootElem), "xs:normalizedString('abc') instance of xs:normalizedString");
        assertThat(evalBytecode(normExpr, store, rootElem).head().stringValue()).isEqualTo("true");
    }

    @Test
    @DisplayName("Curly multi-item arrays and custom-prefixed standard F&O functions compile directly")
    void testCurlyMultiItemArrayAndCustomPrefixFunctionsDirect() throws Throwable {
        var fnNamespaces = java.util.Map.of("f", "http://www.w3.org/2005/xpath-functions", "custom", "urn:custom:fn");
        XPathNode prefixedFn = XPathParser.parse("f:contains(@category, 'book')", null, fnNamespaces);
        assertThat(XPathBytecodeCompiler.canEmitDirect(prefixedFn)).isTrue();
        assertSequencesEqual(evalInterpreter(prefixedFn, store, rootElem), evalBytecode(prefixedFn, store, rootElem), "f:contains");

        XPathNode customFn = XPathParser.parse("custom:contains(@category, 'book')", null, fnNamespaces);
        assertThat(XPathBytecodeCompiler.canEmitDirect(customFn)).isFalse();

        XPathNode curlyMulti = XPathParser.parse("array { 'x', 1 to 3 }");
        assertThat(XPathBytecodeCompiler.canEmitDirect(curlyMulti)).isTrue();
        assertSequencesEqual(evalInterpreter(curlyMulti, store, rootElem), evalBytecode(curlyMulti, store, rootElem), "array { 'x', 1 to 3 }");
    }
}
