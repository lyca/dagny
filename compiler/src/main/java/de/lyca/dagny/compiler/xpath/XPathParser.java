package de.lyca.dagny.compiler.xpath;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.parser.*;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.SequenceTypeParser;
import de.lyca.dagny.runtime.xdm.*;
import org.antlr.v4.runtime.*;

import java.util.ArrayList;
import java.util.List;

/**
 * Parses W3C XPath 3.1 expressions into an immutable AST ({@link XPathNode}).
 */
public final class XPathParser {

    private XPathParser() {}

    public static XPathNode parse(String xpathExpr) {
        return parse(xpathExpr, null);
    }

    public static String stripComments(String xpathExpr) {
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

    static String normalizeUnfoldedFunctionRefs(String xpathExpr) {
        if (xpathExpr == null || !xpathExpr.contains("unfolded:literal")) {
            return xpathExpr;
        }
        final String prefix = "unfolded:literal(";
        int len = xpathExpr.length();
        StringBuilder sb = null;
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        for (int i = 0; i < len; i++) {
            char ch = xpathExpr.charAt(i);
            char next = (i + 1 < len) ? xpathExpr.charAt(i + 1) : '\0';
            if (inSingleQuote) {
                if (sb != null) sb.append(ch);
                if (ch == '\'') {
                    if (next == '\'') {
                        if (sb != null) sb.append(next);
                        i++;
                    } else {
                        inSingleQuote = false;
                    }
                }
            } else if (inDoubleQuote) {
                if (sb != null) sb.append(ch);
                if (ch == '"') {
                    if (next == '"') {
                        if (sb != null) sb.append(next);
                        i++;
                    } else {
                        inDoubleQuote = false;
                    }
                }
            } else if (ch == '\'') {
                inSingleQuote = true;
                if (sb != null) sb.append(ch);
            } else if (ch == '"') {
                inDoubleQuote = true;
                if (sb != null) sb.append(ch);
            } else if (ch == '#') {
                int j = i + 1;
                while (j < len && Character.isWhitespace(xpathExpr.charAt(j))) j++;
                if (xpathExpr.startsWith(prefix, j)) {
                    j += prefix.length();
                    while (j < len && Character.isWhitespace(xpathExpr.charAt(j))) j++;
                    int digitsStart = j;
                    while (j < len && xpathExpr.charAt(j) >= '0' && xpathExpr.charAt(j) <= '9') j++;
                    int digitsEnd = j;
                    while (j < len && Character.isWhitespace(xpathExpr.charAt(j))) j++;
                    if (digitsEnd > digitsStart && j < len && xpathExpr.charAt(j) == ')') {
                        if (sb == null) {
                            sb = new StringBuilder(len);
                            sb.append(xpathExpr, 0, i);
                        }
                        sb.append('#').append(xpathExpr, digitsStart, digitsEnd);
                        i = j;
                        continue;
                    }
                }
                if (sb != null) sb.append(ch);
            } else if (ch == '?') {
                int j = i + 1;
                while (j < len && Character.isWhitespace(xpathExpr.charAt(j))) j++;
                if (xpathExpr.startsWith(prefix, j)) {
                    int close = findBalancedParenClose(xpathExpr, j + prefix.length() - 1);
                    if (close > j) {
                        if (sb == null) {
                            sb = new StringBuilder(len + 8);
                            sb.append(xpathExpr, 0, i);
                        }
                        sb.append("?(").append(xpathExpr, j, close + 1).append(')');
                        i = close;
                        continue;
                    }
                } else if (j < len && xpathExpr.charAt(j) == '$') {
                    int varEnd = findLookupVarEnd(xpathExpr, j + 1);
                    if (varEnd > j + 1) {
                        if (sb == null) {
                            sb = new StringBuilder(len + 8);
                            sb.append(xpathExpr, 0, i);
                        }
                        sb.append("?(").append(xpathExpr, j, varEnd).append(')');
                        i = varEnd - 1;
                        continue;
                    }
                }
                if (sb != null) sb.append(ch);
            } else {
                if (sb != null) sb.append(ch);
            }
        }
        return sb != null ? sb.toString() : xpathExpr;
    }

    private static int findBalancedParenClose(String s, int openPos) {
        int depth = 0;
        boolean inS = false, inD = false;
        for (int i = openPos; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inS) { if (c == '\'') inS = false; }
            else if (inD) { if (c == '"') inD = false; }
            else if (c == '\'') inS = true;
            else if (c == '"') inD = true;
            else if (c == '(') depth++;
            else if (c == ')' && --depth == 0) return i;
        }
        return -1;
    }

    private static int findLookupVarEnd(String s, int start) {
        if (start >= s.length()) return start;
        if (s.startsWith("Q{", start)) {
            int brace = s.indexOf('}', start + 2);
            if (brace < 0) return start;
            start = brace + 1;
        }
        int j = start;
        while (j < s.length()) {
            char c = s.charAt(j);
            if (Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.' || c == ':') j++;
            else break;
        }
        return j;
    }

    public static XPathNode parse(String xpathExpr, String defaultElementNamespace) {
        return parse(xpathExpr, defaultElementNamespace, null);
    }

    public static XPathNode parse(String xpathExpr, String defaultElementNamespace, java.util.Map<String, String> namespaces) {
        final String exprStr = normalizeUnfoldedFunctionRefs(stripComments(xpathExpr));
        CharStream input = CharStreams.fromString(exprStr);
        XPath31Lexer lexer = new XPath31Lexer(input);
        lexer.removeErrorListeners();
        lexer.addErrorListener(new BaseErrorListener() {
            @Override
            public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol, int line, int charPositionInLine, String msg, RecognitionException e) {
                throw new XsltStaticError("XPST0003", "XPath syntax error at line " + line + ":" + charPositionInLine + " for expr [" + exprStr + "] - " + msg, e);
            }
        });

        CommonTokenStream tokens = new CommonTokenStream(lexer);
        XPath31Parser parser = new XPath31Parser(tokens);
        parser.removeErrorListeners();
        parser.addErrorListener(new BaseErrorListener() {
            @Override
            public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol, int line, int charPositionInLine, String msg, RecognitionException e) {
                throw new XsltStaticError("XPST0003", "XPath syntax error at line " + line + ":" + charPositionInLine + " for expr [" + exprStr + "] - " + msg, e);
            }
        });

        XPath31Parser.XpathContext tree = parser.xpath();
        return new XPathAstVisitor(defaultElementNamespace, namespaces).visit(tree.expr());
    }

    private static class XPathAstVisitor extends XPath31BaseVisitor<XPathNode> {
        private final String defaultElementNamespace;
        private final java.util.Map<String, String> namespaces;

        private String resolvePrefix(String prefix) {
            if (prefix == null || namespaces == null) return null;
            if (namespaces.containsKey(prefix)) return namespaces.get(prefix);
            if ("xml".equals(prefix)) return "http://www.w3.org/XML/1998/namespace";
            if (namespaces.containsValue("http://www.w3.org/1999/XSL/Transform")) {
                throw new XsltStaticError("XPST0081", "Prefix " + prefix + " has not been declared");
            }
            return switch (prefix) {
                case "xs", "xsd" -> "http://www.w3.org/2001/XMLSchema";
                case "fn" -> "http://www.w3.org/2005/xpath-functions";
                case "math" -> "http://www.w3.org/2005/xpath-functions/math";
                case "map" -> "http://www.w3.org/2005/xpath-functions/map";
                case "array" -> "http://www.w3.org/2005/xpath-functions/array";
                case "xsl" -> "http://www.w3.org/1999/XSL/Transform";
                default -> throw new XsltStaticError("XPST0081", "Prefix " + prefix + " has not been declared");
            };
        }

        XPathAstVisitor() {
            this(null, java.util.Map.of());
        }

        XPathAstVisitor(String defaultElementNamespace) {
            this(defaultElementNamespace, java.util.Map.of());
        }

        XPathAstVisitor(String defaultElementNamespace, java.util.Map<String, String> namespaces) {
            this.defaultElementNamespace = defaultElementNamespace;
            this.namespaces = namespaces;
        }

        private SourceLocation loc(ParserRuleContext ctx) {
            if (ctx == null || ctx.getStart() == null) {
                return SourceLocation.UNKNOWN;
            }
            Token start = ctx.getStart();
            int line = start.getLine();
            int col = start.getCharPositionInLine() >= 0 ? start.getCharPositionInLine() + 1 : -1;
            return SourceLocation.of(null, line, col);
        }

        private SourceLocation loc(Token token) {
            if (token == null) {
                return SourceLocation.UNKNOWN;
            }
            int line = token.getLine();
            int col = token.getCharPositionInLine() >= 0 ? token.getCharPositionInLine() + 1 : -1;
            return SourceLocation.of(null, line, col);
        }

        @Override
        public XPathNode visitExpr(XPath31Parser.ExprContext ctx) {
            if (ctx.exprSingle().size() == 1) {
                return visit(ctx.exprSingle(0));
            }
            List<XPathNode> items = new ArrayList<>();
            for (var single : ctx.exprSingle()) {
                items.add(visit(single));
            }
            return new SequenceConstructorExpr(items, loc(ctx));
        }

        @Override
        public XPathNode visitForExpr(XPath31Parser.ForExprContext ctx) {
            List<ForExpr.ForBinding> bindings = new ArrayList<>();
            for (int i = 0; i < ctx.varName().size(); i++) {
                String varName = ctx.varName(i).getText();
                XPathNode inExpr = visit(ctx.exprSingle(i));
                bindings.add(new ForExpr.ForBinding(varName, inExpr));
            }
            XPathNode returnExpr = visit(ctx.exprSingle(ctx.exprSingle().size() - 1));
            return new ForExpr(bindings, returnExpr, loc(ctx));
        }

        @Override
        public XPathNode visitLetExpr(XPath31Parser.LetExprContext ctx) {
            List<LetExpr.LetBinding> bindings = new ArrayList<>();
            for (int i = 0; i < ctx.varName().size(); i++) {
                String varName = ctx.varName(i).getText();
                XPathNode assignExpr = visit(ctx.exprSingle(i));
                bindings.add(new LetExpr.LetBinding(varName, assignExpr));
            }
            XPathNode returnExpr = visit(ctx.exprSingle(ctx.exprSingle().size() - 1));
            return new LetExpr(bindings, returnExpr, loc(ctx));
        }

        @Override
        public XPathNode visitQuantExpr(XPath31Parser.QuantExprContext ctx) {
            boolean isEvery = ctx.EVERY() != null;
            List<QuantifiedExpr.QuantBinding> bindings = new ArrayList<>();
            for (int i = 0; i < ctx.varName().size(); i++) {
                String varName = ctx.varName(i).getText();
                XPathNode inExpr = visit(ctx.exprSingle(i));
                bindings.add(new QuantifiedExpr.QuantBinding(varName, inExpr));
            }
            XPathNode satisfiesExpr = visit(ctx.exprSingle(ctx.exprSingle().size() - 1));
            return new QuantifiedExpr(isEvery, bindings, satisfiesExpr, loc(ctx));
        }

        @Override
        public XPathNode visitIfExpr(XPath31Parser.IfExprContext ctx) {
            XPathNode cond = visit(ctx.expr());
            XPathNode thenBranch = visit(ctx.exprSingle(0));
            XPathNode elseBranch = visit(ctx.exprSingle(1));
            return new IfExpr(cond, thenBranch, elseBranch, loc(ctx));
        }

        @Override
        public XPathNode visitOrExpr(XPath31Parser.OrExprContext ctx) {
            XPathNode node = visit(ctx.andExpr(0));
            for (int i = 1; i < ctx.andExpr().size(); i++) {
                node = new BinaryExpr(BinaryOp.OR, node, visit(ctx.andExpr(i)), node.location());
            }
            return node;
        }

        @Override
        public XPathNode visitAndExpr(XPath31Parser.AndExprContext ctx) {
            XPathNode node = visit(ctx.comparisonExpr(0));
            for (int i = 1; i < ctx.comparisonExpr().size(); i++) {
                node = new BinaryExpr(BinaryOp.AND, node, visit(ctx.comparisonExpr(i)), node.location());
            }
            return node;
        }

        @Override
        public XPathNode visitComparisonExpr(XPath31Parser.ComparisonExprContext ctx) {
            XPathNode node = visit(ctx.stringConcatExpr(0));
            if (ctx.stringConcatExpr().size() > 1) {
                XPathNode right = visit(ctx.stringConcatExpr(1));
                BinaryOp op = parseCompOp(ctx);
                return new BinaryExpr(op, node, right, loc(ctx), null, namespaces);
            }
            return node;
        }

        @Override
        public XPathNode visitInstanceOfExpr(XPath31Parser.InstanceOfExprContext ctx) {
            XPathNode node = visit(ctx.treatExpr());
            if (ctx.INSTANCE() != null && ctx.sequenceType() != null) {
                java.util.function.Function<String, String> resolver = prefix -> {
                    if (prefix == null || prefix.isEmpty()) {
                        return defaultElementNamespace;
                    }
                    return namespaces != null ? namespaces.get(prefix) : null;
                };
                SequenceType seqType = SequenceTypeParser.parse(sequenceTypeText(ctx.sequenceType()), resolver);
                return new InstanceOfExpr(node, seqType, loc(ctx));
            }
            return node;
        }

        @Override
        public XPathNode visitTreatExpr(XPath31Parser.TreatExprContext ctx) {
            XPathNode node = visit(ctx.castableExpr());
            if (ctx.TREAT() != null && ctx.sequenceType() != null) {
                java.util.function.Function<String, String> resolver = prefix -> {
                    if (prefix == null || prefix.isEmpty()) {
                        return defaultElementNamespace;
                    }
                    return namespaces != null ? namespaces.get(prefix) : null;
                };
                SequenceType seqType = SequenceTypeParser.parse(sequenceTypeText(ctx.sequenceType()), resolver);
                return new TreatExpr(node, seqType, loc(ctx));
            }
            return node;
        }

        @Override
        public XPathNode visitCastableExpr(XPath31Parser.CastableExprContext ctx) {
            XPathNode node = visit(ctx.castExpr());
            if (ctx.CASTABLE() != null && ctx.singleType() != null) {
                SingleType st = parseSingleType(ctx.singleType());
                return new CastableExpr(node, st, loc(ctx));
            }
            return node;
        }

        @Override
        public XPathNode visitCastExpr(XPath31Parser.CastExprContext ctx) {
            XPathNode node = visit(ctx.arrowExpr());
            if (ctx.CAST() != null && ctx.singleType() != null) {
                SingleType st = parseSingleType(ctx.singleType());
                return new CastExpr(node, st, loc(ctx));
            }
            return node;
        }

        private SingleType parseSingleType(XPath31Parser.SingleTypeContext ctx) {
            String typeName = ctx.eqName().getText().trim();
            String checkName = typeName;
            if (typeName.startsWith("Q{http://www.w3.org/2001/XMLSchema}")) {
                checkName = "xs:" + typeName.substring("Q{http://www.w3.org/2001/XMLSchema}".length());
            } else if (!typeName.startsWith("Q{") && typeName.contains(":")) {
                int colon = typeName.indexOf(':');
                String prefix = typeName.substring(0, colon);
                String local = typeName.substring(colon + 1);
                String uri = resolvePrefix(prefix);
                if ("http://www.w3.org/2001/XMLSchema".equals(uri)
                        || (uri == null && ("xs".equals(prefix) || "xsd".equals(prefix)))) {
                    if (uri != null) {
                        typeName = "Q{" + uri + "}" + local;
                    }
                    checkName = "xs:" + local;
                }
            }
            if ("xs:anyAtomicType".equals(checkName) || "anyAtomicType".equals(checkName)
                    || "xs:anySimpleType".equals(checkName) || "anySimpleType".equals(checkName)
                    || "xs:NOTATION".equals(checkName) || "NOTATION".equals(checkName)) {
                throw new XsltStaticError("XPST0080", "Target type of cast or castable cannot be " + typeName);
            }
            boolean allowsEmpty = ctx.QUESTION() != null;
            return new SingleType(typeName, allowsEmpty);
        }

        private BinaryOp parseCompOp(XPath31Parser.ComparisonExprContext ctx) {
            if (ctx.generalComp() != null) {
                String text = ctx.generalComp().getText();
                return switch (text) {
                    case "=" -> BinaryOp.EQ;
                    case "!=" -> BinaryOp.NE;
                    case "<" -> BinaryOp.LT;
                    case "<=" -> BinaryOp.LE;
                    case ">" -> BinaryOp.GT;
                    case ">=" -> BinaryOp.GE;
                    default -> throw new IllegalArgumentException("Unknown general comp: " + text);
                };
            }
            if (ctx.valueComp() != null) {
                String text = ctx.valueComp().getText();
                return switch (text) {
                    case "eq" -> BinaryOp.EQ_V;
                    case "ne" -> BinaryOp.NE_V;
                    case "lt" -> BinaryOp.LT_V;
                    case "le" -> BinaryOp.LE_V;
                    case "gt" -> BinaryOp.GT_V;
                    case "ge" -> BinaryOp.GE_V;
                    default -> throw new IllegalArgumentException("Unknown value comp: " + text);
                };
            }
            if (ctx.nodeComp() != null) {
                String text = ctx.nodeComp().getText();
                return switch (text) {
                    case "is" -> BinaryOp.IS;
                    case "<<" -> BinaryOp.NODE_BEFORE;
                    case ">>" -> BinaryOp.NODE_AFTER;
                    default -> throw new IllegalArgumentException("Unknown node comp: " + text);
                };
            }
            return BinaryOp.EQ;
        }

        @Override
        public XPathNode visitStringConcatExpr(XPath31Parser.StringConcatExprContext ctx) {
            XPathNode node = visit(ctx.rangeExpr(0));
            for (int i = 1; i < ctx.rangeExpr().size(); i++) {
                node = new BinaryExpr(BinaryOp.CONCAT, node, visit(ctx.rangeExpr(i)), node.location());
            }
            return node;
        }

        @Override
        public XPathNode visitRangeExpr(XPath31Parser.RangeExprContext ctx) {
            XPathNode node = visit(ctx.additiveExpr(0));
            if (ctx.TO() != null && ctx.additiveExpr().size() > 1) {
                return new BinaryExpr(BinaryOp.TO, node, visit(ctx.additiveExpr(1)), loc(ctx));
            }
            return node;
        }

        @Override
        public XPathNode visitAdditiveExpr(XPath31Parser.AdditiveExprContext ctx) {
            XPathNode node = visit(ctx.multiplicativeExpr(0));
            for (int i = 1; i < ctx.multiplicativeExpr().size(); i++) {
                String opText = ctx.getChild(2 * i - 1).getText();
                BinaryOp op = "+".equals(opText) ? BinaryOp.PLUS : BinaryOp.MINUS;
                node = new BinaryExpr(op, node, visit(ctx.multiplicativeExpr(i)), node.location());
            }
            return node;
        }

        @Override
        public XPathNode visitMultiplicativeExpr(XPath31Parser.MultiplicativeExprContext ctx) {
            XPathNode node = visit(ctx.unionExpr(0));
            for (int i = 1; i < ctx.unionExpr().size(); i++) {
                String opText = ctx.getChild(2 * i - 1).getText();
                BinaryOp op = switch (opText) {
                    case "*" -> BinaryOp.MULTIPLY;
                    case "div" -> BinaryOp.DIV;
                    case "idiv" -> BinaryOp.IDIV;
                    case "mod" -> BinaryOp.MOD;
                    default -> BinaryOp.MULTIPLY;
                };
                XPathSyntaxValidator.validateMultiplicativeLeft(op, ctx.unionExpr(i - 1));
                node = new BinaryExpr(op, node, visit(ctx.unionExpr(i)), node.location());
            }
            return node;
        }

        @Override
        public XPathNode visitUnionExpr(XPath31Parser.UnionExprContext ctx) {
            XPathNode node = visit(ctx.intersectExceptExpr(0));
            for (int i = 1; i < ctx.intersectExceptExpr().size(); i++) {
                node = new BinaryExpr(BinaryOp.UNION, node, visit(ctx.intersectExceptExpr(i)), node.location());
            }
            return node;
        }

        @Override
        public XPathNode visitIntersectExceptExpr(XPath31Parser.IntersectExceptExprContext ctx) {
            XPathNode node = visit(ctx.instanceOfExpr(0));
            for (int i = 1; i < ctx.instanceOfExpr().size(); i++) {
                String opText = ctx.getChild(2 * i - 1).getText();
                BinaryOp op = "intersect".equals(opText) ? BinaryOp.INTERSECT : BinaryOp.EXCEPT;
                node = new BinaryExpr(op, node, visit(ctx.instanceOfExpr(i)), node.location());
            }
            return node;
        }

        @Override
        public XPathNode visitArrowExpr(XPath31Parser.ArrowExprContext ctx) {
            XPathNode target = visit(ctx.unaryExpr());
            for (var arrowCall : ctx.arrowFunctionCall()) {
                String qName = arrowCall.eqName().getText();
                List<XPathNode> args = new ArrayList<>();
                if (arrowCall.argumentList() != null && arrowCall.argumentList().argument() != null) {
                    for (var arg : arrowCall.argumentList().argument()) {
                        args.add(visit(arg.exprSingle()));
                    }
                }
                FunctionCallExpr call = createFunctionCall(qName, args, loc(arrowCall));
                target = new ArrowExpr(target, call, loc(ctx));
            }
            return target;
        }

        @Override
        public XPathNode visitUnaryExpr(XPath31Parser.UnaryExprContext ctx) {
            XPathNode node = visit(ctx.valueExpr());
            if (ctx.children != null) {
                for (int i = ctx.children.size() - 2; i >= 0; i--) {
                    var child = ctx.getChild(i);
                    String t = child.getText();
                    if ("-".equals(t)) {
                        node = new UnaryExpr(UnaryOp.MINUS, node, loc(ctx));
                    } else if ("+".equals(t)) {
                        node = new UnaryExpr(UnaryOp.PLUS, node, loc(ctx));
                    }
                }
            }
            return node;
        }

        @Override
        public XPathNode visitSimpleMapExpr(XPath31Parser.SimpleMapExprContext ctx) {
            XPathNode node = visit(ctx.pathExpr(0));
            for (int i = 1; i < ctx.pathExpr().size(); i++) {
                node = new SimpleMapExpr(node, visit(ctx.pathExpr(i)), false, loc(ctx));
            }
            return node;
        }

        @Override
        public XPathNode visitPathExpr(XPath31Parser.PathExprContext ctx) {
            SourceLocation location = loc(ctx);
            boolean isAbsolute = ctx.SLASH() != null || ctx.SLASH_SLASH() != null;
            if (ctx.relativePathExpr() == null) {
                return new PathExpr(true, List.of(), location);
            }

            XPathNode rel = visit(ctx.relativePathExpr());
            List<StepExpr> steps = new ArrayList<>();

            if (ctx.SLASH_SLASH() != null) {
                steps.add(new StepExpr(Axis.DESCENDANT_OR_SELF, new KindTest(NodeKind.ANY), List.of(), location));
            }

            return prependRootSteps(isAbsolute, steps, rel, location);
        }

        private static XPathNode prependRootSteps(boolean isAbsolute, List<StepExpr> steps, XPathNode rel, SourceLocation location) {
            if (rel instanceof StepExpr step) {
                List<StepExpr> merged = new ArrayList<>(steps);
                merged.add(step);
                return new PathExpr(isAbsolute, merged, location);
            }
            if (rel instanceof PathExpr path && ((!isAbsolute && steps.isEmpty()) || (!path.isAbsolute() && path.initialExpr() == null))) {
                List<StepExpr> merged = new ArrayList<>(steps);
                merged.addAll(path.steps());
                return new PathExpr(isAbsolute || path.isAbsolute(), path.initialExpr(), merged, location);
            }
            if (rel instanceof SimpleMapExpr mapExpr && mapExpr.isSlash()) {
                if (!isAbsolute && steps.isEmpty()) {
                    return mapExpr;
                }
                XPathNode newLeft = prependRootSteps(isAbsolute, steps, mapExpr.left(), location);
                return new SimpleMapExpr(newLeft, mapExpr.right(), true, location);
            }
            if (!isAbsolute && steps.isEmpty()) {
                return rel;
            }
            return new SimpleMapExpr(new PathExpr(isAbsolute, steps, location), rel, true, location);
        }

        @Override
        public XPathNode visitRelativePathExpr(XPath31Parser.RelativePathExprContext ctx) {
            SourceLocation location = loc(ctx);
            XPathNode firstStep = visit(ctx.stepExpr(0));
            XPathNode initialExpr = null;
            List<StepExpr> steps = new ArrayList<>();

            int startIdx = 0;
            if (firstStep instanceof StepExpr s) {
                steps.add(s);
                startIdx = 1;
            } else if (firstStep instanceof de.lyca.dagny.compiler.xpath.ast.WildcardExpr wc) {
                steps.add(new StepExpr(Axis.CHILD, new WildcardTest(null), List.of(), firstStep.location()));
                startIdx = 1;
            } else if (firstStep instanceof PathExpr p && p.initialExpr() == null && !p.isAbsolute()) {
                steps.addAll(p.steps());
                startIdx = 1;
            } else {
                initialExpr = firstStep;
                startIdx = 1;
            }

            for (int i = startIdx; i < ctx.stepExpr().size(); i++) {
                if (i > 0 && "//".equals(ctx.getChild(2 * i - 1).getText())) {
                    steps.add(new StepExpr(Axis.DESCENDANT_OR_SELF, new KindTest(NodeKind.ANY), List.of(), loc(ctx.stepExpr(i))));
                }
                XPathNode stepNode = visit(ctx.stepExpr(i));
                if (stepNode instanceof StepExpr step) {
                    steps.add(step);
                } else if (stepNode instanceof PathExpr path && !path.isAbsolute() && path.initialExpr() == null) {
                    steps.addAll(path.steps());
                } else {
                    XPathNode currentPath;
                    if (initialExpr != null && steps.isEmpty()) {
                        currentPath = initialExpr;
                    } else if (initialExpr == null && steps.size() == 1) {
                        currentPath = steps.get(0);
                    } else {
                        currentPath = new PathExpr(false, initialExpr, steps, location);
                    }
                    initialExpr = new de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr(currentPath, stepNode, true, location);
                    steps = new ArrayList<>();
                }
            }
            if (initialExpr != null && steps.isEmpty()) {
                return initialExpr;
            }
            if (initialExpr == null && steps.size() == 1) {
                return steps.get(0);
            }
            return new PathExpr(false, initialExpr, steps, location);
        }

        @Override
        public XPathNode visitStepExpr(XPath31Parser.StepExprContext ctx) {
            if (ctx.axisStep() != null) {
                return visit(ctx.axisStep());
            }
            XPathNode node = visit(ctx.postfixExpr());
            if (node instanceof WildcardExpr) {
                return new StepExpr(Axis.CHILD, new WildcardTest(null), List.of(), loc(ctx));
            }
            return node;
        }

        @Override
        public XPathNode visitAxisStep(XPath31Parser.AxisStepContext ctx) {
            Axis axis;
            NodeTest nodeTest;

            if (ctx.forwardStep() != null) {
                var fwd = ctx.forwardStep();
                if (fwd.forwardAxis() != null) {
                    axis = parseAxis(fwd.forwardAxis().getText());
                    nodeTest = parseNodeTest(fwd.nodeTest(), axis);
                } else {
                    var abbrev = fwd.abbrevForwardStep();
                    if (abbrev.AT() != null) {
                        axis = Axis.ATTRIBUTE;
                    } else {
                        axis = Axis.CHILD;
                    }
                    nodeTest = parseNodeTest(abbrev.nodeTest(), axis);
                    if (axis == Axis.CHILD && nodeTest instanceof KindTest kt) {
                        if (kt.kind() == de.lyca.dagny.runtime.nodestore.NodeKind.ATTRIBUTE) axis = Axis.ATTRIBUTE;
                        else if (kt.kind() == de.lyca.dagny.runtime.nodestore.NodeKind.NAMESPACE) axis = Axis.NAMESPACE;
                        else if (kt.kind() == de.lyca.dagny.runtime.nodestore.NodeKind.DOCUMENT) axis = Axis.SELF;
                    }
                }
            } else {
                var rev = ctx.reverseStep();
                if (rev.reverseAxis() != null) {
                    axis = parseAxis(rev.reverseAxis().getText());
                    nodeTest = parseNodeTest(rev.nodeTest(), axis);
                } else {
                    axis = Axis.PARENT;
                    nodeTest = new KindTest(NodeKind.ANY);
                }
            }

            List<XPathNode> predicates = new ArrayList<>();
            for (var predCtx : ctx.predicate()) {
                predicates.add(visit(predCtx.expr()));
            }

            return new StepExpr(axis, nodeTest, predicates, loc(ctx));
        }

        private Axis parseAxis(String text) {
            String clean = text.replace("::", "").trim();
            return switch (clean) {
                case "child" -> Axis.CHILD;
                case "descendant" -> Axis.DESCENDANT;
                case "attribute" -> Axis.ATTRIBUTE;
                case "self" -> Axis.SELF;
                case "descendant-or-self" -> Axis.DESCENDANT_OR_SELF;
                case "following-sibling" -> Axis.FOLLOWING_SIBLING;
                case "following" -> Axis.FOLLOWING;
                case "namespace" -> Axis.NAMESPACE;
                case "parent" -> Axis.PARENT;
                case "ancestor" -> Axis.ANCESTOR;
                case "preceding-sibling" -> Axis.PRECEDING_SIBLING;
                case "preceding" -> Axis.PRECEDING;
                case "ancestor-or-self" -> Axis.ANCESTOR_OR_SELF;
                default -> throw new IllegalArgumentException("Unknown axis: " + text);
            };
        }

        private NodeTest parseNodeTest(XPath31Parser.NodeTestContext ctx, Axis axis) {
            if (ctx.nameTest() != null) {
                var nt = ctx.nameTest();
                if (nt.eqName() != null) {
                    String raw = nt.eqName().getText();
                    if (raw.startsWith("Q{")) {
                        int close = raw.indexOf('}');
                        String uri = raw.substring(2, close);
                        String local = raw.substring(close + 1);
                        return new NameTest(null, local, uri);
                    }
                    String[] parts = splitQName(raw);
                    String uri = null;
                    if (parts[0] == null) {
                        if (axis != Axis.ATTRIBUTE && axis != Axis.NAMESPACE && defaultElementNamespace != null && !defaultElementNamespace.isEmpty()) {
                            uri = defaultElementNamespace;
                        }
                    } else {
                        uri = resolvePrefix(parts[0]);
                    }
                    return new NameTest(parts[0], parts[1], uri);
                }
                String wildText = XPathSyntaxValidator.validatedWildcardText(nt.wildcard());
                if (wildText.startsWith("Q{") && wildText.endsWith("*")) {
                    int close = wildText.indexOf('}');
                    String uri = wildText.substring(2, close);
                    return new WildcardTest(null, null, uri);
                }
                if (wildText.startsWith("*:")) {
                    String local = wildText.substring(2);
                    return new WildcardTest(null, local, null);
                }
                if (wildText.endsWith(":*")) {
                    String prefix = wildText.substring(0, wildText.length() - 2);
                    String uri = resolvePrefix(prefix);
                    return new WildcardTest(prefix, null, uri);
                }
                return new WildcardTest(null, null, null);
            }
            if (ctx.kindTest() != null) {
                var kt = ctx.kindTest();
                if (kt.textTest() != null) return new KindTest(NodeKind.TEXT);
                if (kt.commentTest() != null) return new KindTest(NodeKind.COMMENT);
                if (kt.piTest() != null) {
                    var pit = kt.piTest();
                    String target = null;
                    if (pit.NCName() != null) {
                        target = pit.NCName().getText();
                    } else if (pit.StringLiteral() != null) {
                        String s = pit.StringLiteral().getText();
                        target = s.substring(1, s.length() - 1);
                    }
                    return new KindTest(NodeKind.PROCESSING_INSTRUCTION, target, null);
                }
                if (kt.namespaceNodeTest() != null) return new KindTest(NodeKind.NAMESPACE);
                if (kt.elementTest() != null) {
                    var et = kt.elementTest();
                    String name = et.elementNameOrWildcard() != null ? et.elementNameOrWildcard().getText() : null;
                    String typeName = et.typeName() != null ? et.typeName().getText() : null;
                    return new KindTest(NodeKind.ELEMENT, name, typeName);
                }
                if (kt.schemaElementTest() != null) {
                    String name = kt.schemaElementTest().eqName().getText();
                    return new KindTest(NodeKind.ELEMENT, name, null, true);
                }
                if (kt.attributeTest() != null) {
                    var at = kt.attributeTest();
                    String name = at.attribNameOrWildcard() != null ? at.attribNameOrWildcard().getText() : null;
                    String typeName = at.typeName() != null ? at.typeName().getText() : null;
                    return new KindTest(NodeKind.ATTRIBUTE, name, typeName);
                }
                if (kt.schemaAttributeTest() != null) {
                    String name = kt.schemaAttributeTest().eqName().getText();
                    return new KindTest(NodeKind.ATTRIBUTE, name, null, true);
                }
                if (kt.documentTest() != null) {
                    var dt = kt.documentTest();
                    if (dt.elementTest() != null) {
                        var et = dt.elementTest();
                        String name = et.elementNameOrWildcard() != null ? et.elementNameOrWildcard().getText() : null;
                        String typeName = et.typeName() != null ? et.typeName().getText() : null;
                        return new KindTest(NodeKind.DOCUMENT, new KindTest(NodeKind.ELEMENT, name, typeName));
                    }
                    if (dt.schemaElementTest() != null) {
                        String name = dt.schemaElementTest().eqName().getText();
                        return new KindTest(NodeKind.DOCUMENT, new KindTest(NodeKind.ELEMENT, name, null, true));
                    }
                    return new KindTest(NodeKind.DOCUMENT);
                }
                if (kt.anyKindTest() != null) return new KindTest(NodeKind.ANY);
                return new KindTest(NodeKind.ANY);
            }
            return new WildcardTest(null);
        }

        @Override
        public XPathNode visitPrimaryExpr(XPath31Parser.PrimaryExprContext ctx) {
            SourceLocation location = loc(ctx);
            if (ctx.literal() != null) {
                return visit(ctx.literal());
            }
            if (ctx.varRef() != null) {
                String qName = ctx.varRef().varName().eqName().getText();
                if (qName.startsWith("Q{")) {
                    int close = qName.indexOf('}');
                    if (close != -1) {
                        String uri = qName.substring(2, close);
                        String local = qName.substring(close + 1);
                        return new VariableRefExpr(null, uri, local, location);
                    }
                }
                String[] parts = splitQName(qName);
                String pfx = parts[0];
                String uri = (pfx != null && namespaces != null) ? namespaces.get(pfx) : null;
                return new VariableRefExpr(pfx, uri, parts[1], location);
            }
            if (ctx.contextItemExpr() != null) {
                return new ContextItemExpr(location);
            }
            if (ctx.functionItemExpr() != null) {
                return visit(ctx.functionItemExpr());
            }
            if (ctx.functionCall() != null) {
                String qName = ctx.functionCall().functionEQName().getText();
                List<XPathNode> args = new ArrayList<>();
                if (ctx.functionCall().argumentList() != null && ctx.functionCall().argumentList().argument() != null) {
                    for (var arg : ctx.functionCall().argumentList().argument()) {
                        if (arg.QUESTION() != null) {
                            args.add(new ArgumentPlaceholder(loc(arg)));
                        } else {
                            args.add(visit(arg.exprSingle()));
                        }
                    }
                }
                return createFunctionCall(qName, args, location);
            }
            if (ctx.mapConstructor() != null) {
                List<MapEntry> entries = new ArrayList<>();
                for (var entryCtx : ctx.mapConstructor().mapEntry()) {
                    XPathNode k = visit(entryCtx.exprSingle(0));
                    XPathNode v = visit(entryCtx.exprSingle(1));
                    entries.add(new MapEntry(k, v));
                }
                return new MapConstructorExpr(entries, location);
            }
            if (ctx.arrayConstructor() != null) {
                var ac = ctx.arrayConstructor();
                if (ac.LBRACKET() != null) {
                    List<XPathNode> items = new ArrayList<>();
                    for (var itemCtx : ac.exprSingle()) {
                        items.add(visit(itemCtx));
                    }
                    return new ArrayConstructorExpr(items, false, location);
                } else {
                    XPathNode inner = ac.expr() != null ? visit(ac.expr()) : null;
                    return new ArrayConstructorExpr(inner != null ? List.of(inner) : List.of(), true, location);
                }
            }
            if (ctx.parenthesizedExpr() != null) {
                if (ctx.parenthesizedExpr().expr() == null) {
                    return new EmptySequenceExpr(location);
                }
                return visit(ctx.parenthesizedExpr().expr());
            }
            if (ctx.unaryLookup() != null) {
                XPathNode key = parseKeySpecifier(ctx.unaryLookup().keySpecifier());
                return new LookupExpr(new ContextItemExpr(location), key, location);
            }
            return super.visitPrimaryExpr(ctx);
        }

        @Override
        public XPathNode visitNamedFunctionRef(XPath31Parser.NamedFunctionRefContext ctx) {
            String name = XPathSyntaxValidator.validatedNamedFunctionRefName(ctx);
            int arity = Integer.parseInt(ctx.IntegerLiteral().getText());
            return new NamedFunctionRefExpr(name, arity, loc(ctx), null, namespaces);
        }

        @Override
        public XPathNode visitInlineFunctionExpr(XPath31Parser.InlineFunctionExprContext ctx) {
            java.util.function.Function<String, String> resolver = prefix -> {
                if (prefix == null || prefix.isEmpty()) {
                    return defaultElementNamespace;
                }
                return namespaces != null ? namespaces.get(prefix) : null;
            };
            List<String> paramNames = new ArrayList<>();
            List<SequenceType> paramTypes = new ArrayList<>();
            if (ctx.param() != null) {
                for (var p : ctx.param()) {
                    paramNames.add(p.eqName().getText());
                    if (p.sequenceType() != null) {
                        paramTypes.add(SequenceTypeParser.parse(sequenceTypeText(p.sequenceType()), resolver));
                    } else {
                        paramTypes.add(SequenceType.ANY);
                    }
                }
            }
            SequenceType returnType = ctx.sequenceType() != null
                    ? SequenceTypeParser.parse(sequenceTypeText(ctx.sequenceType()), resolver)
                    : null;
            XPathNode body = ctx.enclosedExpr().expr() != null ? visit(ctx.enclosedExpr().expr()) : null;
            return new InlineFunctionExpr(paramNames, paramTypes, returnType, body, loc(ctx));
        }

        @Override
        public XPathNode visitFunctionItemExpr(XPath31Parser.FunctionItemExprContext ctx) {
            if (ctx.namedFunctionRef() != null) return visit(ctx.namedFunctionRef());
            if (ctx.inlineFunctionExpr() != null) return visit(ctx.inlineFunctionExpr());
            return super.visitFunctionItemExpr(ctx);
        }

        @Override
        public XPathNode visitPostfixExpr(XPath31Parser.PostfixExprContext ctx) {
            XPathNode node = visit(ctx.primaryExpr());
            for (int i = 1; i < ctx.getChildCount(); i++) {
                var child = ctx.getChild(i);
                if (child instanceof XPath31Parser.ArgumentListContext argListCtx) {
                    List<XPathNode> args = new ArrayList<>();
                    if (argListCtx.argument() != null) {
                        for (var arg : argListCtx.argument()) {
                            if (arg.QUESTION() != null) {
                                args.add(new ArgumentPlaceholder(loc(arg)));
                            } else {
                                args.add(visit(arg.exprSingle()));
                            }
                        }
                    }
                    node = new DynamicFunctionCallExpr(node, args, loc(argListCtx));
                } else if (child instanceof XPath31Parser.LookupContext lookupCtx) {
                    XPathNode key = parseKeySpecifier(lookupCtx.keySpecifier());
                    node = new LookupExpr(node, key, loc(lookupCtx));
                } else if (child instanceof XPath31Parser.PredicateContext predCtx) {
                    XPathNode pred = visit(predCtx.expr());
                    if (node instanceof StepExpr step) {
                        List<XPathNode> newPreds = new ArrayList<>(step.predicates());
                        newPreds.add(pred);
                        node = new StepExpr(step.axis(), step.nodeTest(), newPreds, step.location());
                    } else if (node instanceof de.lyca.dagny.compiler.xpath.ast.FilterExpr filter) {
                        List<XPathNode> newPreds = new ArrayList<>(filter.predicates());
                        newPreds.add(pred);
                        node = new de.lyca.dagny.compiler.xpath.ast.FilterExpr(filter.expr(), newPreds, filter.location());
                    } else {
                        node = new de.lyca.dagny.compiler.xpath.ast.FilterExpr(node, List.of(pred), loc(predCtx));
                    }
                }
            }
            return node;
        }

        private XPathNode parseKeySpecifier(XPath31Parser.KeySpecifierContext ctx) {
            SourceLocation location = loc(ctx);
            if (ctx == null) return new LiteralExpr(StringValue.of(""), location);
            if (ctx.localPart() != null) {
                return new LiteralExpr(StringValue.of(ctx.localPart().getText()), location);
            }
            if (ctx.IntegerLiteral() != null) {
                return new LiteralExpr(IntegerItem.of(ctx.IntegerLiteral().getText()), location);
            }
            if (ctx.STAR() != null) {
                return new WildcardExpr(location);
            }
            if (ctx.parenthesizedExpr() != null) {
                if (ctx.parenthesizedExpr().expr() != null) {
                    return visit(ctx.parenthesizedExpr().expr());
                }
                return new EmptySequenceExpr(location);
            }
            return new LiteralExpr(StringValue.of(ctx.getText()), location);
        }

        @Override
        public XPathNode visitLiteral(XPath31Parser.LiteralContext ctx) {
            SourceLocation location = loc(ctx);
            if (ctx.IntegerLiteral() != null) {
                return new LiteralExpr(IntegerItem.of(ctx.IntegerLiteral().getText()), location);
            }
            if (ctx.DecimalLiteral() != null) {
                return new LiteralExpr(DecimalValue.of(ctx.DecimalLiteral().getText()), location);
            }
            if (ctx.DoubleLiteral() != null) {
                return new LiteralExpr(DoubleValue.of(Double.parseDouble(ctx.DoubleLiteral().getText())), location);
            }
            if (ctx.StringLiteral() != null) {
                String raw = ctx.StringLiteral().getText();
                char delimiter = raw.charAt(0);
                String unquoted = raw.substring(1, raw.length() - 1);
                if (delimiter == '\'') {
                    unquoted = unquoted.replace("''", "'");
                } else if (delimiter == '"') {
                    unquoted = unquoted.replace("\"\"", "\"");
                }
                return new LiteralExpr(StringValue.of(unquoted), location);
            }
            return super.visitLiteral(ctx);
        }

        private FunctionCallExpr createFunctionCall(String qName, List<XPathNode> args, SourceLocation location) {
            if (qName.startsWith("Q{")) {
                int close = qName.indexOf('}');
                if (close != -1) {
                    String uri = qName.substring(2, close);
                    String local = qName.substring(close + 1);
                    return new FunctionCallExpr(null, local, args, uri, location, null,
                            effectiveFnNamespaces(uri, null, local));
                }
            }
            int colon = qName.indexOf(':');
            if (colon > 0) {
                String prefix = qName.substring(0, colon);
                String local = qName.substring(colon + 1);
                String uri = resolvePrefix(prefix);
                return new FunctionCallExpr(prefix, local, args, uri, location, null,
                        effectiveFnNamespaces(uri, prefix, local));
            }
            return new FunctionCallExpr(null, qName, args, null, location, null, namespaces);
        }

        private java.util.Map<String, String> effectiveFnNamespaces(String uri, String prefix, String local) {
            boolean isXsQName = "QName".equals(local)
                    && ("http://www.w3.org/2001/XMLSchema".equals(uri)
                        || (uri == null && ("xs".equals(prefix) || "xsd".equals(prefix))));
            if (!isXsQName) {
                return namespaces;
            }
            java.util.Map<String, String> copy = namespaces != null ? new java.util.HashMap<>(namespaces) : new java.util.HashMap<>();
            copy.put("", defaultElementNamespace != null ? defaultElementNamespace : "");
            return java.util.Collections.unmodifiableMap(copy);
        }

        private static String sequenceTypeText(XPath31Parser.SequenceTypeContext ctx) {
            Token start = ctx.getStart();
            Token stop = ctx.getStop();
            if (start == null || stop == null) return ctx.getText();
            return start.getInputStream().getText(org.antlr.v4.runtime.misc.Interval.of(start.getStartIndex(), stop.getStopIndex()));
        }

        private static String[] splitQName(String qName) {
            if (qName.startsWith("Q{")) {
                int close = qName.indexOf('}');
                if (close != -1) {
                    return new String[]{qName.substring(2, close), qName.substring(close + 1)};
                }
            }
            int colon = qName.indexOf(':');
            if (colon > 0) {
                return new String[]{qName.substring(0, colon), qName.substring(colon + 1)};
            }
            return new String[]{null, qName};
        }
    }
}
