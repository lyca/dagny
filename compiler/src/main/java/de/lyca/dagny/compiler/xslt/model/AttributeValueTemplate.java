// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.error.XsltStaticError;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public record AttributeValueTemplate(List<AvtPart> parts) {

    public boolean hasExpressions() {
        return parts.stream().anyMatch(p -> p instanceof ExpressionPart);
    }

    public String evaluateStatic() {
        if (hasExpressions()) return null;
        StringBuilder sb = new StringBuilder();
        for (AvtPart part : parts) {
            if (part instanceof LiteralPart lit) {
                sb.append(lit.text());
            }
        }
        return sb.toString();
    }

    public String toPattern() {
        StringBuilder sb = new StringBuilder();
        for (AvtPart part : parts) {
            if (part instanceof LiteralPart lit) {
                sb.append(lit.text().replace("{", "{{").replace("}", "}}"));
            } else if (part instanceof ExpressionPart exp) {
                sb.append('{').append(exp.expr()).append('}');
            }
        }
        return sb.toString();
    }

    public sealed interface AvtPart permits LiteralPart, ExpressionPart {}

    public record LiteralPart(String text) implements AvtPart {}

    public record ExpressionPart(String expr, XPathNode ast) implements AvtPart {}

    public static AttributeValueTemplate parse(String raw) {
        return parse(raw, null, null);
    }

    public static AttributeValueTemplate parse(String raw, String defaultNamespace) {
        return parse(raw, defaultNamespace, null);
    }

    public static AttributeValueTemplate parse(String raw, String defaultNamespace, Map<String, String> namespaces) {
        if (raw == null || raw.isEmpty()) {
            return new AttributeValueTemplate(List.of());
        }

        List<AvtPart> parts = new ArrayList<>();
        int len = raw.length();
        int i = 0;
        StringBuilder currentText = new StringBuilder();

        while (i < len) {
            char c = raw.charAt(i);
            if (c == '{') {
                if (i + 1 < len && raw.charAt(i + 1) == '{') {
                    // Escaped {{
                    currentText.append('{');
                    i += 2;
                } else {
                    // Start of AVT expression
                    if (!currentText.isEmpty()) {
                        parts.add(new LiteralPart(currentText.toString()));
                        currentText.setLength(0);
                    }
                    // Scan forward to matching '}', ignoring strings in '...' and "..." and XPath comments (: ... :)
                    int depth = 1;
                    int close = -1;
                    boolean inSingleQuote = false;
                    boolean inDoubleQuote = false;
                    int commentDepth = 0;
                    for (int j = i + 1; j < len; j++) {
                        char ch = raw.charAt(j);
                        char next = (j + 1 < len) ? raw.charAt(j + 1) : '\0';

                        if (commentDepth > 0) {
                            if (ch == '(' && next == ':') {
                                commentDepth++;
                                j++;
                            } else if (ch == ':' && next == ')') {
                                commentDepth--;
                                j++;
                            }
                            continue;
                        }

                        if (inSingleQuote) {
                            if (ch == '\'') {
                                if (next == '\'') {
                                    j++;
                                } else {
                                    inSingleQuote = false;
                                }
                            }
                        } else if (inDoubleQuote) {
                            if (ch == '"') {
                                if (next == '"') {
                                    j++;
                                } else {
                                    inDoubleQuote = false;
                                }
                            }
                        } else if (ch == '\'') {
                            inSingleQuote = true;
                        } else if (ch == '"') {
                            inDoubleQuote = true;
                        } else if (ch == '(' && next == ':') {
                            commentDepth++;
                            j++;
                        } else if (ch == '{') {
                            depth++;
                        } else if (ch == '}') {
                            depth--;
                            if (depth == 0) {
                                close = j;
                                break;
                            }
                        }
                    }
                    if (close == -1 || commentDepth > 0) {
                        throw new XsltStaticError("XTSE0350", "Unclosed '{' in attribute value template: " + raw);
                    }
                    String expr = raw.substring(i + 1, close).trim();
                    if (isAbsentExpression(expr)) {
                        // Empty or comment-only AVT expression evaluates to empty sequence
                        parts.add(new ExpressionPart("", null));
                    } else {
                        try {
                            XPathNode ast = XPathParser.parse(expr, defaultNamespace, namespaces != null ? namespaces : Map.of());
                            parts.add(new ExpressionPart(expr, ast));
                        } catch (de.lyca.dagny.runtime.error.XsltException e) {
                            if ("XPST0003".equals(e.getErrorCode())) {
                                throw new XsltStaticError("XTSE0350", "Invalid XPath expression in AVT: {" + expr + "}", e);
                            }
                            throw e;
                        } catch (Exception e) {
                            throw new XsltStaticError("XTSE0350", "Invalid XPath expression in AVT: {" + expr + "}", e);
                        }
                    }
                    i = close + 1;
                }
            } else if (c == '}') {
                if (i + 1 < len && raw.charAt(i + 1) == '}') {
                    // Escaped }}
                    currentText.append('}');
                    i += 2;
                } else {
                    throw new XsltStaticError("XTSE0370", "Unmatched '}' in attribute value template: " + raw);
                }
            } else {
                currentText.append(c);
                i++;
            }
        }

        if (!currentText.isEmpty()) {
            parts.add(new LiteralPart(currentText.toString()));
        }

        return new AttributeValueTemplate(parts);
    }

    private static boolean isAbsentExpression(String expr) {
        if (expr.isEmpty()) return true;
        int len = expr.length();
        int commentDepth = 0;
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        for (int i = 0; i < len; i++) {
            char ch = expr.charAt(i);
            char next = (i + 1 < len) ? expr.charAt(i + 1) : '\0';

            if (commentDepth > 0) {
                if (ch == '(' && next == ':') {
                    commentDepth++;
                    i++;
                } else if (ch == ':' && next == ')') {
                    commentDepth--;
                    i++;
                }
                continue;
            }

            if (inSingleQuote) {
                if (ch == '\'') {
                    if (next == '\'') i++;
                    else inSingleQuote = false;
                }
                return false;
            } else if (inDoubleQuote) {
                if (ch == '"') {
                    if (next == '"') i++;
                    else inDoubleQuote = false;
                }
                return false;
            } else if (ch == '\'') {
                inSingleQuote = true;
                return false;
            } else if (ch == '"') {
                inDoubleQuote = true;
                return false;
            } else if (ch == '(' && next == ':') {
                commentDepth++;
                i++;
            } else if (!Character.isWhitespace(ch)) {
                return false;
            }
        }
        return commentDepth == 0;
    }
}
