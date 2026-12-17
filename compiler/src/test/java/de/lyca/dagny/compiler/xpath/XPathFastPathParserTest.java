// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath;

import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.error.StaticError;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XPathFastPathParserTest {

    private static final Map<String, String> SAMPLE_NS = Map.of(
            "xsl", "http://www.w3.org/1999/XSL/Transform",
            "p", "urn:example:p",
            "data", "http://example.com/data"
    );

    @Test
    void testSupportedExpressionsMatchAntlrExactly() {
        List<String> expressions = List.of(
                ".",
                "  .  ",
                "\n  .\t",
                "title",
                "item_0",
                "a-b",
                "a.b",
                "a..b",
                "_local_42",
                "  \r\n  title  ",
                "@id",
                "@data-id",
                "  @id ",
                "$local_0",
                "$x",
                "$p:var",
                "  $p:var  ",
                "'active'",
                "\"hello world\"",
                "''",
                "\"\"",
                "'hello\nworld'",
                "0",
                "100",
                "9999999999999999999999999",
                "a/b",
                "a/b/@c",
                "a/b/c",
                "a / b / @c",
                "  a /\n  b /\r\n  @c  ",
                "@a/b",
                "price > 100",
                "@attr = 'val'",
                "$local_0 != 0",
                "a/b <= c/d",
                "a/b >= 42",
                "a < b",
                "10=20",
                ". = 'foo'",
                "$p:var = \"ok\"",
                "'hello\nworld' = 'x'"
        );

        List<String> defaultNamespaces = List.of("", "urn:example:default");
        List<Map<String, String>> namespaceMaps = List.of(Map.of(), SAMPLE_NS);

        for (String expr : expressions) {
            // Test with null defaultNs and null namespaces
            if (!expr.contains("$p:")) {
                assertFastPathParity(expr, null, null);
            }
            for (String defNs : defaultNamespaces) {
                for (Map<String, String> ns : namespaceMaps) {
                    if (expr.contains("$p:") && !ns.containsKey("p")) {
                        continue;
                    }
                    assertFastPathParity(expr, defNs.isEmpty() ? null : defNs, ns);
                }
            }
            // Also verify empty string defaultElementNamespace matches null URI semantics
            if (!expr.contains("$p:")) {
                assertFastPathParity(expr, "", SAMPLE_NS);
            }
        }
    }

    @Test
    void testBorderlineAndUnsupportedExpressionsDelegateToAntlr() {
        List<String> mustDelegate = List.of(
                // Keywords
                "if", "node", "text", "div", "mod", "and", "or", "to",
                "eq", "ne", "lt", "le", "gt", "ge", "is", "in",
                "for", "let", "some", "every", "return", "then", "else", "satisfies",
                "cast", "treat", "instance", "union", "intersect", "except",
                "array", "map", "child", "attribute", "element", "comment", "function", "item",
                // Prefixed element/attribute names & braced QNames
                "a:b", "@xml:id", "a/b:c", "a/@xml:id", "Q{urn:x}foo", "$Q{urn:x}v",
                // Undeclared variable prefixes
                "$unknown:x", "$xml:foo",
                // Escaped string literals & malformed quotes
                "'a''b'", "\"a\"\"b\"", "'a''b' = 'x'", "'a' = 'b''c'", "'unclosed", "'''",
                // Decimals, doubles, unary signs, invalid numeric delimiters
                "1.5", ".5", "10.", "1e5", "10div 3", "10foo", "1..2", "-1", "+1",
                // Comments
                "(:c:)a", "a(:c:)", "'(:not-comment:)'",
                // Complex paths, predicates, wildcards, axes, leading/trailing slash
                "a//b", "/a", "/a/b", "a/", "a[1]", "a/b[1]", "..", "./a", "a/.",
                "*", "@*", "*:a", "a:*", "child::a",
                // Functions, other operators, arrows, lookups, constructors
                "node()", "fn:concat('a','b')", "a + b", "a - b", "a | b", "a ! b",
                "a => upper-case()", "a << b", "a >> b", "a eq b",
                "a = b and c = d", "a = b = c", "?foo", "[1, 2]", "map { 'a': 1 }",
                // Whitespace/empty/non-XPath whitespace
                "", "   ", "\u000Ba", "a\u000B",
                // Non-ASCII NCName
                "über"
        );

        assertThat(XPathFastPathParser.tryParse(null, null, SAMPLE_NS)).isNull();
        for (String expr : mustDelegate) {
            assertThat(XPathFastPathParser.tryParse(expr, null, SAMPLE_NS))
                    .as("Expression '%s' must delegate to ANTLR4", expr)
                    .isNull();
        }
    }

    @Test
    void testErrorParityForInvalidExpressions() {
        List<String> syntaxErrors = List.of(
                "", "   ", "a/", "a//", "$", "$a:", "$a:b:c", "'unclosed",
                "10div 3", "10foo", "a = = b", "a = ", " = a", "\u000Ba", "a\u000B",
                "price > 100foo", "price > 100 > 50"
        );
        for (String invalid : syntaxErrors) {
            assertThat(XPathFastPathParser.tryParse(invalid, null, SAMPLE_NS)).isNull();
            assertThatThrownBy(() -> XPathParser.parse(invalid, null, SAMPLE_NS))
                    .isInstanceOf(StaticError.class)
                    .hasMessageContaining("XPST0003");
        }

        for (String undeclared : List.of("missing:elem", "@missing:attr", "a/missing:elem")) {
            assertThat(XPathFastPathParser.tryParse(undeclared, null, SAMPLE_NS)).isNull();
            assertThatThrownBy(() -> XPathParser.parse(undeclared, null, SAMPLE_NS))
                    .isInstanceOf(StaticError.class)
                    .hasMessageContaining("XPST0081");
        }
    }

    private static void assertFastPathParity(String expr, String defaultElementNamespace, Map<String, String> namespaces) {
        XPathNode fast = XPathFastPathParser.tryParse(expr, defaultElementNamespace, namespaces);
        assertThat(fast)
                .as("Expected fast path hit for '%s' (defaultNs=%s)", expr, defaultElementNamespace)
                .isNotNull();
        XPathNode antlr = XPathParser.parseWithAntlr(expr, defaultElementNamespace, namespaces);
        assertDeepEqual(expr, fast, antlr);
    }

    private static void assertDeepEqual(String expr, XPathNode actual, XPathNode expected) {
        assertThat(actual.getClass()).as("Node class for '%s'", expr).isEqualTo(expected.getClass());
        assertThat(actual).as("Structural equality for '%s'", expr).isEqualTo(expected);
        assertThat(actual.location()).as("SourceLocation for '%s'", expr).isEqualTo(expected.location());
        assertThat(actual.staticType()).as("StaticType for '%s'", expr).isEqualTo(expected.staticType());

        switch (actual) {
            case ContextItemExpr _ -> { /* class, location, staticType already checked */ }
            case LiteralExpr a -> {
                LiteralExpr e = (LiteralExpr) expected;
                assertThat(a.value().getClass()).isEqualTo(e.value().getClass());
                assertThat(a.value()).isEqualTo(e.value());
            }
            case VariableRefExpr a -> {
                VariableRefExpr e = (VariableRefExpr) expected;
                assertThat(a.qname()).isEqualTo(e.qname());
                assertThat(a.prefix()).isEqualTo(e.prefix());
                assertThat(a.namespaceUri()).isEqualTo(e.namespaceUri());
                assertThat(a.localName()).isEqualTo(e.localName());
                assertThat(a.slotIndex()).isEqualTo(e.slotIndex());
            }
            case PathExpr a -> {
                PathExpr e = (PathExpr) expected;
                assertThat(a.isAbsolute()).isEqualTo(e.isAbsolute());
                assertThat(a.initialExpr()).isEqualTo(e.initialExpr());
                assertThat(a.steps()).hasSameSizeAs(e.steps());
                for (int i = 0; i < a.steps().size(); i++) {
                    assertDeepEqual(expr + " [step " + i + "]", a.steps().get(i), e.steps().get(i));
                }
            }
            case StepExpr a -> {
                StepExpr e = (StepExpr) expected;
                assertThat(a.axis()).isEqualTo(e.axis());
                assertThat(a.nodeTest()).isEqualTo(e.nodeTest());
                if (a.nodeTest() instanceof NameTest an && e.nodeTest() instanceof NameTest en) {
                    assertThat(an.prefix()).isEqualTo(en.prefix());
                    assertThat(an.localName()).isEqualTo(en.localName());
                    assertThat(an.uri()).isEqualTo(en.uri());
                }
                assertThat(a.predicates()).hasSameSizeAs(e.predicates());
                assertThat(a.resolvedName()).isEqualTo(e.resolvedName());
            }
            case BinaryExpr a -> {
                BinaryExpr e = (BinaryExpr) expected;
                assertThat(a.op()).isEqualTo(e.op());
                assertThat(a.inScopeNamespaces()).isEqualTo(e.inScopeNamespaces());
                assertDeepEqual(expr + " [left]", a.left(), e.left());
                assertDeepEqual(expr + " [right]", a.right(), e.right());
            }
            default -> throw new AssertionError("Unexpected fast-path node type: " + actual.getClass());
        }
    }
}
