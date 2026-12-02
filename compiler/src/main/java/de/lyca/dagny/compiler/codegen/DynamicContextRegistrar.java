// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AccumulatorRule;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ApplyImportsInstruction;
import de.lyca.dagny.compiler.xslt.model.ApplyTemplatesInstruction;
import de.lyca.dagny.compiler.xslt.model.AssertInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.BreakInstruction;
import de.lyca.dagny.compiler.xslt.model.CallTemplateInstruction;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.CommentInstruction;
import de.lyca.dagny.compiler.xslt.model.ConditionalSequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyInstruction;
import de.lyca.dagny.compiler.xslt.model.DocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.ElementInstruction;
import de.lyca.dagny.compiler.xslt.model.EvaluateInstruction;
import de.lyca.dagny.compiler.xslt.model.FallbackInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.MapEntryInstruction;
import de.lyca.dagny.compiler.xslt.model.MapInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeKeyDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeSourceDefinition;
import de.lyca.dagny.compiler.xslt.model.MessageInstruction;
import de.lyca.dagny.compiler.xslt.model.NamespaceInstruction;
import de.lyca.dagny.compiler.xslt.model.NextMatchInstruction;
import de.lyca.dagny.compiler.xslt.model.OnEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.OnNonEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.ProcessingInstructionInstruction;
import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WherePopulatedInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.transform.TransformRuntime;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class DynamicContextRegistrar {

    private DynamicContextRegistrar() {}

    public record DynamicContexts(
            Map<Integer, TransformRuntime.DynamicElementContext> elementContexts,
            Map<Integer, Map<String, String>> attributeContexts
    ) {}

    static DynamicContexts collectDynamicContexts(Stylesheet stylesheet) {
        Map<Integer, TransformRuntime.DynamicElementContext> elemMap = new HashMap<>();
        Map<Integer, Map<String, String>> attrMap = new HashMap<>();
        if (stylesheet.templates() != null) {
            for (TemplateRule tr : stylesheet.templates()) {
                collectDynamicContextsInInstructions(tr.body(), elemMap, attrMap);
            }
        }
        if (stylesheet.functions() != null) {
            for (FunctionDefinition fd : stylesheet.functions()) {
                collectDynamicContextsInInstructions(fd.body(), elemMap, attrMap);
            }
        }
        if (stylesheet.globalVariables() != null) {
            for (VariableInstruction gv : stylesheet.globalVariables()) {
                collectDynamicContextsInInstructions(gv.body(), elemMap, attrMap);
            }
        }
        if (stylesheet.keys() != null) {
            for (KeyDefinition kd : stylesheet.keys()) {
                collectDynamicContextsInInstructions(kd.body(), elemMap, attrMap);
            }
        }
        if (stylesheet.accumulators() != null) {
            for (AccumulatorDefinition acc : stylesheet.accumulators()) {
                for (AccumulatorRule rule : acc.rules()) {
                    collectDynamicContextsInInstructions(rule.body(), elemMap, attrMap);
                }
            }
        }
        if (stylesheet.attributeSets() != null) {
            for (AttributeSetDefinition asd : stylesheet.attributeSets()) {
                for (AttributeInstruction attr : asd.attributes()) {
                    attrMap.put(attr.id(), attr.inScopeNamespaces() != null ? Map.copyOf(attr.inScopeNamespaces()) : Map.of());
                    collectDynamicContextsInInstructions(attr.children(), elemMap, attrMap);
                }
            }
        }
        for (Stylesheet pkg : AuxBodyBytecodeCompiler.collectUsedPackageStylesheets(stylesheet)) {
            if (pkg.keys() != null) {
                for (KeyDefinition kd : pkg.keys()) {
                    collectDynamicContextsInInstructions(kd.body(), elemMap, attrMap);
                }
            }
            if (pkg.accumulators() != null) {
                for (AccumulatorDefinition acc : pkg.accumulators()) {
                    for (AccumulatorRule rule : acc.rules()) {
                        collectDynamicContextsInInstructions(rule.body(), elemMap, attrMap);
                    }
                }
            }
        }
        return new DynamicContexts(elemMap, attrMap);
    }

    private static void collectDynamicContextsInInstructions(List<XsltInstruction> instructions,
                                                             Map<Integer, TransformRuntime.DynamicElementContext> elemMap,
                                                             Map<Integer, Map<String, String>> attrMap) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof ElementInstruction elem) {
                elemMap.put(elem.id(), new TransformRuntime.DynamicElementContext(elem.inScopeNamespaces(), elem.defaultNamespace()));
            } else if (inst instanceof AttributeInstruction attr) {
                attrMap.put(attr.id(), attr.inScopeNamespaces() != null ? Map.copyOf(attr.inScopeNamespaces()) : Map.of());
            }
            visitChildren(inst, childList -> collectDynamicContextsInInstructions(childList, elemMap, attrMap));
        }
    }

    static void registerDynamicContexts(String className, Stylesheet stylesheet) {
        // No-op: dynamic contexts are now encapsulated within Executable
    }

    static void visitChildren(XsltInstruction inst, Consumer<List<XsltInstruction>> visitor) {
        if (inst == null) return;
        if (inst instanceof FallbackInstruction fb) {
            visitor.accept(fb.instructions());
        } else if (inst instanceof LiteralResultElement elem) {
            visitor.accept(elem.children());
        } else if (inst instanceof ElementInstruction dynElem) {
            visitor.accept(dynElem.children());
        } else if (inst instanceof NamespaceInstruction ns) {
            visitor.accept(ns.children());
        } else if (inst instanceof ResultDocumentInstruction rd) {
            visitor.accept(rd.children());
        } else if (inst instanceof WherePopulatedInstruction wp) {
            visitor.accept(wp.children());
        } else if (inst instanceof ForkInstruction fork) {
            visitor.accept(fork.children());
        } else if (inst instanceof AssertInstruction ai) {
            visitor.accept(ai.children());
        } else if (inst instanceof ConditionalSequenceInstruction cs) {
            visitor.accept(cs.instructions());
        } else if (inst instanceof CommentInstruction comm) {
            visitor.accept(comm.children());
        } else if (inst instanceof ProcessingInstructionInstruction pi) {
            visitor.accept(pi.children());
        } else if (inst instanceof AttributeInstruction attr) {
            visitor.accept(attr.children());
        } else if (inst instanceof CopyInstruction copyInst) {
            visitor.accept(copyInst.children());
        } else if (inst instanceof IfInstruction ifInst) {
            visitor.accept(ifInst.body());
        } else if (inst instanceof ChooseInstruction chooseInst) {
            for (var whenClause : chooseInst.whenClauses()) {
                visitor.accept(whenClause.body());
            }
            if (chooseInst.otherwise() != null) {
                visitor.accept(chooseInst.otherwise());
            }
        } else if (inst instanceof TryCatchInstruction tc) {
            visitor.accept(tc.tryBody());
            for (var cc : tc.catchClauses()) {
                visitor.accept(cc.body());
            }
        } else if (inst instanceof VariableInstruction var) {
            visitor.accept(var.body());
        } else if (inst instanceof ParamInstruction param) {
            visitor.accept(param.body());
        } else if (inst instanceof WithParamInstruction withParam) {
            visitor.accept(withParam.body());
        } else if (inst instanceof CallTemplateInstruction call) {
            for (WithParamInstruction wp : call.withParams()) {
                visitor.accept(wp.body());
            }
        } else if (inst instanceof ApplyTemplatesInstruction ati) {
            if (ati.withParams() != null) {
                for (WithParamInstruction wp : ati.withParams()) {
                    visitor.accept(wp.body());
                }
            }
            if (ati.sorts() != null) {
                for (SortInstruction s : ati.sorts()) {
                    visitor.accept(s.body());
                }
            }
        } else if (inst instanceof NextMatchInstruction nmi) {
            if (nmi.withParams() != null) {
                for (WithParamInstruction wp : nmi.withParams()) {
                    visitor.accept(wp.body());
                }
            }
        } else if (inst instanceof ApplyImportsInstruction aii) {
            if (aii.withParams() != null) {
                for (WithParamInstruction wp : aii.withParams()) {
                    visitor.accept(wp.body());
                }
            }
        } else if (inst instanceof SequenceInstruction seq) {
            visitor.accept(seq.children());
        } else if (inst instanceof DocumentInstruction docInst) {
            visitor.accept(docInst.children());
        } else if (inst instanceof MapInstruction mapInst) {
            visitor.accept(mapInst.children());
        } else if (inst instanceof MapEntryInstruction mapEntry) {
            visitor.accept(mapEntry.children());
        } else if (inst instanceof AnalyzeStringInstruction asi) {
            visitor.accept(asi.matchingSubstring());
            visitor.accept(asi.nonMatchingSubstring());
            visitor.accept(asi.fallbacks());
        } else if (inst instanceof EvaluateInstruction evalInst) {
            for (WithParamInstruction wp : evalInst.withParams()) {
                visitor.accept(wp.body());
            }
        } else if (inst instanceof ValueOfInstruction val) {
            visitor.accept(val.body());
        } else if (inst instanceof MessageInstruction msg) {
            visitor.accept(msg.body());
        } else if (inst instanceof OnEmptyInstruction oe) {
            visitor.accept(oe.children());
        } else if (inst instanceof OnNonEmptyInstruction one) {
            visitor.accept(one.children());
        } else if (inst instanceof BreakInstruction brk) {
            visitor.accept(brk.body());
        } else if (inst instanceof SourceDocumentInstruction sdi) {
            visitor.accept(sdi.children());
            visitor.accept(sdi.fallbacks());
        } else if (inst instanceof MergeInstruction mi) {
            if (mi.sources() != null) {
                for (MergeSourceDefinition src : mi.sources()) {
                    if (src.mergeKeys() != null) {
                        for (MergeKeyDefinition mk : src.mergeKeys()) {
                            visitor.accept(mk.children());
                        }
                    }
                }
            }
            visitor.accept(mi.actionChildren());
            visitor.accept(mi.fallbacks());
        } else if (inst instanceof ForEachInstruction fe) {
            if (fe.sorts() != null) {
                for (SortInstruction s : fe.sorts()) {
                    visitor.accept(s.body());
                }
            }
            visitor.accept(fe.body());
        } else if (inst instanceof ForEachGroupInstruction feg) {
            if (feg.sorts() != null) {
                for (SortInstruction s : feg.sorts()) {
                    visitor.accept(s.body());
                }
            }
            visitor.accept(feg.body());
        } else if (inst instanceof IterateInstruction iter) {
            if (iter.params() != null) {
                for (ParamInstruction p : iter.params()) {
                    visitor.accept(p.body());
                }
            }
            visitor.accept(iter.body());
            if (iter.onCompletion() != null) {
                visitor.accept(iter.onCompletion().body());
            }
        }
    }
}
