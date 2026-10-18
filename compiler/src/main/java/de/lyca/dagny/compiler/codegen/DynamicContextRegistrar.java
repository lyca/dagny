package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.transform.TransformRuntime;

import java.util.List;
import java.util.function.Consumer;

final class DynamicContextRegistrar {

    private DynamicContextRegistrar() {}

    static void registerDynamicContexts(String className, Stylesheet stylesheet) {
        for (TemplateRule tr : stylesheet.templates()) {
            registerDynamicContextsInInstructions(className, tr.body());
        }
        for (FunctionDefinition fd : stylesheet.functions()) {
            registerDynamicContextsInInstructions(className, fd.body());
        }
        for (VariableInstruction gv : stylesheet.globalVariables()) {
            registerDynamicContextsInInstructions(className, gv.body());
        }
        for (AccumulatorDefinition acc : stylesheet.accumulators()) {
            for (AccumulatorRule rule : acc.rules()) {
                registerDynamicContextsInInstructions(className, rule.body());
            }
        }
        for (AttributeSetDefinition asd : stylesheet.attributeSets()) {
            for (AttributeInstruction attr : asd.attributes()) {
                TransformRuntime.registerAttributeContext(className, attr.id(), attr.inScopeNamespaces());
                registerDynamicContextsInInstructions(className, attr.children());
            }
        }
    }

    static void registerDynamicContextsInInstructions(String className, List<XsltInstruction> instructions) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof ElementInstruction elem) {
                TransformRuntime.registerElementContext(className, elem.id(), elem.inScopeNamespaces(), elem.defaultNamespace());
                registerDynamicContextsInInstructions(className, elem.children());
            } else if (inst instanceof AttributeInstruction attr) {
                TransformRuntime.registerAttributeContext(className, attr.id(), attr.inScopeNamespaces());
                registerDynamicContextsInInstructions(className, attr.children());
            } else if (inst instanceof LiteralResultElement lre) {
                registerDynamicContextsInInstructions(className, lre.children());
            } else if (inst instanceof ForEachInstruction fe) {
                registerDynamicContextsInInstructions(className, fe.body());
            } else if (inst instanceof ForEachGroupInstruction feg) {
                registerDynamicContextsInInstructions(className, feg.body());
            } else if (inst instanceof IterateInstruction it) {
                registerDynamicContextsInInstructions(className, it.body());
                if (it.onCompletion() != null) registerDynamicContextsInInstructions(className, it.onCompletion().body());
            } else if (inst instanceof IfInstruction ifInst) {
                registerDynamicContextsInInstructions(className, ifInst.body());
            } else if (inst instanceof ChooseInstruction choose) {
                for (var w : choose.whenClauses()) registerDynamicContextsInInstructions(className, w.body());
                if (choose.otherwise() != null) registerDynamicContextsInInstructions(className, choose.otherwise());
            } else if (inst instanceof TryCatchInstruction tc) {
                registerDynamicContextsInInstructions(className, tc.tryBody());
                for (var c : tc.catchClauses()) registerDynamicContextsInInstructions(className, c.body());
            } else if (inst instanceof FallbackInstruction fb) {
                registerDynamicContextsInInstructions(className, fb.instructions());
            } else if (inst instanceof SequenceInstruction seq) {
                registerDynamicContextsInInstructions(className, seq.children());
            } else if (inst instanceof DocumentInstruction docInst) {
                registerDynamicContextsInInstructions(className, docInst.children());
            } else if (inst instanceof MapInstruction mapInst) {
                registerDynamicContextsInInstructions(className, mapInst.children());
            } else if (inst instanceof MapEntryInstruction mapEntry) {
                registerDynamicContextsInInstructions(className, mapEntry.children());
            } else if (inst instanceof AnalyzeStringInstruction asi) {
                registerDynamicContextsInInstructions(className, asi.matchingSubstring());
                registerDynamicContextsInInstructions(className, asi.nonMatchingSubstring());
                registerDynamicContextsInInstructions(className, asi.fallbacks());
            } else if (inst instanceof MergeInstruction mi) {
                registerDynamicContextsInInstructions(className, mi.actionChildren());
                registerDynamicContextsInInstructions(className, mi.fallbacks());
            } else if (inst instanceof SourceDocumentInstruction sdi) {
                registerDynamicContextsInInstructions(className, sdi.children());
                registerDynamicContextsInInstructions(className, sdi.fallbacks());
            } else if (inst instanceof CopyInstruction cp) {
                registerDynamicContextsInInstructions(className, cp.children());
            } else if (inst instanceof CommentInstruction comm) {
                registerDynamicContextsInInstructions(className, comm.children());
            } else if (inst instanceof ProcessingInstructionInstruction pi) {
                registerDynamicContextsInInstructions(className, pi.children());
            } else if (inst instanceof WherePopulatedInstruction wp) {
                registerDynamicContextsInInstructions(className, wp.children());
            } else if (inst instanceof AssertInstruction ai) {
                registerDynamicContextsInInstructions(className, ai.children());
            } else if (inst instanceof ConditionalSequenceInstruction cs) {
                registerDynamicContextsInInstructions(className, cs.instructions());
            } else if (inst instanceof ForkInstruction fork) {
                registerDynamicContextsInInstructions(className, fork.children());
                registerDynamicContextsInInstructions(className, fork.fallbacks());
            } else if (inst instanceof ResultDocumentInstruction rd) {
                registerDynamicContextsInInstructions(className, rd.children());
            } else if (inst instanceof VariableInstruction varInst) {
                registerDynamicContextsInInstructions(className, varInst.body());
            } else if (inst instanceof ParamInstruction paramInst) {
                registerDynamicContextsInInstructions(className, paramInst.body());
            } else if (inst instanceof WithParamInstruction withParam) {
                registerDynamicContextsInInstructions(className, withParam.body());
            } else if (inst instanceof MessageInstruction msg) {
                registerDynamicContextsInInstructions(className, msg.body());
            }
        }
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
