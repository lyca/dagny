// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.MapEntry;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.error.StaticError;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Static validation rules for XSLT match patterns (syntax constraints, permitted axes/operators,
 * disallowed functions, and pattern variable scoping).
 */
final class PatternStaticChecker {

    private static final Pattern SLASH_PREDICATE = Pattern.compile("^/\\s*\\[.*");
    private static final Pattern SLASH_KEY = Pattern.compile("^/\\s*key\\s*\\(.*");
    private static final Pattern SLASH_ID = Pattern.compile("^/\\s*id\\s*\\(.*");
    private static final Pattern SLASH_DOC = Pattern.compile("^/\\s*doc\\s*\\(.*");
    private static final Pattern SLASH_ELEMENT_WITH_ID = Pattern.compile("^/\\s*element-with-id\\s*\\(.*");
    private static final Pattern PAREN_DOT_PREDICATE = Pattern.compile("^\\(\\s*\\.\\[.*\\)\\s*$");
    private static final Pattern DOT_PREDICATE = Pattern.compile("^\\.\\s*\\[.*");

    private PatternStaticChecker() {}

    private static boolean containsUnquotedBrace(String s) {
        if (s == null) return false;
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inSingle) {
                if (c == '\'') inSingle = false;
            } else if (inDouble) {
                if (c == '"') inDouble = false;
            } else if (c == '\'') {
                inSingle = true;
            } else if (c == '"') {
                inDouble = true;
            } else if (c == '{') {
                if (i > 0 && s.charAt(i - 1) == 'Q') {
                    int close = s.indexOf('}', i);
                    if (close != -1) {
                        i = close;
                        continue;
                    }
                }
                return true;
            } else if (c == '}') {
                return true;
            }
        }
        return false;
    }

    static void validatePatternStaticWhole(String match, boolean isXslt30) {
        String uncommented = XPathParser.stripComments(match);
        if (containsUnquotedBrace(uncommented)) {
            throw new StaticError("XTSE0340", "Unquoted curly brace in match pattern: " + match);
        }
        String trimmed = uncommented.trim();
        if (trimmed.startsWith("/")) {
            if (trimmed.startsWith("/[") || SLASH_PREDICATE.matcher(trimmed).matches()) {
                throw new StaticError("XTSE0340", "/ followed by predicate is not allowed in match patterns: " + match);
            }
            if (trimmed.startsWith("/key(") || SLASH_KEY.matcher(trimmed).matches()
                    || trimmed.startsWith("/id(") || SLASH_ID.matcher(trimmed).matches()
                    || trimmed.startsWith("/doc(") || SLASH_DOC.matcher(trimmed).matches()
                    || trimmed.startsWith("/element-with-id(") || SLASH_ELEMENT_WITH_ID.matcher(trimmed).matches()) {
                throw new StaticError("XTSE0340", "/ followed by function is not allowed in match patterns: " + match);
            }
        }
        String outsidePreds = stripPredicates(trimmed);
        if (outsidePreds.equals("/..") || outsidePreds.startsWith("/../") || outsidePreds.contains("/..") || outsidePreds.contains("..") || outsidePreds.contains("parent::")) {
            throw new StaticError("XTSE0340", "Parent axis '..' is not allowed in match patterns: " + match);
        }
        if (trimmed.startsWith("(") && PAREN_DOT_PREDICATE.matcher(trimmed).matches()) {
            throw new StaticError("XTSE0340", "Predicate pattern cannot be parenthesized: " + match);
        }
        if (trimmed.contains("|") || trimmed.contains("union")) {
            List<String> branches = LoaderUtils.splitUnionPatterns(match);
            if (branches.size() > 1) {
                for (String b : branches) {
                    String bt = b.trim();
                    if (bt.startsWith(".") && (bt.startsWith(".[") || DOT_PREDICATE.matcher(bt).matches())) {
                        throw new StaticError("XTSE0340", "Predicate pattern cannot be combined with union operator: " + match);
                    }
                }
            }
        }
    }

    private static String stripPredicates(String s) {
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\'' && !inDoubleQuote) {
                inSingleQuote = !inSingleQuote;
                if (depth == 0) sb.append('\'');
                continue;
            } else if (ch == '"' && !inSingleQuote) {
                inDoubleQuote = !inDoubleQuote;
                if (depth == 0) sb.append('"');
                continue;
            } else if (!inSingleQuote && !inDoubleQuote) {
                if (ch == '[') { depth++; continue; }
                else if (ch == ']') { depth--; continue; }
            }
            if (depth == 0) {
                if (inSingleQuote || inDoubleQuote) {
                    sb.append(' ');
                } else {
                    sb.append(ch);
                }
            }
        }
        return sb.toString();
    }

    static void validateMatchPatternAst(XPathNode patternAst, boolean isXslt30) {
        if (patternAst == null) return;
        if (patternAst instanceof LiteralExpr || patternAst instanceof UnaryExpr
                || patternAst instanceof IfExpr || patternAst instanceof ForExpr || patternAst instanceof LetExpr
                || patternAst instanceof QuantifiedExpr || patternAst instanceof MapConstructorExpr
                || patternAst instanceof ArrayConstructorExpr || patternAst instanceof SequenceConstructorExpr) {
            throw new StaticError("XTSE0340", "Invalid expression in match pattern: " + patternAst);
        }
        if (patternAst instanceof SimpleMapExpr map) {
            validateMatchPatternAst(map.left(), isXslt30);
            validateMatchPatternAst(map.right(), isXslt30);
            return;
        }
        if (patternAst instanceof BinaryExpr bin) {
            boolean allowed = bin.op() == BinaryOp.UNION || (isXslt30 && (bin.op() == BinaryOp.INTERSECT || bin.op() == BinaryOp.EXCEPT));
            if (!allowed) {
                throw new StaticError("XTSE0340", "Operator " + bin.op() + " is not permitted in match pattern: " + patternAst);
            }
            validateMatchPatternAst(bin.left(), isXslt30);
            validateMatchPatternAst(bin.right(), isXslt30);
            return;
        }
        if (patternAst instanceof PathExpr path) {
            if (path.initialExpr() != null) {
                validateMatchPatternAst(path.initialExpr(), isXslt30);
            }
            for (StepExpr step : path.steps()) {
                Axis axis = step.axis();
                if (axis == Axis.PARENT || axis == Axis.ANCESTOR || axis == Axis.ANCESTOR_OR_SELF
                        || axis == Axis.FOLLOWING || axis == Axis.FOLLOWING_SIBLING
                        || axis == Axis.PRECEDING || axis == Axis.PRECEDING_SIBLING) {
                    throw new StaticError("XTSE0340", "Axis " + axis + " is not permitted in match pattern: " + patternAst);
                }
            }
        }
        if (patternAst instanceof StepExpr step) {
            Axis axis = step.axis();
            if (axis == Axis.PARENT || axis == Axis.ANCESTOR || axis == Axis.ANCESTOR_OR_SELF
                    || axis == Axis.FOLLOWING || axis == Axis.FOLLOWING_SIBLING
                    || axis == Axis.PRECEDING || axis == Axis.PRECEDING_SIBLING) {
                throw new StaticError("XTSE0340", "Axis " + axis + " is not permitted in match pattern: " + patternAst);
            }
        }
        FunctionCallExpr fnCall = null;
        if (patternAst instanceof FunctionCallExpr fn) {
            fnCall = fn;
        } else if (patternAst instanceof PathExpr path && path.initialExpr() instanceof FunctionCallExpr fn) {
            fnCall = fn;
        }
        if (fnCall != null) {
            String name = fnCall.localName();
            if (!Set.of("doc", "id", "element-with-id", "key", "root").contains(name)) {
                throw new StaticError("XTSE0340", "Function " + name + "() is not permitted at the start of a pattern");
            }
            if ("key".equals(name) && fnCall.arguments().size() >= 2) {
                XPathNode arg2 = fnCall.arguments().get(1);
                if (!(arg2 instanceof LiteralExpr || arg2 instanceof VariableRefExpr)) {
                    throw new StaticError("XTSE0340", "Second argument of key() in match pattern must be a literal or variable reference: " + patternAst);
                }
            }
            if ("id".equals(name) && !fnCall.arguments().isEmpty()) {
                XPathNode arg1 = fnCall.arguments().get(0);
                if (!(arg1 instanceof LiteralExpr || arg1 instanceof VariableRefExpr)) {
                    throw new StaticError("XTSE0340", "First argument of id() in match pattern must be a literal or variable reference: " + patternAst);
                }
            }
        }
    }

    static void checkPatternFunctionsOnly(XPathNode node) {
        checkPatternVariables(node, Set.of(), Set.of(), false);
    }

    static void checkPatternVariables(XPathNode node, Set<String> declaredGlobals, Set<String> localScope) {
        checkPatternVariables(node, declaredGlobals, localScope, true);
    }

    private static void checkPatternVariables(XPathNode node, Set<String> declaredGlobals, Set<String> localScope, boolean checkVariableRefs) {
        if (node == null) return;
        if (node instanceof VariableRefExpr varRef) {
            if (!checkVariableRefs) return;
            String name = varRef.name();
            String local = varRef.localName();
            if (!localScope.contains(name) && !localScope.contains(local) &&
                !declaredGlobals.contains(name) && !declaredGlobals.contains(local)) {
                throw new StaticError(StaticError.XPST0008, varRef.location(), "Variable $" + name + " used in pattern is not declared as a global variable");
            }
            return;
        }
        if (node instanceof ForExpr forExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (ForExpr.ForBinding b : forExpr.bindings()) {
                checkPatternVariables(b.inExpr(), declaredGlobals, currentScope, checkVariableRefs);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkPatternVariables(forExpr.returnExpr(), declaredGlobals, currentScope, checkVariableRefs);
            return;
        }
        if (node instanceof LetExpr letExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (LetExpr.LetBinding b : letExpr.bindings()) {
                checkPatternVariables(b.assignExpr(), declaredGlobals, currentScope, checkVariableRefs);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkPatternVariables(letExpr.returnExpr(), declaredGlobals, currentScope, checkVariableRefs);
            return;
        }
        if (node instanceof QuantifiedExpr quantExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (QuantifiedExpr.QuantBinding b : quantExpr.bindings()) {
                checkPatternVariables(b.inExpr(), declaredGlobals, currentScope, checkVariableRefs);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkPatternVariables(quantExpr.satisfiesExpr(), declaredGlobals, currentScope, checkVariableRefs);
            return;
        }
        if (node instanceof BinaryExpr bin) {
            checkPatternVariables(bin.left(), declaredGlobals, localScope, checkVariableRefs);
            checkPatternVariables(bin.right(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof UnaryExpr unary) {
            checkPatternVariables(unary.operand(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof FilterExpr filter) {
            checkPatternVariables(filter.expr(), declaredGlobals, localScope, checkVariableRefs);
            for (XPathNode p : filter.predicates()) {
                checkPatternVariables(p, declaredGlobals, localScope, checkVariableRefs);
            }
            return;
        }
        if (node instanceof StepExpr step) {
            for (XPathNode p : step.predicates()) {
                checkPatternVariables(p, declaredGlobals, localScope, checkVariableRefs);
            }
            return;
        }
        if (node instanceof PathExpr path) {
            if (path.initialExpr() != null) {
                checkPatternVariables(path.initialExpr(), declaredGlobals, localScope, checkVariableRefs);
            }
            for (StepExpr s : path.steps()) {
                checkPatternVariables(s, declaredGlobals, localScope, checkVariableRefs);
            }
            return;
        }
        if (node instanceof FunctionCallExpr fn) {
            String fname = fn.localName();
            if ("current-merge-group".equals(fname)) {
                throw new StaticError("XTSE3470", "current-merge-group() cannot be used within a pattern");
            }
            if ("current-merge-key".equals(fname)) {
                throw new StaticError("XTSE3500", "current-merge-key() cannot be used within a pattern");
            }
            if ("current-group".equals(fname)) {
                throw new StaticError("XTSE1060", "current-group() cannot be used within a pattern");
            }
            if ("current-grouping-key".equals(fname)) {
                throw new StaticError("XTSE1070", "current-grouping-key() cannot be used within a pattern");
            }
            for (XPathNode arg : fn.arguments()) {
                checkPatternVariables(arg, declaredGlobals, localScope, checkVariableRefs);
            }
            return;
        }
        if (node instanceof IfExpr ifExpr) {
            checkPatternVariables(ifExpr.condition(), declaredGlobals, localScope, checkVariableRefs);
            checkPatternVariables(ifExpr.thenExpr(), declaredGlobals, localScope, checkVariableRefs);
            checkPatternVariables(ifExpr.elseExpr(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof SequenceConstructorExpr seq) {
            for (XPathNode itm : seq.items()) {
                checkPatternVariables(itm, declaredGlobals, localScope, checkVariableRefs);
            }
            return;
        }
        if (node instanceof CastExpr c) {
            checkPatternVariables(c.expr(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof CastableExpr c) {
            checkPatternVariables(c.expr(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof TreatExpr t) {
            checkPatternVariables(t.expr(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof InstanceOfExpr inst) {
            checkPatternVariables(inst.expr(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof ArrowExpr arrow) {
            checkPatternVariables(arrow.target(), declaredGlobals, localScope, checkVariableRefs);
            checkPatternVariables(arrow.functionCall(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof SimpleMapExpr sm) {
            checkPatternVariables(sm.left(), declaredGlobals, localScope, checkVariableRefs);
            checkPatternVariables(sm.right(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof LookupExpr lk) {
            checkPatternVariables(lk.target(), declaredGlobals, localScope, checkVariableRefs);
            checkPatternVariables(lk.keySpecifier(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof MapConstructorExpr map) {
            for (MapEntry entry : map.entries()) {
                checkPatternVariables(entry.key(), declaredGlobals, localScope, checkVariableRefs);
                checkPatternVariables(entry.value(), declaredGlobals, localScope, checkVariableRefs);
            }
            return;
        }
        if (node instanceof ArrayConstructorExpr arr) {
            for (XPathNode item : arr.items()) {
                checkPatternVariables(item, declaredGlobals, localScope, checkVariableRefs);
            }
        }
    }
}
