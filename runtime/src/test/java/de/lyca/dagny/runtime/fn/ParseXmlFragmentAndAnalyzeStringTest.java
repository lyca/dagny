package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.transform.ContextFunctionRuntimeHelper;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ParseXmlFragmentAndAnalyzeStringTest {

    private static final String XML_DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>";

    private static String serialize(NodeItem node) {
        return ContextFunctionRuntimeHelper.fnSerialize1(node).head().stringValue();
    }

    @Test
    void testParseXmlFragmentValidCases() {
        assertThat(ParseXmlFragmentFunction.parseXmlFragment(Sequence.empty())).isEqualTo(Sequence.empty());

        NodeItem empty = (NodeItem) ParseXmlFragmentFunction.parseXmlFragment(StringValue.EMPTY);
        assertThat(empty.nodeKind()).isEqualTo(NodeKind.DOCUMENT);
        assertThat(empty.stringValue()).isEmpty();

        NodeItem textOnly = (NodeItem) ParseXmlFragmentFunction.parseXmlFragment(StringValue.of("vanessa"));
        assertThat(textOnly.nodeKind()).isEqualTo(NodeKind.DOCUMENT);
        assertThat(textOnly.stringValue()).isEqualTo("vanessa");

        NodeItem spacesOnly = (NodeItem) ParseXmlFragmentFunction.parseXmlFragment(StringValue.of("  "));
        assertThat(spacesOnly.stringValue()).isEqualTo("  ");

        NodeItem multiElem = (NodeItem) ParseXmlFragmentFunction.parseXmlFragment(StringValue.of("<a/><b/><c/>"));
        assertThat(serialize(multiElem)).isEqualTo(XML_DECL + "<a></a><b></b><c></c>");

        NodeItem mixed = (NodeItem) ParseXmlFragmentFunction.parseXmlFragment(
                StringValue.of("<a> </a><!--c--><?pi data?><b> </b>"));
        assertThat(serialize(mixed)).isEqualTo(XML_DECL + "<a> </a><!--c--><?pi data?><b> </b>");

        NodeItem withDecl = (NodeItem) ParseXmlFragmentFunction.parseXmlFragment(
                StringValue.of("<?xml version='1.0' encoding='utf-8'?><a/>"));
        assertThat(serialize(withDecl)).isEqualTo(XML_DECL + "<a></a>");

        NodeItem declOnly = (NodeItem) ParseXmlFragmentFunction.parseXmlFragment(
                StringValue.of("<?xml encoding='utf-8'?>"));
        assertThat(declOnly.stringValue()).isEmpty();
    }

    @Test
    void testParseXmlFragmentErrors() {
        assertThatThrownBy(() -> ParseXmlFragmentFunction.parseXmlFragment(
                Sequence.of(StringValue.of("<a/>"), StringValue.of("<b/>"))))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XPTY0004");

        for (String invalid : new String[]{
                "<a>Test123",
                "<?xml version='1.0'?><a/>",
                "<?xml version='1.0' encoding='utf-8' standalone='yes'?><a/>",
                "<p:a/>",
                "<!DOCTYPE html><html/>",
                "<?xml?><a/>"
        }) {
            assertThatThrownBy(() -> ParseXmlFragmentFunction.parseXmlFragment(StringValue.of(invalid)))
                    .as("Expected FODC0006 for: " + invalid)
                    .isInstanceOf(XsltDynamicError.class)
                    .hasMessageContaining("FODC0006");
        }
    }

    @Test
    void testAnalyzeStringNestedAndOptionalGroups() {
        NodeItem res1 = (NodeItem) AnalyzeStringFunction.analyzeString(
                StringValue.of("banana"),
                StringValue.of("(b)(x?)"),
                null);
        assertThat(serialize(res1)).isEqualTo(
                XML_DECL + "<analyze-string-result xmlns=\"http://www.w3.org/2005/xpath-functions\">"
                        + "<match><group nr=\"1\">b</group><group nr=\"2\"></group></match>"
                        + "<non-match>anana</non-match>"
                        + "</analyze-string-result>");

        NodeItem res2 = (NodeItem) AnalyzeStringFunction.analyzeString(
                StringValue.of("banana"),
                StringValue.of("(b(x?))"),
                null);
        assertThat(serialize(res2)).isEqualTo(
                XML_DECL + "<analyze-string-result xmlns=\"http://www.w3.org/2005/xpath-functions\">"
                        + "<match><group nr=\"1\">b<group nr=\"2\"></group></group></match>"
                        + "<non-match>anana</non-match>"
                        + "</analyze-string-result>");

        NodeItem resLiteral = (NodeItem) AnalyzeStringFunction.analyzeString(
                StringValue.of("a.b+c"),
                StringValue.of(".b+"),
                StringValue.of("q"));
        assertThat(serialize(resLiteral)).isEqualTo(
                XML_DECL + "<analyze-string-result xmlns=\"http://www.w3.org/2005/xpath-functions\">"
                        + "<non-match>a</non-match><match>.b+</match><non-match>c</non-match>"
                        + "</analyze-string-result>");

        NodeItem emptyInput = (NodeItem) AnalyzeStringFunction.analyzeString(
                Sequence.empty(), StringValue.of("a+"), null);
        assertThat(serialize(emptyInput)).isEqualTo(
                XML_DECL + "<analyze-string-result xmlns=\"http://www.w3.org/2005/xpath-functions\"></analyze-string-result>");
    }

    @Test
    void testAnalyzeStringErrorsAndRegistry() {
        assertThatThrownBy(() -> AnalyzeStringFunction.analyzeString(
                StringValue.of("abc"), StringValue.of("a"), StringValue.of("z")))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORX0001");

        assertThatThrownBy(() -> AnalyzeStringFunction.analyzeString(
                StringValue.of("abc"), StringValue.of("[a"), null))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORX0002");

        assertThatThrownBy(() -> AnalyzeStringFunction.analyzeString(
                StringValue.of("abc"), StringValue.of("a*"), null))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORX0003");

        assertThatThrownBy(() -> AnalyzeStringFunction.analyzeString(
                StringValue.of("abc"), StringValue.of("a"), Sequence.empty()))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XPTY0004");

        FunctionRegistry reg = FunctionRegistry.standard();
        assertThat(reg.lookup(FunctionRegistry.FN_URI, "parse-xml-fragment", 1)).isNotNull();
        assertThat(reg.lookup(FunctionRegistry.FN_URI, "analyze-string", 2)).isNotNull();
        assertThat(reg.lookup(FunctionRegistry.FN_URI, "analyze-string", 3)).isNotNull();
    }
}
