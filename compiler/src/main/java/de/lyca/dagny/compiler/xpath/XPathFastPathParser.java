// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Zero-ANTLR character scanner fast path for common, unambiguous XPath 3.1 expressions.
 *
 * <p>Returns {@code null} immediately for any expression outside its strictly verified subset
 * (comments, keywords, predicates, functions, non-ASCII names, prefixed element/attribute names,
 * escaped string quotes, decimal/double literals, complex operators, etc.), delegating to the
 * full ANTLR4 SLL/LL parser. Every non-null AST produced here is guaranteed to be structurally
 * and metadata-identical (including {@link SourceLocation}) to the ANTLR4 parser output.
 */
final class XPathFastPathParser {

    private static final Set<String> KEYWORDS = Set.of(
            "for", "let", "some", "every", "in", "return", "satisfies",
            "if", "then", "else", "or", "and", "to", "div", "idiv", "mod",
            "union", "intersect", "except", "instance", "of", "treat", "as", "castable", "cast",
            "map", "array", "function", "empty-sequence", "item",
            "namespace-node", "schema-element", "schema-attribute", "switch", "typeswitch",
            "eq", "ne", "lt", "le", "gt", "ge", "is",
            "child", "descendant", "attribute", "self", "descendant-or-self",
            "following-sibling", "following", "namespace", "parent", "ancestor",
            "preceding-sibling", "preceding", "ancestor-or-self",
            "node", "text", "comment", "processing-instruction", "element", "document-node"
    );

    private XPathFastPathParser() {}

    static XPathNode tryParse(
            String expr,
            String defaultElementNamespace,
            Map<String, String> namespaces) {
        if (expr == null || expr.isEmpty() || expr.indexOf("(:") >= 0) {
            return null;
        }
        String elemUri = (defaultElementNamespace != null && !defaultElementNamespace.isEmpty())
                ? defaultElementNamespace
                : null;
        Scanner sc = new Scanner(expr);
        sc.skipWs();
        if (sc.eof()) {
            return null;
        }
        XPathNode left = sc.parseSimpleOperand(elemUri, namespaces);
        if (left == null) {
            return null;
        }
        sc.skipWs();
        if (sc.eof()) {
            return left;
        }
        BinaryOp compOp = sc.tryParseGeneralComp();
        if (compOp == null) {
            return null;
        }
        sc.skipWs();
        if (sc.eof()) {
            return null;
        }
        XPathNode right = sc.parseSimpleOperand(elemUri, namespaces);
        if (right == null) {
            return null;
        }
        sc.skipWs();
        if (!sc.eof()) {
            return null;
        }
        return new BinaryExpr(compOp, left, right, left.location(), null, namespaces);
    }

    private static boolean isXPathWs(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }

    private static boolean isAsciiNcNameStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }

    private static boolean isAsciiNcNameChar(char c) {
        return (c >= 'a' && c <= 'z')
                || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9')
                || c == '_'
                || c == '-'
                || c == '.';
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static final class Scanner {
        private final String src;
        private final int len;
        private int pos;
        private int line = 1;
        private int col = 1;

        Scanner(String src) {
            this.src = src;
            this.len = src.length();
        }

        boolean eof() {
            return pos >= len;
        }

        char peek() {
            return src.charAt(pos);
        }

        char peek(int offset) {
            int idx = pos + offset;
            return idx < len ? src.charAt(idx) : '\0';
        }

        void advance() {
            if (src.charAt(pos++) == '\n') {
                line++;
                col = 1;
            } else {
                col++;
            }
        }

        SourceLocation location() {
            return SourceLocation.of(null, line, col);
        }

        void skipWs() {
            while (pos < len && isXPathWs(src.charAt(pos))) {
                advance();
            }
        }

        XPathNode parseSimpleOperand(String elemUri, Map<String, String> namespaces) {
            char c = peek();
            if (c == '.') {
                SourceLocation loc = location();
                advance();
                return new ContextItemExpr(loc);
            }
            if (c == '$') {
                return parseVarRef(namespaces);
            }
            if (c == '\'' || c == '"') {
                return parseUnescapedStringLiteral(c);
            }
            if (isAsciiDigit(c)) {
                return parseIntegerLiteral();
            }
            if (c == '@' || isAsciiNcNameStart(c)) {
                return parseSimpleRelativePath(elemUri);
            }
            return null;
        }

        private XPathNode parseVarRef(Map<String, String> namespaces) {
            SourceLocation loc = location();
            advance(); // '$'
            String first = scanNonKeywordNcName();
            if (first == null) {
                return null;
            }
            if (!eof() && peek() == ':') {
                advance(); // ':'
                String local = scanNonKeywordNcName();
                if (local == null) {
                    return null;
                }
                if (namespaces == null || !namespaces.containsKey(first)) {
                    return null;
                }
                return new VariableRefExpr(first, namespaces.get(first), local, loc);
            }
            return new VariableRefExpr(null, null, first, loc);
        }

        private XPathNode parseUnescapedStringLiteral(char quote) {
            SourceLocation loc = location();
            advance(); // opening quote
            int contentStart = pos;
            while (pos < len) {
                char c = src.charAt(pos);
                if (c == quote) {
                    int contentEnd = pos;
                    advance(); // closing quote
                    return new LiteralExpr(StringValue.of(src.substring(contentStart, contentEnd)), loc);
                }
                advance();
            }
            return null;
        }

        private XPathNode parseIntegerLiteral() {
            SourceLocation loc = location();
            int start = pos;
            while (pos < len && isAsciiDigit(src.charAt(pos))) {
                advance();
            }
            return new LiteralExpr(IntegerItem.of(src.substring(start, pos)), loc);
        }

        private XPathNode parseSimpleRelativePath(String elemUri) {
            StepExpr first = parseSimpleStep(elemUri);
            if (first == null) {
                return null;
            }
            SourceLocation pathLoc = first.location();
            int savedPos = pos;
            int savedLine = line;
            int savedCol = col;
            skipWs();
            if (eof() || peek() != '/') {
                pos = savedPos;
                line = savedLine;
                col = savedCol;
                return new PathExpr(false, List.of(first), pathLoc);
            }
            List<StepExpr> steps = new ArrayList<>(4);
            steps.add(first);
            while (!eof() && peek() == '/') {
                advance(); // '/'
                skipWs();
                if (eof()) {
                    return null;
                }
                StepExpr next = parseSimpleStep(elemUri);
                if (next == null) {
                    return null;
                }
                steps.add(next);
                savedPos = pos;
                savedLine = line;
                savedCol = col;
                skipWs();
                if (eof() || peek() != '/') {
                    pos = savedPos;
                    line = savedLine;
                    col = savedCol;
                    break;
                }
            }
            return new PathExpr(false, steps, pathLoc);
        }

        private StepExpr parseSimpleStep(String elemUri) {
            SourceLocation loc = location();
            char c = peek();
            if (c == '@') {
                advance(); // '@'
                String name = scanNonKeywordNcName();
                if (name == null) {
                    return null;
                }
                return new StepExpr(Axis.ATTRIBUTE, new NameTest(null, name, null), List.of(), loc);
            }
            if (isAsciiNcNameStart(c)) {
                String name = scanNonKeywordNcName();
                if (name == null) {
                    return null;
                }
                return new StepExpr(Axis.CHILD, new NameTest(null, name, elemUri), List.of(), loc);
            }
            return null;
        }

        private String scanNonKeywordNcName() {
            if (eof() || !isAsciiNcNameStart(peek())) {
                return null;
            }
            int start = pos;
            advance();
            while (pos < len && isAsciiNcNameChar(src.charAt(pos))) {
                advance();
            }
            String name = src.substring(start, pos);
            return KEYWORDS.contains(name) ? null : name;
        }

        BinaryOp tryParseGeneralComp() {
            char c = peek();
            if (c == '=') {
                if (peek(1) == '>') {
                    return null; // arrow operator '=>'
                }
                advance();
                return BinaryOp.EQ;
            }
            if (c == '!') {
                if (peek(1) == '=') {
                    advance();
                    advance();
                    return BinaryOp.NE;
                }
                return null;
            }
            if (c == '<') {
                char next = peek(1);
                if (next == '<') {
                    return null; // node-before '<<'
                }
                advance();
                if (next == '=') {
                    advance();
                    return BinaryOp.LE;
                }
                return BinaryOp.LT;
            }
            if (c == '>') {
                char next = peek(1);
                if (next == '>') {
                    return null; // node-after '>>'
                }
                advance();
                if (next == '=') {
                    advance();
                    return BinaryOp.GE;
                }
                return BinaryOp.GT;
            }
            return null;
        }
    }
}
