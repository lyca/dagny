package de.lyca.dagny.harness.w3c;

import org.junit.jupiter.api.Test;

import java.util.List;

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
        assertThat(assertion.matchesError("XTSE0010", new RuntimeException("XTSE0550 occurred"))).isTrue();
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
}
