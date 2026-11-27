package de.lyca.dagny.compiler.xpath;

import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.parser.XPath31Lexer;
import de.lyca.dagny.compiler.xpath.parser.XPath31Parser;
import de.lyca.dagny.runtime.error.XsltStaticError;
import org.antlr.v4.runtime.Token;

import java.util.Set;

/**
 * Static syntax validation helpers for XPath 3.1 grammar constraints not enforced by ANTLR tokens alone.
 */
final class XPathSyntaxValidator {

    private static final Set<String> RESERVED_FUNCTION_NAMES = Set.of(
            "array", "attribute", "comment", "document-node", "element", "empty-sequence",
            "function", "if", "item", "map", "namespace-node", "node", "processing-instruction",
            "schema-attribute", "schema-element", "switch", "text", "typeswitch"
    );

    private XPathSyntaxValidator() {}

    static String validatedNamedFunctionRefName(XPath31Parser.NamedFunctionRefContext ctx) {
        var eqName = ctx.eqName();
        if (eqName.qName() != null && eqName.qName().unprefixedName() != null) {
            String unprefixed = eqName.qName().unprefixedName().getText();
            if (RESERVED_FUNCTION_NAMES.contains(unprefixed)) {
                throw new XsltStaticError("XPST0003",
                        "Reserved function name cannot be used unprefixed in named function reference: " + unprefixed);
            }
        }
        return eqName.getText();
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
}
