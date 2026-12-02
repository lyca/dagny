// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.analyzer.XPathStaticAnalyzer;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import java.util.Map;

class XPathEvaluatorTest {

    private FlatNodeStore store;

    @BeforeEach
    void setUp() throws Exception {
        String xml = """
                <catalog>
                    <item id="1" price="10">First Item</item>
                    <item id="2" price="25">Second Item Long Name</item>
                    <item id="3" price="30">Third</item>
                </catalog>
                """;
        XmlTreeLoader loader = new XmlTreeLoader();
        store = loader.load(new StringReader(xml));
    }

    @Test
    void testNumericPredicates() {
        XPathNode ast1 = XPathParser.parse("catalog/item[1]");
        Sequence res1 = XPathEvaluator.eval(ast1, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(res1).isInstanceOf(NodeSequence.class);
        assertThat(res1.size()).isEqualTo(1);
        assertThat(res1.head().stringValue()).isEqualTo("First Item");

        XPathNode astLast = XPathParser.parse("catalog/item[last()]");
        Sequence resLast = XPathEvaluator.eval(astLast, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(resLast.size()).isEqualTo(1);
        assertThat(resLast.head().stringValue()).isEqualTo("Third");
    }

    @Test
    void testPositionAndComparisonPredicates() {
        XPathNode ast = XPathParser.parse("catalog/item[position() > 1 and @price >= 25]");
        Sequence res = XPathEvaluator.eval(ast, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(res.size()).isEqualTo(2);
    }

    @Test
    void testStandardFunctions() {
        XPathNode countAst = XPathParser.parse("count(catalog/item)");
        Sequence countRes = XPathEvaluator.eval(countAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(countRes.head().stringValue()).isEqualTo("3");

        XPathNode notAst = XPathParser.parse("not(catalog/item[@id = '99'])");
        Sequence notRes = XPathEvaluator.eval(notAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(notRes.head().stringValue()).isEqualTo("true");

        XPathNode lengthAst = XPathParser.parse("string-length(catalog/item[1])");
        Sequence lengthRes = XPathEvaluator.eval(lengthAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(lengthRes.head().stringValue()).isEqualTo("10");

        XPathNode numberAst = XPathParser.parse("number(catalog/item[1]/@price) + 5");
        Sequence numberRes = XPathEvaluator.eval(numberAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(numberRes.head().stringValue()).isEqualTo("15");

        XPathNode localNameAst = XPathParser.parse("local-name(catalog/item[1])");
        Sequence localNameRes = XPathEvaluator.eval(localNameAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(localNameRes.head().stringValue()).isEqualTo("item");

        XPathNode matchesAst = XPathParser.parse("matches(catalog/item[1], '^First')");
        Sequence matchesRes = XPathEvaluator.eval(matchesAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(matchesRes.head().stringValue()).isEqualTo("true");

        XPathNode replaceAst = XPathParser.parse("replace(catalog/item[1], 'Item', 'Product')");
        Sequence replaceRes = XPathEvaluator.eval(replaceAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(replaceRes.head().stringValue()).isEqualTo("First Product");
    }

    @Test
    void testDynamicContextSlotLookup() {
        DynamicContext ctx = new DynamicContext(store, store.getDocumentNode(), 1, 1, Collections.emptyMap());
        Sequence val0 = StringValue.of("zero");
        Sequence val1 = IntegerValue.of(42);
        DynamicContext withSlots = ctx.withVariable(0, "varZero", StructuredQName.of("", "varZero"), val0)
                .withVariable(1, "varOne", StructuredQName.of("", "varOne"), val1);

        assertThat(withSlots.getVariable(0)).isEqualTo(val0);
        assertThat(withSlots.getVariable(1)).isEqualTo(val1);
        assertThat(withSlots.getVariable(0, StructuredQName.of("", "varZero"))).isEqualTo(val0);
        assertThat(withSlots.getVariable(-1, StructuredQName.of("", "varOne"))).isEqualTo(val1);

        // Direct slot resolution via VariableRefExpr
        VariableRefExpr varRef = new VariableRefExpr(StructuredQName.of("", "varZero"), 0);
        Sequence evalResult = XPathEvaluator.eval(varRef, withSlots);
        assertThat(evalResult).isEqualTo(val0);
    }

    @Test
    void testForExprAndLetExprEvaluation() {
        // let $x := 10 return $x + 5
        LetExpr.LetBinding letBinding = new LetExpr.LetBinding("x", new LiteralExpr(IntegerValue.of(10)), StructuredQName.of("", "x"), 0);
        LetExpr letExpr = new LetExpr(List.of(letBinding), new BinaryExpr(
                BinaryOp.PLUS,
                new VariableRefExpr(StructuredQName.of("", "x"), 0),
                new LiteralExpr(IntegerValue.of(5))
        ));

        DynamicContext ctx = new DynamicContext(store, store.getDocumentNode(), 1, 1, Collections.emptyMap());
        Sequence res = XPathEvaluator.eval(letExpr, ctx);
        assertThat(res.head().stringValue()).isEqualTo("15");

        // for $i in (1, 2, 3) return $i * 2
        ForExpr.ForBinding forBinding = new ForExpr.ForBinding("i",
                new SequenceConstructorExpr(List.of(
                        new LiteralExpr(IntegerValue.of(1)),
                        new LiteralExpr(IntegerValue.of(2)),
                        new LiteralExpr(IntegerValue.of(3))
                )), StructuredQName.of("", "i"), 0);
        ForExpr forExpr = new ForExpr(List.of(forBinding), new BinaryExpr(
                BinaryOp.MULTIPLY,
                new VariableRefExpr(StructuredQName.of("", "i"), 0),
                new LiteralExpr(IntegerValue.of(2))
        ));

        Sequence forRes = XPathEvaluator.eval(forExpr, ctx);
        assertThat(forRes.size()).isEqualTo(3);
        assertThat(forRes.itemAt(0).stringValue()).isEqualTo("2");
        assertThat(forRes.itemAt(1).stringValue()).isEqualTo("4");
        assertThat(forRes.itemAt(2).stringValue()).isEqualTo("6");
    }

    @Test
    void testQuantifiedExprEvaluation() {
        DynamicContext ctx = new DynamicContext(store, store.getDocumentNode(), 1, 1, Collections.emptyMap());

        // some $x in (1, 2, 3) satisfies $x = 2
        QuantifiedExpr.QuantBinding someBinding = new QuantifiedExpr.QuantBinding("x",
                new SequenceConstructorExpr(List.of(
                        new LiteralExpr(IntegerValue.of(1)),
                        new LiteralExpr(IntegerValue.of(2)),
                        new LiteralExpr(IntegerValue.of(3))
                )), StructuredQName.of("", "x"), 0);
        QuantifiedExpr someExpr = new QuantifiedExpr(false, List.of(someBinding), new BinaryExpr(
                BinaryOp.EQ,
                new VariableRefExpr(StructuredQName.of("", "x"), 0),
                new LiteralExpr(IntegerValue.of(2))
        ));
        Sequence someRes = XPathEvaluator.eval(someExpr, ctx);
        assertThat(someRes.head()).isEqualTo(BooleanValue.TRUE);

        // every $x in (1, 2, 3) satisfies $x > 0
        QuantifiedExpr.QuantBinding everyBinding = new QuantifiedExpr.QuantBinding("x",
                new SequenceConstructorExpr(List.of(
                        new LiteralExpr(IntegerValue.of(1)),
                        new LiteralExpr(IntegerValue.of(2)),
                        new LiteralExpr(IntegerValue.of(3))
                )), StructuredQName.of("", "x"), 0);
        QuantifiedExpr everyExpr = new QuantifiedExpr(true, List.of(everyBinding), new BinaryExpr(
                BinaryOp.GT,
                new VariableRefExpr(StructuredQName.of("", "x"), 0),
                new LiteralExpr(IntegerValue.of(0))
        ));
        Sequence everyRes = XPathEvaluator.eval(everyExpr, ctx);
        assertThat(everyRes.head()).isEqualTo(BooleanValue.TRUE);
    }
    @Test
    void testNamespaceAxisEvaluation() {
        XPathNode astAll = XPathParser.parse("catalog/namespace::*");
        Sequence resAll = XPathEvaluator.eval(astAll, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(resAll.isEmpty()).isFalse();

        XPathNode astXml = XPathParser.parse("catalog/namespace::xml");
        Sequence resXml = XPathEvaluator.eval(astXml, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(resXml.size()).isEqualTo(1);
        assertThat(resXml.head().stringValue()).isEqualTo("http://www.w3.org/XML/1998/namespace");

        XPathNode astParent = XPathParser.parse("catalog/namespace::xml/..");
        Sequence resParent = XPathEvaluator.eval(astParent, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(resParent.size()).isEqualTo(1);

        XPathNode astBefore = XPathParser.parse("catalog << catalog/namespace::xml");
        Sequence resBefore = XPathEvaluator.eval(astBefore, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(resBefore.head()).isEqualTo(BooleanValue.TRUE);

        XPathNode astAfter = XPathParser.parse("catalog/item[1] >> catalog/namespace::xml");
        Sequence resAfter = XPathEvaluator.eval(astAfter, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(resAfter.head()).isEqualTo(BooleanValue.TRUE);
    }

    @Test
    void testValueVsGeneralComparisonsUntypedAtomicAndTypeSafety() {
        UntypedAtomic uaNum = UntypedAtomic.of("42");
        UntypedAtomic uaBad = UntypedAtomic.of("not-a-number");
        UntypedAtomic uaTrue = UntypedAtomic.of("true");
        UntypedAtomic uaFalse = UntypedAtomic.of("false");
        UntypedAtomic uaOne = UntypedAtomic.of("1");
        UntypedAtomic uaZero = UntypedAtomic.of("0");
        DateValue date = DateValue.of("2023-01-01");
        DateTimeValue dateTime = DateTimeValue.of("2023-01-01T00:00:00");
        QNameValue qname = QNameValue.of("foo");

        Map<String, Sequence> vars = Map.of(
                "uaNum", uaNum,
                "uaBad", uaBad,
                "uaTrue", uaTrue,
                "uaFalse", uaFalse,
                "uaOne", uaOne,
                "uaZero", uaZero,
                "date", date,
                "dt", dateTime,
                "qname", qname
        );

        // 1. Value comparison ($uaNum eq 42 -> UntypedAtomic converted to string -> string eq integer throws XPTY0004)
        XPathNode eqNumAst = XPathParser.parse("$uaNum eq 42");
        assertThatThrownBy(() -> XPathEvaluator.eval(eqNumAst, store, store.getDocumentNode(), vars))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).code().localName()).isEqualTo("XPTY0004"));

        // Value comparison with string succeeds
        XPathNode eqStrAst = XPathParser.parse("$uaNum eq \"42\"");
        Sequence eqStrRes = XPathEvaluator.eval(eqStrAst, store, store.getDocumentNode(), vars);
        assertThat(eqStrRes.head()).isEqualTo(BooleanValue.TRUE);

        // Value comparison UntypedAtomic eq UntypedAtomic compares as strings
        XPathNode eqUaAst = XPathParser.parse("$uaNum eq $uaNum");
        Sequence eqUaRes = XPathEvaluator.eval(eqUaAst, store, store.getDocumentNode(), vars);
        assertThat(eqUaRes.head()).isEqualTo(BooleanValue.TRUE);

        // Value comparison $uaNum eq $date throws XPTY0004
        XPathNode eqDateAst = XPathParser.parse("$uaNum eq $date");
        assertThatThrownBy(() -> XPathEvaluator.eval(eqDateAst, store, store.getDocumentNode(), vars))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).code().localName()).isEqualTo("XPTY0004"));

        // 2. General comparison casting failure raises FORG0001
        XPathNode genFailNumAst = XPathParser.parse("$uaBad = 42");
        assertThatThrownBy(() -> XPathEvaluator.eval(genFailNumAst, store, store.getDocumentNode(), vars))
                .isInstanceOf(XsltDynamicError.class)
                .satisfies(e -> assertThat(((XsltDynamicError) e).code().localName()).isEqualTo("FORG0001"));

        XPathNode genFailRangeAst = XPathParser.parse("$uaBad = (1 to 5)");
        assertThatThrownBy(() -> XPathEvaluator.eval(genFailRangeAst, store, store.getDocumentNode(), vars))
                .isInstanceOf(XsltDynamicError.class)
                .satisfies(e -> assertThat(((XsltDynamicError) e).code().localName()).isEqualTo("FORG0001"));

        XPathNode genFailDateAst = XPathParser.parse("$uaBad = $date");
        assertThatThrownBy(() -> XPathEvaluator.eval(genFailDateAst, store, store.getDocumentNode(), vars))
                .isInstanceOf(XsltDynamicError.class)
                .satisfies(e -> assertThat(((XsltDynamicError) e).code().localName()).isEqualTo("FORG0001"));

        // UntypedAtomic vs boolean in general comparisons
        XPathNode genBoolTrueAst = XPathParser.parse("$uaTrue = true()");
        assertThat(XPathEvaluator.eval(genBoolTrueAst, store, store.getDocumentNode(), vars).head()).isEqualTo(BooleanValue.TRUE);

        XPathNode genBoolOneAst = XPathParser.parse("$uaOne = true()");
        assertThat(XPathEvaluator.eval(genBoolOneAst, store, store.getDocumentNode(), vars).head()).isEqualTo(BooleanValue.TRUE);

        XPathNode genBoolZeroAst = XPathParser.parse("$uaZero = false()");
        assertThat(XPathEvaluator.eval(genBoolZeroAst, store, store.getDocumentNode(), vars).head()).isEqualTo(BooleanValue.TRUE);

        XPathNode genBoolFailAst = XPathParser.parse("$uaBad = true()");
        assertThatThrownBy(() -> XPathEvaluator.eval(genBoolFailAst, store, store.getDocumentNode(), vars))
                .isInstanceOf(XsltDynamicError.class)
                .satisfies(e -> assertThat(((XsltDynamicError) e).code().localName()).isEqualTo("FORG0001"));

        // UntypedAtomic vs boolean in value comparisons throws XPTY0004
        XPathNode eqBoolAst = XPathParser.parse("$uaTrue eq true()");
        assertThatThrownBy(() -> XPathEvaluator.eval(eqBoolAst, store, store.getDocumentNode(), vars))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).code().localName()).isEqualTo("XPTY0004"));

        // 3. Incompatible atomic types raise XPTY0004 instead of string fallback
        XPathNode dateVsStrAst = XPathParser.parse("$date = \"2023-01-01\"");
        assertThatThrownBy(() -> XPathEvaluator.eval(dateVsStrAst, store, store.getDocumentNode(), vars))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).code().localName()).isEqualTo("XPTY0004"));

        XPathNode dateVsDtAst = XPathParser.parse("$date = $dt");
        assertThatThrownBy(() -> XPathEvaluator.eval(dateVsDtAst, store, store.getDocumentNode(), vars))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).code().localName()).isEqualTo("XPTY0004"));

        XPathNode qnameVsStrAst = XPathParser.parse("$qname = \"foo\"");
        assertThatThrownBy(() -> XPathEvaluator.eval(qnameVsStrAst, store, store.getDocumentNode(), vars))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).code().localName()).isEqualTo("XPTY0004"));
    }

    @Test
    void testArithmeticCardinalityAndArrayBoundsAndPositionalPredicates() {
        // 1. Cardinality check in arithmetic and unary expressions raises XPTY0004
        XPathNode multiAddAst = XPathParser.parse("(1, 2) + 3");
        assertThatThrownBy(() -> XPathEvaluator.eval(multiAddAst, store, store.getDocumentNode(), Collections.emptyMap()))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).code().localName()).isEqualTo("XPTY0004"));

        XPathNode multiUnaryMinusAst = XPathParser.parse("- (1, 2)");
        assertThatThrownBy(() -> XPathEvaluator.eval(multiUnaryMinusAst, store, store.getDocumentNode(), Collections.emptyMap()))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).code().localName()).isEqualTo("XPTY0004"));

        XPathNode multiUnaryPlusAst = XPathParser.parse("+ (1, 2)");
        assertThatThrownBy(() -> XPathEvaluator.eval(multiUnaryPlusAst, store, store.getDocumentNode(), Collections.emptyMap()))
                .isInstanceOf(XsltTypeError.class)
                .satisfies(e -> assertThat(((XsltTypeError) e).code().localName()).isEqualTo("XPTY0004"));

        // 2. Out-of-bounds postfix array lookup raises FOAY0001
        XPathNode arrayOobHighAst = XPathParser.parse("[10, 20]?3");
        assertThatThrownBy(() -> XPathEvaluator.eval(arrayOobHighAst, store, store.getDocumentNode(), Collections.emptyMap()))
                .isInstanceOf(XsltDynamicError.class)
                .satisfies(e -> assertThat(((XsltDynamicError) e).code().localName()).isEqualTo("FOAY0001"));

        XPathNode arrayOobZeroAst = XPathParser.parse("[10, 20]?0");
        assertThatThrownBy(() -> XPathEvaluator.eval(arrayOobZeroAst, store, store.getDocumentNode(), Collections.emptyMap()))
                .isInstanceOf(XsltDynamicError.class)
                .satisfies(e -> assertThat(((XsltDynamicError) e).code().localName()).isEqualTo("FOAY0001"));

        XPathNode arrayValidAst = XPathParser.parse("[10, 20]?1");
        Sequence arrayValidRes = XPathEvaluator.eval(arrayValidAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(arrayValidRes.head().stringValue()).isEqualTo("10");

        // 3. Exact positional predicates without rounding
        XPathNode nonIntPosAst = XPathParser.parse("catalog/item[1.4]");
        Sequence nonIntPosRes = XPathEvaluator.eval(nonIntPosAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(nonIntPosRes.isEmpty()).isTrue();

        XPathNode exactDoublePosAst = XPathParser.parse("catalog/item[1.0]");
        Sequence exactDoublePosRes = XPathEvaluator.eval(exactDoublePosAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(exactDoublePosRes.size()).isEqualTo(1);
        assertThat(exactDoublePosRes.head().stringValue()).isEqualTo("First Item");

        // Multi-item sequence in predicate raises error (FORG0006)
        XPathNode multiPredAst = XPathParser.parse("catalog/item[(1, 2)]");
        assertThatThrownBy(() -> XPathEvaluator.eval(multiPredAst, store, store.getDocumentNode(), Collections.emptyMap()))
                .isInstanceOf(XsltDynamicError.class)
                .satisfies(e -> assertThat(((XsltDynamicError) e).code().localName()).isEqualTo("FORG0006"));

        // Sequential predicate evaluation in evalFilter
        XPathNode seqFilterAst = XPathParser.parse("(10, 20, 30)[position() > 1][1]");
        Sequence seqFilterRes = XPathEvaluator.eval(seqFilterAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(seqFilterRes.size()).isEqualTo(1);
        assertThat(seqFilterRes.head().stringValue()).isEqualTo("20");
    }

    @Test
    void testStepMatchingUsesUriAndLocalNameNeverDocumentPrefix() throws Exception {
        String xml = """
                <root xmlns:a="urn:alpha" xmlns:b="urn:beta">
                  <?item pi?>
                  <a:item>alpha</a:item>
                  <b:item>beta</b:item>
                  <item>plain</item>
                </root>
                """;
        FlatNodeStore nsStore = new XmlTreeLoader().load(new StringReader(xml));
        int rootId = nsStore.getFirstChild(0);

        // Bind prefix "b" in stylesheet context to urn:alpha (NOT urn:beta!).
        // Same document prefix "b" on <b:item> MUST NOT match; <a:item> MUST match!
        Map<String, String> namespaces = Map.of("b", "urn:alpha");
        DynamicContext ctx = new DynamicContext(
                null, nsStore, rootId, 1, 1, Map.of(), null, rootId, null, false, false, false,
                null, false, null, false, new Sequence[0], false, namespaces
        );

        XPathNode rawAst = XPathParser.parse("b:item");
        Sequence rawRes = XPathEvaluator.eval(rawAst, ctx);
        assertThat(rawRes.size()).isEqualTo(1);
        assertThat(rawRes.head().stringValue()).isEqualTo("alpha");

        XPathNode analyzedAst = XPathStaticAnalyzer.analyzeExpression(
                rawAst,
                new StaticContext(null, namespaces)
        );
        Sequence analyzedRes = XPathEvaluator.eval(analyzedAst, ctx);
        assertThat(analyzedRes.size()).isEqualTo(1);
        assertThat(analyzedRes.head().stringValue()).isEqualTo("alpha");

        // Unbound prefix with same name as document prefix "b" must NOT match anything
        DynamicContext emptyNsCtx = new DynamicContext(
                null, nsStore, rootId, 1, 1, Map.of(), null, rootId, null, false, false, false,
                null, false, null, false, new Sequence[0], false, Map.of()
        );
        assertThat(XPathEvaluator.eval(rawAst, emptyNsCtx).isEmpty()).isTrue();

        // Wildcard tests: *:item matches all 3 <item> elements (and not PI), b:* matches <a:item>
        Sequence starLocal = XPathEvaluator.eval(XPathParser.parse("*:item"), ctx);
        assertThat(starLocal.size()).isEqualTo(3);

        Sequence prefixStar = XPathEvaluator.eval(XPathParser.parse("b:*"), ctx);
        assertThat(prefixStar.size()).isEqualTo(1);
        assertThat(prefixStar.head().stringValue()).isEqualTo("alpha");

        // Missing name short-circuits without mutating NamePool
        assertThat(XPathEvaluator.eval(XPathParser.parse("neverPresentElement"), ctx).isEmpty()).isTrue();
        assertThat(nsStore.getNamePool().findLocalNameCode("neverPresentElement")).isEqualTo(-1);
    }

    @Test
    void testSetOperationsUseNodeSequenceFastPathAndPreserveTypeSafety() {
        Sequence unionRes = XPathEvaluator.eval(
                XPathParser.parse("catalog/item[3] | catalog/item[1]"),
                store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(unionRes).isInstanceOf(NodeSequence.class);
        assertThat(unionRes.size()).isEqualTo(2);
        assertThat(unionRes.itemAt(0).stringValue()).isEqualTo("First Item");
        assertThat(unionRes.itemAt(1).stringValue()).isEqualTo("Third");

        Sequence intersectRes = XPathEvaluator.eval(
                XPathParser.parse("catalog/item[@id != '3'] intersect catalog/item[@id != '1']"),
                store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(intersectRes).isInstanceOf(NodeSequence.class);
        assertThat(intersectRes.size()).isEqualTo(1);
        assertThat(intersectRes.head().stringValue()).isEqualTo("Second Item Long Name");

        Sequence exceptRes = XPathEvaluator.eval(
                XPathParser.parse("catalog/item except catalog/item[@id = '2']"),
                store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(exceptRes).isInstanceOf(NodeSequence.class);
        assertThat(exceptRes.size()).isEqualTo(2);
        assertThat(exceptRes.itemAt(0).stringValue()).isEqualTo("First Item");
        assertThat(exceptRes.itemAt(1).stringValue()).isEqualTo("Third");

        Sequence unionWithEmpty = XPathEvaluator.eval(
                XPathParser.parse("() | catalog/item[2]"),
                store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(unionWithEmpty.size()).isEqualTo(1);
        assertThat(unionWithEmpty.head().stringValue()).isEqualTo("Second Item Long Name");

        assertThatThrownBy(() -> XPathEvaluator.eval(
                XPathParser.parse("() | 1"),
                store, store.getDocumentNode(), Collections.emptyMap()))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XPTY0004");
    }
}
