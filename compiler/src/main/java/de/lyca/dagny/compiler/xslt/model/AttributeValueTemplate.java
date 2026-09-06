package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.ArrayList;
import java.util.List;

public record AttributeValueTemplate(List<AvtPart> parts) {

    public boolean hasExpressions() {
        return parts.stream().anyMatch(p -> p instanceof ExpressionPart);
    }

    public String toPattern() {
        StringBuilder sb = new StringBuilder();
        for (AvtPart part : parts) {
            if (part instanceof LiteralPart lit) {
                sb.append(lit.text());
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
        return parse(raw, null);
    }

    public static AttributeValueTemplate parse(String raw, String defaultNamespace) {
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
                    int close = raw.indexOf('}', i + 1);
                    if (close == -1) {
                        throw new IllegalArgumentException("Unclosed '{' in attribute value template: " + raw);
                    }
                    String expr = raw.substring(i + 1, close).trim();
                    XPathNode ast = XPathParser.parse(expr, defaultNamespace);
                    parts.add(new ExpressionPart(expr, ast));
                    i = close + 1;
                }
            } else if (c == '}') {
                if (i + 1 < len && raw.charAt(i + 1) == '}') {
                    // Escaped }}
                    currentText.append('}');
                    i += 2;
                } else {
                    throw new IllegalArgumentException("Unmatched '}' in attribute value template: " + raw);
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
}
