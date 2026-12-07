// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.analyzer.StaticNameResolver;
import de.lyca.dagny.compiler.xpath.analyzer.StaticTypeInferencer;
import de.lyca.dagny.compiler.xpath.analyzer.StaticVariableScope;
import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.InlineFunctionExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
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
import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AccumulatorRule;
import de.lyca.dagny.compiler.xslt.model.CallTemplateInstruction;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.ElementInstruction;
import de.lyca.dagny.compiler.xslt.model.FallbackInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Static validation rules for named template call sites, global/pattern variable
 * scoping, and variable self-reference checks.
 */
final class TemplateAndFunctionStaticChecker {

    private TemplateAndFunctionStaticChecker() {}

    static void validateCallTemplates(List<TemplateRule> templates, List<FunctionDefinition> functions, boolean isPackage) {
        Map<String, TemplateRule> namedTemplates = new HashMap<>();
        Map<String, TemplateRule> allTemplates = new HashMap<>();
        for (TemplateRule tr : templates) {
            if (tr.name() != null) {
                allTemplates.putIfAbsent(tr.name(), tr);
                if ("hidden".equals(tr.visibility())) {
                    continue;
                }
                TemplateRule prev = namedTemplates.get(tr.name());
                if (prev != null && prev.importPrecedence() == tr.importPrecedence() && prev.elementDeclarationId() != tr.elementDeclarationId()) {
                    if ("private".equals(prev.visibility()) && !"private".equals(tr.visibility())) {
                        namedTemplates.put(tr.name(), tr);
                        continue;
                    }
                    if (!"private".equals(prev.visibility()) && "private".equals(tr.visibility())) {
                        continue;
                    }
                    if ("private".equals(prev.visibility()) && "private".equals(tr.visibility())) {
                        continue;
                    }
                    String errCode = isPackage ? "XTSE3050" : "XTSE0660";
                    throw new XsltStaticError(errCode, "Duplicate named template '" + tr.name() + "' with the same import precedence");
                }
                if (prev == null || tr.importPrecedence() > prev.importPrecedence()) {
                    namedTemplates.put(tr.name(), tr);
                }
            }
        }

        for (TemplateRule tr : templates) {
            boolean isTopLevelRule = tr.declaringStylesheet() == null;
            validateCallTemplatesInInstructions(tr.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, tr.backwardsCompatible());
        }
        if (functions != null) {
            for (FunctionDefinition fn : functions) {
                boolean isTopLevelFn = fn.declaringStylesheet() == null;
                validateCallTemplatesInInstructions(fn.body(), namedTemplates, allTemplates, isPackage, isTopLevelFn, false);
            }
        }
    }

    private static void validateCallTemplatesInInstructions(List<XsltInstruction> instructions, Map<String, TemplateRule> namedTemplates, Map<String, TemplateRule> allTemplates, boolean isPackage, boolean isTopLevelRule, boolean backwardsCompatible) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof CallTemplateInstruction call) {
                TemplateRule target = namedTemplates.get(call.name());
                if (target == null) {
                    target = allTemplates.get(call.name());
                }
                if (target == null) {
                    throw new XsltStaticError("XTSE0650", "Named template '" + call.name() + "' does not exist");
                }
                if (isTopLevelRule && "abstract".equals(target.visibility()) && (target.body() == null || target.body().isEmpty())) {
                    throw new XsltStaticError("XTSE3080", "Cannot call abstract template from top-level package: " + call.name());
                }
                Map<String, ParamInstruction> declaredNonTunnelParams = new HashMap<>();
                for (XsltInstruction child : target.body()) {
                    if (child instanceof ParamInstruction p && !p.tunnel()) {
                        declaredNonTunnelParams.put(p.name(), p);
                        if (p.name().contains(":")) {
                            declaredNonTunnelParams.put(p.name().substring(p.name().indexOf(':') + 1), p);
                        } else if (p.name().startsWith("Q{") && p.name().contains("}")) {
                            declaredNonTunnelParams.put(p.name().substring(p.name().indexOf('}') + 1), p);
                        }
                    }
                }
                if (call.withParams() != null) {
                    for (WithParamInstruction wp : call.withParams()) {
                        if (!wp.tunnel()) {
                            ParamInstruction targetParam = declaredNonTunnelParams.get(wp.name());
                            if (targetParam == null && wp.name() != null) {
                                if (wp.name().contains(":")) {
                                    targetParam = declaredNonTunnelParams.get(wp.name().substring(wp.name().indexOf(':') + 1));
                                } else if (wp.name().startsWith("Q{") && wp.name().contains("}")) {
                                    targetParam = declaredNonTunnelParams.get(wp.name().substring(wp.name().indexOf('}') + 1));
                                }
                            }
                            if (targetParam == null) {
                                if (backwardsCompatible || target.backwardsCompatible()) {
                                    continue;
                                }
                                throw new XsltStaticError("XTSE0680", "xsl:call-template to '" + call.name() + "' passes non-tunnel parameter '" + wp.name() + "' which is not declared by the target template");
                            }
                            if (targetParam.asType() != null && wp.selectAst() != null) {
                                Sequence staticVal = LoaderUtils.inferStaticSequence(wp.selectAst());
                                if (staticVal != null) {
                                    if (staticVal.isEmpty()) {
                                        if (!targetParam.asType().allowsEmpty()) {
                                            throw new XsltTypeError("XTTE0590",
                                                    "Static value () of with-param $" + wp.name() + " does not match declared type " + targetParam.asType());
                                        }
                                    } else if (!targetParam.asType().matches(staticVal)) {
                                        try {
                                            TypeValidator.validateAndCoerce(wp.name(), staticVal, targetParam.asType(), "XTTE0590");
                                        } catch (Exception e) {
                                            throw new XsltTypeError("XTTE0590",
                                                    "Static value (" + staticVal + ") of with-param $" + wp.name() + " does not match declared type " + targetParam.asType());
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                for (XsltInstruction child : target.body()) {
                    if (child instanceof ParamInstruction p && !p.tunnel() && p.required()) {
                        boolean supplied = false;
                        if (call.withParams() != null) {
                            for (WithParamInstruction wp : call.withParams()) {
                                if (!wp.tunnel()) {
                                    String wpName = wp.name();
                                    String pName = p.name();
                                    if (wpName.equals(pName)) {
                                        supplied = true;
                                        break;
                                    }
                                    String wpLocal = wpName.contains(":") ? wpName.substring(wpName.indexOf(':') + 1) : (wpName.startsWith("Q{") && wpName.contains("}") ? wpName.substring(wpName.indexOf('}') + 1) : wpName);
                                    String pLocal = pName.contains(":") ? pName.substring(pName.indexOf(':') + 1) : (pName.startsWith("Q{") && pName.contains("}") ? pName.substring(pName.indexOf('}') + 1) : pName);
                                    if (wpLocal.equals(pLocal)) {
                                        supplied = true;
                                        break;
                                    }
                                }
                            }
                        }
                        if (!supplied) {
                            throw new XsltStaticError("XTSE0690", "xsl:call-template to '" + call.name() + "' does not supply required parameter '" + p.name() + "'");
                        }
                    }
                }
            }
            recurseCallTemplatesInInstruction(inst, namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        }
    }

    private static void recurseCallTemplatesInInstruction(XsltInstruction inst, Map<String, TemplateRule> namedTemplates, Map<String, TemplateRule> allTemplates, boolean isPackage, boolean isTopLevelRule, boolean backwardsCompatible) {
        if (inst instanceof SequenceInstruction seq) {
            validateCallTemplatesInInstructions(seq.children(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof IfInstruction ifInst) {
            validateCallTemplatesInInstructions(ifInst.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof ChooseInstruction choose) {
            for (ChooseInstruction.WhenClause wc : choose.whenClauses()) {
                validateCallTemplatesInInstructions(wc.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            }
            if (choose.otherwise() != null) {
                validateCallTemplatesInInstructions(choose.otherwise(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            }
        } else if (inst instanceof ForEachInstruction fe) {
            validateCallTemplatesInInstructions(fe.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof ForEachGroupInstruction feg) {
            validateCallTemplatesInInstructions(feg.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof IterateInstruction iter) {
            validateCallTemplatesInInstructions(iter.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            if (iter.onCompletion() != null) {
                validateCallTemplatesInInstructions(iter.onCompletion().body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            }
        } else if (inst instanceof TryCatchInstruction tc) {
            validateCallTemplatesInInstructions(tc.tryBody(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            for (TryCatchInstruction.CatchClause cc : tc.catchClauses()) {
                validateCallTemplatesInInstructions(cc.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            }
        } else if (inst instanceof LiteralResultElement lre) {
            boolean bc = lre.backwardsCompatible() != null ? lre.backwardsCompatible() : backwardsCompatible;
            validateCallTemplatesInInstructions(lre.children(), namedTemplates, allTemplates, isPackage, isTopLevelRule, bc);
        } else if (inst instanceof ElementInstruction elem) {
            validateCallTemplatesInInstructions(elem.children(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof VariableInstruction var) {
            validateCallTemplatesInInstructions(var.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof ParamInstruction param) {
            validateCallTemplatesInInstructions(param.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof WithParamInstruction wp) {
            validateCallTemplatesInInstructions(wp.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof FallbackInstruction fb) {
            validateCallTemplatesInInstructions(fb.instructions(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof ForkInstruction fork) {
            validateCallTemplatesInInstructions(fork.children(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            validateCallTemplatesInInstructions(fork.fallbacks(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        }
    }

    static void validatePatternVariables(List<TemplateRule> templates, List<KeyDefinition> keys, List<AccumulatorDefinition> accumulators, List<VariableInstruction> globalVariables, Set<String> visibleFunctions) {
        StaticVariableScope globalScope = new StaticVariableScope();
        if (globalVariables != null) {
            for (VariableInstruction vi : globalVariables) {
                globalScope.declareVariable(vi.name());
            }
        }
        StaticNameResolver.FunctionChecker fnChecker = StaticNameResolver.fromVisibleFunctions(visibleFunctions);
        if (globalVariables != null) {
            for (VariableInstruction vi : globalVariables) {
                if (vi.selectAst() != null) {
                    checkVariableSelfReference(vi.selectAst(), vi.name(), Set.of());
                }
                checkVariableSelfReferenceInInstructions(vi.body(), vi.name());
            }
        }
        Set<String> declaredGlobalNames = new HashSet<>();
        if (globalVariables != null) {
            for (VariableInstruction vi : globalVariables) {
                declaredGlobalNames.add(vi.name());
                int colon = vi.name().indexOf(":");
                if (colon > 0) {
                    declaredGlobalNames.add(vi.name().substring(colon + 1));
                }
            }
        }
        if (templates != null) {
            for (TemplateRule tr : templates) {
                if (tr.patternAst() != null) {
                    PatternStaticChecker.checkPatternVariables(tr.patternAst(), declaredGlobalNames, Set.of());
                    StaticContext staticCtx = new StaticContext(tr.baseUri(), tr.defaultCollation(), tr.xpathDefaultNamespace(), null, tr.inScopeNamespaces(), tr.backwardsCompatible());
                    StaticNameResolver resolver = new StaticNameResolver(staticCtx, FunctionRegistry.standard(), fnChecker);
                    XPathNode resolved = resolver.resolve(tr.patternAst(), globalScope);
                    new StaticTypeInferencer(FunctionRegistry.standard(), SequenceType.ITEM, tr.backwardsCompatible()).infer(resolved);
                }
            }
        }
        if (keys != null) {
            for (KeyDefinition key : keys) {
                if (key.matchAst() != null) {
                    PatternStaticChecker.checkPatternVariables(key.matchAst(), declaredGlobalNames, Set.of());
                    StaticNameResolver resolver = new StaticNameResolver(StaticContext.empty(), FunctionRegistry.standard(), fnChecker);
                    XPathNode resolved = resolver.resolve(key.matchAst(), globalScope);
                    StaticTypeInferencer.inferTypes(resolved);
                }
            }
        }
        if (accumulators != null) {
            for (AccumulatorDefinition acc : accumulators) {
                for (AccumulatorRule rule : acc.rules()) {
                    if (rule.matchAst() != null) {
                        PatternStaticChecker.checkPatternVariables(rule.matchAst(), declaredGlobalNames, Set.of());
                        StaticNameResolver resolver = new StaticNameResolver(StaticContext.empty(), FunctionRegistry.standard(), fnChecker);
                        XPathNode resolved = resolver.resolve(rule.matchAst(), globalScope);
                        StaticTypeInferencer.inferTypes(resolved);
                    }
                }
            }
        }
    }

    private static boolean matchesVarName(VariableRefExpr vr, String varName) {
        if (vr == null || varName == null) return false;
        if (varName.equals(vr.name())) return true;
        if (varName.equals(vr.localName()) && (vr.prefix() == null || vr.prefix().isEmpty())) return true;
        if (vr.eqName() != null && varName.equals(vr.eqName())) return true;
        return false;
    }

    private static void checkVariableSelfReferenceInInstructions(List<XsltInstruction> instructions, String varName) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof ValueOfInstruction val) {
                checkVariableSelfReference(val.selectAst(), varName, Set.of());
            } else if (inst instanceof SequenceInstruction seq) {
                checkVariableSelfReference(seq.selectAst(), varName, Set.of());
                checkVariableSelfReferenceInInstructions(seq.children(), varName);
            } else if (inst instanceof VariableInstruction var) {
                checkVariableSelfReference(var.selectAst(), varName, Set.of());
                checkVariableSelfReferenceInInstructions(var.body(), varName);
            } else if (inst instanceof IfInstruction ifi) {
                checkVariableSelfReference(ifi.testAst(), varName, Set.of());
                checkVariableSelfReferenceInInstructions(ifi.body(), varName);
            } else if (inst instanceof ChooseInstruction ch) {
                for (var wc : ch.whenClauses()) {
                    checkVariableSelfReference(wc.testAst(), varName, Set.of());
                    checkVariableSelfReferenceInInstructions(wc.body(), varName);
                }
                checkVariableSelfReferenceInInstructions(ch.otherwise(), varName);
            } else if (inst instanceof ForEachInstruction fe) {
                checkVariableSelfReference(fe.selectAst(), varName, Set.of());
                checkVariableSelfReferenceInInstructions(fe.body(), varName);
            }
        }
    }

    private static void checkVariableSelfReference(XPathNode node, String varName, Set<String> localScope) {
        if (node == null) return;
        if (node instanceof VariableRefExpr vr) {
            String name = vr.name();
            String local = vr.localName();
            if (!localScope.contains(name) && !localScope.contains(local)) {
                if (matchesVarName(vr, varName)) {
                    throw new StaticError(StaticError.XPST0008, vr.location(), "Variable $" + name + " is not in scope within its own definition");
                }
            }
            return;
        }
        if (node instanceof ForExpr forExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (ForExpr.ForBinding b : forExpr.bindings()) {
                checkVariableSelfReference(b.inExpr(), varName, currentScope);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkVariableSelfReference(forExpr.returnExpr(), varName, currentScope);
            return;
        }
        if (node instanceof LetExpr letExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (LetExpr.LetBinding b : letExpr.bindings()) {
                checkVariableSelfReference(b.assignExpr(), varName, currentScope);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkVariableSelfReference(letExpr.returnExpr(), varName, currentScope);
            return;
        }
        if (node instanceof QuantifiedExpr quantExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (QuantifiedExpr.QuantBinding b : quantExpr.bindings()) {
                checkVariableSelfReference(b.inExpr(), varName, currentScope);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkVariableSelfReference(quantExpr.satisfiesExpr(), varName, currentScope);
            return;
        }
        if (node instanceof InlineFunctionExpr ife) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (String p : ife.paramNames()) {
                currentScope.add(p);
                int c = p.indexOf(":");
                if (c > 0) currentScope.add(p.substring(c + 1));
            }
            checkVariableSelfReference(ife.body(), varName, currentScope);
            return;
        }
        if (node instanceof BinaryExpr bin) {
            checkVariableSelfReference(bin.left(), varName, localScope);
            checkVariableSelfReference(bin.right(), varName, localScope);
            return;
        }
        if (node instanceof UnaryExpr unary) {
            checkVariableSelfReference(unary.operand(), varName, localScope);
            return;
        }
        if (node instanceof FilterExpr filter) {
            checkVariableSelfReference(filter.expr(), varName, localScope);
            for (XPathNode p : filter.predicates()) {
                checkVariableSelfReference(p, varName, localScope);
            }
            return;
        }
        if (node instanceof StepExpr step) {
            for (XPathNode p : step.predicates()) {
                checkVariableSelfReference(p, varName, localScope);
            }
            return;
        }
        if (node instanceof PathExpr path) {
            if (path.initialExpr() != null) {
                checkVariableSelfReference(path.initialExpr(), varName, localScope);
            }
            for (StepExpr s : path.steps()) {
                checkVariableSelfReference(s, varName, localScope);
            }
            return;
        }
        if (node instanceof FunctionCallExpr fn) {
            for (XPathNode arg : fn.arguments()) {
                checkVariableSelfReference(arg, varName, localScope);
            }
            return;
        }
        if (node instanceof DynamicFunctionCallExpr dfc) {
            checkVariableSelfReference(dfc.functionExpr(), varName, localScope);
            for (XPathNode arg : dfc.arguments()) {
                checkVariableSelfReference(arg, varName, localScope);
            }
            return;
        }
        if (node instanceof IfExpr ifExpr) {
            checkVariableSelfReference(ifExpr.condition(), varName, localScope);
            checkVariableSelfReference(ifExpr.thenExpr(), varName, localScope);
            checkVariableSelfReference(ifExpr.elseExpr(), varName, localScope);
            return;
        }
        if (node instanceof SequenceConstructorExpr seq) {
            for (XPathNode itm : seq.items()) {
                checkVariableSelfReference(itm, varName, localScope);
            }
            return;
        }
        if (node instanceof CastExpr c) {
            checkVariableSelfReference(c.expr(), varName, localScope);
            return;
        }
        if (node instanceof CastableExpr c) {
            checkVariableSelfReference(c.expr(), varName, localScope);
            return;
        }
        if (node instanceof TreatExpr t) {
            checkVariableSelfReference(t.expr(), varName, localScope);
            return;
        }
        if (node instanceof InstanceOfExpr inst) {
            checkVariableSelfReference(inst.expr(), varName, localScope);
            return;
        }
        if (node instanceof ArrowExpr arrow) {
            checkVariableSelfReference(arrow.target(), varName, localScope);
            checkVariableSelfReference(arrow.functionCall(), varName, localScope);
            return;
        }
        if (node instanceof SimpleMapExpr sm) {
            checkVariableSelfReference(sm.left(), varName, localScope);
            checkVariableSelfReference(sm.right(), varName, localScope);
            return;
        }
        if (node instanceof LookupExpr lk) {
            checkVariableSelfReference(lk.target(), varName, localScope);
            checkVariableSelfReference(lk.keySpecifier(), varName, localScope);
            return;
        }
        if (node instanceof MapConstructorExpr map) {
            for (MapEntry entry : map.entries()) {
                checkVariableSelfReference(entry.key(), varName, localScope);
                checkVariableSelfReference(entry.value(), varName, localScope);
            }
            return;
        }
        if (node instanceof ArrayConstructorExpr arr) {
            for (XPathNode item : arr.items()) {
                checkVariableSelfReference(item, varName, localScope);
            }
        }
    }
}
