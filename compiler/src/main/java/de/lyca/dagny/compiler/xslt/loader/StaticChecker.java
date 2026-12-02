// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.CallTemplateInstruction;
import de.lyca.dagny.compiler.xslt.model.CharacterMapDefinition;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyInstruction;
import de.lyca.dagny.compiler.xslt.model.DecimalFormatDefinition;
import de.lyca.dagny.compiler.xslt.model.ElementInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.OutputDefinition;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WhitespaceRule;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.XsltStaticError;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class StaticChecker {

    public void validateDeclaredModes(boolean isDeclaredModesRequired, String defaultMode, Set<String> declaredModeNames) {
        DeclarationStaticChecker.validateDeclaredModes(isDeclaredModesRequired, defaultMode, declaredModeNames);
    }

    public void validateUseAccumulators(List<RawModeDeclaration> allRawModes, Set<String> declaredAccumulators, List<AccumulatorDefinition> accumulators) {
        DeclarationStaticChecker.validateUseAccumulators(allRawModes, declaredAccumulators, accumulators);
    }

    public void validateDuplicateAccumulators(List<AccumulatorDefinition> accumulators) {
        DeclarationStaticChecker.validateDuplicateAccumulators(accumulators);
    }

    public void validateNoCircularCharacterMaps(List<CharacterMapDefinition> maps) {
        DeclarationStaticChecker.validateNoCircularCharacterMaps(maps);
    }

    public void validateDuplicateCharacterMaps(List<CharacterMapDefinition> maps) {
        DeclarationStaticChecker.validateDuplicateCharacterMaps(maps);
    }

    public void validateCharacterMapReferences(List<CharacterMapDefinition> maps, List<OutputDefinition> outputs) {
        DeclarationStaticChecker.validateCharacterMapReferences(maps, outputs);
    }

    public void validateOutputDeclarations(List<OutputDefinition> outputs) {
        DeclarationStaticChecker.validateOutputDeclarations(outputs);
    }

    public void validateWhitespaceRules(List<WhitespaceRule> rules) {
        DeclarationStaticChecker.validateWhitespaceRules(rules);
    }

    public void validateAttributeSetReferences(List<AttributeSetDefinition> attributeSets, List<TemplateRule> templates, List<FunctionDefinition> functions, List<VariableInstruction> variables) {
        DeclarationStaticChecker.validateAttributeSetReferences(attributeSets, templates, functions, variables);
    }

    public void validateNoCircularAttributeSets(List<AttributeSetDefinition> attributeSets) {
        DeclarationStaticChecker.validateNoCircularAttributeSets(attributeSets);
    }

    public void validateDecimalFormats(List<DecimalFormatDefinition> dfs) {
        DeclarationStaticChecker.validateDecimalFormats(dfs);
    }

    public void validateCallTemplates(List<TemplateRule> templates, List<FunctionDefinition> functions, boolean isPackage) {
        TemplateAndFunctionStaticChecker.validateCallTemplates(templates, functions, isPackage);
    }

    public static void validatePatternStaticWhole(String match, boolean isXslt30, Object unused) {
        PatternStaticChecker.validatePatternStaticWhole(match, isXslt30);
    }

    public static void validatePatternStaticWhole(String match, boolean isXslt30) {
        PatternStaticChecker.validatePatternStaticWhole(match, isXslt30);
    }

    public static void validateMatchPatternAst(XPathNode patternAst, Object unused) {
        PatternStaticChecker.validateMatchPatternAst(patternAst, true);
    }

    public static void validateMatchPatternAst(XPathNode patternAst) {
        PatternStaticChecker.validateMatchPatternAst(patternAst, true);
    }

    public static void validateMatchPatternAst(XPathNode patternAst, boolean isXslt30) {
        PatternStaticChecker.validateMatchPatternAst(patternAst, isXslt30);
    }

    public static void checkPatternFunctionsOnly(XPathNode node) {
        PatternStaticChecker.checkPatternFunctionsOnly(node);
    }

    public static void checkPatternVariables(XPathNode node, Set<String> declaredGlobals, Set<String> localScope) {
        PatternStaticChecker.checkPatternVariables(node, declaredGlobals, localScope);
    }

    public void validatePatternVariables(List<TemplateRule> templates, List<KeyDefinition> keys, List<AccumulatorDefinition> accumulators, List<VariableInstruction> globalVariables, Set<String> visibleFunctions) {
        TemplateAndFunctionStaticChecker.validatePatternVariables(templates, keys, accumulators, globalVariables, visibleFunctions);
    }

    public void validatePatternVariables(List<TemplateRule> templates, List<KeyDefinition> keys, List<VariableInstruction> globalVariables, Set<String> visibleFunctions) {
        TemplateAndFunctionStaticChecker.validatePatternVariables(templates, keys, null, globalVariables, visibleFunctions);
    }

    public void checkNoPrivateInInstructions(
            List<XsltInstruction> instructions,
            Map<String, String> nsMap,
            Set<String> localTemplates,
            Set<String> localFunctions,
            Set<String> localVariables,
            Set<String> localAttributeSets,
            ParseContext context) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof CallTemplateInstruction ct) {
                int colon = ct.name() != null ? ct.name().indexOf(':') : -1;
                String uri = (colon > 0 && nsMap != null) ? nsMap.get(ct.name().substring(0, colon)) : null;
                String local = colon > 0 ? ct.name().substring(colon + 1) : ct.name();
                String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local : null;
                boolean isLocalTpl = localTemplates.contains(ct.name()) || (eq != null && localTemplates.contains(eq)) || (uri == null && localTemplates.contains(local));
                if (!isLocalTpl) {
                    if ((eq != null && context.usedPackagePrivateTemplates().contains(eq)) ||
                        context.usedPackagePrivateTemplates().contains(ct.name()) ||
                        (uri == null && context.usedPackagePrivateTemplates().contains(local))) {
                        throw new XsltStaticError("XTSE0650", "Cannot call private template of used package: " + ct.name());
                    }
                }
                if (ct.withParams() != null) {
                    for (WithParamInstruction wp : ct.withParams()) {
                        checkNoPrivateInXPath(wp.selectAst(), nsMap, localFunctions, localVariables, context);
                    }
                }
            } else if (inst instanceof ValueOfInstruction val) {
                checkNoPrivateInXPath(val.selectAst(), nsMap, localFunctions, localVariables, context);
            } else if (inst instanceof SequenceInstruction seq) {
                checkNoPrivateInXPath(seq.selectAst(), nsMap, localFunctions, localVariables, context);
            } else if (inst instanceof VariableInstruction var) {
                checkNoPrivateInXPath(var.selectAst(), nsMap, localFunctions, localVariables, context);
                checkNoPrivateInInstructions(var.body(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            } else if (inst instanceof IfInstruction ifi) {
                checkNoPrivateInXPath(ifi.testAst(), nsMap, localFunctions, localVariables, context);
                checkNoPrivateInInstructions(ifi.body(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            } else if (inst instanceof ChooseInstruction ch) {
                for (var wc : ch.whenClauses()) {
                    checkNoPrivateInXPath(wc.testAst(), nsMap, localFunctions, localVariables, context);
                    checkNoPrivateInInstructions(wc.body(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
                }
                checkNoPrivateInInstructions(ch.otherwise(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            } else if (inst instanceof ForEachInstruction fe) {
                checkNoPrivateInXPath(fe.selectAst(), nsMap, localFunctions, localVariables, context);
                checkNoPrivateInInstructions(fe.body(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            } else if (inst instanceof ElementInstruction el) {
                checkNoPrivateAttributeSets(el.useAttributeSets(), nsMap, localAttributeSets, context);
                checkNoPrivateInInstructions(el.children(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            } else if (inst instanceof LiteralResultElement lre) {
                checkNoPrivateAttributeSets(lre.useAttributeSets(), nsMap, localAttributeSets, context);
                checkNoPrivateInInstructions(lre.children(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            } else if (inst instanceof CopyInstruction cp) {
                checkNoPrivateAttributeSets(cp.useAttributeSets(), nsMap, localAttributeSets, context);
                checkNoPrivateInInstructions(cp.children(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            }
        }
    }

    private static void checkNoPrivateAttributeSets(
            List<String> useAttributeSets,
            Map<String, String> nsMap,
            Set<String> localAttributeSets,
            ParseContext context) {
        if (useAttributeSets == null) return;
        for (String use : useAttributeSets) {
            int colon = use.indexOf(':');
            String uri = (colon > 0 && nsMap != null) ? nsMap.get(use.substring(0, colon)) : null;
            String local = colon > 0 ? use.substring(colon + 1) : use;
            String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local : null;
            boolean isLocalAs = localAttributeSets.contains(use) || (eq != null && localAttributeSets.contains(eq)) || (uri == null && localAttributeSets.contains(local));
            if (!isLocalAs) {
                if ((eq != null && context.usedPackagePrivateAttributeSets().contains(eq)) ||
                    context.usedPackagePrivateAttributeSets().contains(use) ||
                    (uri == null && context.usedPackagePrivateAttributeSets().contains(local))) {
                    throw new XsltStaticError("XTSE0710", "Cannot use private attribute-set of used package: " + use);
                }
            }
        }
    }

    private void checkNoPrivateInXPath(
            XPathNode node,
            Map<String, String> nsMap,
            Set<String> localFunctions,
            Set<String> localVariables,
            ParseContext context) {
        if (node == null) return;
        if (node instanceof FunctionCallExpr fn) {
            String uri = (fn.prefix() != null && !fn.prefix().isEmpty() && nsMap != null) ? nsMap.get(fn.prefix()) : null;
            int arity = fn.arguments().size();
            String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + fn.localName() + "#" + arity : null;
            boolean isLocalFn = (eq != null && localFunctions.contains(eq)) || (uri == null && localFunctions.contains(fn.localName() + "#" + arity));
            if (!isLocalFn) {
                if (eq != null && context.usedPackagePrivateFunctions().contains(eq)) {
                    throw new XsltStaticError("XPST0017", "Cannot call private function of used package: " + fn.prefix() + ":" + fn.localName() + "#" + arity);
                }
                if (uri == null && context.usedPackagePrivateFunctions().contains(fn.localName() + "#" + arity)) {
                    throw new XsltStaticError("XPST0017", "Cannot call private function of used package: " + fn.localName() + "#" + arity);
                }
            }
            for (XPathNode arg : fn.arguments()) {
                checkNoPrivateInXPath(arg, nsMap, localFunctions, localVariables, context);
            }
            return;
        }
        if (node instanceof NamedFunctionRefExpr nfr) {
            String fName = nfr.functionName();
            int arity = nfr.arity();
            int colon = fName.indexOf(':');
            String uri = (colon > 0 && nsMap != null) ? nsMap.get(fName.substring(0, colon)) : null;
            String local = colon > 0 ? fName.substring(colon + 1) : fName;
            String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local + "#" + arity : null;
            if (eq != null && context.usedPackagePrivateFunctions().contains(eq)) {
                throw new XsltStaticError("XPST0017", "Cannot reference private function of used package: " + fName + "#" + arity);
            }
            if (uri == null && context.usedPackagePrivateFunctions().contains(local + "#" + arity)) {
                throw new XsltStaticError("XPST0017", "Cannot reference private function of used package: " + local + "#" + arity);
            }
            return;
        }
        if (node instanceof VariableRefExpr vr) {
            String uri = vr.namespaceUri();
            if (uri == null && vr.prefix() != null && !vr.prefix().isEmpty() && nsMap != null) {
                uri = nsMap.get(vr.prefix());
            }
            String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + vr.localName() : null;
            boolean isLocalVar = (eq != null && localVariables.contains(eq)) || (uri == null && localVariables.contains(vr.localName()));
            if (!isLocalVar) {
                if (eq != null && context.usedPackagePrivateVariables().contains(eq)) {
                    throw new StaticError(StaticError.XPST0008, vr.location(), "Cannot reference private variable of used package: " + vr.localName());
                }
                if (uri == null && context.usedPackagePrivateVariables().contains(vr.localName())) {
                    throw new StaticError(StaticError.XPST0008, vr.location(), "Cannot reference private variable of used package: " + vr.localName());
                }
            }
            return;
        }
        if (node instanceof BinaryExpr bin) {
            checkNoPrivateInXPath(bin.left(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(bin.right(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof UnaryExpr un) {
            checkNoPrivateInXPath(un.operand(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof IfExpr ife) {
            checkNoPrivateInXPath(ife.condition(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(ife.thenExpr(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(ife.elseExpr(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof FilterExpr fe) {
            checkNoPrivateInXPath(fe.expr(), nsMap, localFunctions, localVariables, context);
            for (XPathNode p : fe.predicates()) checkNoPrivateInXPath(p, nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof PathExpr pe) {
            if (pe.initialExpr() != null) checkNoPrivateInXPath(pe.initialExpr(), nsMap, localFunctions, localVariables, context);
            for (StepExpr s : pe.steps()) {
                for (XPathNode p : s.predicates()) checkNoPrivateInXPath(p, nsMap, localFunctions, localVariables, context);
            }
            return;
        }
        if (node instanceof ForExpr fe) {
            for (ForExpr.ForBinding b : fe.bindings()) checkNoPrivateInXPath(b.inExpr(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(fe.returnExpr(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof LetExpr le) {
            for (LetExpr.LetBinding b : le.bindings()) checkNoPrivateInXPath(b.assignExpr(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(le.returnExpr(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof QuantifiedExpr qe) {
            for (QuantifiedExpr.QuantBinding b : qe.bindings()) checkNoPrivateInXPath(b.inExpr(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(qe.satisfiesExpr(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof SequenceConstructorExpr sce) {
            for (XPathNode item : sce.items()) checkNoPrivateInXPath(item, nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof ArrayConstructorExpr ace) {
            for (XPathNode item : ace.items()) checkNoPrivateInXPath(item, nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof MapConstructorExpr mce) {
            for (var entry : mce.entries()) {
                checkNoPrivateInXPath(entry.key(), nsMap, localFunctions, localVariables, context);
                checkNoPrivateInXPath(entry.value(), nsMap, localFunctions, localVariables, context);
            }
            return;
        }
        if (node instanceof SimpleMapExpr sme) {
            checkNoPrivateInXPath(sme.left(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(sme.right(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof ArrowExpr ae) {
            checkNoPrivateInXPath(ae.target(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(ae.functionCall(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof DynamicFunctionCallExpr dfc) {
            checkNoPrivateInXPath(dfc.functionExpr(), nsMap, localFunctions, localVariables, context);
            for (XPathNode arg : dfc.arguments()) checkNoPrivateInXPath(arg, nsMap, localFunctions, localVariables, context);
        }
    }
}
