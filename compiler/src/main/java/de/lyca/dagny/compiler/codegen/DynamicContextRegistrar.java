package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.*;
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
            visitor.accept(mi.actionChildren());
            visitor.accept(mi.fallbacks());
        } else if (inst instanceof ForEachInstruction fe) {
            visitor.accept(fe.body());
        } else if (inst instanceof ForEachGroupInstruction feg) {
            visitor.accept(feg.body());
        } else if (inst instanceof IterateInstruction iter) {
            visitor.accept(iter.body());
            if (iter.onCompletion() != null) {
                visitor.accept(iter.onCompletion().body());
            }
        }
    }
}
