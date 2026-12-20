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
import de.lyca.dagny.compiler.xslt.model.CopyOfInstruction;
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
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.MapEntryInstruction;
import de.lyca.dagny.compiler.xslt.model.MapInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeKeyDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeSourceDefinition;
import de.lyca.dagny.compiler.xslt.model.MessageInstruction;
import de.lyca.dagny.compiler.xslt.model.NamespaceInstruction;
import de.lyca.dagny.compiler.xslt.model.NextIterationInstruction;
import de.lyca.dagny.compiler.xslt.model.NextMatchInstruction;
import de.lyca.dagny.compiler.xslt.model.NumberInstruction;
import de.lyca.dagny.compiler.xslt.model.OnCompletionInstruction;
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
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.UnsupportedInstruction;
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

    private static final class ContextCollector implements Consumer<List<XsltInstruction>> {
        Map<Integer, TransformRuntime.DynamicElementContext> elemMap;
        Map<Integer, Map<String, String>> attrMap;

        void putElement(ElementInstruction elem) {
            if (elemMap == null) {
                elemMap = new HashMap<>();
            }
            elemMap.put(elem.id(), new TransformRuntime.DynamicElementContext(elem.inScopeNamespaces(), elem.defaultNamespace()));
        }

        void putAttribute(AttributeInstruction attr) {
            if (attrMap == null) {
                attrMap = new HashMap<>();
            }
            attrMap.put(attr.id(), attr.inScopeNamespaces() != null ? Map.copyOf(attr.inScopeNamespaces()) : Map.of());
        }

        @Override
        public void accept(List<XsltInstruction> instructions) {
            if (instructions == null || instructions.isEmpty()) {
                return;
            }
            for (int i = 0, n = instructions.size(); i < n; i++) {
                XsltInstruction inst = instructions.get(i);
                if (inst instanceof ElementInstruction elem) {
                    putElement(elem);
                } else if (inst instanceof AttributeInstruction attr) {
                    putAttribute(attr);
                }
                visitChildren(inst, this);
            }
        }
    }

    static DynamicContexts collectDynamicContexts(Stylesheet stylesheet) {
        ContextCollector collector = new ContextCollector();
        if (stylesheet.templates() != null) {
            for (TemplateRule tr : stylesheet.templates()) {
                collector.accept(tr.body());
            }
        }
        if (stylesheet.functions() != null) {
            for (FunctionDefinition fd : stylesheet.functions()) {
                collector.accept(fd.body());
            }
        }
        if (stylesheet.globalVariables() != null) {
            for (VariableInstruction gv : stylesheet.globalVariables()) {
                collector.accept(gv.body());
            }
        }
        if (stylesheet.keys() != null) {
            for (KeyDefinition kd : stylesheet.keys()) {
                collector.accept(kd.body());
            }
        }
        if (stylesheet.accumulators() != null) {
            for (AccumulatorDefinition acc : stylesheet.accumulators()) {
                for (AccumulatorRule rule : acc.rules()) {
                    collector.accept(rule.body());
                }
            }
        }
        if (stylesheet.attributeSets() != null) {
            for (AttributeSetDefinition asd : stylesheet.attributeSets()) {
                for (AttributeInstruction attr : asd.attributes()) {
                    collector.putAttribute(attr);
                    collector.accept(attr.children());
                }
            }
        }
        for (Stylesheet pkg : AuxBodyBytecodeCompiler.collectUsedPackageStylesheets(stylesheet)) {
            if (pkg.keys() != null) {
                for (KeyDefinition kd : pkg.keys()) {
                    collector.accept(kd.body());
                }
            }
            if (pkg.accumulators() != null) {
                for (AccumulatorDefinition acc : pkg.accumulators()) {
                    for (AccumulatorRule rule : acc.rules()) {
                        collector.accept(rule.body());
                    }
                }
            }
        }
        return new DynamicContexts(
                collector.elemMap != null ? collector.elemMap : Map.of(),
                collector.attrMap != null ? collector.attrMap : Map.of()
        );
    }

    static void registerDynamicContexts(String className, Stylesheet stylesheet) {
        // No-op: dynamic contexts are now encapsulated within Executable
    }

    static void visitChildren(XsltInstruction inst, Consumer<List<XsltInstruction>> visitor) {
        if (inst == null) return;
        switch (inst) {
            case LiteralResultElement elem -> visitor.accept(elem.children());
            case LiteralText _, TextInstruction _, CopyOfInstruction _, NumberInstruction _,
                 NextIterationInstruction _, UnsupportedInstruction _, OnCompletionInstruction _ -> {}
            case ValueOfInstruction val -> visitor.accept(val.body());
            case VariableInstruction var -> visitor.accept(var.body());
            case IfInstruction ifInst -> visitor.accept(ifInst.body());
            case ChooseInstruction chooseInst -> {
                for (var whenClause : chooseInst.whenClauses()) {
                    visitor.accept(whenClause.body());
                }
                if (chooseInst.otherwise() != null) {
                    visitor.accept(chooseInst.otherwise());
                }
            }
            case ApplyTemplatesInstruction ati -> {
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
            }
            case ForEachInstruction fe -> {
                if (fe.sorts() != null) {
                    for (SortInstruction s : fe.sorts()) {
                        visitor.accept(s.body());
                    }
                }
                visitor.accept(fe.body());
            }
            case ParamInstruction param -> visitor.accept(param.body());
            case WithParamInstruction withParam -> visitor.accept(withParam.body());
            case CallTemplateInstruction call -> {
                for (WithParamInstruction wp : call.withParams()) {
                    visitor.accept(wp.body());
                }
            }
            case SequenceInstruction seq -> visitor.accept(seq.children());
            case ElementInstruction dynElem -> visitor.accept(dynElem.children());
            case AttributeInstruction attr -> visitor.accept(attr.children());
            case CopyInstruction copyInst -> visitor.accept(copyInst.children());
            case CommentInstruction comm -> visitor.accept(comm.children());
            case ProcessingInstructionInstruction pi -> visitor.accept(pi.children());
            case NamespaceInstruction ns -> visitor.accept(ns.children());
            case DocumentInstruction docInst -> visitor.accept(docInst.children());
            case ResultDocumentInstruction rd -> visitor.accept(rd.children());
            case TryCatchInstruction tc -> {
                visitor.accept(tc.tryBody());
                for (var cc : tc.catchClauses()) {
                    visitor.accept(cc.body());
                }
            }
            case ForEachGroupInstruction feg -> {
                if (feg.sorts() != null) {
                    for (SortInstruction s : feg.sorts()) {
                        visitor.accept(s.body());
                    }
                }
                visitor.accept(feg.body());
            }
            case IterateInstruction iter -> {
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
            case AnalyzeStringInstruction asi -> {
                visitor.accept(asi.matchingSubstring());
                visitor.accept(asi.nonMatchingSubstring());
                visitor.accept(asi.fallbacks());
            }
            case NextMatchInstruction nmi -> {
                if (nmi.withParams() != null) {
                    for (WithParamInstruction wp : nmi.withParams()) {
                        visitor.accept(wp.body());
                    }
                }
            }
            case ApplyImportsInstruction aii -> {
                if (aii.withParams() != null) {
                    for (WithParamInstruction wp : aii.withParams()) {
                        visitor.accept(wp.body());
                    }
                }
            }
            case MapInstruction mapInst -> visitor.accept(mapInst.children());
            case MapEntryInstruction mapEntry -> visitor.accept(mapEntry.children());
            case MessageInstruction msg -> visitor.accept(msg.body());
            case EvaluateInstruction evalInst -> {
                for (WithParamInstruction wp : evalInst.withParams()) {
                    visitor.accept(wp.body());
                }
            }
            case WherePopulatedInstruction wp -> visitor.accept(wp.children());
            case ConditionalSequenceInstruction cs -> visitor.accept(cs.instructions());
            case OnEmptyInstruction oe -> visitor.accept(oe.children());
            case OnNonEmptyInstruction one -> visitor.accept(one.children());
            case BreakInstruction brk -> visitor.accept(brk.body());
            case FallbackInstruction fb -> visitor.accept(fb.instructions());
            case ForkInstruction fork -> visitor.accept(fork.children());
            case AssertInstruction ai -> visitor.accept(ai.children());
            case SourceDocumentInstruction sdi -> {
                visitor.accept(sdi.children());
                visitor.accept(sdi.fallbacks());
            }
            case MergeInstruction mi -> {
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
            }
            default -> {}
        }
    }
}
