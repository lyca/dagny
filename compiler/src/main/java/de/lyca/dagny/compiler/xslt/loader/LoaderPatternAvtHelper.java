// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.XPathException;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class LoaderPatternAvtHelper {

    static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");

    private LoaderPatternAvtHelper() {}

    static List<String> splitUnionPatterns(String match) {
        List<String> result = new ArrayList<>();
        int bracketDepth = 0;
        int parenDepth = 0;
        int commentDepth = 0;
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        int start = 0;

        for (int i = 0; i < match.length(); i++) {
            char c = match.charAt(i);
            if (commentDepth > 0) {
                if (c == '(' && i + 1 < match.length() && match.charAt(i + 1) == ':') {
                    commentDepth++;
                    i++;
                } else if (c == ':' && i + 1 < match.length() && match.charAt(i + 1) == ')') {
                    commentDepth--;
                    i++;
                }
                continue;
            }
            if (c == '\'' && !inDoubleQuote) inSingleQuote = !inSingleQuote;
            else if (c == '"' && !inSingleQuote) inDoubleQuote = !inDoubleQuote;
            else if (!inSingleQuote && !inDoubleQuote) {
                if (c == '(' && i + 1 < match.length() && match.charAt(i + 1) == ':') {
                    commentDepth++;
                    i++;
                } else if (c == '[') bracketDepth++;
                else if (c == ']') bracketDepth--;
                else if (c == '(') parenDepth++;
                else if (c == ')') parenDepth--;
                else if (c == '|' && bracketDepth == 0 && parenDepth == 0) {
                    result.add(match.substring(start, i).trim());
                    start = i + 1;
                } else if (bracketDepth == 0 && parenDepth == 0
                        && match.regionMatches(i, "union", 0, 5)
                        && isTopLevelUnionKeyword(match, start, i)) {
                    result.add(match.substring(start, i).trim());
                    start = i + 5;
                    i += 4;
                }
            }
        }
        result.add(match.substring(start).trim());
        return result;
    }

    private static boolean isTopLevelUnionKeyword(String match, int start, int index) {
        if (index > 0 && isNameOrTokenCharBeforeUnion(match.charAt(index - 1))) {
            return false;
        }
        if (index + 5 < match.length() && isNameOrTokenCharAfterUnion(match.charAt(index + 5))) {
            return false;
        }
        String left = XPathParser.stripComments(match.substring(start, index)).trim();
        String right = XPathParser.stripComments(match.substring(index + 5)).trim();
        if (left.isEmpty() || right.isEmpty()) {
            return false;
        }
        char lastLeft = left.charAt(left.length() - 1);
        if (lastLeft == '/' || lastLeft == ':' || lastLeft == '@' || lastLeft == '|') {
            return false;
        }
        return !endsWithKeyword(left, "intersect") && !endsWithKeyword(left, "except") && !endsWithKeyword(left, "union");
    }

    private static boolean endsWithKeyword(String s, String kw) {
        if (!s.endsWith(kw)) return false;
        int before = s.length() - kw.length() - 1;
        return before < 0 || !isNameOrTokenCharBeforeUnion(s.charAt(before));
    }

    private static boolean isNameOrTokenCharBeforeUnion(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.' || c == ':' || c == '}';
    }

    private static boolean isNameOrTokenCharAfterUnion(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.' || c == ':' || c == '{';
    }

    static List<XPathNode> unwrapTopLevelUnion(XPathNode patternAst) {
        if (patternAst instanceof BinaryExpr bin && bin.op() == BinaryOp.UNION) {
            List<XPathNode> branches = new ArrayList<>();
            branches.addAll(unwrapTopLevelUnion(bin.left()));
            branches.addAll(unwrapTopLevelUnion(bin.right()));
            return branches;
        }
        if (patternAst instanceof FilterExpr filter && filter.predicates().isEmpty()
                && filter.expr() instanceof BinaryExpr bin && bin.op() == BinaryOp.UNION) {
            return unwrapTopLevelUnion(bin);
        }
        return List.of(patternAst);
    }

    static XPathNode parseXPath(String expr, String defaultNs, Map<String, String> namespaces) {
        if (expr == null) return null;
        return XPathParser.parse(expr, defaultNs, namespaces);
    }

    static AttributeValueTemplate parseAvt(String raw, String defaultNs, Map<String, String> namespaces) {
        if (raw == null) return null;
        if (!raw.contains("{") && !raw.contains("}")) return null;
        return AttributeValueTemplate.parse(raw, defaultNs, namespaces);
    }

    static boolean isAbsentExpression(String expr) {
        if (expr == null || expr.isEmpty()) return true;
        int len = expr.length();
        int commentDepth = 0;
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

            if (ch == '(' && next == ':') {
                commentDepth++;
                i++;
            } else if (!Character.isWhitespace(ch)) {
                return false;
            }
        }
        return true;
    }

    static String validateCollationList(String collationList) {
        String[] tokens = WHITESPACE_PATTERN.split(collationList);
        for (String tok : tokens) {
            if (!LoaderNamespaceQNameHelper.isValidURI(tok)) {
                throw new StaticError("XTSE0020", "Invalid URI in default-collation: " + tok);
            }
        }
        return CollationRegistry.resolveFirstRecognized(collationList);
    }

    static boolean containsUnquotedBrace(String s) {
        if (s == null) return false;
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'' && !inDouble) inSingle = !inSingle;
            else if (c == '"' && !inSingle) inDouble = !inDouble;
            else if (!inSingle && !inDouble && (c == '{' || c == '}')) return true;
        }
        return false;
    }

    static String evaluateStaticAvt(String avtPattern, FlatNodeStore store, Map<String, Sequence> staticVars, String defaultNamespace, Map<String, String> inScopeNamespaces, String baseUri) {
        if (avtPattern == null || !avtPattern.contains("{")) {
            return avtPattern != null ? avtPattern : "";
        }
        AttributeValueTemplate avt = AttributeValueTemplate.parse(avtPattern, defaultNamespace, inScopeNamespaces);
        StringBuilder sb = new StringBuilder();
        for (var part : avt.parts()) {
            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                sb.append(lit.text());
            } else if (part instanceof AttributeValueTemplate.ExpressionPart exp) {
                if (exp.ast() == null || exp.expr().isEmpty()) {
                    continue;
                }
                try {
                    Sequence res = XPathEvaluator.evalStatic(exp.ast(), store, staticVars, inScopeNamespaces, baseUri);
                    res = XdmCoercion.atomize(res);
                    var it = res.iterate();
                    boolean first = true;
                    while (it.hasNext()) {
                        if (!first) sb.append(' ');
                        sb.append(it.next().stringValue());
                        first = false;
                    }
                } catch (Exception e) {
                    if (e instanceof XPathException xe) throw xe;
                    throw new StaticError("XTSE0350", "Error evaluating shadow attribute AVT '{" + exp.expr() + "}': " + e.getMessage(), e);
                }
            }
        }
        return sb.toString();
    }

    static boolean isXmlSpacePreserve(FlatNodeStore store, int elemId) {
        int cur = elemId;
        while (cur >= 0) {
            String xmlSpace = LoaderUtils.getAttribute(store, cur, "http://www.w3.org/XML/1998/namespace", "space");
            if (xmlSpace == null) xmlSpace = LoaderUtils.getAttribute(store, cur, "xml:space");
            if (xmlSpace != null) return "preserve".equals(xmlSpace.trim());
            cur = store.getParent(cur);
        }
        return false;
    }

    static void validateExcludeResultPrefixes(FlatNodeStore store, int elemId, String exclVal) {
        if (exclVal == null || exclVal.isBlank()) return;
        validateExcludeResultPrefixes(store, elemId, exclVal, store.getInScopeNamespaces(elemId));
    }

    static void validateExcludeResultPrefixes(FlatNodeStore store, int elemId, String exclVal, Map<String, String> inScope) {
        if (exclVal == null || exclVal.isBlank()) return;
        for (String token : WHITESPACE_PATTERN.split(exclVal.trim())) {
            if (token.isEmpty()) continue;
            if ("#all".equals(token) || "#unnamed".equals(token)) continue;
            if ("#default".equals(token)) {
                String defNs = inScope != null ? inScope.get("") : null;
                if (defNs == null || defNs.isEmpty()) {
                    throw new StaticError("XTSE0809", LoaderUtils.getSourceLocation(store, elemId), "#default used in exclude-result-prefixes but no default namespace in scope");
                }
            } else {
                if (!"xml".equals(token) && (inScope == null || !inScope.containsKey(token) || inScope.get(token) == null)) {
                    throw new StaticError("XTSE0808", LoaderUtils.getSourceLocation(store, elemId), "Prefix '" + token + "' in exclude-result-prefixes is not declared in scope");
                }
            }
        }
    }

    static void validateEmptyElement(FlatNodeStore store, int elemId, String elementName) {
        for (int child = store.getFirstChild(elemId); child != -1; child = store.getNextSibling(child)) {
            byte kind = store.getNodeKind(child);
            if (kind == NodeKind.COMMENT || kind == NodeKind.PROCESSING_INSTRUCTION) continue;
            if (kind == NodeKind.TEXT) {
                String text = store.getStringValue(child);
                if (text == null || text.isEmpty()) continue;
                boolean isWs = text.chars().allMatch(c -> c == ' ' || c == '\t' || c == '\r' || c == '\n');
                if (!isWs || isXmlSpacePreserve(store, elemId)) {
                    throw new StaticError("XTSE0260", LoaderUtils.getSourceLocation(store, elemId), "<" + elementName + "> element must be empty");
                }
                continue;
            }
            throw new StaticError("XTSE0260", LoaderUtils.getSourceLocation(store, elemId), "<" + elementName + "> element must be empty");
        }
    }
}
