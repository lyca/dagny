// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.runtime.error.XsltStaticError;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ResultAssertionTest {

    @Test
    void testXmlAssertion() {
        XmlAssertion assertion = new XmlAssertion("<out><child>1</child></out>");
        assertThat(assertion.matchesSuccess("<out>\n  <child>1</child>\n</out>")).isTrue();
        assertThat(assertion.matchesSuccess("<out><child>2</child></out>")).isFalse();
        assertThat(assertion.matchesError("XTSE0010", new RuntimeException("err"))).isFalse();
    }

    @Test
    void testErrorAssertion() {
        ErrorAssertion assertion = new ErrorAssertion("XTSE0550");
        assertThat(assertion.matchesSuccess("<out/>")).isFalse();
        assertThat(assertion.matchesError("XTSE0550", null)).isTrue();
        assertThat(assertion.matchesError("Q{http://www.w3.org/2005/xqt-errors}XTSE0550", null)).isTrue();
        assertThat(assertion.matchesError("XTSE0010", new RuntimeException("XTSE0550 occurred"))).isFalse();
        assertThat(assertion.matchesError(null, new XsltStaticError("XTSE0010", "XTSE0550 occurred"))).isFalse();
        assertThat(assertion.matchesError(null, new RuntimeException("XTSE0550 occurred"))).isTrue();
        assertThat(assertion.matchesError("XTSE0010", new RuntimeException("Unrelated"))).isFalse();

        ErrorAssertion wildcard = new ErrorAssertion("*");
        assertThat(wildcard.matchesError("ANY_ERROR", new RuntimeException("any"))).isTrue();
    }

    @Test
    void testAnyOfAssertion() {
        ResultAssertion anyOf = new AnyOfAssertion(List.of(
                new ErrorAssertion("XTSE0010"),
                new XmlAssertion("<fallback/>")
        ));

        assertThat(anyOf.matchesSuccess("<fallback/>")).isTrue();
        assertThat(anyOf.matchesError("XTSE0010", null)).isTrue();
        assertThat(anyOf.matchesError("XTDE0001", null)).isFalse();
    }

    @Test
    void testXPathAssertUsesInScopeNamespacesFromCatalog() throws Exception {
        String actual = "<map xmlns=\"http://www.w3.org/2005/xpath-functions\"><string key=\"id\">Open</string></map>";

        XPathAssertAssertion withoutNs = new XPathAssertAssertion("/j:map/j:string[@key='id'][.='Open']");
        assertThat(withoutNs.matchesSuccess(actual)).isFalse();

        XPathAssertAssertion withNs = new XPathAssertAssertion(
                "/j:map/j:string[@key='id'][.='Open']",
                Map.of("j", "http://www.w3.org/2005/xpath-functions")
        );
        assertThat(withNs.matchesSuccess(actual)).isTrue();

        String catalogXml = """
                <test-set xmlns="http://www.w3.org/2012/10/xslt-test-catalog"
                          xmlns:j="http://www.w3.org/2005/xpath-functions"
                          name="ns-assert-test">
                    <test-case name="ns-assert-001">
                        <test><stylesheet><![CDATA[<xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"/>]]></stylesheet></test>
                        <result>
                            <assert>/j:map/j:string[@key='id'][.='Open']</assert>
                        </result>
                    </test-case>
                </test-set>
                """;
        List<W3cTestCase> cases = new W3cCatalogLoader().load(new StringReader(catalogXml));
        assertThat(cases).hasSize(1);
        assertThat(cases.get(0).assertion().matchesSuccess(actual)).isTrue();
    }
}
