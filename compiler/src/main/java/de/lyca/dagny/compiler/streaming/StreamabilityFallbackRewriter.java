// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.ApplyTemplatesInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeSourceDefinition;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceLocationIndex;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.XsltStaticError;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Pass 3 rewriter for XSLT 3.0 §19.10 streamability analysis and fallback.
 * Validates nested {@code xsl:source-document} and {@code xsl:merge} constructs,
 * downgrading only failing streaming attributes under {@link StreamingFallbackPolicy#FALLBACK_TO_NON_STREAMING}.
 */
final class StreamabilityFallbackRewriter {

    private final StreamabilityChecker checker;
    private final Set<String> downgradedAccumulators;
    private final Set<String> downgradedModes;
    private final String defaultMode;
    private final boolean fallback;
    private final SourceLocationIndex sourceLocations;

    private StreamabilityFallbackRewriter(
            StreamabilityChecker checker,
            Set<String> downgradedAccumulators,
            Set<String> downgradedModes,
            String defaultMode,
            boolean fallback,
            SourceLocationIndex sourceLocations) {
        this.checker = checker;
        this.downgradedAccumulators = downgradedAccumulators;
        this.downgradedModes = downgradedModes;
        this.defaultMode = defaultMode;
        this.fallback = fallback;
        this.sourceLocations = sourceLocations;
    }

    static Stylesheet checkAccumulatorsWithFallback(
            StreamabilityChecker checker, Stylesheet sheet, boolean fallback, Set<String> downgraded) {
        List<AccumulatorDefinition> next = null;
        for (int i = 0; i < sheet.accumulators().size(); i++) {
            AccumulatorDefinition acc = sheet.accumulators().get(i);
            if (!acc.streamable()) continue;
            try {
                checker.verifyAccumulator(acc);
            } catch (XsltStaticError e) {
                if (fallback && "XTSE3430".equals(e.getErrorCode())) {
                    if (next == null) next = new ArrayList<>(sheet.accumulators());
                    next.set(i, acc.withStreamable(false));
                    if (acc.name() != null) downgraded.add(acc.name());
                    if (acc.qnameKey() != null) downgraded.add(acc.qnameKey());
                } else {
                    throw e;
                }
            }
        }
        return next != null ? sheet.withAccumulators(next) : sheet;
    }

    static Stylesheet checkFunctionsWithFallback(StreamabilityChecker checker, Stylesheet sheet, boolean fallback) {
        List<FunctionDefinition> next = null;
        for (int i = 0; i < sheet.functions().size(); i++) {
            FunctionDefinition func = sheet.functions().get(i);
            if (func.streamability() == null || "unclassified".equals(func.streamability())) continue;
            try {
                checker.verifyFunction(func);
            } catch (XsltStaticError e) {
                if (fallback && "XTSE3430".equals(e.getErrorCode())) {
                    if (next == null) next = new ArrayList<>(sheet.functions());
                    FunctionDefinition downgraded = func.withStreamability("unclassified");
                    if (sheet.sourceLocations() != null) sheet.sourceLocations().copy(func, downgraded);
                    next.set(i, downgraded);
                } else {
                    throw e;
                }
            }
        }
        return next != null ? sheet.withFunctions(next) : sheet;
    }

    static Stylesheet processNestedStreams(
            Stylesheet stylesheet,
            StreamabilityChecker checker,
            Set<String> downgradedAccumulators,
            Set<String> downgradedModes,
            String defaultMode,
            boolean fallback) {
        if (!StreamabilityAstWalkers.containsSourceDocument(stylesheet)) {
            return stylesheet;
        }
        StreamabilityFallbackRewriter rewriter = new StreamabilityFallbackRewriter(
                checker, downgradedAccumulators, downgradedModes, defaultMode, fallback, stylesheet.sourceLocations());
        Stylesheet updated = stylesheet;
        updated = rewriteTemplates(updated, rewriter);
        updated = rewriteGlobalVariables(updated, rewriter);
        updated = rewriteFunctions(updated, rewriter);
        updated = rewriteAttributeSets(updated, rewriter);
        return updated;
    }

    private static Stylesheet rewriteTemplates(Stylesheet sheet, StreamabilityFallbackRewriter rewriter) {
        if (sheet.templates() == null || sheet.templates().isEmpty()) return sheet;
        List<TemplateRule> next = null;
        for (int i = 0; i < sheet.templates().size(); i++) {
            TemplateRule t = sheet.templates().get(i);
            List<XsltInstruction> body = rewriter.rewriteList(t.body());
            if (body != t.body()) {
                if (next == null) next = new ArrayList<>(sheet.templates());
                TemplateRule updated = t.withBody(body);
                if (rewriter.sourceLocations != null) rewriter.sourceLocations.copy(t, updated);
                next.set(i, updated);
            }
        }
        return next != null ? sheet.withTemplates(next) : sheet;
    }

    private static Stylesheet rewriteGlobalVariables(Stylesheet sheet, StreamabilityFallbackRewriter rewriter) {
        if (sheet.globalVariables() == null || sheet.globalVariables().isEmpty()) return sheet;
        List<VariableInstruction> next = null;
        for (int i = 0; i < sheet.globalVariables().size(); i++) {
            VariableInstruction v = sheet.globalVariables().get(i);
            List<XsltInstruction> body = rewriter.rewriteList(v.body());
            if (body != v.body()) {
                if (next == null) next = new ArrayList<>(sheet.globalVariables());
                VariableInstruction updated = v.withBody(body);
                if (rewriter.sourceLocations != null) rewriter.sourceLocations.copy(v, updated);
                next.set(i, updated);
            }
        }
        return next != null ? sheet.withGlobalVariables(next) : sheet;
    }

    private static Stylesheet rewriteFunctions(Stylesheet sheet, StreamabilityFallbackRewriter rewriter) {
        if (sheet.functions() == null || sheet.functions().isEmpty()) return sheet;
        List<FunctionDefinition> next = null;
        for (int i = 0; i < sheet.functions().size(); i++) {
            FunctionDefinition fn = sheet.functions().get(i);
            List<XsltInstruction> body = rewriter.rewriteList(fn.body());
            if (body != fn.body()) {
                if (next == null) next = new ArrayList<>(sheet.functions());
                FunctionDefinition updated = fn.withBody(body);
                if (rewriter.sourceLocations != null) rewriter.sourceLocations.copy(fn, updated);
                next.set(i, updated);
            }
        }
        return next != null ? sheet.withFunctions(next) : sheet;
    }

    private static Stylesheet rewriteAttributeSets(Stylesheet sheet, StreamabilityFallbackRewriter rewriter) {
        if (sheet.attributeSets() == null || sheet.attributeSets().isEmpty()) return sheet;
        List<AttributeSetDefinition> next = null;
        for (int i = 0; i < sheet.attributeSets().size(); i++) {
            AttributeSetDefinition asd = sheet.attributeSets().get(i);
            if (asd.attributes() == null || asd.attributes().isEmpty()) continue;
            List<AttributeInstruction> nextAttrs = null;
            for (int j = 0; j < asd.attributes().size(); j++) {
                AttributeInstruction attr = asd.attributes().get(j);
                List<XsltInstruction> children = rewriter.rewriteList(attr.children());
                if (children != attr.children()) {
                    if (nextAttrs == null) nextAttrs = new ArrayList<>(asd.attributes());
                    AttributeInstruction updated = attr.withChildren(children);
                    if (rewriter.sourceLocations != null) rewriter.sourceLocations.copy(attr, updated);
                    nextAttrs.set(j, updated);
                }
            }
            if (nextAttrs != null) {
                if (next == null) next = new ArrayList<>(sheet.attributeSets());
                next.set(i, asd.withAttributes(nextAttrs));
            }
        }
        return next != null ? sheet.withAttributeSets(next) : sheet;
    }

    private List<XsltInstruction> rewriteList(List<XsltInstruction> list) {
        if (list == null || list.isEmpty()) return list;
        if (!containsNestedStream(list)) return list;
        List<XsltInstruction> next = null;
        for (int i = 0; i < list.size(); i++) {
            XsltInstruction orig = list.get(i);
            XsltInstruction updated = rewriteInstruction(orig);
            if (updated != orig) {
                if (next == null) next = new ArrayList<>(list);
                next.set(i, updated);
            }
        }
        return next != null ? next : list;
    }

    private XsltInstruction rewriteInstruction(XsltInstruction inst) {
        if (inst == null) return null;
        if (inst instanceof SourceDocumentInstruction sdi) {
            return rewriteSourceDocument(sdi);
        }
        if (inst instanceof MergeInstruction mi) {
            return rewriteMerge(mi);
        }
        if (!containsNestedStream(List.of(inst))) {
            return inst;
        }
        return StreamabilityAstWalkers.rewriteChildren(inst, this::rewriteList, sourceLocations);
    }

    private SourceDocumentInstruction rewriteSourceDocument(SourceDocumentInstruction sdi) {
        List<XsltInstruction> children = rewriteList(sdi.children());
        List<XsltInstruction> fallbacks = rewriteList(sdi.fallbacks());
        SourceDocumentInstruction candidate = (children != sdi.children() || fallbacks != sdi.fallbacks())
                ? sdi.withChildrenAndFallbacks(children, fallbacks)
                : sdi;
        if (sourceLocations != null && candidate != sdi) sourceLocations.copy(sdi, candidate);

        if (!isStreamableAttr(candidate.streamable())) {
            return candidate;
        }
        if (fallback && (referencesDowngradedAccumulator(candidate.useAccumulators())
                || invokesDowngradedMode(candidate.children()))) {
            SourceDocumentInstruction downgraded = candidate.withStreamable("no");
            if (sourceLocations != null) sourceLocations.copy(candidate, downgraded);
            return downgraded;
        }
        try {
            checker.verifySourceDocument(candidate);
            return candidate;
        } catch (XsltStaticError e) {
            if (fallback && "XTSE3430".equals(e.getErrorCode())) {
                SourceDocumentInstruction downgraded = candidate.withStreamable("no");
                if (sourceLocations != null) sourceLocations.copy(candidate, downgraded);
                return downgraded;
            }
            throw e;
        }
    }

    private MergeInstruction rewriteMerge(MergeInstruction mi) {
        List<XsltInstruction> action = rewriteList(mi.actionChildren());
        List<XsltInstruction> fallbacks = rewriteList(mi.fallbacks());
        List<MergeSourceDefinition> sources = mi.sources();
        List<MergeSourceDefinition> nextSources = null;
        if (sources != null) {
            for (int i = 0; i < sources.size(); i++) {
                MergeSourceDefinition src = sources.get(i);
                if (!isStreamableAttr(src.streamable())) continue;
                if (fallback && referencesDowngradedAccumulator(src.useAccumulators())) {
                    if (nextSources == null) nextSources = new ArrayList<>(sources);
                    nextSources.set(i, src.withStreamable("no"));
                    continue;
                }
                try {
                    checker.verifyMergeSource(src);
                } catch (XsltStaticError e) {
                    if (fallback && "XTSE3430".equals(e.getErrorCode())) {
                        if (nextSources == null) nextSources = new ArrayList<>(sources);
                        nextSources.set(i, src.withStreamable("no"));
                    } else {
                        throw e;
                    }
                }
            }
        }
        if (nextSources != null || action != mi.actionChildren() || fallbacks != mi.fallbacks()) {
            MergeInstruction updated = mi.withSourcesAndChildren(nextSources != null ? nextSources : sources, action, fallbacks);
            if (sourceLocations != null) sourceLocations.copy(mi, updated);
            return updated;
        }
        return mi;
    }

    private static boolean containsNestedStream(List<XsltInstruction> list) {
        return StreamabilityAstWalkers.containsSourceDocumentInList(list);
    }

    static boolean isStreamableAttr(String streamable) {
        return "yes".equalsIgnoreCase(streamable) || "true".equalsIgnoreCase(streamable) || "1".equals(streamable);
    }

    private boolean referencesDowngradedAccumulator(String useAccumulators) {
        if (downgradedAccumulators.isEmpty() || useAccumulators == null || useAccumulators.isBlank()) {
            return false;
        }
        for (String token : useAccumulators.trim().split("\\s+")) {
            if ("#all".equals(token) || matchesAccumulatorName(token)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesAccumulatorName(String token) {
        if (downgradedAccumulators.contains(token)) return true;
        String local = StreamabilityAstWalkers.extractLocal(token);
        for (String acc : downgradedAccumulators) {
            if (acc.equals(local) || StreamabilityAstWalkers.extractLocal(acc).equals(local)) {
                return true;
            }
        }
        return false;
    }

    private boolean invokesDowngradedMode(List<XsltInstruction> list) {
        if (downgradedModes.isEmpty() || list == null || list.isEmpty()) return false;
        for (XsltInstruction inst : list) {
            if (inst instanceof ApplyTemplatesInstruction at) {
                String modeAttr = at.mode();
                if (modeAttr == null || modeAttr.isBlank()) {
                    if (downgradedModes.contains(defaultMode)) return true;
                } else {
                    for (String m : modeAttr.trim().split("\\s+")) {
                        String norm = StreamabilityChecker.normalizeModeName(m, defaultMode);
                        if (downgradedModes.contains(norm)) return true;
                    }
                }
            }
            boolean[] found = {false};
            StreamabilityAstWalkers.forEachChildList(inst, childList -> {
                if (!found[0] && invokesDowngradedMode(childList)) found[0] = true;
            });
            if (found[0]) return true;
        }
        return false;
    }
}
