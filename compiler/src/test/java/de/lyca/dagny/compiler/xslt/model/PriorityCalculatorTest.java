// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.LoaderUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PriorityCalculatorTest {

    private static final Map<String, String> NS = Map.of(
            "ns", "http://example.com/ns",
            "my", "http://example.com/my",
            "xs", "http://www.w3.org/2001/XMLSchema"
    );

    private static double priorityOf(String pattern) {
        XPathNode ast = XPathParser.parse(pattern, null, NS);
        return PriorityCalculator.calculateDefaultPriority(ast);
    }

    @Test
    void testBareContextItemPatternHasPriorityMinusOne() {
        assertThat(priorityOf(".")).isEqualTo(-1.0);
        assertThat(priorityOf("(.)")).isEqualTo(-1.0);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/",
            "*",
            "@*",
            "child::*",
            "attribute::*",
            "node()",
            "text()",
            "comment()",
            "processing-instruction()",
            "namespace-node()",
            "document-node()",
            "element()",
            "element(*)",
            "attribute()",
            "attribute(*)",
            "document-node(element())",
            "document-node(element(*))"
    })
    void testWildcardAndGenericKindTestPatternsHavePriorityMinusHalf(String pattern) {
        assertThat(priorityOf(pattern)).isEqualTo(-0.5);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ns:*",
            "*:local",
            "@ns:*",
            "@*:local",
            "Q{http://example.com}*",
            "element(*, xs:untyped)",
            "attribute(*, xs:integer)",
            "document-node(element(*, xs:untyped))"
    })
    void testNamespaceOrLocalWildcardAndWildcardWithTypePatternsHavePriorityMinusQuarter(String pattern) {
        assertThat(priorityOf(pattern)).isEqualTo(-0.25);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "book",
            "(book)",
            "ns:book",
            "@id",
            "@ns:id",
            "Q{http://example.com}book",
            "element(book)",
            "element(ns:book)",
            "attribute(id)",
            "attribute(ns:id)",
            "processing-instruction(xml-stylesheet)",
            "processing-instruction('xml-stylesheet')",
            "document-node(element(book))"
    })
    void testNamedNodeTestAndNamedKindTestPatternsHavePriorityZero(String pattern) {
        assertThat(priorityOf(pattern)).isEqualTo(0.0);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "schema-element(book)",
            "schema-attribute(id)",
            "document-node(schema-element(book))",
            "element(book, my:bookType)",
            "element(ns:book, xs:untyped)",
            "attribute(id, xs:ID)",
            "attribute(ns:id, xs:integer)",
            "document-node(element(book, my:bookType))"
    })
    void testNamedKindTestWithTypePatternsHavePriorityPlusQuarter(String pattern) {
        assertThat(priorityOf(pattern)).isEqualTo(0.25);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/book",
            "/*",
            "a/b",
            "//item",
            "book[@id]",
            "*[1]",
            "(a)[1]",
            "(a | b)[1]",
            "$var",
            "$var/item",
            "key('k', 'v')",
            "key('k', 'v')/child",
            "id('x')",
            "doc('a.xml')/root"
    })
    void testPredicatePathAndFilterPatternsHavePriorityPlusHalf(String pattern) {
        assertThat(priorityOf(pattern)).isEqualTo(0.5);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            ".[@id]",
            ".[ . instance of xs:integer]",
            ".[. instance of xs:integer][. gt 0]",
            ".[1][2]"
    })
    void testContextItemWithPredicatesHasPriorityPlusOne(String pattern) {
        assertThat(priorityOf(pattern)).isEqualTo(1.0);
    }

    @ParameterizedTest
    @CsvSource({
            "a intersect b, 0.0",
            "* intersect a, -0.5",
            "ns:* except ns:special, -0.25",
            "a/b except a/c, 0.5"
    })
    void testIntersectAndExceptTakePriorityFromLeftOperand(String pattern, double expectedPriority) {
        assertThat(priorityOf(pattern)).isEqualTo(expectedPriority);
    }

    @Test
    void testSplitUnionPatternsWithPipeAndUnionKeyword() {
        List<String> branches = LoaderUtils.splitUnionPatterns("book | ns:* union @id union *");
        assertThat(branches).containsExactly("book", "ns:*", "@id", "*");
    }

    @Test
    void testSplitUnionPatternsDoesNotSplitElementNamedUnion() {
        assertThat(LoaderUtils.splitUnionPatterns("union")).containsExactly("union");
        assertThat(LoaderUtils.splitUnionPatterns("a/union")).containsExactly("a/union");
        assertThat(LoaderUtils.splitUnionPatterns("union/b")).containsExactly("union/b");
        assertThat(LoaderUtils.splitUnionPatterns("@union")).containsExactly("@union");
        assertThat(LoaderUtils.splitUnionPatterns("ns:union")).containsExactly("ns:union");
        assertThat(LoaderUtils.splitUnionPatterns("union:local")).containsExactly("union:local");
        assertThat(LoaderUtils.splitUnionPatterns("a[b union c]")).containsExactly("a[b union c]");
    }

    @Test
    void testUnwrapTopLevelUnionHandlesParenthesizedUnions() {
        XPathNode ast = XPathParser.parse("(book | * union @id)", null, NS);
        List<XPathNode> branches = LoaderUtils.unwrapTopLevelUnion(ast);
        assertThat(branches).hasSize(3);
        assertThat(PriorityCalculator.calculateDefaultPriority(branches.get(0))).isEqualTo(0.0);
        assertThat(PriorityCalculator.calculateDefaultPriority(branches.get(1))).isEqualTo(-0.5);
        assertThat(PriorityCalculator.calculateDefaultPriority(branches.get(2))).isEqualTo(0.0);
    }
}
