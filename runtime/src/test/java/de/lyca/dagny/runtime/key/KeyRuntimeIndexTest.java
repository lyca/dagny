// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.key;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.Executable;
import de.lyca.dagny.runtime.transform.ExecutionEntry;
import de.lyca.dagny.runtime.transform.KeyDefinition;
import de.lyca.dagny.runtime.transform.RuleBook;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KeyRuntimeIndexTest {

    private static FlatNodeStore buildSampleStore() {
        FlatNodeStoreBuilder b = FlatNodeStore.builder();
        b.startDocument();
        b.startElement("root");
        b.startElement("branch");
        b.addAttribute("id", "b1");
        b.startElement("item");
        b.addAttribute("code", "alpha");
        b.addText("one");
        b.endElement();
        b.startElement("item");
        b.addAttribute("code", "beta");
        b.addText("two");
        b.endElement();
        b.endElement();
        b.startElement("branch");
        b.addAttribute("id", "b2");
        b.startElement("item");
        b.addAttribute("code", "alpha");
        b.addText("three");
        b.endElement();
        b.endElement();
        b.endElement();
        b.endDocument();
        return b.build();
    }

    @Test
    void buildsIndexAtMostOncePerDocumentAndResetsOnControllerReset() {
        FlatNodeStore store = buildSampleStore();
        AtomicInteger matchEvaluations = new AtomicInteger();

        KeyDefinition def = new KeyDefinition() {
            @Override public String name() { return "by-code"; }
            @Override public String match() { return "item"; }
            @Override public String use() { return "@code"; }
            @Override public boolean composite() { return false; }
            @Override public String collation() { return null; }
            @Override public boolean hasSequenceConstructor() { return false; }
            @Override
            public boolean matches(NodeStore s, int node, Controller ctrl) {
                matchEvaluations.incrementAndGet();
                return s.getNodeKind(node) == NodeKind.ELEMENT && "item".equals(s.getLocalName(node));
            }
            @Override
            public Sequence evaluateUse(NodeStore s, int node, Controller ctrl) {
                String code = s.getAttribute(node, "code");
                return code != null ? DoeStringValue.of(code) : Sequence.empty();
            }
        };

        Controller ctrl = new Controller();
        ctrl.setCurrentKeys(List.of(def));

        int expectedNodesVisited = store.nodeCount();
        for (int i = 0; i < 500; i++) {
            Sequence hit = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("by-code"), StringValue.of("alpha"), null);
            assertThat(hit.size()).isEqualTo(2);
            assertThat(hit.itemAt(0).stringValue()).isEqualTo("one");
            assertThat(hit.itemAt(1).stringValue()).isEqualTo("three");
        }
        assertThat(matchEvaluations.get()).isEqualTo(expectedNodesVisited);

        // DoeStringValue lookup matches DoeStringValue / StringValue index entry
        Sequence doeHit = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("by-code"), DoeStringValue.of("beta"), null);
        assertThat(doeHit.size()).isEqualTo(1);
        assertThat(doeHit.head().stringValue()).isEqualTo("two");
        assertThat(matchEvaluations.get()).isEqualTo(expectedNodesVisited);

        // 3-arg subtree lookup reuses the same index without re-scanning
        int branch2 = store.getNextSibling(store.getFirstChild(store.getFirstChild(0)));
        Sequence topHit = KeyRuntime.lookupKey(
                ctrl, store, 0, StringValue.of("by-code"), StringValue.of("alpha"), new NodeItem(store, branch2));
        assertThat(topHit.size()).isEqualTo(1);
        assertThat(topHit.head().stringValue()).isEqualTo("three");
        assertThat(matchEvaluations.get()).isEqualTo(expectedNodesVisited);

        // Controller.reset() clears key index cache
        ctrl.reset();
        ctrl.setCurrentKeys(List.of(def));
        KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("by-code"), StringValue.of("alpha"), null);
        assertThat(matchEvaluations.get()).isEqualTo(expectedNodesVisited * 2);
    }

    @Test
    void thirdArgNonNodeThrowsTypeErrorXPTY0004() {
        FlatNodeStore store = buildSampleStore();
        KeyDefinition def = new KeyDefinition() {
            @Override public String name() { return "k"; }
            @Override public String match() { return "item"; }
            @Override public String use() { return "@code"; }
            @Override public boolean composite() { return false; }
            @Override public String collation() { return null; }
            @Override public boolean hasSequenceConstructor() { return false; }
        };
        Controller ctrl = new Controller();
        ctrl.setCurrentKeys(List.of(def));

        assertThatThrownBy(() -> KeyRuntime.lookupKey(
                ctrl, store, 0, StringValue.of("k"), StringValue.of("alpha"), StringValue.of("not-a-node")))
                .isInstanceOf(TypeError.class)
                .hasMessageContaining("XPTY0004");
    }

    @Test
    void circularDependencyThrowsXTDE0640AndDoesNotCachePartialIndex() {
        FlatNodeStore store = buildSampleStore();
        AtomicInteger evalCount = new AtomicInteger();
        KeyDefinition circular = new KeyDefinition() {
            @Override public String name() { return "circ"; }
            @Override public String match() { return "item"; }
            @Override public String use() { return "key('circ', 'x')"; }
            @Override public boolean composite() { return false; }
            @Override public String collation() { return null; }
            @Override public boolean hasSequenceConstructor() { return false; }
            @Override
            public boolean matches(NodeStore s, int node, Controller ctrl) {
                evalCount.incrementAndGet();
                return s.getNodeKind(node) == NodeKind.ELEMENT && "item".equals(s.getLocalName(node));
            }
            @Override
            public Sequence evaluateUse(NodeStore s, int node, Controller ctrl) {
                return KeyRuntime.lookupKey(ctrl, s, node, StringValue.of("circ"), StringValue.of("x"), null);
            }
        };

        Controller ctrl = new Controller();
        ctrl.setCurrentKeys(List.of(circular));

        assertThatThrownBy(() -> KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("circ"), StringValue.of("x"), null))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("XTDE0640");
        assertThat(ctrl.isKeyEvaluating("circ")).isFalse();
        assertThat(ctrl.keyIndexCache()).isEmpty();

        // Calling again must still throw XTDE0640 (no partial index cached)
        int afterFirst = evalCount.get();
        assertThatThrownBy(() -> KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("circ"), StringValue.of("x"), null))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("XTDE0640");
        assertThat(evalCount.get()).isGreaterThan(afterFirst);
    }

    @Test
    void isolatesIndexesByPackageAndBackwardsCompatibleMode() {
        FlatNodeStore store = buildSampleStore();
        KeyDefinition rootDef = new KeyDefinition() {
            @Override public String name() { return "k"; }
            @Override public String match() { return "item"; }
            @Override public String use() { return "1.0"; }
            @Override public boolean composite() { return false; }
            @Override public String collation() { return null; }
            @Override public boolean hasSequenceConstructor() { return false; }
            @Override public boolean matches(NodeStore s, int node, Controller ctrl) {
                return s.getNodeKind(node) == NodeKind.ELEMENT && "item".equals(s.getLocalName(node));
            }
            @Override public Sequence evaluateUse(NodeStore s, int node, Controller ctrl) {
                return DoubleValue.of(1.0);
            }
        };
        KeyDefinition pkgDef = new KeyDefinition() {
            @Override public String name() { return "k"; }
            @Override public String match() { return "branch"; }
            @Override public String use() { return "@id"; }
            @Override public boolean composite() { return false; }
            @Override public String collation() { return null; }
            @Override public boolean hasSequenceConstructor() { return false; }
            @Override public boolean matches(NodeStore s, int node, Controller ctrl) {
                return s.getNodeKind(node) == NodeKind.ELEMENT && "branch".equals(s.getLocalName(node));
            }
            @Override public Sequence evaluateUse(NodeStore s, int node, Controller ctrl) {
                return StringValue.of(s.getAttribute(node, "id"));
            }
        };

        Object pkgToken = new Object();
        Executable exec = new Executable(
                StaticContext.empty(),
                List.of(),
                Map.of(),
                Map.of(),
                RuleBook.empty(),
                null,
                List.of(),
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                null,
                null,
                Map.of(),
                Map.of(),
                null,
                Map.of(pkgToken, List.of(pkgDef)),
                Map.of());

        Controller ctrl = new Controller(exec);
        ctrl.setCurrentKeys(List.of(rootDef));

        // XSLT 3.0 mode: DoubleValue(1.0) matches FloatValue(1.0f), not StringValue("1")
        Sequence numHit = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("k"), FloatValue.of(1.0f), null);
        assertThat(numHit.size()).isEqualTo(3);
        Sequence strMiss = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("k"), StringValue.of("1"), null);
        assertThat(strMiss.isEmpty()).isTrue();

        // XSLT 1.0 backwards-compatible mode: DoubleValue(1.0) matches StringValue("1")
        ctrl.backwardsCompatibleStack().push(true);
        Sequence bcHit = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("k"), StringValue.of("1"), null);
        assertThat(bcHit.size()).isEqualTo(3);
        ctrl.backwardsCompatibleStack().pop();

        // Package switch uses package's own key definitions
        ctrl.pushPackageStylesheet(pkgToken);
        Sequence pkgHit = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("k"), StringValue.of("b2"), null);
        assertThat(pkgHit.size()).isEqualTo(1);
        assertThat(pkgHit.head().stringValue()).isEqualTo("three");
        ctrl.popPackageStylesheet();
    }

    @Test
    void buildsIdAndIdrefIndexOnceAndClearsOnControllerReset() {
        FlatNodeStoreBuilder b = FlatNodeStore.builder();
        b.startDocument();
        b.startElement("root");
        b.startElement("sec");
        int dtdIdAttr = b.addAttribute("key", "x1");
        b.addAttribute("xml", NamePool.NS_XML, "id", "x1-alt");
        b.addText("alpha");
        b.endElement();
        b.startElement("ref");
        int dtdRefAttr = b.addAttribute("targets", "x1 x1-alt");
        b.endElement();
        b.startElement("dummy");
        b.endElement();
        b.endElement();
        b.endDocument();

        DtdMetadata dtd = new DtdMetadata();
        dtd.markIdAttribute(dtdIdAttr);
        dtd.markIdrefAttribute(dtdRefAttr);
        b.setDtdMetadata(dtd);
        FlatNodeStore store = b.build();

        Controller ctrl = new Controller();
        assertThat(ctrl.idIndexCache()).isEmpty();

        int dummyNode = store.getNextSibling(store.getNextSibling(store.getFirstChild(store.getFirstChild(0))));
        Sequence idHit = KeyRuntime.lookupId(ctrl, store, 0, StringValue.of("x1 x1-alt"), new NodeItem(store, dummyNode));
        assertThat(idHit.size()).isEqualTo(1);
        assertThat(idHit.head().stringValue()).isEqualTo("alpha");
        assertThat(ctrl.idIndexCache()).containsKey(store);

        Sequence elemWithId = KeyRuntime.lookupElementWithId(ctrl, store, 0, StringValue.of("x1"), null);
        assertThat(elemWithId.size()).isEqualTo(1);

        Sequence idrefHit = KeyRuntime.lookupIdref(ctrl, store, 0, StringValue.of("x1-alt"), null);
        assertThat(idrefHit.size()).isEqualTo(1);
        assertThat(idrefHit.head().stringValue()).isEqualTo("x1 x1-alt");

        ctrl.reset();
        assertThat(ctrl.idIndexCache()).isEmpty();
    }

    @Test
    void deeplyNestedIdLookupDoesNotStackOverflow() {
        final int depth = 3_000;
        FlatNodeStoreBuilder b = FlatNodeStore.builder();
        b.startDocument();
        for (int i = 0; i < depth; i++) {
            b.startElement("n");
        }
        b.startElement("target");
        b.addAttribute("xml", NamePool.NS_XML, "id", "deep-id");
        b.addText("found-deep");
        b.endElement();
        for (int i = 0; i < depth; i++) {
            b.endElement();
        }
        b.endDocument();
        FlatNodeStore store = b.build();

        Controller ctrl = new Controller();
        Sequence hit = KeyRuntime.lookupId(ctrl, store, 0, StringValue.of("deep-id"), null);
        assertThat(hit.size()).isEqualTo(1);
        assertThat(hit.head().stringValue()).isEqualTo("found-deep");
    }

    @Test
    void deadNoOpMethodsAreRemovedFromKeyRuntime() {
        List<String> methodNames = Arrays.stream(KeyRuntime.class.getDeclaredMethods())
                .map(Method::getName)
                .toList();
        assertThat(methodNames).doesNotContain("registerStylesheetKeys", "unregisterStylesheet", "clearAll");
    }

    @Test
    void multiHitKeyAndIdLookupsReturnCanonicalNodeSequences() {
        FlatNodeStoreBuilder b = FlatNodeStore.builder();
        b.startDocument();
        b.startElement("root");
        b.startElement("branch");
        b.startElement("item");
        b.addAttribute("xml", NamePool.NS_XML, "id", "id1");
        b.addAttribute("code", "dup");
        b.addText("one");
        b.endElement();
        b.startElement("item");
        b.addAttribute("xml", NamePool.NS_XML, "id", "id2");
        b.addAttribute("code", "dup");
        b.addText("two");
        b.endElement();
        b.startElement("item");
        b.addAttribute("xml", NamePool.NS_XML, "id", "id3");
        b.addAttribute("code", "other");
        b.addText("three");
        b.endElement();
        b.endElement();
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();

        KeyDefinition def = new KeyDefinition() {
            @Override public String name() { return "by-code"; }
            @Override public String match() { return "item"; }
            @Override public String use() { return "@code"; }
            @Override public boolean composite() { return false; }
            @Override public String collation() { return null; }
            @Override public boolean hasSequenceConstructor() { return false; }
            @Override public boolean matches(NodeStore s, int node, Controller ctrl) {
                return s.getNodeKind(node) == NodeKind.ELEMENT && "item".equals(s.getLocalName(node));
            }
            @Override public Sequence evaluateUse(NodeStore s, int node, Controller ctrl) {
                String code = s.getAttribute(node, "code");
                return code != null ? StringValue.of(code) : Sequence.empty();
            }
        };

        Controller ctrl = new Controller();
        ctrl.setCurrentKeys(List.of(def));

        Sequence singleKeyMultiHit = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("by-code"), StringValue.of("dup"), null);
        assertThat(singleKeyMultiHit).isInstanceOf(NodeSequence.class);
        NodeSequence singleNs = (NodeSequence) singleKeyMultiHit;
        assertThat(singleNs.size()).isEqualTo(2);
        assertThat(singleNs.isCanonical()).isTrue();
        assertThat(singleNs.toCanonicalNodeSequence()).isSameAs(singleNs);

        int branch = store.getFirstChild(store.getFirstChild(0));
        Sequence topMultiHit = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("by-code"), StringValue.of("dup"), new NodeItem(store, branch));
        assertThat(topMultiHit).isInstanceOf(NodeSequence.class);
        assertThat(((NodeSequence) topMultiHit).isCanonical()).isTrue();
        assertThat(topMultiHit.size()).isEqualTo(2);

        Sequence multiValLookup = KeyRuntime.lookupKey(
                ctrl, store, 0, StringValue.of("by-code"), Sequence.of(StringValue.of("dup"), StringValue.of("other")), null);
        assertThat(multiValLookup).isInstanceOf(NodeSequence.class);
        assertThat(((NodeSequence) multiValLookup).isCanonical()).isTrue();
        assertThat(multiValLookup.size()).isEqualTo(3);

        Sequence multiIdLookup = KeyRuntime.lookupId(ctrl, store, 0, StringValue.of("id1 id2"), null);
        assertThat(multiIdLookup).isInstanceOf(NodeSequence.class);
        assertThat(((NodeSequence) multiIdLookup).isCanonical()).isTrue();
        assertThat(multiIdLookup.size()).isEqualTo(2);
    }

    @Test
    void dotPatternIndexesNamespaceNodesInDocumentAndSubtreeLookups() {
        FlatNodeStoreBuilder b = FlatNodeStore.builder();
        b.startDocument();
        b.startElement("root");
        int sub1Elem = b.startElement("sub1");
        b.addNamespaceDeclaration(sub1Elem, "p1", "urn:one");
        b.endElement();
        int sub2Elem = b.startElement("sub2");
        b.addNamespaceDeclaration(sub2Elem, "p2", "urn:two");
        b.endElement();
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();

        KeyDefinition dotDef = new KeyDefinition() {
            @Override public String name() { return "ns"; }
            @Override public String match() { return "."; }
            @Override public String use() { return "local-name()"; }
            @Override public boolean composite() { return false; }
            @Override public String collation() { return null; }
            @Override public boolean hasSequenceConstructor() { return false; }
            @Override public boolean matches(NodeStore s, int node, Controller ctrl) { return true; }
            @Override public Sequence evaluateUse(NodeStore s, int node, Controller ctrl) {
                String local = s.getLocalName(node);
                return local != null && !local.isEmpty() ? StringValue.of(local) : Sequence.empty();
            }
        };

        assertThat(dotDef.mayMatchNamespaceNode()).isTrue();

        Controller ctrl = new Controller();
        ctrl.setCurrentKeys(List.of(dotDef));

        Sequence hitP1 = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("ns"), StringValue.of("p1"), null);
        assertThat(hitP1.size()).isEqualTo(1);
        assertThat(store.getNodeKind(((NodeItem) hitP1.head()).nodeId())).isEqualTo(NodeKind.NAMESPACE);
        assertThat(hitP1.head().stringValue()).isEqualTo("urn:one");

        int root = store.getFirstChild(0);
        int sub1 = store.getFirstChild(root);
        int sub2 = store.getNextSibling(sub1);

        Sequence hitP1InSub2 = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("ns"), StringValue.of("p1"), new NodeItem(store, sub2));
        assertThat(hitP1InSub2.isEmpty()).isTrue();

        Sequence hitP2InSub2 = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("ns"), StringValue.of("p2"), new NodeItem(store, sub2));
        assertThat(hitP2InSub2.size()).isEqualTo(1);
        assertThat(hitP2InSub2.head().stringValue()).isEqualTo("urn:two");
    }

    @Test
    void dtdLessDocumentMatchesOnlyXmlIdNotUnqualifiedOrOtherNamespaceId() {
        FlatNodeStoreBuilder b = FlatNodeStore.builder();
        b.startDocument();
        b.startElement("root");
        b.startElement("a");
        b.addAttribute("id", "x");
        b.endElement();
        b.startElement("b");
        b.addAttribute("xml", NamePool.NS_XML, "id", "y");
        b.endElement();
        b.startElement("c");
        b.addAttribute("p", "urn:t", "id", "z");
        b.endElement();
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();

        Controller ctrl = new Controller();

        assertThat(KeyRuntime.lookupId(ctrl, store, 0, StringValue.of("x"), null).isEmpty()).isTrue();
        assertThat(KeyRuntime.lookupId(ctrl, store, 0, StringValue.of("z"), null).isEmpty()).isTrue();
        Sequence hitY = KeyRuntime.lookupId(ctrl, store, 0, StringValue.of("y"), null);
        assertThat(hitY.size()).isEqualTo(1);
        assertThat(store.getLocalName(((NodeItem) hitY.head()).nodeId())).isEqualTo("b");

        assertThat(KeyRuntime.lookupElementWithId(ctrl, store, 0, StringValue.of("x"), null).isEmpty()).isTrue();
        assertThat(KeyRuntime.lookupElementWithId(ctrl, store, 0, StringValue.of("z"), null).isEmpty()).isTrue();
        Sequence ewiY = KeyRuntime.lookupElementWithId(ctrl, store, 0, StringValue.of("y"), null);
        assertThat(ewiY.size()).isEqualTo(1);
        assertThat(store.getLocalName(((NodeItem) ewiY.head()).nodeId())).isEqualTo("b");
    }

    @Test
    void preFiltersByNodeKindAndFingerprintAndShortCircuitsMissingNames() {
        FlatNodeStore store = buildSampleStore();
        AtomicInteger simpleMatchCalls = new AtomicInteger();
        AtomicInteger simpleUseCalls = new AtomicInteger();

        // 1. Simple element match + simple @code use bypasses matches() and evaluateUse() completely
        KeyDefinition simpleDef = new KeyDefinition() {
            @Override public String name() { return "simple"; }
            @Override public String match() { return "item"; }
            @Override public String use() { return "@code"; }
            @Override public boolean composite() { return false; }
            @Override public String collation() { return null; }
            @Override public boolean hasSequenceConstructor() { return false; }
            @Override public byte targetNodeKind() { return NodeKind.ELEMENT; }
            @Override public String targetNameUri() { return ""; }
            @Override public String targetLocalName() { return "item"; }
            @Override public boolean isSimpleNameMatch() { return true; }
            @Override public String simpleUseAttributeUri() { return ""; }
            @Override public String simpleUseAttributeLocalName() { return "code"; }
            @Override public boolean matches(NodeStore s, int node, Controller ctrl) {
                simpleMatchCalls.incrementAndGet();
                return false;
            }
            @Override public Sequence evaluateUse(NodeStore s, int node, Controller ctrl) {
                simpleUseCalls.incrementAndGet();
                return Sequence.empty();
            }
        };

        // 2. Complex predicate match only invokes matches() for <item> elements (3 total), never root/branch/attr/text
        AtomicInteger predMatchCalls = new AtomicInteger();
        KeyDefinition predDef = new KeyDefinition() {
            @Override public String name() { return "pred"; }
            @Override public String match() { return "item[@code='alpha']"; }
            @Override public String use() { return "@code"; }
            @Override public boolean composite() { return false; }
            @Override public String collation() { return null; }
            @Override public boolean hasSequenceConstructor() { return false; }
            @Override public byte targetNodeKind() { return NodeKind.ELEMENT; }
            @Override public String targetNameUri() { return ""; }
            @Override public String targetLocalName() { return "item"; }
            @Override public boolean isSimpleNameMatch() { return false; }
            @Override public String simpleUseAttributeUri() { return ""; }
            @Override public String simpleUseAttributeLocalName() { return "code"; }
            @Override public boolean matches(NodeStore s, int node, Controller ctrl) {
                predMatchCalls.incrementAndGet();
                return "alpha".equals(s.getAttribute(node, "code"));
            }
        };

        // 3. Missing element name short-circuits in O(1) with 0 match calls
        AtomicInteger missingElemCalls = new AtomicInteger();
        KeyDefinition missingElemDef = new KeyDefinition() {
            @Override public String name() { return "missing-elem"; }
            @Override public String match() { return "ghost"; }
            @Override public String use() { return "@code"; }
            @Override public boolean composite() { return false; }
            @Override public String collation() { return null; }
            @Override public boolean hasSequenceConstructor() { return false; }
            @Override public byte targetNodeKind() { return NodeKind.ELEMENT; }
            @Override public String targetNameUri() { return ""; }
            @Override public String targetLocalName() { return "ghost"; }
            @Override public boolean matches(NodeStore s, int node, Controller ctrl) {
                missingElemCalls.incrementAndGet();
                return true;
            }
        };

        // 4. Missing use attribute name short-circuits in O(1) with 0 match calls
        AtomicInteger missingAttrCalls = new AtomicInteger();
        KeyDefinition missingAttrDef = new KeyDefinition() {
            @Override public String name() { return "missing-attr"; }
            @Override public String match() { return "item"; }
            @Override public String use() { return "@nonexistent"; }
            @Override public boolean composite() { return false; }
            @Override public String collation() { return null; }
            @Override public boolean hasSequenceConstructor() { return false; }
            @Override public byte targetNodeKind() { return NodeKind.ELEMENT; }
            @Override public String targetNameUri() { return ""; }
            @Override public String targetLocalName() { return "item"; }
            @Override public String simpleUseAttributeUri() { return ""; }
            @Override public String simpleUseAttributeLocalName() { return "nonexistent"; }
            @Override public boolean matches(NodeStore s, int node, Controller ctrl) {
                missingAttrCalls.incrementAndGet();
                return true;
            }
        };

        Controller ctrl = new Controller();
        ctrl.setCurrentKeys(List.of(simpleDef, predDef, missingElemDef, missingAttrDef));

        Sequence simpleAlpha = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("simple"), StringValue.of("alpha"), null);
        assertThat(simpleAlpha.size()).isEqualTo(2);
        assertThat(simpleAlpha.itemAt(0).stringValue()).isEqualTo("one");
        assertThat(simpleAlpha.itemAt(1).stringValue()).isEqualTo("three");
        assertThat(simpleMatchCalls.get()).isZero();
        assertThat(simpleUseCalls.get()).isZero();

        Sequence predAlpha = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("pred"), StringValue.of("alpha"), null);
        assertThat(predAlpha.size()).isEqualTo(2);
        assertThat(predMatchCalls.get()).isEqualTo(3);

        assertThat(KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("missing-elem"), StringValue.of("alpha"), null).isEmpty()).isTrue();
        assertThat(missingElemCalls.get()).isZero();

        assertThat(KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("missing-attr"), StringValue.of("alpha"), null).isEmpty()).isTrue();
        assertThat(missingAttrCalls.get()).isZero();
    }

    @Test
    void resolvesCompiledPatternAndUseIndicesOncePerBuildNotPerNode() {
        FlatNodeStore store = buildSampleStore();
        AtomicInteger patternIdxLookups = new AtomicInteger();
        AtomicInteger xpathIdxLookups = new AtomicInteger();
        AtomicInteger patternInvocations = new AtomicInteger();
        AtomicInteger xpathInvocations = new AtomicInteger();

        CompiledStylesheet stubCompiled = new CompiledStylesheet() {
            @Override
            public void transform(Controller controller, NodeStore s, String initialMode,
                                  ExecutionEntry entry, String initialTemplate, XmlSerializer serializer) {
            }

            @Override
            public int compiledPatternIndex(Object key) {
                patternIdxLookups.incrementAndGet();
                return 7;
            }

            @Override
            public boolean invokeCompiledPattern(int index, Controller controller, NodeStore s, int contextNode) {
                assertThat(index).isEqualTo(7);
                patternInvocations.incrementAndGet();
                return "alpha".equals(s.getAttribute(contextNode, "code"));
            }

            @Override
            public int compiledXPathIndex(Object key, int slot) {
                xpathIdxLookups.incrementAndGet();
                return 11;
            }

            @Override
            public Sequence invokeCompiledXPath(int index, Controller controller, NodeStore s, int contextNode) {
                assertThat(index).isEqualTo(11);
                xpathInvocations.incrementAndGet();
                return StringValue.of(s.getStringValue(contextNode));
            }
        };

        KeyDefinition def = new KeyDefinition() {
            @Override public String name() { return "compiled-key"; }
            @Override public String match() { return "item[@code='alpha']"; }
            @Override public String use() { return "string(.)"; }
            @Override public boolean composite() { return false; }
            @Override public String collation() { return null; }
            @Override public boolean hasSequenceConstructor() { return false; }
            @Override public byte targetNodeKind() { return NodeKind.ELEMENT; }
            @Override public String targetNameUri() { return ""; }
            @Override public String targetLocalName() { return "item"; }
            @Override public int resolveCompiledPatternIndex(CompiledStylesheet c) {
                return c.compiledPatternIndex(this);
            }
            @Override public int resolveCompiledUseXPathIndex(CompiledStylesheet c) {
                return c.compiledXPathIndex(this, 0);
            }
        };

        Controller ctrl = new Controller();
        ctrl.setActiveCompiledStylesheet(stubCompiled);
        ctrl.setCurrentKeys(List.of(def));

        Sequence hit = KeyRuntime.lookupKey(ctrl, store, 0, StringValue.of("compiled-key"), StringValue.of("three"), null);
        assertThat(hit.size()).isEqualTo(1);
        assertThat(hit.head().stringValue()).isEqualTo("three");
        assertThat(patternIdxLookups.get()).isEqualTo(1);
        assertThat(xpathIdxLookups.get()).isEqualTo(1);
        assertThat(patternInvocations.get()).isEqualTo(3);
        assertThat(xpathInvocations.get()).isEqualTo(2);
    }

    @Test
    void singleHitNodeSequenceSupportsAllOperationsWithoutIntermediateArray() {
        FlatNodeStore store = buildSampleStore();
        int root = store.getFirstChild(0);
        int branch1 = store.getFirstChild(root);
        int branch2 = store.getNextSibling(branch1);

        NodeSequence single = NodeSequence.ofSingle(store, branch1);
        assertThat(single.size()).isEqualTo(1);
        assertThat(single.isEmpty()).isFalse();
        assertThat(single.isCanonical()).isTrue();
        assertThat(single.toCanonicalNodeSequence()).isSameAs(single);
        assertThat(((NodeItem) single.head()).nodeId()).isEqualTo(branch1);
        assertThat(((NodeItem) single.itemAt(0)).nodeId()).isEqualTo(branch1);
        assertThat(single.atomize().head().stringValue()).isEqualTo("onetwo");

        AtomicInteger visited = new AtomicInteger();
        single.forEachNodeId(visited::set);
        assertThat(visited.get()).isEqualTo(branch1);

        NodeSequence union = single.union(NodeSequence.ofSingle(store, branch2));
        assertThat(union.size()).isEqualTo(2);
        assertThat(union.nodeIds()).containsExactly(branch1, branch2);
        assertThat(single.nodeIds()).containsExactly(branch1);
    }
}
