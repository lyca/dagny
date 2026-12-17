// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath;

import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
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
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.SingleType;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryOp;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.LoaderUtils;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XPathParserTest {

    @Test
    void testParseSimplePath() {
        XPathNode ast = XPathParser.parse("/book/title");

        assertThat(ast).isInstanceOf(PathExpr.class);
        PathExpr path = (PathExpr) ast;
        assertThat(path.isAbsolute()).isTrue();
        assertThat(path.steps()).hasSize(2);
        assertThat(path.location().isKnown()).isTrue();
        assertThat(path.location().line()).isEqualTo(1);
        assertThat(path.location().column()).isEqualTo(1);

        StepExpr step1 = path.steps().get(0);
        assertThat(step1.axis()).isEqualTo(Axis.CHILD);
        assertThat(step1.nodeTest()).isEqualTo(new NameTest(null, "book"));

        StepExpr step2 = path.steps().get(1);
        assertThat(step2.axis()).isEqualTo(Axis.CHILD);
        assertThat(step2.nodeTest()).isEqualTo(new NameTest(null, "title"));
    }

    @Test
    void testParseAbbreviatedAttributeAndParent() {
        XPathNode ast = XPathParser.parse("book/@id/..");

        assertThat(ast).isInstanceOf(PathExpr.class);
        PathExpr path = (PathExpr) ast;
        assertThat(path.isAbsolute()).isFalse();
        assertThat(path.steps()).hasSize(3);

        StepExpr step1 = path.steps().get(0);
        assertThat(step1.axis()).isEqualTo(Axis.CHILD);
        assertThat(step1.nodeTest()).isEqualTo(new NameTest(null, "book"));

        StepExpr step2 = path.steps().get(1);
        assertThat(step2.axis()).isEqualTo(Axis.ATTRIBUTE);
        assertThat(step2.nodeTest()).isEqualTo(new NameTest(null, "id"));

        StepExpr step3 = path.steps().get(2);
        assertThat(step3.axis()).isEqualTo(Axis.PARENT);
        assertThat(step3.nodeTest()).isInstanceOf(KindTest.class);
    }

    @Test
    void testParsePredicates() {
        XPathNode ast = XPathParser.parse("book[@inStock eq \"true\"][1]");

        assertThat(ast).isInstanceOf(PathExpr.class);
        PathExpr path = (PathExpr) ast;
        StepExpr step = path.steps().get(0);
        assertThat(step.predicates()).hasSize(2);

        XPathNode pred1 = step.predicates().get(0);
        assertThat(pred1).isInstanceOf(BinaryExpr.class);
        BinaryExpr comp = (BinaryExpr) pred1;
        assertThat(comp.op()).isEqualTo(BinaryOp.EQ_V);

        XPathNode pred2 = step.predicates().get(1);
        assertThat(pred2).isInstanceOf(LiteralExpr.class);
        LiteralExpr lit = (LiteralExpr) pred2;
        assertThat(lit.value()).isEqualTo(IntegerValue.of(1));
    }

    @Test
    void testParseIfExpression() {
        XPathNode ast = XPathParser.parse("if ($flag) then \"active\" else \"inactive\"");

        assertThat(ast).isInstanceOf(IfExpr.class);
        IfExpr ifExpr = (IfExpr) ast;

        assertThat(ifExpr.condition()).isInstanceOf(VariableRefExpr.class);
        assertThat(((VariableRefExpr) ifExpr.condition()).name()).isEqualTo("flag");

        assertThat(ifExpr.thenExpr()).isEqualTo(new LiteralExpr(StringValue.of("active")));
        assertThat(ifExpr.elseExpr()).isEqualTo(new LiteralExpr(StringValue.of("inactive")));
    }

    @Test
    void testParseFunctionCall() {
        XPathNode ast = XPathParser.parse("fn:concat(\"A\", \"B\")");

        assertThat(ast).isInstanceOf(FunctionCallExpr.class);
        FunctionCallExpr call = (FunctionCallExpr) ast;
        assertThat(call.prefix()).isEqualTo("fn");
        assertThat(call.localName()).isEqualTo("concat");
        assertThat(call.arguments()).hasSize(2);
    }

    @Test
    void testParseXPath31ArrowOperator() {
        XPathNode ast = XPathParser.parse("$title => fn:normalize-space() => fn:upper-case()");

        assertThat(ast).isInstanceOf(ArrowExpr.class);
        ArrowExpr arrow2 = (ArrowExpr) ast;
        assertThat(arrow2.functionCall().localName()).isEqualTo("upper-case");

        assertThat(arrow2.target()).isInstanceOf(ArrowExpr.class);
        ArrowExpr arrow1 = (ArrowExpr) arrow2.target();
        assertThat(arrow1.functionCall().localName()).isEqualTo("normalize-space");
        assertThat(arrow1.target()).isInstanceOf(VariableRefExpr.class);
    }

    @Test
    void testParseXPath31MapAndArrayConstructor() {
        XPathNode ast = XPathParser.parse("map { \"name\": [1, 2] }");

        assertThat(ast).isInstanceOf(MapConstructorExpr.class);
        MapConstructorExpr map = (MapConstructorExpr) ast;
        assertThat(map.entries()).hasSize(1);

        MapEntry entry = map.entries().get(0);
        assertThat(entry.key()).isEqualTo(new LiteralExpr(StringValue.of("name")));
        assertThat(entry.value()).isInstanceOf(ArrayConstructorExpr.class);

        ArrayConstructorExpr array = (ArrayConstructorExpr) entry.value();
        assertThat(array.items()).hasSize(2);
    }

    @Test
    void testSourceLocationsExtractedFromTokens() {
        XPathNode binary = XPathParser.parse("  $foo + 42");
        assertThat(binary).isInstanceOf(BinaryExpr.class);
        BinaryExpr be = (BinaryExpr) binary;
        assertThat(be.location().isKnown()).isTrue();
        assertThat(be.location().line()).isEqualTo(1);
        assertThat(be.location().column()).isEqualTo(3);

        VariableRefExpr var = (VariableRefExpr) be.left();
        assertThat(var.location().isKnown()).isTrue();
        assertThat(var.location().line()).isEqualTo(1);
        assertThat(var.location().column()).isEqualTo(3);

        LiteralExpr lit = (LiteralExpr) be.right();
        assertThat(lit.location().isKnown()).isTrue();
        assertThat(lit.location().line()).isEqualTo(1);
        assertThat(lit.location().column()).isEqualTo(10);
    }

    @Test
    void testStaticTypesPresentOnNodes() {
        XPathNode litInt = XPathParser.parse("123");
        assertThat(litInt.staticType()).isEqualTo(SequenceType.INTEGER);

        XPathNode litStr = XPathParser.parse("'hello'");
        assertThat(litStr.staticType()).isEqualTo(SequenceType.STRING);

        XPathNode map = XPathParser.parse("map { 'a': 1 }");
        assertThat(map.staticType()).isEqualTo(SequenceType.MAP);

        XPathNode array = XPathParser.parse("[1, 2, 3]");
        assertThat(array.staticType()).isEqualTo(SequenceType.ARRAY);

        XPathNode path = XPathParser.parse("/catalog/book");
        assertThat(path.staticType()).isEqualTo(SequenceType.NODE_STAR);

        XPathNode empty = XPathParser.parse("()");
        assertThat(empty.staticType()).isEqualTo(SequenceType.EMPTY);

        XPathNode context = XPathParser.parse(".");
        assertThat(context.staticType()).isEqualTo(SequenceType.ITEM_OPTIONAL);
    }

    @Test
    void testSealedXPathNodeExhaustiveSwitch() {
        // Compile-time check: switch without default over sealed interface XPathNode with all 29 permits
        XPathNode[] samples = new XPathNode[]{
                ArgumentPlaceholder.INSTANCE,
                new ArrayConstructorExpr(List.of()),
                new ArrowExpr(new LiteralExpr(StringValue.of("a")), new FunctionCallExpr(null, "foo", List.of())),
                new BinaryExpr(BinaryOp.PLUS, new LiteralExpr(IntegerValue.of(1)), new LiteralExpr(IntegerValue.of(2))),
                new CastExpr(new LiteralExpr(IntegerValue.of(1)), new SingleType("xs:string", false)),
                new CastableExpr(new LiteralExpr(IntegerValue.of(1)), new SingleType("xs:string", false)),
                ContextItemExpr.INSTANCE,
                new DynamicFunctionCallExpr(new VariableRefExpr("f"), List.of()),
                EmptySequenceExpr.INSTANCE,
                new FilterExpr(new VariableRefExpr("x"), List.of()),
                new ForExpr(List.of(), new LiteralExpr(IntegerValue.of(1))),
                new FunctionCallExpr(null, "bar", List.of()),
                new IfExpr(new LiteralExpr(IntegerValue.of(1)), new LiteralExpr(IntegerValue.of(2)), new LiteralExpr(IntegerValue.of(3))),
                new InlineFunctionExpr(List.of(), null, null, new LiteralExpr(IntegerValue.of(1))),
                new InstanceOfExpr(new VariableRefExpr("x"), SequenceType.INTEGER),
                new LetExpr(List.of(), new LiteralExpr(IntegerValue.of(1))),
                new LiteralExpr(StringValue.of("str")),
                new LookupExpr(ContextItemExpr.INSTANCE, new LiteralExpr(StringValue.of("k"))),
                new MapConstructorExpr(List.of()),
                new NamedFunctionRefExpr("fn:concat", 2),
                new PathExpr(true, List.of()),
                new QuantifiedExpr(true, List.of(), new LiteralExpr(IntegerValue.of(1))),
                new SequenceConstructorExpr(List.of()),
                new SimpleMapExpr(ContextItemExpr.INSTANCE, ContextItemExpr.INSTANCE),
                new StepExpr(Axis.CHILD, new NameTest(null, "item"), List.of()),
                new TreatExpr(new LiteralExpr(IntegerValue.of(1)), SequenceType.INTEGER),
                new UnaryExpr(UnaryOp.MINUS, new LiteralExpr(IntegerValue.of(1))),
                new VariableRefExpr("var"),
                WildcardExpr.INSTANCE
        };

        assertThat(samples).hasSize(29);

        for (XPathNode node : samples) {
            String kind = classifyNode(node);
            assertThat(kind).isNotBlank();
        }
    }

    private static String classifyNode(XPathNode node) {
        // Exhaustive switch over all 29 permitted subtypes - no default branch!
        return switch (node) {
            case ArgumentPlaceholder _ -> "ArgumentPlaceholder";
            case ArrayConstructorExpr _ -> "ArrayConstructorExpr";
            case ArrowExpr _ -> "ArrowExpr";
            case BinaryExpr _ -> "BinaryExpr";
            case CastExpr _ -> "CastExpr";
            case CastableExpr _ -> "CastableExpr";
            case ContextItemExpr _ -> "ContextItemExpr";
            case DynamicFunctionCallExpr _ -> "DynamicFunctionCallExpr";
            case EmptySequenceExpr _ -> "EmptySequenceExpr";
            case FilterExpr _ -> "FilterExpr";
            case ForExpr _ -> "ForExpr";
            case FunctionCallExpr _ -> "FunctionCallExpr";
            case IfExpr _ -> "IfExpr";
            case InlineFunctionExpr _ -> "InlineFunctionExpr";
            case InstanceOfExpr _ -> "InstanceOfExpr";
            case LetExpr _ -> "LetExpr";
            case LiteralExpr _ -> "LiteralExpr";
            case LookupExpr _ -> "LookupExpr";
            case MapConstructorExpr _ -> "MapConstructorExpr";
            case NamedFunctionRefExpr _ -> "NamedFunctionRefExpr";
            case PathExpr _ -> "PathExpr";
            case QuantifiedExpr _ -> "QuantifiedExpr";
            case SequenceConstructorExpr _ -> "SequenceConstructorExpr";
            case SimpleMapExpr _ -> "SimpleMapExpr";
            case StepExpr _ -> "StepExpr";
            case TreatExpr _ -> "TreatExpr";
            case UnaryExpr _ -> "UnaryExpr";
            case VariableRefExpr _ -> "VariableRefExpr";
            case WildcardExpr _ -> "WildcardExpr";
        };
    }

    @Test
    void testReservedFunctionNamesInNamedFunctionRef() {
        for (String expr : List.of("attribute#0", "array#0", "map#0", "switch#0", "node#0", "if#1")) {
            assertThatThrownBy(() -> XPathParser.parse(expr))
                    .isInstanceOf(StaticError.class)
                    .hasMessageContaining("XPST0003");
        }
        assertThat(XPathParser.parse("fn:node#0")).isInstanceOf(NamedFunctionRefExpr.class);
        assertThat(XPathParser.parse("Q{http://www.w3.org/2005/xpath-functions}node#0"))
                .isInstanceOf(NamedFunctionRefExpr.class);
    }

    @Test
    void testTrailingSlashBeforeMultiplicationRejected() {
        assertThatThrownBy(() -> XPathParser.parse("/*/"))
                .isInstanceOf(StaticError.class)
                .hasMessageContaining("XPST0003");
        assertThat(XPathParser.parse("(/) * 2")).isInstanceOf(BinaryExpr.class);
        assertThat(XPathParser.parse("/*")).isInstanceOf(PathExpr.class);
    }

    @Test
    void testWildcardInternalWhitespaceAndCommentsRejected() {
        for (String expr : List.of("*: foo", "foo :*", "*:(:hey:)ncname", "(:hey:)* :ncname")) {
            assertThatThrownBy(() -> XPathParser.parse(expr))
                    .isInstanceOf(StaticError.class)
                    .hasMessageContaining("XPST0003");
        }
        assertThat(XPathParser.parse("*:foo")).isInstanceOf(PathExpr.class);
        assertThat(XPathParser.parse("Q{http://example.com}*")).isInstanceOf(PathExpr.class);
    }

    @Test
    void testArrowVariableParenthesizedSpecifiersAndPlaceholders() {
        assertThat(XPathParser.parse("\"abc\" => $f()")).isInstanceOf(DynamicFunctionCallExpr.class);
        assertThat(XPathParser.parse("4.54 => (ceiling#1)()")).isInstanceOf(DynamicFunctionCallExpr.class);
        XPathNode partial = XPathParser.parse("\"a\" => fn:concat(?, \"b\")");
        assertThat(partial).isInstanceOf(FunctionCallExpr.class);
        FunctionCallExpr fn = (FunctionCallExpr) partial;
        assertThat(fn.arguments()).hasSize(3);
        assertThat(fn.arguments().get(1)).isInstanceOf(ArgumentPlaceholder.class);
    }

    @Test
    void testLeadingLoneSlashAndQNameWhitespaceValidation() {
        for (String expr : List.of("[/ is .]", "let $x := / return $x", "if (true()) then / else /a", "a : b", "a: b", "a :b")) {
            assertThatThrownBy(() -> XPathParser.parse(expr))
                    .isInstanceOf(StaticError.class)
                    .hasMessageContaining("XPST0003");
        }
        assertThat(XPathParser.parse("[ / ]")).isInstanceOf(ArrayConstructorExpr.class);
        Map<String, String> xsltNs = Map.of("xsl", "http://www.w3.org/1999/XSL/Transform");
        assertThatThrownBy(() -> XPathParser.parse("element(unknown:a)", null, xsltNs))
                .isInstanceOf(StaticError.class)
                .hasMessageContaining("XPST0081");
    }

    @Test
    void testNumericDelimiterChecksAndEmptyInlineFunctionBody() {
        for (String expr : List.of("10div 3", "10idiv 3", "10mod 3", "10e", "10foo", "1..2")) {
            assertThatThrownBy(() -> XPathParser.parse(expr))
                    .isInstanceOf(StaticError.class)
                    .hasMessageContaining("XPST0003");
        }
        assertThat(XPathParser.parse("10(:comment:)div 3")).isInstanceOf(BinaryExpr.class);
        assertThat(XPathParser.parse("map { 1: 2 }")).isInstanceOf(MapConstructorExpr.class);
        assertThat(XPathParser.parse("1-2")).isInstanceOf(BinaryExpr.class);
        assertThat(XPathParser.parse("10*2")).isInstanceOf(BinaryExpr.class);
        XPathNode emptyFn = XPathParser.parse("function($x) {}");
        assertThat(emptyFn).isInstanceOf(InlineFunctionExpr.class);
        assertThat(((InlineFunctionExpr) emptyFn).body()).isInstanceOf(EmptySequenceExpr.class);
    }

    @Test
    void testEmptySelectRejected() {
        for (String empty : List.of("", "   ")) {
            assertThatThrownBy(() -> LoaderUtils.parseXPath(empty, null, Map.of()))
                    .isInstanceOf(StaticError.class)
                    .hasMessageContaining("XPST0003");
        }
    }

    @Test
    void testKeywordPrefixesAndProcessingInstructionTargets() {
        Map<String, String> ns = Map.of("node", "urn:node", "child", "urn:child", "eq", "urn:eq", "switch", "urn:switch");
        for (String expr : List.of("node:foo", "child:bar", "eq:baz", "switch:*",
                "processing-instruction(text)", "processing-instruction(node)",
                "Q{http://example.com/(:not-comment)}foo")) {
            assertThat(XPathParser.parse(expr, null, ns)).isInstanceOf(PathExpr.class);
        }
        PathExpr piText = (PathExpr) XPathParser.parse("processing-instruction(text)");
        assertThat(piText.steps()).hasSize(1);
        assertThat(((KindTest) piText.steps().get(0).nodeTest()).name()).isEqualTo("text");

        PathExpr braced = (PathExpr) XPathParser.parse("Q{http://example.com/(:not-comment)}foo");
        NameTest bracedName = (NameTest) braced.steps().get(0).nodeTest();
        assertThat(bracedName.uri()).isEqualTo("http://example.com/(:not-comment)");
        assertThat(bracedName.localName()).isEqualTo("foo");
    }

    @Test
    void testNativeArrowReservedNamesAndUnaryLookupGrammar() {
        for (String invalidArrow : List.of("'a' => if()", "'a' => node()", "'a' => map()", "'a' => switch()")) {
            assertThatThrownBy(() -> XPathParser.parse(invalidArrow))
                    .isInstanceOf(StaticError.class)
                    .hasMessageContaining("XPST0003");
        }
        assertThat(XPathParser.parse("'a' => fn:node()")).isInstanceOf(ArrowExpr.class);
        assertThat(XPathParser.parse("[1, 2] ? *")).isInstanceOf(LookupExpr.class);
        assertThat(XPathParser.parse("?key")).isInstanceOf(LookupExpr.class);
        assertThat(XPathParser.parse("?*")).isInstanceOf(LookupExpr.class);
        assertThat(XPathParser.parse("?1")).isInstanceOf(LookupExpr.class);
        assertThat(XPathParser.parse("?(1 + 1)")).isInstanceOf(LookupExpr.class);
    }

    @Test
    void testExactErrorLocationsAfterArrowAndUnaryLookup() {
        assertThatThrownBy(() -> XPathParser.parse("'a' => upper-case() +"))
                .isInstanceOf(StaticError.class)
                .hasMessageContaining("XPST0003")
                .hasMessageContaining("line 1:21");

        assertThatThrownBy(() -> XPathParser.parse("$m?foo?("))
                .isInstanceOf(StaticError.class)
                .hasMessageContaining("XPST0003")
                .hasMessageContaining("line 1:8");

        assertThatThrownBy(() -> XPathParser.parse("'a' => (: comment :)\n  upper-case() => +"))
                .isInstanceOf(StaticError.class)
                .hasMessageContaining("XPST0003")
                .hasMessageContaining("line 2:18");

        assertThatThrownBy(() -> XPathParser.parse("?a + (?"))
                .isInstanceOf(StaticError.class)
                .hasMessageContaining("XPST0003")
                .hasMessageContaining("line 1:7");
    }

    @Test
    void testSllToLlFallbackAndReservedConstructs() {
        // Reserved function names in invalid call position must still fail with XPST0003 after LL fallback
        for (String invalid : List.of("if(1)", "node(1)", "text(1)", "comment(1)", "element(a, b, c)", "(: unclosed comment")) {
            assertThatThrownBy(() -> XPathParser.parse(invalid))
                    .isInstanceOf(StaticError.class)
                    .hasMessageContaining("XPST0003");
        }

        // Valid ambiguous/reserved-name constructs that exercise SLL/LL prediction
        assertThat(XPathParser.parse("node()")).isInstanceOf(PathExpr.class);
        assertThat(XPathParser.parse("element(a, b)")).isInstanceOf(PathExpr.class);
        assertThat(XPathParser.parse("element(*, xs:string?)")).isInstanceOf(PathExpr.class);
        assertThat(XPathParser.parse("attribute(id, xs:integer)")).isInstanceOf(PathExpr.class);
        assertThat(XPathParser.parse("if (true()) then if else else")).isInstanceOf(IfExpr.class);
        assertThat(XPathParser.parse("for $for in for return $for")).isInstanceOf(ForExpr.class);
        assertThat(XPathParser.parse("let $let := let return $let")).isInstanceOf(LetExpr.class);
        assertThat(XPathParser.parse("(: outer (: nested :) comment :) a/b")).isInstanceOf(PathExpr.class);
        assertThat(XPathParser.parse("function($x as element(a, xs:string)) as item()* { $x }")).isInstanceOf(InlineFunctionExpr.class);
    }

    @Test
    void testScopedAstCacheReusesImmutableNodesAndIsolatesScopes() throws Exception {
        XPathAstCache cache = new XPathAstCache();
        java.util.Map<String, String> mutableNs = new java.util.HashMap<>();
        mutableNs.put("p", "urn:one");

        ScopedValue.where(XPathAstCache.CURRENT, cache).run(() -> {
            XPathNode first = XPathParser.parse("title", null, mutableNs);
            XPathNode second = XPathParser.parse("title", null, new java.util.HashMap<>(mutableNs));
            assertThat(second).isSameAs(first);

            // Different defaultElementNamespace produces distinct AST
            XPathNode withDefaultNs = XPathParser.parse("title", "urn:default", mutableNs);
            assertThat(withDefaultNs).isNotSameAs(first);
            assertThat(((NameTest) ((PathExpr) withDefaultNs).steps().get(0).nodeTest()).uri()).isEqualTo("urn:default");

            // Mutating caller map after parse must not corrupt previously cached entry
            mutableNs.put("p", "urn:two");
            XPathNode afterMutation = XPathParser.parse("p:item", null, mutableNs);
            assertThat(((NameTest) ((PathExpr) afterMutation).steps().get(0).nodeTest()).uri()).isEqualTo("urn:two");
            XPathNode originalScope = XPathParser.parse("p:item", null, Map.of("p", "urn:one"));
            assertThat(((NameTest) ((PathExpr) originalScope).steps().get(0).nodeTest()).uri()).isEqualTo("urn:one");

            // null namespaces vs empty Map.of() have distinct XPST0081 semantics
            XPathNode nullNs = XPathParser.parse("unknown:foo", null, null);
            assertThat(nullNs).isInstanceOf(PathExpr.class);
            assertThatThrownBy(() -> XPathParser.parse("unknown:foo", null, Map.of()))
                    .isInstanceOf(StaticError.class)
                    .hasMessageContaining("XPST0081");
        });

        assertThat(cache.size()).isEqualTo(5);
        assertThat(XPathAstCache.CURRENT.isBound()).isFalse();
    }
}
