// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.StaticError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XPathStreamabilityAnalyzerTest {

    private static StreamabilityType analyzeStriding(String xpath) {
        return StreamabilityChecker.analyze(XPathParser.parse(xpath), StreamabilityType.STRIDING_MOTIONLESS, true, true, false);
    }

    private static StreamabilityType analyzeIn(String xpath, StreamabilityType ctx, boolean streamCtx, boolean streamMode, boolean postDescent) {
        return StreamabilityChecker.analyze(XPathParser.parse(xpath), ctx, streamCtx, streamMode, postDescent);
    }

    private static void assertXTSE3430(String xpath) {
        assertThatThrownBy(() -> analyzeStriding(xpath))
                .isInstanceOf(StaticError.class)
                .satisfies(e -> assertThat(((StaticError) e).getErrorCode()).isEqualTo("XTSE3430"));
    }

    @Test
    void testForwardAndMotionlessAxes() {
        assertThat(analyzeStriding("child::item")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("descendant::item")).isEqualTo(StreamabilityType.CRAWLING);
        assertThat(analyzeStriding("descendant-or-self::item")).isEqualTo(StreamabilityType.CRAWLING);
        assertThat(analyzeStriding("attribute::id")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("namespace::*")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("self::book")).isEqualTo(StreamabilityType.STRIDING_MOTIONLESS);
        assertThat(analyzeStriding("parent::*")).isEqualTo(StreamabilityType.CLIMBING_MOTIONLESS);
        assertThat(analyzeStriding("ancestor::section")).isEqualTo(StreamabilityType.CLIMBING_MOTIONLESS);
        assertThat(analyzeStriding("ancestor-or-self::section")).isEqualTo(StreamabilityType.CLIMBING_MOTIONLESS);
        assertThat(analyzeStriding(".")).isEqualTo(StreamabilityType.STRIDING_MOTIONLESS);
        assertThat(analyzeStriding("42")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("()")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"following-sibling::item", "preceding-sibling::item", "following::item", "preceding::item"})
    void testMultiPassAxesRejectInStreamableAndRoamOutside(String xpath) {
        assertXTSE3430(xpath);
        StreamabilityType nonStream = analyzeIn(xpath, StreamabilityType.STRIDING_MOTIONLESS, false, false, false);
        assertThat(nonStream).isEqualTo(StreamabilityType.ROAMING);
    }

    @Test
    void testPostureTransitionsForClimbingCrawlingGroundedAndRoaming() {
        assertThat(analyzeStriding("parent::*/child::item")).isEqualTo(StreamabilityType.ROAMING);
        assertThat(analyzeStriding("ancestor::*/descendant::item")).isEqualTo(StreamabilityType.ROAMING);
        assertThat(analyzeStriding("parent::*/@id")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding(".//section/item")).isEqualTo(StreamabilityType.CRAWLING);
        assertThat(analyzeStriding("/catalog/item")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeIn("child::item", StreamabilityType.GROUNDED_MOTIONLESS, true, true, false))
                .isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeIn("/catalog/item", StreamabilityType.GROUNDED_MOTIONLESS, true, true, false))
                .isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeIn("child::item", StreamabilityType.ROAMING, false, false, false))
                .isEqualTo(StreamabilityType.ROAMING);
    }

    @Test
    void testPredicatesAndFilterExpressions() {
        assertThat(analyzeStriding("item[@id = '1']")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("item[1]")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("text()[. = 'ok']")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("@id[. = '1']")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("(item)[@id = '1']")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);

        assertXTSE3430("item[title = 'x']");
        assertXTSE3430("item[last()]");
        assertXTSE3430("(item)[title = 'x']");
    }

    @Test
    void testForLetQuantifiersAndIfExpressions() {
        assertThat(analyzeStriding("for $x in item return $x/@id")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("for $x in @* return $x")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertXTSE3430("for $x in .//item return $x/@id");
        assertXTSE3430("for $x in item return $x/title");

        assertThat(analyzeStriding("let $x := @id return $x")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("let $x := string(title) return $x")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("let $x := item return $x")).isEqualTo(StreamabilityType.ROAMING);
        assertXTSE3430("let $x := string(a) return ($x, string(b))");

        assertThat(analyzeStriding("some $a in @* satisfies $a = '1'")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("every $i in item satisfies $i = 'x'")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);

        assertThat(analyzeStriding("if (@flag) then @a else @b")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("if (@flag) then title else author")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("if (@flag) then @a else title")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("if (last() = 1) then @a else @b").sweep()).isInstanceOf(StreamingSweep.FreeRanging.class);
    }

    @Test
    void testUnionIntersectExceptSimpleMapAndMultipleConsuming() {
        assertThat(analyzeStriding("a | b")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("a union .//b"))
                .isEqualTo(new StreamabilityType(StreamingPosture.CRAWLING, StreamingSweep.CONSUMING));
        assertThat(analyzeStriding("a intersect b")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("a except b")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("parent::* | ancestor::section")).isEqualTo(StreamabilityType.CLIMBING_MOTIONLESS);
        assertThat(analyzeStriding("(. | parent::*)/child::item")).isEqualTo(StreamabilityType.ROAMING);
        assertThat(analyzeStriding("(., parent::*)/child::item")).isEqualTo(StreamabilityType.ROAMING);

        assertThat(analyzeStriding("item ! @id")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("@id ! string(.)")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("item ! title")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);

        assertThat(analyzeStriding("(@a, @b)")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("(@a, item)")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("(@a, .//item)")).isEqualTo(StreamabilityType.CRAWLING_MOTIONLESS);

        assertXTSE3430("(a, b)");
        assertXTSE3430("a + b");
        assertXTSE3430("string(a) = string(b)");
        assertXTSE3430("concat(a, b)");
        assertThat(analyzeStriding("@a + @b")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("@a + b")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("last() + 1").sweep()).isInstanceOf(StreamingSweep.FreeRanging.class);
    }

    @Test
    void testUnaryCastInstanceOfTreatMapsArraysAndLookup() {
        assertThat(analyzeStriding("-@n")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("-price")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("@n cast as xs:integer")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("price cast as xs:decimal")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("@n castable as xs:integer")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding(". instance of element()")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding(". treat as element()")).isEqualTo(StreamabilityType.STRIDING_MOTIONLESS);

        assertXTSE3430(". instance of document-node(element(root))");
        assertXTSE3430(". treat as document-node(element(root))");
        assertThat(analyzeIn(". instance of document-node(element(root))", StreamabilityType.STRIDING_MOTIONLESS, false, false, false))
                .isEqualTo(StreamabilityType.ROAMING);
        assertThat(analyzeIn(". treat as document-node(element(root))", StreamabilityType.STRIDING_MOTIONLESS, false, false, false))
                .isEqualTo(StreamabilityType.ROAMING);

        assertThat(analyzeStriding("map { 'k': @id }")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("map { 'k': string(title) }")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertXTSE3430("map { 'k': item }");
        assertXTSE3430("map { .//k: 'v' }");
        assertXTSE3430("map { string(a): string(b) }");

        assertThat(analyzeStriding("[ @id, 'x' ]")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("[ string(title) ]")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertXTSE3430("[ item ]");
        assertXTSE3430("[ string(a), string(b) ]");

        assertThat(analyzeStriding("map { 'a': 1 }?a")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("map { 'a': string(title) }?a")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertXTSE3430("map { 'a': string(title) }?(string(author))");
    }

    @Test
    void testBuiltInStreamingFunctions() {
        assertThat(analyzeStriding("copy-of()")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("copy-of(.)")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("copy-of(@id)")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeIn("copy-of()", StreamabilityType.GROUNDED_MOTIONLESS, true, true, false))
                .isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("snapshot(.)")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("snapshot(@id)")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);

        assertThat(analyzeStriding("outermost(.//item)")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("head(.//item)")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("head(@id)")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("tail(.//item)")).isEqualTo(new StreamabilityType(StreamingPosture.CRAWLING, StreamingSweep.CONSUMING));
        assertThat(analyzeStriding("tail(@id)")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);

        assertXTSE3430("innermost(item)");
        assertXTSE3430("reverse(item)");
        assertXTSE3430("path(.)");
        assertXTSE3430("filter(item, function($x) { true() })");
        assertThat(analyzeIn("innermost(item)", StreamabilityType.STRIDING_MOTIONLESS, false, false, false)).isEqualTo(StreamabilityType.ROAMING);
        assertThat(analyzeIn("path(.)", StreamabilityType.STRIDING_MOTIONLESS, false, false, false)).isEqualTo(StreamabilityType.ROAMING);
        assertThat(analyzeIn("filter(item, function($x) { true() })", StreamabilityType.STRIDING_MOTIONLESS, false, false, false)).isEqualTo(StreamabilityType.ROAMING);
        assertThat(analyzeStriding("innermost(@id)")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("path(@id)")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("filter(@id, function($x) { true() })")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);

        assertThat(analyzeStriding("one-or-more(item)")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("exactly-one(@id)")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("zero-or-one(item)")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("unordered(item)")).isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        assertThat(analyzeStriding("count(item)")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("exists(item)")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("string()")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("string(.)")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("data(.)")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeStriding("data(@id)")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("string(last())").sweep()).isInstanceOf(StreamingSweep.FreeRanging.class);
        assertThat(analyzeStriding("available-system-properties()")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("last()").sweep()).isInstanceOf(StreamingSweep.FreeRanging.class);
        assertThat(analyzeIn("last()", StreamabilityType.GROUNDED_MOTIONLESS, true, true, false)).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
    }

    @Test
    void testAccumulatorFunctionsCurrentGroupAndStreamedVarInSimpleMap() {
        assertThat(analyzeStriding("accumulator-before('a')")).isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThat(analyzeStriding("accumulator-after('a')")).isEqualTo(StreamabilityType.GROUNDED_CONSUMING);
        assertThat(analyzeIn("accumulator-after('a')", StreamabilityType.STRIDING_MOTIONLESS, true, true, true))
                .isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
        assertThatThrownBy(() -> analyzeIn("accumulator-after('a')", StreamabilityType.CLIMBING_MOTIONLESS, true, true, false))
                .isInstanceOf(StaticError.class)
                .satisfies(e -> assertThat(((StaticError) e).getErrorCode()).isEqualTo("XTSE3430"));
        assertThat(analyzeIn("accumulator-after('a')", StreamabilityType.GROUNDED_MOTIONLESS, true, true, false))
                .isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);

        assertXTSE3430("current-group()");
        assertThat(analyzeIn("current-group()", StreamabilityType.STRIDING_MOTIONLESS, false, false, false))
                .isEqualTo(StreamabilityType.ROAMING);

        XPathStreamabilityAnalyzer analyzer = new XPathStreamabilityAnalyzer();
        analyzer.insideForEachGroup = true;
        analyzer.forEachGroupPopulation = StreamabilityType.STRIDING_CONSUMING;
        assertThat(analyzer.analyzeExpr(XPathParser.parse("current-group()"), StreamabilityType.STRIDING_MOTIONLESS, true, true, false))
                .isEqualTo(StreamabilityType.STRIDING_CONSUMING);
        analyzer.forEachGroupPopulation = StreamabilityType.GROUNDED_MOTIONLESS;
        assertThat(analyzer.analyzeExpr(XPathParser.parse("current-group()"), StreamabilityType.STRIDING_MOTIONLESS, true, true, false))
                .isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);

        analyzer.streamedVarName = "p";
        analyzer.streamedVarType = StreamabilityType.STRIDING_MOTIONLESS;
        assertThat(analyzer.analyzeExpr(XPathParser.parse("(1, 2) ! $p/title"), StreamabilityType.STRIDING_MOTIONLESS, true, true, false))
                .isEqualTo(StreamabilityType.ROAMING);
        assertThat(analyzer.analyzeExpr(XPathParser.parse("$other"), StreamabilityType.STRIDING_MOTIONLESS, true, true, false))
                .isEqualTo(StreamabilityType.GROUNDED_MOTIONLESS);
    }

    @Test
    void testPatternStreamabilityAndLeafMatch() {
        assertThat(XPathStreamabilityAnalyzer.isLeafMatch(null)).isFalse();
        assertThat(XPathStreamabilityAnalyzer.isLeafMatch(XPathParser.parse("text()"))).isTrue();
        assertThat(XPathStreamabilityAnalyzer.isLeafMatch(XPathParser.parse("comment()"))).isTrue();
        assertThat(XPathStreamabilityAnalyzer.isLeafMatch(XPathParser.parse("processing-instruction()"))).isTrue();
        assertThat(XPathStreamabilityAnalyzer.isLeafMatch(XPathParser.parse("@id"))).isTrue();
        assertThat(XPathStreamabilityAnalyzer.isLeafMatch(XPathParser.parse("book/text()"))).isTrue();
        assertThat(XPathStreamabilityAnalyzer.isLeafMatch(XPathParser.parse("text() | comment()"))).isTrue();
        assertThat(XPathStreamabilityAnalyzer.isLeafMatch(XPathParser.parse("book/item"))).isFalse();

        XPathStreamabilityAnalyzer.checkPatternStreamability(null);
        XPathStreamabilityAnalyzer.checkPatternStreamability(XPathParser.parse("."));
        XPathStreamabilityAnalyzer.checkPatternStreamability(XPathParser.parse("book/item[@id = '1']"));
        XPathStreamabilityAnalyzer.checkPatternStreamability(XPathParser.parse("item[local-name(.) = 'item']"));
        XPathStreamabilityAnalyzer.checkPatternStreamability(XPathParser.parse("text()[. = 'hello']"));
        XPathStreamabilityAnalyzer.checkPatternStreamability(XPathParser.parse("@id[. = '1']"));
        XPathStreamabilityAnalyzer.checkPatternStreamability(XPathParser.parse("a[@x = '1'] | b[@y = '2']"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "p[1]",
            ".[1]",
            "p[position() = 1]",
            "p[last() = 1]",
            "p[child = 'x']",
            "p[.//child]",
            "p[following-sibling::p]",
            "following-sibling::p",
            "p[. = 'x']",
            "p[string(.) = 'x']",
            "p[current() = 'x']",
            "p[. ! string(.)]",
            "p[-count(child)]"
    })
    void testNonMotionlessPatternsThrowXTSE3430(String pattern) {
        XPathNode ast = XPathParser.parse(pattern);
        assertThatThrownBy(() -> XPathStreamabilityAnalyzer.checkPatternStreamability(ast))
                .isInstanceOf(StaticError.class)
                .satisfies(e -> assertThat(((StaticError) e).getErrorCode()).isEqualTo("XTSE3430"));
    }

    @Test
    void testStreamabilityAstWalkersHelpers() throws Exception {
        assertThat(StreamabilityAstWalkers.extractLocal("{urn:test}foo")).isEqualTo("foo");
        assertThat(StreamabilityAstWalkers.extractLocal("p:bar")).isEqualTo("bar");
        assertThat(StreamabilityAstWalkers.extractLocal("baz")).isEqualTo("baz");

        assertThat(StreamabilityAstWalkers.containsCurrentGroupInAst(null)).isFalse();
        assertThat(StreamabilityAstWalkers.containsCurrentGroupInAst(XPathParser.parse("current-group()"))).isTrue();
        assertThat(StreamabilityAstWalkers.containsCurrentGroupInAst(XPathParser.parse("current-group()/item"))).isTrue();
        assertThat(StreamabilityAstWalkers.containsCurrentGroupInAst(XPathParser.parse("item[current-group()]"))).isTrue();
        assertThat(StreamabilityAstWalkers.containsCurrentGroupInAst(XPathParser.parse("current-group() ! @id"))).isTrue();
        assertThat(StreamabilityAstWalkers.containsCurrentGroupInAst(XPathParser.parse("(current-group())[1]"))).isTrue();
        assertThat(StreamabilityAstWalkers.containsCurrentGroupInAst(XPathParser.parse("count(current-group())"))).isTrue();
        assertThat(StreamabilityAstWalkers.containsCurrentGroupInAst(XPathParser.parse("1 + count(current-group())"))).isTrue();
        assertThat(StreamabilityAstWalkers.containsCurrentGroupInAst(XPathParser.parse("item/@id"))).isFalse();

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                  xmlns:f="urn:test:fn">
                  <xsl:variable name="v">
                    <xsl:choose>
                      <xsl:when test="true()">
                        <xsl:if test="true()">
                          <xsl:for-each select="1">
                            <xsl:try>
                              <xsl:source-document href="a.xml" streamable="no"><out/></xsl:source-document>
                              <xsl:catch><err/></xsl:catch>
                            </xsl:try>
                          </xsl:for-each>
                        </xsl:if>
                      </xsl:when>
                      <xsl:otherwise><empty/></xsl:otherwise>
                    </xsl:choose>
                  </xsl:variable>
                  <xsl:template name="main">
                    <xsl:for-each-group select="item" group-by="@k">
                      <xsl:copy-of select="current-group()"/>
                    </xsl:for-each-group>
                    <xsl:iterate select="1">
                      <xsl:param name="acc" select="0"/>
                      <xsl:if test="false()"><xsl:break><b/></xsl:break></xsl:if>
                      <xsl:on-completion><done/></xsl:on-completion>
                    </xsl:iterate>
                    <xsl:fork><xsl:sequence select="1"/></xsl:fork>
                    <xsl:map><xsl:map-entry key="'k'"><v/></xsl:map-entry></xsl:map>
                    <xsl:where-populated><xsl:on-non-empty><ne/></xsl:on-non-empty><xsl:on-empty><e/></xsl:on-empty></xsl:where-populated>
                    <xsl:analyze-string select="'a'" regex="a">
                      <xsl:matching-substring><m/></xsl:matching-substring>
                      <xsl:non-matching-substring><nm/></xsl:non-matching-substring>
                    </xsl:analyze-string>
                    <xsl:assert test="true()"><msg/></xsl:assert>
                    <xsl:message><m/></xsl:message>
                    <xsl:document><xsl:element name="e"><xsl:attribute name="a">1</xsl:attribute></xsl:element></xsl:document>
                    <xsl:comment>c</xsl:comment>
                    <xsl:processing-instruction name="p">d</xsl:processing-instruction>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet sheet = new XsltLoader().load(new StringReader(xslt));
        assertThat(StreamabilityAstWalkers.containsSourceDocument(sheet)).isTrue();
        assertThat(StreamabilityAstWalkers.containsCurrentGroupCall(sheet.templates().getFirst().body())).isTrue();

        List<Integer> childListSizes = new ArrayList<>();
        for (XsltInstruction inst : sheet.templates().getFirst().body()) {
            StreamabilityAstWalkers.forEachChildList(inst, list -> childListSizes.add(list == null ? 0 : list.size()));
            XsltInstruction unchanged = StreamabilityAstWalkers.rewriteChildren(inst, l -> l, sheet.sourceLocations());
            assertThat(unchanged).isSameAs(inst);
        }
        assertThat(childListSizes).isNotEmpty();
    }
}
