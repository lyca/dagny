// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.runtime.nodestore.NodeKind;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Holds indexed rule buckets for a specific XSLT mode.
 */
public final class ModeRuleSet {

    private final String mode;
    private final Int2ObjectMap<RuleChain> elementRules;
    private final RuleChain elementWildcards;
    private final Int2ObjectMap<RuleChain> attributeRules;
    private final RuleChain attributeWildcards;
    private final RuleChain textRules;
    private final RuleChain documentRules;
    private final RuleChain commentRules;
    private final RuleChain piRules;
    private final RuleChain namespaceRules;
    private final RuleChain anyNodeRules;
    private final RuleChain allRules;

    private final RuleChain effectiveElementWildcards;
    private final RuleChain effectiveAttributeWildcards;
    private final RuleChain effectiveTextRules;
    private final RuleChain effectiveDocumentRules;
    private final RuleChain effectiveCommentRules;
    private final RuleChain effectivePiRules;
    private final RuleChain effectiveNamespaceRules;

    public ModeRuleSet(
            String mode,
            Int2ObjectMap<RuleChain> elementRules,
            RuleChain elementWildcards,
            Int2ObjectMap<RuleChain> attributeRules,
            RuleChain attributeWildcards,
            RuleChain textRules,
            RuleChain documentRules,
            RuleChain commentRules,
            RuleChain piRules,
            RuleChain namespaceRules,
            RuleChain anyNodeRules,
            RuleChain allRules
    ) {
        this(
                mode, elementRules, elementWildcards, attributeRules, attributeWildcards,
                textRules, documentRules, commentRules, piRules, namespaceRules, anyNodeRules, allRules,
                anyNodeRules == null || anyNodeRules.isEmpty() ? elementWildcards : elementWildcards.concat(anyNodeRules),
                anyNodeRules == null || anyNodeRules.isEmpty() ? attributeWildcards : attributeWildcards.concat(anyNodeRules),
                anyNodeRules == null || anyNodeRules.isEmpty() ? textRules : textRules.concat(anyNodeRules),
                documentRules,
                anyNodeRules == null || anyNodeRules.isEmpty() ? commentRules : commentRules.concat(anyNodeRules),
                anyNodeRules == null || anyNodeRules.isEmpty() ? piRules : piRules.concat(anyNodeRules),
                anyNodeRules == null || anyNodeRules.isEmpty() ? namespaceRules : namespaceRules.concat(anyNodeRules)
        );
    }

    public ModeRuleSet(
            String mode,
            Int2ObjectMap<RuleChain> elementRules,
            RuleChain elementWildcards,
            Int2ObjectMap<RuleChain> attributeRules,
            RuleChain attributeWildcards,
            RuleChain textRules,
            RuleChain documentRules,
            RuleChain commentRules,
            RuleChain piRules,
            RuleChain namespaceRules,
            RuleChain anyNodeRules,
            RuleChain allRules,
            RuleChain effectiveElementWildcards,
            RuleChain effectiveAttributeWildcards,
            RuleChain effectiveTextRules,
            RuleChain effectiveDocumentRules,
            RuleChain effectiveCommentRules,
            RuleChain effectivePiRules,
            RuleChain effectiveNamespaceRules
    ) {
        this.mode = mode != null ? mode : "#default";
        this.elementRules = elementRules != null ? elementRules : new Int2ObjectMap<>();
        this.elementWildcards = elementWildcards != null ? elementWildcards : RuleChain.EMPTY;
        this.attributeRules = attributeRules != null ? attributeRules : new Int2ObjectMap<>();
        this.attributeWildcards = attributeWildcards != null ? attributeWildcards : RuleChain.EMPTY;
        this.textRules = textRules != null ? textRules : RuleChain.EMPTY;
        this.documentRules = documentRules != null ? documentRules : RuleChain.EMPTY;
        this.commentRules = commentRules != null ? commentRules : RuleChain.EMPTY;
        this.piRules = piRules != null ? piRules : RuleChain.EMPTY;
        this.namespaceRules = namespaceRules != null ? namespaceRules : RuleChain.EMPTY;
        this.anyNodeRules = anyNodeRules != null ? anyNodeRules : RuleChain.EMPTY;
        this.allRules = allRules != null ? allRules : RuleChain.EMPTY;
        this.effectiveElementWildcards = effectiveElementWildcards != null ? effectiveElementWildcards : this.elementWildcards;
        this.effectiveAttributeWildcards = effectiveAttributeWildcards != null ? effectiveAttributeWildcards : this.attributeWildcards;
        this.effectiveTextRules = effectiveTextRules != null ? effectiveTextRules : this.textRules;
        this.effectiveDocumentRules = effectiveDocumentRules != null ? effectiveDocumentRules : this.documentRules;
        this.effectiveCommentRules = effectiveCommentRules != null ? effectiveCommentRules : this.commentRules;
        this.effectivePiRules = effectivePiRules != null ? effectivePiRules : this.piRules;
        this.effectiveNamespaceRules = effectiveNamespaceRules != null ? effectiveNamespaceRules : this.namespaceRules;
    }

    public static Builder builder(String mode) {
        return new Builder(mode);
    }

    public static ModeRuleSet empty(String mode) {
        return new Builder(mode).build();
    }

    public String mode() {
        return mode;
    }

    public Int2ObjectMap<RuleChain> elementRules() {
        return elementRules;
    }

    public RuleChain elementWildcards() {
        return elementWildcards;
    }

    public Int2ObjectMap<RuleChain> attributeRules() {
        return attributeRules;
    }

    public RuleChain attributeWildcards() {
        return attributeWildcards;
    }

    public RuleChain textRules() {
        return textRules;
    }

    public RuleChain documentRules() {
        return documentRules;
    }

    public RuleChain commentRules() {
        return commentRules;
    }

    public RuleChain piRules() {
        return piRules;
    }

    public RuleChain namespaceRules() {
        return namespaceRules;
    }

    public RuleChain anyNodeRules() {
        return anyNodeRules;
    }

    public RuleChain allRules() {
        return allRules;
    }

    public RuleChain effectiveElementWildcards() {
        return effectiveElementWildcards;
    }

    public RuleChain effectiveAttributeWildcards() {
        return effectiveAttributeWildcards;
    }

    public RuleChain getElementRules(int fingerprint) {
        RuleChain chain = elementRules.get(fingerprint);
        return chain != null ? chain : RuleChain.EMPTY;
    }

    public RuleChain getAttributeRules(int fingerprint) {
        RuleChain chain = attributeRules.get(fingerprint);
        return chain != null ? chain : RuleChain.EMPTY;
    }

    public RuleChain getRulesForKind(byte nodeKind) {
        return switch (nodeKind) {
            case NodeKind.TEXT -> textRules;
            case NodeKind.DOCUMENT -> documentRules;
            case NodeKind.COMMENT -> commentRules;
            case NodeKind.PROCESSING_INSTRUCTION -> piRules;
            case NodeKind.NAMESPACE -> namespaceRules;
            default -> RuleChain.EMPTY;
        };
    }

    public RuleChain getEffectiveRulesForKind(byte nodeKind) {
        return switch (nodeKind) {
            case NodeKind.TEXT -> effectiveTextRules;
            case NodeKind.DOCUMENT -> effectiveDocumentRules;
            case NodeKind.COMMENT -> effectiveCommentRules;
            case NodeKind.PROCESSING_INSTRUCTION -> effectivePiRules;
            case NodeKind.NAMESPACE -> effectiveNamespaceRules;
            default -> RuleChain.EMPTY;
        };
    }

    public static final class Builder {
        private final String mode;
        private final Map<Integer, List<RuleEntry>> elementBuckets = new HashMap<>();
        private final List<RuleEntry> elementWildcards = new ArrayList<>();
        private final Map<Integer, List<RuleEntry>> attributeBuckets = new HashMap<>();
        private final List<RuleEntry> attributeWildcards = new ArrayList<>();
        private final List<RuleEntry> textRules = new ArrayList<>();
        private final List<RuleEntry> documentRules = new ArrayList<>();
        private final List<RuleEntry> commentRules = new ArrayList<>();
        private final List<RuleEntry> piRules = new ArrayList<>();
        private final List<RuleEntry> namespaceRules = new ArrayList<>();
        private final List<RuleEntry> anyNodeRules = new ArrayList<>();
        private final List<RuleEntry> allRules = new ArrayList<>();

        public Builder(String mode) {
            this.mode = mode != null ? mode : "#default";
        }

        public Builder addRule(RuleEntry entry, PatternClassification classification) {
            Objects.requireNonNull(entry, "entry must not be null");
            allRules.add(entry);

            if (classification == null) {
                anyNodeRules.add(entry);
                return this;
            }

            switch (classification.bucketKind()) {
                case ELEMENT_SPECIFIC -> {
                    int fp = classification.fingerprint();
                    elementBuckets.computeIfAbsent(fp, k -> new ArrayList<>()).add(entry);
                }
                case ELEMENT_WILDCARD -> elementWildcards.add(entry);
                case ATTRIBUTE_SPECIFIC -> {
                    int fp = classification.fingerprint();
                    attributeBuckets.computeIfAbsent(fp, k -> new ArrayList<>()).add(entry);
                }
                case ATTRIBUTE_WILDCARD -> attributeWildcards.add(entry);
                case TEXT -> textRules.add(entry);
                case DOCUMENT -> documentRules.add(entry);
                case COMMENT -> commentRules.add(entry);
                case PROCESSING_INSTRUCTION -> piRules.add(entry);
                case NAMESPACE -> namespaceRules.add(entry);
                case ANY_NODE -> anyNodeRules.add(entry);
            }
            return this;
        }

        private static List<RuleEntry> combine(List<RuleEntry> a, List<RuleEntry> b) {
            List<RuleEntry> result = new ArrayList<>(a.size() + b.size());
            result.addAll(a);
            result.addAll(b);
            return result;
        }

        public ModeRuleSet build() {
            AtomicInteger conflictGroupCounter = new AtomicInteger(0);

            Int2ObjectMap<RuleChain> elemMap = new Int2ObjectMap<>(elementBuckets.size());
            for (Map.Entry<Integer, List<RuleEntry>> e : elementBuckets.entrySet()) {
                elemMap.put(e.getKey(), RuleChain.sortAndMarkConflicts(e.getValue(), conflictGroupCounter));
            }

            Int2ObjectMap<RuleChain> attrMap = new Int2ObjectMap<>(attributeBuckets.size());
            for (Map.Entry<Integer, List<RuleEntry>> e : attributeBuckets.entrySet()) {
                attrMap.put(e.getKey(), RuleChain.sortAndMarkConflicts(e.getValue(), conflictGroupCounter));
            }

            RuleChain elemWild = RuleChain.sortAndMarkConflicts(elementWildcards, conflictGroupCounter);
            RuleChain attrWild = RuleChain.sortAndMarkConflicts(attributeWildcards, conflictGroupCounter);
            RuleChain text = RuleChain.sortAndMarkConflicts(textRules, conflictGroupCounter);
            RuleChain doc = RuleChain.sortAndMarkConflicts(documentRules, conflictGroupCounter);
            RuleChain comment = RuleChain.sortAndMarkConflicts(commentRules, conflictGroupCounter);
            RuleChain pi = RuleChain.sortAndMarkConflicts(piRules, conflictGroupCounter);
            RuleChain ns = RuleChain.sortAndMarkConflicts(namespaceRules, conflictGroupCounter);
            RuleChain any = RuleChain.sortAndMarkConflicts(anyNodeRules, conflictGroupCounter);
            RuleChain all = RuleChain.sortAndMarkConflicts(allRules, conflictGroupCounter);

            RuleChain effElemWild = anyNodeRules.isEmpty()
                    ? elemWild
                    : RuleChain.sortAndMarkConflicts(combine(elementWildcards, anyNodeRules), conflictGroupCounter);
            RuleChain effAttrWild = anyNodeRules.isEmpty()
                    ? attrWild
                    : RuleChain.sortAndMarkConflicts(combine(attributeWildcards, anyNodeRules), conflictGroupCounter);
            RuleChain effText = anyNodeRules.isEmpty()
                    ? text
                    : RuleChain.sortAndMarkConflicts(combine(textRules, anyNodeRules), conflictGroupCounter);
            RuleChain effDoc = anyNodeRules.isEmpty()
                    ? doc
                    : RuleChain.sortAndMarkConflicts(combine(documentRules, anyNodeRules), conflictGroupCounter);
            RuleChain effComment = anyNodeRules.isEmpty()
                    ? comment
                    : RuleChain.sortAndMarkConflicts(combine(commentRules, anyNodeRules), conflictGroupCounter);
            RuleChain effPi = anyNodeRules.isEmpty()
                    ? pi
                    : RuleChain.sortAndMarkConflicts(combine(piRules, anyNodeRules), conflictGroupCounter);
            RuleChain effNs = anyNodeRules.isEmpty()
                    ? ns
                    : RuleChain.sortAndMarkConflicts(combine(namespaceRules, anyNodeRules), conflictGroupCounter);

            return new ModeRuleSet(
                    mode,
                    elemMap,
                    elemWild,
                    attrMap,
                    attrWild,
                    text,
                    doc,
                    comment,
                    pi,
                    ns,
                    any,
                    all,
                    effElemWild,
                    effAttrWild,
                    effText,
                    effDoc,
                    effComment,
                    effPi,
                    effNs
            );
        }
    }
}
