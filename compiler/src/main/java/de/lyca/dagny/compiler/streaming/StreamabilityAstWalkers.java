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
import de.lyca.dagny.compiler.xslt.model.ApplyImportsInstruction;
import de.lyca.dagny.compiler.xslt.model.ApplyTemplatesInstruction;
import de.lyca.dagny.compiler.xslt.model.NextMatchInstruction;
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
import de.lyca.dagny.compiler.xslt.model.OnCompletionInstruction;
import de.lyca.dagny.compiler.xslt.model.OnNonEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.ProcessingInstructionInstruction;
import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceLocationIndex;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WherePopulatedInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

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
                if (iter.params() != null) {
                    for (var pr : iter.params()) visitor.accept(pr.body());
                }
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
            case ApplyTemplatesInstruction at -> {
                if (at.withParams() != null) {
                    for (var wp : at.withParams()) visitor.accept(wp.body());
                }
            }
            case ApplyImportsInstruction ai -> {
                if (ai.withParams() != null) {
                    for (var wp : ai.withParams()) visitor.accept(wp.body());
                }
            }
            case NextMatchInstruction nm -> {
                if (nm.withParams() != null) {
                    for (var wp : nm.withParams()) visitor.accept(wp.body());
                }
                visitor.accept(nm.fallbacks());
            }
            case CallTemplateInstruction call -> {
                if (call.withParams() != null) {
                    for (var wp : call.withParams()) visitor.accept(wp.body());
                }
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

    static XsltInstruction rewriteChildren(XsltInstruction inst, UnaryOperator<List<XsltInstruction>> rewriteList, SourceLocationIndex sourceLocations) {
        XsltInstruction result = switch (inst) {
            case ChooseInstruction choose -> {
                List<ChooseInstruction.WhenClause> nextWhens = null;
                for (int i = 0; i < choose.whenClauses().size(); i++) {
                    ChooseInstruction.WhenClause wc = choose.whenClauses().get(i);
                    List<XsltInstruction> body = rewriteList.apply(wc.body());
                    if (body != wc.body()) {
                        if (nextWhens == null) nextWhens = new ArrayList<>(choose.whenClauses());
                        nextWhens.set(i, new ChooseInstruction.WhenClause(wc.test(), wc.testAst(), body, wc.defaultCollation()));
                    }
                }
                List<XsltInstruction> oth = rewriteList.apply(choose.otherwise());
                yield (nextWhens != null || oth != choose.otherwise())
                        ? new ChooseInstruction(nextWhens != null ? nextWhens : choose.whenClauses(), oth, choose.otherwiseDefaultCollation())
                        : choose;
            }
            case IfInstruction i -> {
                List<XsltInstruction> b = rewriteList.apply(i.body());
                yield b != i.body() ? new IfInstruction(i.test(), i.testAst(), b, i.backwardsCompatible()) : i;
            }
            case ForEachInstruction fe -> {
                List<XsltInstruction> b = rewriteList.apply(fe.body());
                yield b != fe.body() ? new ForEachInstruction(fe.select(), fe.selectAst(), fe.sorts(), b, fe.xpathDefaultNamespace(), fe.defaultCollation(), fe.isPerformSort()) : fe;
            }
            case ForEachGroupInstruction feg -> {
                List<XsltInstruction> b = rewriteList.apply(feg.body());
                yield b != feg.body() ? new ForEachGroupInstruction(feg.select(), feg.selectAst(), feg.groupBy(), feg.groupByAst(), feg.groupAdjacent(), feg.groupAdjacentAst(), feg.groupStartingWith(), feg.groupStartingWithAst(), feg.groupEndingWith(), feg.groupEndingWithAst(), feg.bindGroup(), feg.bindGroupingKey(), feg.collation(), feg.defaultCollation(), feg.composite(), feg.sorts(), b, feg.collationTemplate()) : feg;
            }
            case IterateInstruction iter -> {
                List<XsltInstruction> b = rewriteList.apply(iter.body());
                OnCompletionInstruction oc = iter.onCompletion();
                OnCompletionInstruction nextOc = oc;
                if (oc != null) {
                    List<XsltInstruction> ocBody = rewriteList.apply(oc.body());
                    if (ocBody != oc.body()) {
                        nextOc = new OnCompletionInstruction(oc.select(), oc.selectAst(), ocBody);
                        if (sourceLocations != null) sourceLocations.copy(oc, nextOc);
                    }
                }
                yield (b != iter.body() || nextOc != oc) ? new IterateInstruction(iter.select(), iter.selectAst(), iter.params(), b, nextOc) : iter;
            }
            case TryCatchInstruction tc -> {
                List<XsltInstruction> tb = rewriteList.apply(tc.tryBody());
                List<TryCatchInstruction.CatchClause> nextCatches = null;
                if (tc.catchClauses() != null) {
                    for (int i = 0; i < tc.catchClauses().size(); i++) {
                        TryCatchInstruction.CatchClause cc = tc.catchClauses().get(i);
                        List<XsltInstruction> cb = rewriteList.apply(cc.body());
                        if (cb != cc.body()) {
                            if (nextCatches == null) nextCatches = new ArrayList<>(tc.catchClauses());
                            nextCatches.set(i, new TryCatchInstruction.CatchClause(cc.errors(), cc.select(), cc.selectAst(), cb));
                        }
                    }
                }
                yield (tb != tc.tryBody() || nextCatches != null) ? new TryCatchInstruction(tc.select(), tc.selectAst(), tc.rollbackOutput(), tb, nextCatches != null ? nextCatches : tc.catchClauses(), tc.location()) : tc;
            }
            case VariableInstruction v -> {
                List<XsltInstruction> b = rewriteList.apply(v.body());
                yield b != v.body() ? v.withBody(b) : v;
            }
            case ParamInstruction p -> {
                List<XsltInstruction> b = rewriteList.apply(p.body());
                yield b != p.body() ? new ParamInstruction(p.name(), p.select(), p.selectAst(), p.tunnel(), p.required(), b, p.asType(), p.slotIndex()) : p;
            }
            case WithParamInstruction wp -> {
                List<XsltInstruction> b = rewriteList.apply(wp.body());
                yield b != wp.body() ? new WithParamInstruction(wp.name(), wp.select(), wp.selectAst(), wp.tunnel(), b, wp.asType(), wp.slotIndex()) : wp;
            }
            case CallTemplateInstruction ct -> {
                List<WithParamInstruction> wps = rewriteWithParams(ct.withParams(), rewriteList, sourceLocations);
                yield wps != ct.withParams() ? new CallTemplateInstruction(ct.name(), wps) : ct;
            }
            case ApplyTemplatesInstruction at -> {
                List<WithParamInstruction> wps = rewriteWithParams(at.withParams(), rewriteList, sourceLocations);
                yield wps != at.withParams() ? new ApplyTemplatesInstruction(at.select(), at.selectAst(), at.mode(), wps, at.sorts(), at.defaultCollation(), at.backwardsCompatible()) : at;
            }
            case NextMatchInstruction nm -> {
                List<WithParamInstruction> wps = rewriteWithParams(nm.withParams(), rewriteList, sourceLocations);
                List<XsltInstruction> fbs = rewriteList.apply(nm.fallbacks());
                yield (wps != nm.withParams() || fbs != nm.fallbacks()) ? new NextMatchInstruction(wps, fbs) : nm;
            }
            case SequenceInstruction s -> {
                List<XsltInstruction> c = rewriteList.apply(s.children());
                yield c != s.children() ? new SequenceInstruction(s.select(), s.selectAst(), c, s.location()) : s;
            }
            case DocumentInstruction d -> {
                List<XsltInstruction> c = rewriteList.apply(d.children());
                yield c != d.children() ? new DocumentInstruction(d.validation(), d.type(), c) : d;
            }
            case ResultDocumentInstruction rd -> {
                List<XsltInstruction> c = rewriteList.apply(rd.children());
                yield c != rd.children() ? new ResultDocumentInstruction(rd.hrefAvt(), rd.format(), rd.method(), rd.indent(), rd.omitXmlDeclaration(), rd.encoding(), rd.byteOrderMark(), rd.cdataSectionElements(), rd.doctypePublic(), rd.doctypeSystem(), rd.mediaType(), rd.standalone(), rd.outputVersion(), rd.useCharacterMaps(), rd.inScopeNamespaces(), rd.htmlVersion(), rd.allowDuplicateNames(), rd.undeclarePrefixes(), rd.normalizationForm(), rd.escapeUriAttributes(), rd.includeContentType(), c, rd.hrefTemplate(), rd.itemSeparator(), rd.suppressIndentation(), rd.location(), rd.optionTemplates(), rd.parameterDocument(), rd.buildTree(), rd.jsonNodeOutputMethod(), rd.baseUri()) : rd;
            }
            case CopyInstruction cp -> {
                List<XsltInstruction> c = rewriteList.apply(cp.children());
                yield c != cp.children() ? new CopyInstruction(cp.select(), cp.selectAst(), cp.copyNamespaces(), cp.inheritNamespaces(), cp.copyAccumulators(), cp.useAttributeSets(), c) : cp;
            }
            case ElementInstruction el -> {
                List<XsltInstruction> c = rewriteList.apply(el.children());
                yield c != el.children() ? new ElementInstruction(el.id(), el.nameAvt(), el.namespaceAvt(), el.inScopeNamespaces(), el.defaultNamespace(), el.useAttributeSets(), c, el.nameTemplate(), el.namespaceTemplate(), el.inheritNamespaces()) : el;
            }
            case LiteralResultElement lre -> {
                List<XsltInstruction> c = rewriteList.apply(lre.children());
                yield c != lre.children() ? new LiteralResultElement(lre.prefix(), lre.localName(), lre.uri(), lre.useAttributeSets(), lre.attributes(), lre.inScopeNamespaces(), c, lre.defaultCollation(), lre.baseUri(), lre.backwardsCompatible(), lre.inheritNamespaces()) : lre;
            }
            case ForkInstruction fk -> {
                List<XsltInstruction> c = rewriteList.apply(fk.children());
                List<XsltInstruction> f = rewriteList.apply(fk.fallbacks());
                yield (c != fk.children() || f != fk.fallbacks()) ? new ForkInstruction(c, f) : fk;
            }
            case MapInstruction m -> {
                List<XsltInstruction> c = rewriteList.apply(m.children());
                yield c != m.children() ? new MapInstruction(c) : m;
            }
            case MapEntryInstruction me -> {
                List<XsltInstruction> c = rewriteList.apply(me.children());
                yield c != me.children() ? new MapEntryInstruction(me.key(), me.keyAst(), me.select(), me.selectAst(), c) : me;
            }
            case WherePopulatedInstruction wp -> {
                List<XsltInstruction> c = rewriteList.apply(wp.children());
                yield c != wp.children() ? new WherePopulatedInstruction(c) : wp;
            }
            case OnEmptyInstruction oe -> {
                List<XsltInstruction> c = rewriteList.apply(oe.children());
                yield c != oe.children() ? new OnEmptyInstruction(oe.select(), oe.selectAst(), c) : oe;
            }
            case OnNonEmptyInstruction one -> {
                List<XsltInstruction> c = rewriteList.apply(one.children());
                yield c != one.children() ? new OnNonEmptyInstruction(one.select(), one.selectAst(), c) : one;
            }
            case FallbackInstruction fb -> {
                List<XsltInstruction> c = rewriteList.apply(fb.instructions());
                yield c != fb.instructions() ? new FallbackInstruction(c) : fb;
            }
            case ConditionalSequenceInstruction cs -> {
                List<XsltInstruction> c = rewriteList.apply(cs.instructions());
                yield c != cs.instructions() ? new ConditionalSequenceInstruction(c) : cs;
            }
            case AnalyzeStringInstruction asi -> {
                List<XsltInstruction> ms = rewriteList.apply(asi.matchingSubstring());
                List<XsltInstruction> nms = rewriteList.apply(asi.nonMatchingSubstring());
                List<XsltInstruction> fb = rewriteList.apply(asi.fallbacks());
                yield (ms != asi.matchingSubstring() || nms != asi.nonMatchingSubstring() || fb != asi.fallbacks())
                        ? new AnalyzeStringInstruction(asi.select(), asi.selectAst(), asi.regexAvt(), asi.flagsAvt(), ms, nms, fb, asi.regexTemplate(), asi.flagsTemplate())
                        : asi;
            }
            case AssertInstruction ai -> {
                List<XsltInstruction> c = rewriteList.apply(ai.children());
                yield c != ai.children() ? new AssertInstruction(ai.test(), ai.testAst(), ai.errorCodeAvt(), ai.select(), ai.selectAst(), c, ai.errorCodeTemplate()) : ai;
            }
            case BreakInstruction br -> {
                List<XsltInstruction> b = rewriteList.apply(br.body());
                yield b != br.body() ? new BreakInstruction(br.select(), br.selectAst(), b) : br;
            }
            case MessageInstruction msg -> {
                List<XsltInstruction> b = rewriteList.apply(msg.body());
                yield b != msg.body() ? new MessageInstruction(msg.select(), msg.selectAst(), msg.terminateAvt(), msg.errorCodeAvt(), b, msg.terminateTemplate(), msg.errorCodeTemplate()) : msg;
            }
            default -> inst;
        };
        if (sourceLocations != null && result != inst) {
            sourceLocations.copy(inst, result);
        }
        return result;
    }

    private static List<WithParamInstruction> rewriteWithParams(List<WithParamInstruction> wps, UnaryOperator<List<XsltInstruction>> rewriteList, SourceLocationIndex sourceLocations) {
        if (wps == null || wps.isEmpty()) return wps;
        List<WithParamInstruction> next = null;
        for (int i = 0; i < wps.size(); i++) {
            WithParamInstruction wp = wps.get(i);
            List<XsltInstruction> b = rewriteList.apply(wp.body());
            if (b != wp.body()) {
                if (next == null) next = new ArrayList<>(wps);
                WithParamInstruction updated = new WithParamInstruction(wp.name(), wp.select(), wp.selectAst(), wp.tunnel(), b, wp.asType(), wp.slotIndex());
                if (sourceLocations != null) sourceLocations.copy(wp, updated);
                next.set(i, updated);
            }
        }
        return next != null ? next : wps;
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
