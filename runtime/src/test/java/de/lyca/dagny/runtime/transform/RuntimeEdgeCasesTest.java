// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.grouping.IntNodeList;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RuntimeEdgeCasesTest {

    private static FlatNodeStore buildSimpleStore(NamePool pool, String rootName, String... childNames) {
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
        b.startDocument();
        b.startElement("", "", rootName);
        for (String c : childNames) {
            b.startElement("", "", c);
            b.addText(c);
            b.endElement();
        }
        b.endElement();
        b.endDocument();
        return b.build();
    }

    @Test
    void performSortRuntimeCaptureAndEmitPaths() {
        NamePool pool = new NamePool();
        FlatNodeStore primary = buildSimpleStore(pool, "root", "a", "b");
        FlatNodeStore foreign = buildSimpleStore(pool, "ext", "x");
        int elemA = primary.getFirstChild(primary.getFirstChild(primary.getDocumentNode()));
        int elemX = foreign.getFirstChild(foreign.getFirstChild(foreign.getDocumentNode()));

        Controller ctrl = new Controller();
        ctrl.setNamePool(pool);

        ScopedValue.where(Controller.CURRENT, ctrl).run(() -> {
            // Non-CaptureSerializer and empty capture -> empty array
            XmlSerializer plain = new XmlSerializer(new StringWriter(), OutputProperties.DEFAULT);
            ctrl.pushTemplateFrameEntry(TemplateFrame.BARRIER);
            ctrl.enterTemporaryOutputState();
            assertThat(PerformSortRuntime.finishPerformSortCapture(plain, primary)).isEmpty();

            XmlSerializer emptyCap = PerformSortRuntime.beginPerformSortCapture();
            assertThat(PerformSortRuntime.finishPerformSortCapture(emptyCap, primary)).isEmpty();

            // Capture > 4 mixed items (primary store node, foreign store node, atomic items)
            XmlSerializer cap = PerformSortRuntime.beginPerformSortCapture();
            cap.recordSequence(Sequence.of(
                    NodeItem.of(primary, elemA),
                    NodeItem.of(foreign, elemX),
                    StringValue.of("s1"),
                    IntegerValue.of(2),
                    StringValue.of("s3")
            ));
            int[] ids = PerformSortRuntime.finishPerformSortCapture(cap, primary);
            assertThat(ids).hasSize(5);
            assertThat(ids[0]).isEqualTo(elemA);
            assertThat(ids[1]).isGreaterThanOrEqualTo(TransientNodeRegistry.SYNTHETIC_ID_START);

            // Emit null/empty/invalid ids -> no-op
            StringWriter sw = new StringWriter();
            XmlSerializer out = new XmlSerializer(sw, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));
            PerformSortRuntime.emitSortedItems(null, primary, out);
            PerformSortRuntime.emitSortedItems(new int[0], primary, out);
            PerformSortRuntime.emitSortedItems(new int[]{-1}, primary, out);
            assertThat(sw.toString()).isEmpty();

            // Emit captured mixed items to plain XmlSerializer
            PerformSortRuntime.emitSortedItems(ids, primary, out);
            out.ensureDocumentEnded();
            assertThat(sw.toString()).contains("<a>a</a>").contains("<x>x</x>").contains("s1").contains("2").contains("s3");

            // Emit to serializer with asType (CaptureSerializer hasAsType=true)
            XmlSerializer asCap = TransformRuntime.createCaptureSerializer(true);
            int synth = ctrl.registerSyntheticItem(IntegerValue.of(99));
            PerformSortRuntime.emitSortedItems(new int[]{synth, elemA}, primary, asCap);
            assertThat(((CaptureSerializer) asCap).getCapturedSequence().size()).isEqualTo(2);
            TransformRuntime.exitTemporaryOutputState();

            // Template returning sequence short-circuit on non-capture serializer
            ctrl.pushTemplateFrameEntry(new TemplateFrame(SequenceType.ITEM_STAR, new ArrayList<>()));
            StringWriter skippedSw = new StringWriter();
            XmlSerializer skippedOut = new XmlSerializer(skippedSw, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));
            PerformSortRuntime.emitSortedItems(new int[]{elemA}, primary, skippedOut);
            assertThat(skippedSw.toString()).isEmpty();
            ctrl.popTemplateFrameEntry();
        });
    }

    @Test
    void documentRuntimeBaseUriDocErrorsSecurityAndResultDocuments(@TempDir Path tempDir) throws Exception {
        Path xmlFile = tempDir.resolve("sample.xml");
        Files.writeString(xmlFile, "<doc>ok</doc>");

        NamePool pool = new NamePool();
        FlatNodeStore sheetStore = buildSimpleStore(pool, "sheet");
        FlatNodeStore curStore = buildSimpleStore(pool, "cur");

        Controller ctrl = new Controller();
        ctrl.setNamePool(pool);
        ctrl.setStylesheetStore(sheetStore);
        ctrl.setBaseOutputUri(tempDir.toUri().toASCIIString());

        ScopedValue.where(Controller.CURRENT, ctrl).run(() -> {
            // Base URI stack
            assertThat(DocumentRuntime.currentBaseUri()).isNull();
            DocumentRuntime.pushBaseUri("");
            DocumentRuntime.pushBaseUri(tempDir.toUri().toASCIIString());
            assertThat(DocumentRuntime.currentBaseUri()).isEqualTo(tempDir.toUri().toASCIIString());
            DocumentRuntime.popBaseUri(tempDir.toUri().toASCIIString());
            assertThat(DocumentRuntime.currentBaseUri()).isNull();

            // Source document error cases
            assertThatThrownBy(() -> DocumentRuntime.loadSourceDocument(""))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FODC0002");
            assertThatThrownBy(() -> DocumentRuntime.loadSourceDocument("a\\b.xml"))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FODC0005");
            assertThatThrownBy(() -> DocumentRuntime.loadSourceDocument("a.xml#frag"))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FODC0005");
            assertThatThrownBy(() -> DocumentRuntime.loadSourceDocument("http://[::1"))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FODC0005");
            assertThatThrownBy(() -> DocumentRuntime.loadSourceDocumentResolved(curStore, 0, "ftp://example.com/a.xml", null))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FODC0002");

            // Load valid temp XML via relative URI + baseUri, then hit document cache
            NodeStore loaded1 = DocumentRuntime.loadSourceDocument(curStore, 0, "sample.xml", tempDir.toUri().toASCIIString());
            NodeStore loaded2 = DocumentRuntime.loadSourceDocumentResolved(curStore, 0, "sample.xml", tempDir.toUri().toASCIIString());
            assertThat(loaded2).isSameAs(loaded1);
            assertThat(loaded1.getStringValue(loaded1.getDocumentNode())).isEqualTo("ok");

            // fn:doc empty / null / stylesheet fallback
            assertThat(DocumentRuntime.doc(null, curStore).isEmpty()).isTrue();
            Sequence selfSheet = DocumentRuntime.doc("", curStore);
            assertThat(((NodeItem) selfSheet.head()).nodeStore()).isSameAs(sheetStore);

            // External resource blocked by STRICT_SECURE policy
            Controller strictCtrl = new Controller();
            strictCtrl.setNamePool(pool);
            strictCtrl.setXmlSecurityPolicy(XmlSecurityPolicy.STRICT_SECURE);
            assertThatThrownBy(() -> DocumentRuntime.loadSourceDocumentResolved(strictCtrl, curStore, xmlFile.toUri().toASCIIString(), null))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FODC0002");

            // Result document lifecycle & errors
            StringWriter primarySw = new StringWriter();
            XmlSerializer primarySer = new XmlSerializer(primarySw, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));
            ctrl.setSerializer(primarySer);
            InMemoryResultDocumentHandler handler = new InMemoryResultDocumentHandler();
            ctrl.setResultDocumentHandler(handler);

            assertThat(DocumentRuntime.currentResultDocument().head().stringValue()).isEqualTo(tempDir.toUri().toASCIIString());

            // Secondary result document via pushResultDocument / popResultDocument
            XmlSerializer sec = DocumentRuntime.pushResultDocument(
                    primarySer, curStore, 0, "out.xml", null, "xml", "no", "yes",
                    null, null, null, null, null, null, null, null, null, "p=urn:p");
            assertThat(DocumentRuntime.currentResultDocument().head().stringValue()).endsWith("out.xml");
            sec.startElement("", "r");
            sec.characters("done");
            sec.endElement();
            XmlSerializer restored = DocumentRuntime.popResultDocument(sec, curStore, 0, "out.xml");
            assertThat(restored).isSameAs(primarySer);

            // Primary result document written once -> second attempt raises XTDE1490
            XmlSerializer prim2 = DocumentRuntime.pushResultDocument(
                    primarySer, curStore, 0, "", null, "xml", null, "yes",
                    null, null, null, null, null, null, null, null, null, null, null, null);
            assertThat(DocumentRuntime.currentResultDocument().isEmpty()).isTrue();
            prim2.startElement("", "p");
            prim2.endElement();
            DocumentRuntime.popResultDocument(prim2, curStore, 0, "");
            assertThatThrownBy(() -> DocumentRuntime.pushResultDocument(
                    primarySer, curStore, 0, "", null, null, null, null,
                    null, null, null, null, null, null, null, null, null, null, null, null, null, null))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1490");
            XmlSerializer direct = DocumentRuntime.openResultDocument(curStore, 0, "direct.xml", null, "xml", "no", "yes", "UTF-8");
            direct.startElement("", "d");
            direct.endElement();
            ctrl.enterTemporaryOutputState();
            assertThat(DocumentRuntime.isTemporaryOutputState()).isTrue();
            assertThat(DocumentRuntime.currentResultDocument().isEmpty()).isTrue();
            assertThatThrownBy(() -> DocumentRuntime.pushResultDocument(
                    primarySer, curStore, 0, "blocked.xml", null, null, null, null,
                    null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1480");
            ctrl.exitTemporaryOutputState();
        });
    }

    @Test
    void iterateRuntimeScopeStateParamsAndBreak() {
        NamePool pool = new NamePool();
        FlatNodeStore store0 = buildSimpleStore(pool, "empty");
        FlatNodeStore store1 = buildSimpleStore(pool, "single", "only");
        FlatNodeStore store2 = buildSimpleStore(pool, "multi", "c1", "c2");
        Controller ctrl = new Controller();
        ctrl.setNamePool(pool);
        IterateRuntime.IterateScope scope = new IterateRuntime.IterateScope();
        for (int i = 0; i < 6; i++) scope.put(i, "p" + i, IntegerValue.of(i));
        scope.put(2, "p2", IntegerValue.of(22));
        scope.put(-1, "named", StringValue.of("val"));
        assertThat(scope.slotCount()).isEqualTo(6);
        assertThat(scope.hasNamedParamsMap()).isTrue();
        Frame frame = new Frame(null, 8);
        scope.applyTo(frame);
        assertThat(frame.getSlot(2)).isEqualTo(IntegerValue.of(22));
        assertThat(frame.getVariable("named")).isEqualTo(StringValue.of("val"));
        scope.reset();
        assertThat(scope.slotCount()).isEqualTo(0);

        ScopedValue.where(Controller.CURRENT, ctrl).run(() -> {
            // prepareIterate with selectAst == null: absent context, 0 children, 1 child, >1 children
            assertThatThrownBy(() -> IterateRuntime.prepareIterate(store0, -1, null))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("XPDY0002");

            int emptyRoot = store0.getFirstChild(store0.getDocumentNode());
            IterateRuntime.IterateExecutionState s0 = IterateRuntime.prepareIterate(store0, emptyRoot, null);
            assertThat(s0.size()).isEqualTo(0);
            assertThat(s0.advance()).isFalse();

            int singleRoot = store1.getFirstChild(store1.getDocumentNode());
            IterateRuntime.IterateExecutionState s1 = IterateRuntime.prepareIterate(store1, singleRoot, null);
            assertThat(s1.size()).isEqualTo(1);
            assertThat(s1.advance()).isTrue();
            assertThat(s1.position()).isEqualTo(1);
            assertThat(s1.currentContextNode()).isGreaterThanOrEqualTo(0);
            assertThat(s1.advance()).isFalse();

            int multiRoot = store2.getFirstChild(store2.getDocumentNode());
            IterateRuntime.IterateExecutionState s2 = IterateRuntime.prepareIterate(store2, multiRoot, null);
            assertThat(s2.size()).isEqualTo(2);
            assertThat(s2.advance()).isTrue();
            assertThat(s2.advance()).isTrue();
            assertThat(s2.advance()).isFalse();

            // Iterator-mode IterateExecutionState with mixed primary node + atomic synthetic item + close cleanup
            int onlyChild = store1.getFirstChild(singleRoot);
            Sequence mixed = Sequence.of(NodeItem.of(store1, onlyChild), StringValue.of("atom"), IntegerValue.of(7));
            IterateRuntime.IterateExecutionState sMix = new IterateRuntime.IterateExecutionState(mixed.iterate(), mixed.size(), store1);
            assertThat(sMix.advance()).isTrue();
            assertThat(sMix.currentContextNode()).isEqualTo(onlyChild);
            assertThat(sMix.activeSyntheticId()).isEqualTo(-1);
            assertThat(sMix.advance()).isTrue();
            assertThat(sMix.activeSyntheticId()).isGreaterThanOrEqualTo(TransientNodeRegistry.SYNTHETIC_ID_START);
            sMix.close();
            assertThat(sMix.activeSyntheticId()).isEqualTo(-1);
            assertThat(sMix.currentContextNode()).isEqualTo(-1);

            // Iterate param bindings, next-iteration updates, captured param, and break flags
            ctrl.pushFrame(4);
            IterateRuntime.pushIterateScope(ctrl);
            IterateRuntime.bindIterateParam(ctrl, store1, singleRoot, 0, "cnt", IntegerValue.of(1), SequenceType.INTEGER);
            IterateRuntime.bindIterateParamLiteral(ctrl, "lbl", "init", SequenceType.STRING);
            IterateRuntime.bindIterateParamLiteral(ctrl, 1, "opt", null, SequenceType.STRING_OPTIONAL);
            IterateRuntime.setNextIterateParam(ctrl, store1, singleRoot, 0, "cnt", IntegerValue.of(2), SequenceType.INTEGER);
            IterateRuntime.setNextIterateParamLiteral(ctrl, "lbl", "next", SequenceType.STRING);
            XmlSerializer capSer = TransformRuntime.createCaptureSerializer(false);
            capSer.characters("captured");
            IterateRuntime.setNextIterateParamCaptured(ctrl, 2, "cap", capSer, SequenceType.STRING);
            IterateRuntime.advanceIterateParams(ctrl);
            assertThat(ctrl.currentFrame().getSlot(0)).isEqualTo(IntegerValue.of(2));
            assertThat(ctrl.currentFrame().getVariable("lbl")).isEqualTo(StringValue.of("next"));
            assertThat(ctrl.currentFrame().getSlot(2).head().stringValue()).isEqualTo("captured");

            IterateRuntime.triggerIterateBreak(ctrl);
            assertThat(IterateRuntime.isIterateBreak(ctrl)).isTrue();
            IterateRuntime.clearIterateBreak(ctrl);
            assertThat(IterateRuntime.isIterateBreak(ctrl)).isFalse();
            IterateRuntime.popIterateScope(ctrl);
            ctrl.popFrame();
        });
    }

    @Test
    void intNodeListGrowthCanonicalVirtualNamespaceAndSyntheticTracking() {
        IntNodeList empty = new IntNodeList();
        assertThat(empty.isEmpty()).isTrue();
        assertThat(empty.size()).isEqualTo(0);
        assertThat(empty.toArray()).isEmpty();
        assertThat(new IntNodeList(0).isEmpty()).isTrue();
        assertThat(IntNodeList.of(null).isEmpty()).isTrue();
        assertThat(IntNodeList.of(new int[0]).isEmpty()).isTrue();

        // Growth past initial capacity 0 -> 4 -> 8 -> 16 while maintaining canonical order
        IntNodeList growing = new IntNodeList(2);
        for (int i = 1; i <= 10; i++) {
            growing.add(i * 2);
        }
        assertThat(growing.size()).isEqualTo(10);
        assertThat(growing.isCanonical()).isTrue();
        assertThat(growing.hasSynthetic()).isFalse();
        assertThat(growing.get(0)).isEqualTo(2);
        assertThat(growing.get(9)).isEqualTo(20);
        assertThat(growing.rawIds().length).isGreaterThanOrEqualTo(10);
        assertThat(growing.toArray()).containsExactly(2, 4, 6, 8, 10, 12, 14, 16, 18, 20);
        assertThatThrownBy(() -> growing.get(-1)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> growing.get(10)).isInstanceOf(IndexOutOfBoundsException.class);

        // Exact-capacity toArray returns raw array without extra copy
        IntNodeList exact = new IntNodeList(2);
        exact.add(1);
        exact.add(2);
        assertThat(exact.toArray()).isSameAs(exact.rawIds());

        // Non-monotonic, virtual namespace, and synthetic IDs via add() and of()
        IntNodeList nonMono = new IntNodeList();
        nonMono.add(5);
        nonMono.add(3);
        assertThat(nonMono.isCanonical()).isFalse();

        IntNodeList withNs = new IntNodeList();
        withNs.add(NodeStore.VIRTUAL_NS_BIT | 1);
        assertThat(withNs.isCanonical()).isFalse();
        assertThat(withNs.hasSynthetic()).isFalse();

        IntNodeList withSynth = new IntNodeList();
        withSynth.add(TransientNodeRegistry.SYNTHETIC_ID_START);
        assertThat(withSynth.isCanonical()).isFalse();
        assertThat(withSynth.hasSynthetic()).isTrue();

        assertThat(IntNodeList.of(new int[]{1, 2, 3}).isCanonical()).isTrue();
        assertThat(IntNodeList.of(new int[]{3, 2}).isCanonical()).isFalse();
        assertThat(IntNodeList.of(new int[]{NodeStore.VIRTUAL_NS_BIT | 2}).isCanonical()).isFalse();
        IntNodeList ofSynth = IntNodeList.of(new int[]{TransientNodeRegistry.SYNTHETIC_ID_START + 1});
        assertThat(ofSynth.isCanonical()).isFalse();
        assertThat(ofSynth.hasSynthetic()).isTrue();
    }
}
