// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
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
import de.lyca.dagny.compiler.xslt.model.FallbackInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.MapEntryInstruction;
import de.lyca.dagny.compiler.xslt.model.MapInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MessageInstruction;
import de.lyca.dagny.compiler.xslt.model.NamespaceInstruction;
import de.lyca.dagny.compiler.xslt.model.OnEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.OnNonEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.ProcessingInstructionInstruction;
import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WherePopulatedInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;

import java.util.List;
import java.util.function.Consumer;

/**
 * AST/instruction tree walkers used by {@link StreamabilityChecker} to detect
 * streamed entry constructs and group/attribute references.
 */
final class StreamabilityAstWalkers {

    private StreamabilityAstWalkers() {}

    static String extractLocal(String name) {
        return name.contains("}") ? name.substring(name.lastIndexOf('}') + 1)
                : (name.contains(":") ? name.substring(name.indexOf(':') + 1) : name);
    }

    static boolean containsSourceDocument(Stylesheet stylesheet) {
        if (stylesheet.templates() != null) {
            for (TemplateRule rule : stylesheet.templates()) {
                if (containsSourceDocumentInList(rule.body())) return true;
            }
        }
        if (stylesheet.globalVariables() != null) {
            for (VariableInstruction var : stylesheet.globalVariables()) {
                if (containsSourceDocumentInList(var.body())) return true;
            }
        }
        if (stylesheet.functions() != null) {
            for (FunctionDefinition func : stylesheet.functions()) {
                if (containsSourceDocumentInList(func.body())) return true;
            }
        }
        if (stylesheet.attributeSets() != null) {
            for (AttributeSetDefinition asd : stylesheet.attributeSets()) {
                if (asd.attributes() != null) {
                    for (AttributeInstruction attr : asd.attributes()) {
                        if (containsSourceDocumentInList(attr.children())) return true;
                    }
                }
            }
        }
        return false;
    }

    static boolean containsSourceDocumentInList(List<XsltInstruction> instructions) {
        if (instructions == null) return false;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof SourceDocumentInstruction || inst instanceof MergeInstruction) return true;
            boolean[] found = {false};
            forEachChildList(inst, list -> {
                if (!found[0] && containsSourceDocumentInList(list)) found[0] = true;
            });
            if (found[0]) return true;
        }
        return false;
    }

    static void forEachChildList(XsltInstruction inst, Consumer<List<XsltInstruction>> visitor) {
        if (inst == null) return;
        switch (inst) {
            case ChooseInstruction choose -> {
                for (var w : choose.whenClauses()) visitor.accept(w.body());
                if (choose.otherwise() != null) visitor.accept(choose.otherwise());
            }
            case IfInstruction ifInst -> visitor.accept(ifInst.body());
            case ForEachInstruction fe -> visitor.accept(fe.body());
            case ForEachGroupInstruction feg -> visitor.accept(feg.body());
            case IterateInstruction iter -> {
                visitor.accept(iter.body());
                if (iter.onCompletion() != null) visitor.accept(iter.onCompletion().body());
            }
            case TryCatchInstruction tc -> {
                visitor.accept(tc.tryBody());
                if (tc.catchClauses() != null) {
                    for (var cc : tc.catchClauses()) visitor.accept(cc.body());
                }
            }
            case VariableInstruction var -> visitor.accept(var.body());
            case ParamInstruction param -> visitor.accept(param.body());
            case WithParamInstruction wp -> visitor.accept(wp.body());
            case CallTemplateInstruction call -> {
                for (var wp : call.withParams()) visitor.accept(wp.body());
            }
            case SequenceInstruction seq -> visitor.accept(seq.children());
            case DocumentInstruction doc -> visitor.accept(doc.children());
            case ResultDocumentInstruction rd -> visitor.accept(rd.children());
            case CopyInstruction copy -> visitor.accept(copy.children());
            case ElementInstruction elem -> visitor.accept(elem.children());
            case NamespaceInstruction ns -> visitor.accept(ns.children());
            case AttributeInstruction attr -> visitor.accept(attr.children());
            case CommentInstruction c -> visitor.accept(c.children());
            case ProcessingInstructionInstruction pi -> visitor.accept(pi.children());
            case LiteralResultElement lre -> visitor.accept(lre.children());
            case ValueOfInstruction val -> visitor.accept(val.body());
            case MessageInstruction msg -> visitor.accept(msg.body());
            case WherePopulatedInstruction wp -> visitor.accept(wp.children());
            case OnEmptyInstruction oe -> visitor.accept(oe.children());
            case OnNonEmptyInstruction one -> visitor.accept(one.children());
            case ForkInstruction fork -> {
                visitor.accept(fork.children());
                visitor.accept(fork.fallbacks());
            }
            case MapInstruction map -> visitor.accept(map.children());
            case MapEntryInstruction me -> visitor.accept(me.children());
            case FallbackInstruction fb -> visitor.accept(fb.instructions());
            case ConditionalSequenceInstruction cs -> visitor.accept(cs.instructions());
            case AssertInstruction ai -> visitor.accept(ai.children());
            case BreakInstruction brk -> visitor.accept(brk.body());
            case AnalyzeStringInstruction asi -> {
                visitor.accept(asi.matchingSubstring());
                visitor.accept(asi.nonMatchingSubstring());
                visitor.accept(asi.fallbacks());
            }
            case MergeInstruction mi -> {
                visitor.accept(mi.actionChildren());
                visitor.accept(mi.fallbacks());
            }
            default -> {}
        }
    }

    static boolean containsCurrentGroupCall(List<XsltInstruction> instructions) {
        if (instructions == null) return false;
        for (XsltInstruction inst : instructions) {
            switch (inst) {
                case CopyOfInstruction co -> {
                    if (containsCurrentGroupInAst(co.selectAst())) return true;
                }
                case SequenceInstruction seq -> {
                    if (containsCurrentGroupInAst(seq.selectAst()) || containsCurrentGroupCall(seq.children())) return true;
                }
                case ValueOfInstruction val -> {
                    if (containsCurrentGroupInAst(val.selectAst()) || containsCurrentGroupCall(val.body())) return true;
                }
                case ApplyTemplatesInstruction at -> {
                    if (containsCurrentGroupInAst(at.selectAst())) return true;
                }
                case ForEachInstruction fe -> {
                    if (containsCurrentGroupInAst(fe.selectAst()) || containsCurrentGroupCall(fe.body())) return true;
                }
                default -> {
                    boolean[] found = {false};
                    forEachChildList(inst, list -> {
                        if (!found[0] && containsCurrentGroupCall(list)) found[0] = true;
                    });
                    if (found[0]) return true;
                }
            }
        }
        return false;
    }

    static boolean containsCurrentGroupInAst(XPathNode node) {
        if (node == null) return false;
        if (node instanceof FunctionCallExpr fn && "current-group".equals(fn.localName()) && fn.arguments().isEmpty()) {
            return true;
        }
        return switch (node) {
            case PathExpr p -> containsCurrentGroupInAst(p.initialExpr())
                    || p.steps().stream().anyMatch(s -> s.predicates().stream().anyMatch(StreamabilityAstWalkers::containsCurrentGroupInAst));
            case SimpleMapExpr s -> containsCurrentGroupInAst(s.left()) || containsCurrentGroupInAst(s.right());
            case FilterExpr f -> containsCurrentGroupInAst(f.expr()) || f.predicates().stream().anyMatch(StreamabilityAstWalkers::containsCurrentGroupInAst);
            case FunctionCallExpr fn -> fn.arguments().stream().anyMatch(StreamabilityAstWalkers::containsCurrentGroupInAst);
            case BinaryExpr b -> containsCurrentGroupInAst(b.left()) || containsCurrentGroupInAst(b.right());
            default -> false;
        };
    }
}
