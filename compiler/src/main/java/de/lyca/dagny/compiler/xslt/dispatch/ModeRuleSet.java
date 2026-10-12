package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.runtime.nodestore.NodeKind;

import java.util.*;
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
                    all
            );
        }
    }
}
