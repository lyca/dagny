// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.error.XsltStaticError;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Qt3UnfoldedStylesheetPreprocessorTest {

    private static final Map<String, String> NS = Map.of(
            "unfolded", "http://www.w3.org/QT3/unfolded",
            "map", "http://www.w3.org/2005/xpath-functions/map",
            "fn", "http://www.w3.org/2005/xpath-functions",
            "xs", "http://www.w3.org/2001/XMLSchema"
    );

    @Test
    void testNormalizesUnfoldedFunctionRefsAndLookups() {
        XPathNode ref0 = XPathParser.parse(Qt3ConverterNormalizer.normalize(
                "Q{http://www.w3.org/2005/xpath-functions}node-name#unfolded:literal(0)"));
        assertThat(ref0).isInstanceOf(NamedFunctionRefExpr.class);
        assertThat(((NamedFunctionRefExpr) ref0).arity()).isEqualTo(0);

        XPathNode lookupLit = XPathParser.parse(Qt3ConverterNormalizer.normalize(
                "[unfolded:literal(1)]?unfolded:literal(1)"), null, NS);
        assertThat(lookupLit).isInstanceOf(LookupExpr.class);
        assertThat(((LookupExpr) lookupLit).keySpecifier()).isInstanceOf(FunctionCallExpr.class);

        XPathNode lookupVar = XPathParser.parse(Qt3ConverterNormalizer.normalize(
                "let $k := unfolded:literal(1) return [1]?$k"), null, NS);
        assertThat(lookupVar).isInstanceOf(LetExpr.class);
        assertThat(((LookupExpr) ((LetExpr) lookupVar).returnExpr()).keySpecifier()).isInstanceOf(VariableRefExpr.class);
    }

    @Test
    void testNormalizesArrowAndUnaryLookupConverterArtifacts() {
        assertThat(XPathParser.parse(Qt3ConverterNormalizer.normalize("unfolded:literal(4.54)ceiling"), null, NS))
                .isInstanceOf(ArrowExpr.class);
        assertThat(XPathParser.parse(Qt3ConverterNormalizer.normalize("unfolded:literal(\"a b\")tokenizeunfolded:literal(\"\\\\s+\")count"), null, NS))
                .isInstanceOf(ArrowExpr.class);
        assertThat(XPathParser.parse(Qt3ConverterNormalizer.normalize("map { unfolded:literal(\"a\") : 1 } keys"), null, NS))
                .isInstanceOf(ArrowExpr.class);
        assertThat(XPathParser.parse(Qt3ConverterNormalizer.normalize("let $s := unfolded:literal(\"a\") return $supper-casenormalize-unicode"), null, NS))
                .isInstanceOf(LetExpr.class);
        assertThatThrownBy(() -> XPathParser.parse(Qt3ConverterNormalizer.normalize("1 + remove((\"foo\", 2), 2)asdasdad"), null, NS))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XPST0003");

        XPathNode predLookup = XPathParser.parse(Qt3ConverterNormalizer.normalize(
                "([\"a\", \"b\", \"c\"])[(unfolded:literal(1) eq unfolded:literal(\"c\"))]"), null, NS);
        assertThat(((BinaryExpr) ((FilterExpr) predLookup).predicates().get(0)).left()).isInstanceOf(LookupExpr.class);

        XPathNode bangWildcard = XPathParser.parse(Qt3ConverterNormalizer.normalize("([1, 2], [3, 4]) ! (*)"), null, NS);
        assertThat(((SimpleMapExpr) bangWildcard).right()).isInstanceOf(LookupExpr.class);

        XPathNode axisArrow = XPathParser.parse(Qt3ConverterNormalizer.normalize("child::acount"), null, NS);
        assertThat(axisArrow).isInstanceOf(ArrowExpr.class);

        XPathNode lookupApplyChain = XPathParser.parse(Qt3ConverterNormalizer.normalize(
                "fn:random-number-generator(unfolded:literal(\"a\")) ?nextapply [  ] apply [ unfolded:literal(\"number\") ]"),
                null, NS);
        assertThat(lookupApplyChain).isInstanceOf(ArrowExpr.class);

        assertThat(Qt3ArrowNormalizer.normalize("xs:dateTime('2025-01-01T12:00:00+02:00')adjust-dateTime-to-timezone()"))
                .isEqualTo("xs:dateTime('2025-01-01T12:00:00+02:00') => adjust-dateTime-to-timezone(())");
    }

    @Test
    void testStylesheetPreprocessorRewritesVariableSelectOnlyWhenUnfoldedNsDeclared() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="main">
                        <xsl:variable xmlns:unfolded="http://www.w3.org/QT3/unfolded"
                                      name="result"
                                      select="unfolded:literal(4.54)ceiling&#xA;"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String out = Qt3UnfoldedStylesheetPreprocessor.preprocess(xslt);
        assertThat(out)
                .contains("select=\"unfolded:literal(4.54) => ceiling()&#xA;\"")
                .doesNotContain("4.54)ceiling");
        String untouched = "<xsl:stylesheet version=\"3.0\" xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\"/>";
        assertThat(Qt3UnfoldedStylesheetPreprocessor.preprocess(untouched)).isSameAs(untouched);
    }
}
