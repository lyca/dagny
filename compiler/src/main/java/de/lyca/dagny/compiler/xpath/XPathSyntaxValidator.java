// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath;

import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.parser.XPath31Lexer;
import de.lyca.dagny.compiler.xpath.parser.XPath31Parser;
import de.lyca.dagny.runtime.error.XsltStaticError;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.TokenStream;

import java.util.Set;
import java.util.function.Function;

/**
 * Static syntax validation helpers for XPath 3.1 grammar constraints not enforced by ANTLR tokens alone.
 */
final class XPathSyntaxValidator {

    private static final Set<String> RESERVED_FUNCTION_NAMES = Set.of(
            "array", "attribute", "comment", "document-node", "element", "empty-sequence",
            "function", "if", "item", "map", "namespace-node", "node", "processing-instruction",
            "schema-attribute", "schema-element", "switch", "text", "typeswitch"
    );

    private static final Set<Integer> NON_RELATIVE_PATH_START_TOKENS = Set.of(
            Token.EOF,
            XPath31Lexer.SLASH, XPath31Lexer.SLASH_SLASH, XPath31Lexer.COLON_COLON,
            XPath31Lexer.CONCAT, XPath31Lexer.ARROW, XPath31Lexer.ASSIGN,
            XPath31Lexer.EQ, XPath31Lexer.NE, XPath31Lexer.LE, XPath31Lexer.GE,
            XPath31Lexer.LT, XPath31Lexer.GT, XPath31Lexer.NODE_BEFORE, XPath31Lexer.NODE_AFTER,
            XPath31Lexer.PLUS, XPath31Lexer.MINUS, XPath31Lexer.PIPE, XPath31Lexer.BANG,
            XPath31Lexer.COMMA, XPath31Lexer.COLON,
            XPath31Lexer.RPAREN, XPath31Lexer.RBRACKET, XPath31Lexer.RBRACE, XPath31Lexer.LBRACE,
            XPath31Lexer.HASH
    );

    private static final Set<Integer> DELIMITING_TOKENS = Set.of(
            Token.EOF,
            XPath31Lexer.SLASH_SLASH, XPath31Lexer.SLASH, XPath31Lexer.COLON_COLON,
            XPath31Lexer.DOT_DOT, XPath31Lexer.DOT, XPath31Lexer.CONCAT, XPath31Lexer.ARROW,
            XPath31Lexer.ASSIGN, XPath31Lexer.EQ, XPath31Lexer.NE, XPath31Lexer.LE,
            XPath31Lexer.GE, XPath31Lexer.LT, XPath31Lexer.GT, XPath31Lexer.NODE_BEFORE,
            XPath31Lexer.NODE_AFTER, XPath31Lexer.PLUS, XPath31Lexer.MINUS, XPath31Lexer.STAR,
            XPath31Lexer.PIPE, XPath31Lexer.BANG, XPath31Lexer.QUESTION, XPath31Lexer.DOLLAR,
            XPath31Lexer.COMMA, XPath31Lexer.COLON, XPath31Lexer.LPAREN, XPath31Lexer.RPAREN,
            XPath31Lexer.LBRACKET, XPath31Lexer.RBRACKET, XPath31Lexer.LBRACE, XPath31Lexer.RBRACE,
            XPath31Lexer.AT, XPath31Lexer.HASH, XPath31Lexer.StringLiteral, XPath31Lexer.BRACED_URI_LITERAL
    );

    static String stripComments(String xpathExpr) {
        if (xpathExpr == null || !xpathExpr.contains("(:")) {
            return xpathExpr;
        }
        StringBuilder sb = new StringBuilder(xpathExpr.length());
        int len = xpathExpr.length();
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        int commentDepth = 0;
        for (int i = 0; i < len; i++) {
            char ch = xpathExpr.charAt(i);
            char next = (i + 1 < len) ? xpathExpr.charAt(i + 1) : '\0';

            if (commentDepth > 0) {
                if (ch == '(' && next == ':') {
                    commentDepth++;
                    sb.append("  ");
                    i++;
                } else if (ch == ':' && next == ')') {
                    commentDepth--;
                    sb.append("  ");
                    i++;
                } else {
                    sb.append(ch == '\n' || ch == '\r' ? ch : ' ');
                }
                continue;
            }

            if (inSingleQuote) {
                sb.append(ch);
                if (ch == '\'') {
                    if (next == '\'') {
                        sb.append(next);
                        i++;
                    } else {
                        inSingleQuote = false;
                    }
                }
            } else if (inDoubleQuote) {
                sb.append(ch);
                if (ch == '"') {
                    if (next == '"') {
                        sb.append(next);
                        i++;
                    } else {
                        inDoubleQuote = false;
                    }
                }
            } else if (ch == '\'') {
                inSingleQuote = true;
                sb.append(ch);
            } else if (ch == '"') {
                inDoubleQuote = true;
                sb.append(ch);
            } else if (ch == 'Q' && next == '{') {
                int close = xpathExpr.indexOf('}', i + 2);
                if (close >= 0) {
                    sb.append(xpathExpr, i, close + 1);
                    i = close;
                } else {
                    sb.append(ch);
                }
            } else if (ch == '(' && next == ':') {
                commentDepth++;
                sb.append("  ");
                i++;
            } else {
                sb.append(ch);
            }
        }
        if (commentDepth > 0) {
            throw new XsltStaticError("XPST0003", "Unclosed comment in XPath expression: " + xpathExpr);
        }
        return sb.toString();
    }

    private XPathSyntaxValidator() {}

    static void validateTokenDelimiters(TokenStream tokens) {
        if (tokens == null) return;
        int size = tokens.size();
        for (int i = 0; i < size - 1; i++) {
            Token curr = tokens.get(i);
            int type = curr.getType();
            if (type == XPath31Lexer.IntegerLiteral
                    || type == XPath31Lexer.DecimalLiteral
                    || type == XPath31Lexer.DoubleLiteral) {
                Token next = tokens.get(i + 1);
                if (curr.getStopIndex() + 1 == next.getStartIndex()
                        && !DELIMITING_TOKENS.contains(next.getType())) {
                    throw new XsltStaticError("XPST0003",
                            "Numeric literal '" + curr.getText() + "' must be separated from '" + next.getText() + "' by a delimiter or whitespace");
                }
            }
        }
    }

    static String validatedNamedFunctionRefName(XPath31Parser.NamedFunctionRefContext ctx) {
        var eqName = ctx.eqName();
        String text = validatedEqName(eqName);
        if (eqName.qName() != null && eqName.qName().unprefixedName() != null) {
            String unprefixed = eqName.qName().unprefixedName().getText();
            if (RESERVED_FUNCTION_NAMES.contains(unprefixed)) {
                throw new XsltStaticError("XPST0003",
                        "Reserved function name cannot be used unprefixed in named function reference: " + unprefixed);
            }
        }
        return text;
    }

    static String validatedEqName(XPath31Parser.EqNameContext ctx) {
        if (ctx.qName() != null && ctx.qName().prefixedName() != null) {
            return requireNoInternalWhitespace(ctx.qName().prefixedName(), "QName");
        }
        if (ctx.BRACED_URI_LITERAL() != null) {
            return requireNoInternalWhitespace(ctx, "URIQualifiedName");
        }
        return ctx.getText();
    }

    static String validatedFunctionEQName(XPath31Parser.FunctionEQNameContext ctx) {
        if (ctx.prefixedName() != null) {
            return requireNoInternalWhitespace(ctx.prefixedName(), "QName");
        }
        if (ctx.BRACED_URI_LITERAL() != null) {
            return requireNoInternalWhitespace(ctx, "URIQualifiedName");
        }
        return ctx.getText();
    }

    private static String requireNoInternalWhitespace(ParserRuleContext ctx, String kind) {
        Token start = ctx.getStart();
        Token stop = ctx.getStop();
        String text = ctx.getText();
        if (start != null && stop != null && (stop.getStopIndex() - start.getStartIndex() + 1) != text.length()) {
            throw new XsltStaticError("XPST0003",
                    "Whitespace or comments are not permitted within a " + kind + ": " + text);
        }
        return text;
    }

    static void validateMultiplicativeLeft(BinaryOp op, XPath31Parser.UnionExprContext leftCtx) {
        if (op == BinaryOp.MULTIPLY && leftCtx != null) {
            Token stop = leftCtx.getStop();
            if (stop != null && stop.getType() == XPath31Lexer.SLASH) {
                throw new XsltStaticError("XPST0003",
                        "Leading '/' cannot be immediately followed by '*': use '(/) * ...'");
            }
        }
    }

    static void validateLeadingLoneSlash(Token slashToken, TokenStream tokens) {
        if (slashToken == null || tokens == null) {
            return;
        }
        int nextIdx = slashToken.getTokenIndex() + 1;
        if (nextIdx >= tokens.size()) {
            return;
        }
        Token next = tokens.get(nextIdx);
        if (!NON_RELATIVE_PATH_START_TOKENS.contains(next.getType())) {
            throw new XsltStaticError("XPST0003",
                    "Leading '/' cannot be immediately followed by '" + next.getText() + "' (xgc: leading-lone-slash)");
        }
    }

    static String validatedWildcardText(XPath31Parser.WildcardContext wc) {
        Token start = wc.getStart();
        Token stop = wc.getStop();
        String text = wc.getText();
        if (start != null && stop != null && (stop.getStopIndex() - start.getStartIndex() + 1) != text.length()) {
            throw new XsltStaticError("XPST0003",
                    "Whitespace or comments are not permitted within a wildcard name test: " + text);
        }
        return text;
    }

    static void validateKindTestPrefixes(XPath31Parser.KindTestContext kt, Function<String, String> resolvePrefix) {
        if (kt.elementTest() != null) {
            var et = kt.elementTest();
            if (et.elementNameOrWildcard() != null && et.elementNameOrWildcard().eqName() != null) {
                validateEqNamePrefix(et.elementNameOrWildcard().eqName(), resolvePrefix);
            }
            if (et.typeName() != null && et.typeName().eqName() != null) {
                validateEqNamePrefix(et.typeName().eqName(), resolvePrefix);
            }
        } else if (kt.attributeTest() != null) {
            var at = kt.attributeTest();
            if (at.attribNameOrWildcard() != null && at.attribNameOrWildcard().eqName() != null) {
                validateEqNamePrefix(at.attribNameOrWildcard().eqName(), resolvePrefix);
            }
            if (at.typeName() != null && at.typeName().eqName() != null) {
                validateEqNamePrefix(at.typeName().eqName(), resolvePrefix);
            }
        } else if (kt.schemaElementTest() != null) {
            validateEqNamePrefix(kt.schemaElementTest().eqName(), resolvePrefix);
        } else if (kt.schemaAttributeTest() != null) {
            validateEqNamePrefix(kt.schemaAttributeTest().eqName(), resolvePrefix);
        } else if (kt.documentTest() != null) {
            var dt = kt.documentTest();
            if (dt.elementTest() != null) {
                var et = dt.elementTest();
                if (et.elementNameOrWildcard() != null && et.elementNameOrWildcard().eqName() != null) {
                    validateEqNamePrefix(et.elementNameOrWildcard().eqName(), resolvePrefix);
                }
                if (et.typeName() != null && et.typeName().eqName() != null) {
                    validateEqNamePrefix(et.typeName().eqName(), resolvePrefix);
                }
            }
            if (dt.schemaElementTest() != null) {
                validateEqNamePrefix(dt.schemaElementTest().eqName(), resolvePrefix);
            }
        }
    }

    private static void validateEqNamePrefix(XPath31Parser.EqNameContext eqName, Function<String, String> resolvePrefix) {
        String raw = validatedEqName(eqName);
        if (!raw.startsWith("Q{")) {
            int colon = raw.indexOf(':');
            if (colon > 0) {
                resolvePrefix.apply(raw.substring(0, colon));
            }
        }
    }
}
