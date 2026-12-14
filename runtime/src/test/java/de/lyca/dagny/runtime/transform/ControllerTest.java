// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.io.StringWriter;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ControllerTest {

    @Test
    @DisplayName("Executable creates immutable structure with defensive copies and safe defaults")
    void testExecutableCreationAndDefaults() {
        StaticContext staticCtx = new StaticContext("http://example.com/base", Map.of("p", "http://p.com"));
        Executable exec = new Executable(staticCtx, null, null, null, null);

        assertThat(exec.staticContext()).isEqualTo(staticCtx);
        assertThat(exec.functions()).isEmpty();
        assertThat(exec.keys()).isEmpty();
        assertThat(exec.accumulators()).isEmpty();
        assertThat(exec.rules()).isNotNull();

        Executable empty = Executable.empty();
        assertThat(empty.staticContext().namespaces()).isEmpty();
        assertThat(empty.rules().rulesForMode("#default")).isEmpty();
    }

    @Test
    @DisplayName("Controller frame management: slot-based and named variable binding and scoping")
    void testControllerFrameAndVariables() {
        Controller c = new Controller();
        assertThat(c.frameCount()).isEqualTo(1);

        // Global slot and named variable
        c.bindVariable(0, IntegerValue.of(100));
        c.bindVariable("globalVar", StringValue.of("hello"));

        assertThat(c.lookupVariable(0)).isEqualTo(IntegerValue.of(100));
        assertThat(c.lookupVariable("globalVar")).isEqualTo(StringValue.of("hello"));

        // Push frame with slot capacity
        c.pushFrame(4);
        assertThat(c.frameCount()).isEqualTo(2);

        // Child frame sees parent variable
        assertThat(c.lookupVariable("globalVar")).isEqualTo(StringValue.of("hello"));

        // Shadow variable in child frame
        c.bindVariable("globalVar", StringValue.of("shadowed"));
        assertThat(c.lookupVariable("globalVar")).isEqualTo(StringValue.of("shadowed"));

        // Set slot in child frame
        c.bindVariable(0, IntegerValue.of(200));
        assertThat(c.lookupVariable(0)).isEqualTo(IntegerValue.of(200));

        // Test slot expansion beyond initial capacity
        c.bindVariable(10, IntegerValue.of(999));
        assertThat(c.lookupVariable(10)).isEqualTo(IntegerValue.of(999));

        // Pop frame
        Frame popped = c.popFrame();
        assertThat(popped).isNotNull();
        assertThat(c.frameCount()).isEqualTo(1);

        // Parent frame retains original value
        assertThat(c.lookupVariable("globalVar")).isEqualTo(StringValue.of("hello"));
        assertThat(c.lookupVariable(0)).isEqualTo(IntegerValue.of(100));

        // Root frame is not popped
        c.popFrame();
        assertThat(c.frameCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Frame parameter and tunnel parameter propagation")
    void testFrameParameters() {
        Controller c = new Controller();

        // Pass parameter for upcoming frame
        c.passParam("p1", IntegerValue.of(42));
        c.passTunnelParam("tunnel1", StringValue.of("secret"));

        c.pushFrame();
        assertThat(c.getParam("p1")).isEqualTo(IntegerValue.of(42));
        assertThat(c.getTunnelParam("tunnel1")).isEqualTo(StringValue.of("secret"));

        // Tunnel parameter propagates automatically to next child frame
        c.pushFrame();
        assertThat(c.getParam("p1")).isNull(); // regular param does not propagate
        assertThat(c.getTunnelParam("tunnel1")).isEqualTo(StringValue.of("secret")); // tunnel propagates

        c.popFrame();
        c.popFrame();
    }

    @Test
    @DisplayName("Mode and Rule stack operations")
    void testModeAndRuleStack() {
        Controller c = new Controller();
        assertThat(c.currentMode()).isNull();

        c.setCurrentMode("#default");
        assertThat(c.currentMode()).isEqualTo("#default");

        c.pushMode("custom-mode");
        assertThat(c.currentMode()).isEqualTo("custom-mode");

        String prev = c.popMode();
        assertThat(prev).isEqualTo("custom-mode");
        assertThat(c.currentMode()).isEqualTo("#default");

        TemplateRule rule1 = new TemplateRule() {
            @Override public String name() { return "r1"; }
            @Override public String mode() { return "#default"; }
            @Override public double priority() { return 1.0; }
            @Override public int importPrecedence() { return 0; }
            @Override public int minImportPrecedence() { return 0; }
            @Override public int declarationId() { return 1; }
        };

        c.pushRule(rule1);
        assertThat(c.currentRule()).isSameAs(rule1);

        TemplateRule poppedRule = c.popRule();
        assertThat(poppedRule).isSameAs(rule1);
        assertThat(c.currentRule()).isNull();
    }

    @Test
    @DisplayName("Focus / Iteration stack operations")
    void testFocusIteration() {
        Controller c = new Controller();
        assertThat(c.currentPosition()).isEqualTo(0);
        assertThat(c.currentSize()).isEqualTo(0);

        c.pushIteration(1, 5);
        assertThat(c.currentPosition()).isEqualTo(1);
        assertThat(c.currentSize()).isEqualTo(5);

        c.pushIteration(2, 5);
        assertThat(c.currentPosition()).isEqualTo(2);

        c.popIteration();
        assertThat(c.currentPosition()).isEqualTo(1);
        assertThat(c.currentSize()).isEqualTo(5);

        c.popIteration();
        assertThat(c.currentPosition()).isEqualTo(0);
        assertThat(c.currentSize()).isEqualTo(0);
    }

    @Test
    @DisplayName("TransientNodeRegistry manages collision-free synthetic IDs and store resolution")
    void testTransientNodeRegistry() {
        TransientNodeRegistry reg = new TransientNodeRegistry();

        FlatNodeStoreBuilder b = FlatNodeStore.builder();
        b.startDocument();
        int elem1 = b.startElement("test");
        b.endElement();
        b.endDocument();
        FlatNodeStore store1 = b.build();

        FlatNodeStoreBuilder b2 = FlatNodeStore.builder();
        b2.startDocument();
        int elem2 = b2.startElement("secondary");
        b2.endElement();
        b2.endDocument();
        FlatNodeStore store2 = b2.build();

        // Native node from store1 returns its own nodeId
        int nativeId = reg.toContextNode(store1, NodeItem.of(store1, elem1));
        assertThat(nativeId).isEqualTo(elem1);
        assertThat(reg.isSynthetic(nativeId)).isFalse();

        // Node from secondary store store2 gets a synthetic ID >= 1_000_000_000
        int synthId = reg.toContextNode(store1, NodeItem.of(store2, elem2));
        assertThat(synthId).isGreaterThanOrEqualTo(TransientNodeRegistry.SYNTHETIC_ID_START);
        assertThat(reg.isSynthetic(synthId)).isTrue();
        assertThat(reg.contains(synthId)).isTrue();
        assertThat(reg.get(synthId)).isEqualTo(NodeItem.of(store2, elem2));

        // Atomic item also gets a synthetic ID
        int atomicId = reg.register(StringValue.of("transient-str"));
        assertThat(atomicId).isGreaterThan(synthId);
        assertThat(reg.get(atomicId)).isEqualTo(StringValue.of("transient-str"));

        // Store and Node ID resolution
        assertThat(reg.resolveStore(store1, nativeId)).isSameAs(store1);
        assertThat(reg.resolveNodeId(nativeId)).isEqualTo(elem1);

        assertThat(reg.resolveStore(store1, synthId)).isSameAs(store2);
        assertThat(reg.resolveNodeId(synthId)).isEqualTo(elem2);

        assertThat(reg.resolveStore(store1, atomicId)).isSameAs(store1);
        assertThat(reg.resolveNodeId(atomicId)).isEqualTo(atomicId);

        // Put synthetic item at specific ID
        reg.put(1_000_000_500, StringValue.of("explicit"));
        assertThat(reg.get(1_000_000_500)).isEqualTo(StringValue.of("explicit"));
        int nextId = reg.register(StringValue.of("after-explicit"));
        assertThat(nextId).isGreaterThan(1_000_000_500);

        // Clear resets registry
        reg.clear();
        assertThat(reg.size()).isEqualTo(0);
        assertThat(reg.contains(synthId)).isFalse();
    }

    @Test
    @DisplayName("Key definitions and cycle detection state management on Controller")
    void testControllerKeyManagement() {
        Controller c = new Controller();
        assertThat(c.currentKeys()).isEmpty();
        assertThat(c.currentlyEvaluatingKeys()).isEmpty();

        KeyDefinition key1 = new KeyDefinition() {
            @Override public String name() { return "k1"; }
            @Override public String match() { return "item"; }
            @Override public String use() { return "@id"; }
            @Override public boolean composite() { return false; }
            @Override public String collation() { return null; }
            @Override public boolean hasSequenceConstructor() { return false; }
        };

        c.setCurrentKeys(List.of(key1));
        assertThat(c.currentKeys()).hasSize(1);
        assertThat(c.currentKeys().get(0).name()).isEqualTo("k1");

        assertThat(c.isKeyEvaluating("k1")).isFalse();
        c.startEvaluatingKey("k1");
        assertThat(c.isKeyEvaluating("k1")).isTrue();
        c.finishEvaluatingKey("k1");
        assertThat(c.isKeyEvaluating("k1")).isFalse();
    }

    @Test
    @DisplayName("Accumulator values caching per NodeStore on Controller")
    void testControllerAccumulatorCache() {
        Controller c = new Controller();
        assertThat(c.accumulatorCache()).isEmpty();

        FlatNodeStoreBuilder b = FlatNodeStore.builder();
        b.startDocument();
        b.startElement("root");
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();

        AccumulatorValues av1 = new AccumulatorValues(store.nodeCount());
        av1.setBefore(0, StringValue.of("start"));
        av1.setAfter(0, StringValue.of("end"));

        c.putAccumulatorValues(store, "acc1", av1);

        assertThat(c.getAccumulatorValues(store, "acc1")).isSameAs(av1);
        assertThat(c.getAccumulatorValues(store, "acc2")).isNull();

        AccumulatorValues av2 = new AccumulatorValues();
        c.putAccumulatorValues(store, "acc2", av2);
        assertThat(c.getAccumulatorValues(store, "acc2")).isSameAs(av2);
        assertThat(c.accumulatorCache().get(store)).hasSize(2);
    }

    @Test
    @DisplayName("DynamicContext maintains fixed time and timezone per transformation")
    void testDynamicContext() {
        OffsetDateTime fixedTime = OffsetDateTime.of(2026, 10, 11, 12, 0, 0, 0, ZoneOffset.UTC);
        ZoneOffset tz = ZoneOffset.ofHours(2);
        DynamicContext ctx = DynamicContext.of(fixedTime, tz, "file:///app/style.xsl");

        assertThat(ctx.currentDateTime()).isEqualTo(fixedTime);
        assertThat(ctx.implicitTimezone()).isEqualTo(tz);
        assertThat(ctx.baseUri()).isEqualTo("file:///app/style.xsl");

        DynamicContext updated = ctx.withCurrentOutputUri("file:///app/out.xml");
        assertThat(updated.currentDateTime()).isEqualTo(fixedTime);
        assertThat(updated.currentOutputUri()).isEqualTo("file:///app/out.xml");
    }

    @Test
    @DisplayName("ScopedValue.CURRENT binds Controller seamlessly in Java 25")
    void testScopedValueBinding() throws Exception {
        Controller c = new Controller();
        c.bindVariable("key", StringValue.of("scopedValueTest"));

        assertThat(Controller.current()).isNull();
        assertThat(Controller.CURRENT.isBound()).isFalse();

        AtomicReference<String> observed = new AtomicReference<>();
        c.run(() -> {
            assertThat(Controller.CURRENT.isBound()).isTrue();
            assertThat(Controller.current()).isSameAs(c);
            observed.set(Controller.current().lookupVariable("key").head().stringValue());
        });

        assertThat(observed.get()).isEqualTo("scopedValueTest");
        assertThat(Controller.current()).isNull();

        String callResult = c.call(() -> Controller.current().lookupVariable("key").head().stringValue());
        assertThat(callResult).isEqualTo("scopedValueTest");
    }

    @Test
    @DisplayName("Multiple Controller instances on parallel Virtual Threads execute with zero cross-talk")
    void testParallelControllersOnVirtualThreads() throws Exception {
        final int THREAD_COUNT = 32;
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        CountDownLatch startLatch = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();

        for (int i = 0; i < THREAD_COUNT; i++) {
            final int index = i;
            futures.add(executor.submit(() -> {
                startLatch.await();

                Controller ctrl = new Controller();
                ctrl.bindVariable("threadIndex", IntegerValue.of(index));
                int synthId = ctrl.registerSyntheticItem(StringValue.of("synth-" + index));

                // Verify instance containment and execution
                ctrl.run(() -> {
                    Controller cur = Controller.current();
                    assertThat(cur).isSameAs(ctrl);
                    assertThat(cur.lookupVariable("threadIndex")).isEqualTo(IntegerValue.of(index));
                    assertThat(cur.getSyntheticItem(synthId)).isEqualTo(StringValue.of("synth-" + index));
                });

                return "ok-" + index;
            }));
        }

        startLatch.countDown();
        for (int i = 0; i < THREAD_COUNT; i++) {
            assertThat(futures.get(i).get(10, TimeUnit.SECONDS)).isEqualTo("ok-" + i);
        }
        executor.shutdown();
    }

    @Test
    @DisplayName("TryScope normal commit flushes buffer and commits variable scopes")
    void testTryScopeCommitNormal() {
        Controller c = new Controller();
        StringWriter out = new StringWriter();
        XmlSerializer origSer = new XmlSerializer(out);

        XmlSerializer trySer = c.enterTryScope(origSer, true);
        assertThat(trySer).isNotSameAs(origSer);
        assertThat(c.tryScopeStack()).hasSize(1);

        trySer.characters("hello from try", false);
        assertThat(out.toString()).isEmpty(); // Buffered

        XmlSerializer committed = c.commitTryScope();
        assertThat(committed).isSameAs(origSer);
        assertThat(c.tryScopeStack()).isEmpty();
        assertThat(out.toString()).isEqualTo("hello from try");
    }

    @Test
    @DisplayName("TryScope rollback discards output, unwinds stacks, and frees result document URIs")
    void testTryScopeRollbackOnDynamicError() throws Exception {
        Controller c = new Controller();
        InMemoryResultDocumentHandler handler = new InMemoryResultDocumentHandler();
        c.setResultDocumentHandler(handler);

        StringWriter out = new StringWriter();
        XmlSerializer origSer = new XmlSerializer(out);

        c.pushBaseUri("http://example.com/base");
        int initialFrames = c.frameCount();

        XmlSerializer trySer = c.enterTryScope(origSer, true);
        trySer.characters("this will be rolled back", false);

        // Open secondary result document inside try scope
        String secUri = "http://example.com/sec.xml";
        XmlSerializer secSer = handler.openResultDocument(secUri, null);
        c.currentTryScope().recordOpenedResultDocument(secUri);
        secSer.characters("secondary doc content", false);
        handler.closeResultDocument(secUri, secSer);

        assertThat(handler.getResults()).containsKey(secUri);

        // Push some internal stacks inside try
        c.pushBaseUri("http://example.com/inner");
        c.serializerStack().push(trySer);
        c.resultDocUriStack().push(secUri);
        c.pushScope();

        // Now rollback
        XmlSerializer restoredSer = c.rollbackTryScope(new RuntimeException("Simulated error"));
        assertThat(restoredSer).isSameAs(origSer);
        assertThat(out.toString()).isEmpty(); // Discarded!

        // Stacks unwound
        assertThat(c.currentBaseUri()).isEqualTo("http://example.com/base");
        assertThat(c.serializerStack()).isEmpty();
        assertThat(c.resultDocUriStack()).isEmpty();
        // Fresh catch frame pushed (initialFrames + 1)
        assertThat(c.frameCount()).isEqualTo(initialFrames + 1);

        // Secondary result document was discarded and URI is freed!
        assertThat(handler.getResults()).doesNotContainKey(secUri);
        // Re-opening the same URI should now succeed without XTDE1490
        XmlSerializer reopenSer = handler.openResultDocument(secUri, null);
        assertThat(reopenSer).isNotNull();
    }

    @Test
    @DisplayName("Nested TryScope commits secondary docs to parent TryScope and rolls back if parent fails")
    void testNestedTryScopeRollbackPropagation() throws Exception {
        Controller c = new Controller();
        InMemoryResultDocumentHandler handler = new InMemoryResultDocumentHandler();
        c.setResultDocumentHandler(handler);

        StringWriter out = new StringWriter();
        XmlSerializer origSer = new XmlSerializer(out);

        // Outer try
        c.enterTryScope(origSer, true);
        // Inner try
        c.enterTryScope(c.currentTryScope().bufferSerializer(), true);

        String docUri = "http://example.com/nested.xml";
        handler.openResultDocument(docUri, null);
        c.currentTryScope().recordOpenedResultDocument(docUri);

        // Inner commits successfully
        c.commitTryScope();
        assertThat(c.currentTryScope().openedResultDocuments()).contains(docUri);

        // Outer fails and rolls back
        c.rollbackTryScope(new RuntimeException("Outer error"));
        assertThat(handler.getResults()).doesNotContainKey(docUri);
    }

    @Test
    @DisplayName("Verify static per-stylesheet registries have been completely removed from runtime classes")
    void testNoStaticPerStylesheetRegistries() {
        List<String> forbiddenTransformRuntimeFields = List.of(
                "STYLESHEET_FUNCTIONS",
                "STYLESHEET_FUNCTION_INDICES",
                "STYLESHEET_KEYS",
                "STYLESHEET_ACCUMULATORS",
                "STYLESHEET_ATTRIBUTE_SETS",
                "STYLESHEET_WHITESPACE_FILTERS",
                "STYLESHEET_MODES",
                "ELEMENT_CONTEXTS",
                "ATTRIBUTE_CONTEXTS",
                "STYLESHEET_INITIALIZERS",
                "activeStylesheetFallback",
                "currentStylesheetStore"
        );
        for (java.lang.reflect.Field field : TransformRuntime.class.getDeclaredFields()) {
            assertThat(forbiddenTransformRuntimeFields).doesNotContain(field.getName());
        }

        for (java.lang.reflect.Field field : de.lyca.dagny.runtime.key.KeyRuntime.class.getDeclaredFields()) {
            assertThat(field.getName()).isNotEqualTo("STYLESHEET_KEYS");
        }

        for (java.lang.reflect.Field field : de.lyca.dagny.runtime.accumulator.AccumulatorRuntime.class.getDeclaredFields()) {
            assertThat(field.getName()).isNotEqualTo("STYLESHEET_ACCUMULATORS");
        }

        for (java.lang.reflect.Field field : TransformInstructionHelper.class.getDeclaredFields()) {
            assertThat(field.getName()).isNotIn("STYLESHEET_TEMPLATE_PACKAGES", "STYLESHEET_FUNCTION_PACKAGES");
        }
        for (java.lang.reflect.Method method : TransformInstructionHelper.class.getDeclaredMethods()) {
            assertThat(method.getName()).isNotIn("initStylesheetModes", "registerTemplatePackages", "registerFunctionPackages");
        }

        for (java.lang.reflect.Field field : Controller.class.getDeclaredFields()) {
            if (!field.isSynthetic() && Modifier.isStatic(field.getModifiers())) {
                assertThat(Modifier.isFinal(field.getModifiers()))
                        .as("Controller static field %s must be final", field.getName())
                        .isTrue();
            }
        }
        for (java.lang.reflect.Method method : Controller.class.getDeclaredMethods()) {
            if (Modifier.isStatic(method.getModifiers())) {
                assertThat(method.getName()).doesNotStartWith("setDefault");
                assertThat(method.getName()).isNotEqualTo("getDefaultTransformBridge");
            }
        }
    }

    @Test
    @DisplayName("Executable defaults CompilerServices to EMPTY and Controller resolves custom CompilerServices without static setters")
    void testCompilerServicesInjection() {
        Executable emptyExec = new Executable(StaticContext.empty(), List.of(), Map.of(), Map.of(), null);
        assertThat(emptyExec.compilerServices()).isSameAs(CompilerServices.EMPTY);
        assertThat(CompilerServices.EMPTY.isEmpty()).isTrue();

        Controller.XPathEvaluatorBridge customXPath = (ast, store, node, pos, last, vars) -> StringValue.of("custom-xpath");
        CompilerServices custom = new CompilerServices(customXPath, null, null, null, null, null);
        Controller c = new Controller(custom);
        assertThat(c.compilerServices()).isSameAs(custom);
        assertThat(c.evalSequence(null, -1, new Object())).isEqualTo(StringValue.of("custom-xpath"));
    }

    @Test
    @DisplayName("CollationContext reads and pushes/pops default collation on active Controller without ThreadLocal")
    void testCollationContextReadsFromController() throws Exception {
        assertThat(de.lyca.dagny.runtime.collation.CollationContext.getDefaultCollation())
                .isEqualTo(de.lyca.dagny.runtime.collation.CollationRegistry.CODEPOINT_URI);

        Controller c = new Controller();
        c.setDefaultCollation("http://www.w3.org/2013/collation/UCA?lang=de");
        c.run(() -> {
            assertThat(de.lyca.dagny.runtime.collation.CollationContext.getDefaultCollation())
                    .isEqualTo("http://www.w3.org/2013/collation/UCA?lang=de");
            de.lyca.dagny.runtime.collation.CollationContext.pushDefaultCollation("http://www.w3.org/2005/xpath-functions/collation/html-ascii-case-insensitive");
            assertThat(de.lyca.dagny.runtime.collation.CollationContext.currentDefaultCollation())
                    .isEqualTo("http://www.w3.org/2005/xpath-functions/collation/html-ascii-case-insensitive");
            de.lyca.dagny.runtime.collation.CollationContext.popDefaultCollation();
            assertThat(de.lyca.dagny.runtime.collation.CollationContext.getDefaultCollation())
                    .isEqualTo("http://www.w3.org/2013/collation/UCA?lang=de");
        });

        assertThat(de.lyca.dagny.runtime.collation.CollationContext.getDefaultCollation())
                .isEqualTo(de.lyca.dagny.runtime.collation.CollationRegistry.CODEPOINT_URI);
    }

    @Test
    @DisplayName("TransformRuntime.getController requires bound ScopedValue scope")
    void testGetControllerRequiresScopedBinding() {
        assertThat(Controller.current()).isNull();
        assertThatThrownBy(TransformRuntime::getController)
                .isInstanceOf(IllegalStateException.class);

        Controller ctrl = new Controller();
        ctrl.run(() -> {
            assertThat(TransformRuntime.getController()).isSameAs(ctrl);
        });
        assertThat(Controller.current()).isNull();
    }

    @Test
    @DisplayName("TryScope rollback restores all Controller stack depths and active mode/rule state")
    void testTryScopeRollbackRestoresAllStacks() {
        Controller c = new Controller();
        c.setCurrentMode("initial-mode");
        TemplateRule baseRule = new TemplateRule() {
            @Override public String name() { return "base"; }
            @Override public String mode() { return "initial-mode"; }
            @Override public double priority() { return 0.0; }
            @Override public int importPrecedence() { return 0; }
            @Override public int minImportPrecedence() { return 0; }
            @Override public int declarationId() { return 0; }
        };
        c.pushRule(baseRule);
        c.pushIteration(1, 3);

        int initialFrames = c.frameCount();
        int initialPendingParams = c.pendingParamsStack().size();
        XmlSerializer origSer = new XmlSerializer(new StringWriter());

        c.enterTryScope(origSer, true);

        c.pushFrame(2);
        c.templateFrameStack().push(new TemplateFrame(null, List.of()));
        c.templateContextNodeStack().push(42);
        c.backwardsCompatibleStack().push(true);
        c.pushPackageStylesheet("pkg");
        c.pushMode("inner-mode");
        c.pushRule(new TemplateRule() {
            @Override public String name() { return "inner"; }
            @Override public String mode() { return "inner-mode"; }
            @Override public double priority() { return 1.0; }
            @Override public int importPrecedence() { return 1; }
            @Override public int minImportPrecedence() { return 0; }
            @Override public int declarationId() { return 1; }
        });
        c.tunnelStack().push(Map.of("t", StringValue.of("v")));
        c.pushPendingParams();
        c.pendingTunnelParamsStack().push(Map.of("pt", StringValue.of("pv")));
        c.pushRegexGroups(new String[]{"all", "g1"});
        c.pushGroupingContext(new int[]{1, 2}, StringValue.of("key"));
        c.pushMergeContext(new Controller.MergeGroup(List.of(), Map.of(), StringValue.of("mk"), java.util.Set.of()));
        c.pushIteration(2, 5);
        c.iterateStack().push("iter-state");
        c.enterFocusReset();
        c.precedenceStack().push(9);
        c.minPrecedenceStack().push(8);
        c.ruleRankStack().push(7);
        c.declarationIdStack().push(6);
        c.priorityStack().push(3.5);
        c.pushDefaultCollation("http://www.w3.org/2005/xpath-functions/collation/html-ascii-case-insensitive");
        c.pushBaseUri("http://example.com/inner.xsl");
        c.serializerStack().push(origSer);
        c.resultDocUriStack().push("http://example.com/out.xml");
        c.pushStreamCopyElement(true);
        c.setTemporaryOutputDepth(2);
        c.setMessageDepth(2);
        c.setPrimaryWrittenByResultDoc(true);

        XmlSerializer restored = c.rollbackTryScope(new RuntimeException("boom"));
        assertThat(restored).isSameAs(origSer);
        assertThat(c.frameCount()).isEqualTo(initialFrames + 1);
        assertThat(c.templateFrameStack()).isEmpty();
        assertThat(c.templateContextNodeStack()).isEmpty();
        assertThat(c.backwardsCompatibleStack()).isEmpty();
        assertThat(c.currentPackageStylesheet()).isNull();
        assertThat(c.modeStack()).isEmpty();
        assertThat(c.currentMode()).isEqualTo("initial-mode");
        assertThat(c.ruleStack()).hasSize(1);
        assertThat(c.currentRule()).isSameAs(baseRule);
        assertThat(c.tunnelStack()).hasSize(1);
        assertThat(c.pendingParamsStack()).hasSize(initialPendingParams);
        assertThat(c.pendingTunnelParamsStack()).isEmpty();
        assertThat(c.regexGroup(0)).isEmpty();
        assertThat(c.captureStackSnapshot().groupingDepth()).isZero();
        assertThat(c.captureStackSnapshot().mergeDepth()).isZero();
        assertThatThrownBy(c::getCurrentGroup).hasMessageContaining("XTDE1061");
        assertThat(c.iterationStack()).hasSize(1);
        assertThat(c.currentPosition()).isEqualTo(1);
        assertThat(c.currentSize()).isEqualTo(3);
        assertThat(c.iterateStack()).isEmpty();
        assertThat(c.focusResetStack()).isEmpty();
        assertThat(c.precedenceStack()).isEmpty();
        assertThat(c.minPrecedenceStack()).isEmpty();
        assertThat(c.ruleRankStack()).isEmpty();
        assertThat(c.declarationIdStack()).isEmpty();
        assertThat(c.priorityStack()).isEmpty();
        assertThat(c.defaultCollationStack()).isEmpty();
        assertThat(c.baseUriStack()).isEmpty();
        assertThat(c.serializerStack()).isEmpty();
        assertThat(c.resultDocUriStack()).isEmpty();
        assertThat(c.popStreamCopyKind()).isNull();
        assertThat(c.temporaryOutputDepth()).isZero();
        assertThat(c.messageDepth()).isZero();
        assertThat(c.primaryWrittenByResultDoc()).isFalse();
        c.popScope();
        assertThat(c.frameCount()).isEqualTo(initialFrames);
    }

    @Test
    @DisplayName("TryScope structurally buffers attributes and namespaces for an open element and supports rollback")
    void testTryScopeStructuralAttributeAndNamespaceBuffering() {
        Controller c = new Controller();
        StringWriter out = new StringWriter();
        XmlSerializer origSer = new XmlSerializer(out);

        origSer.startElement("", "root", "");
        XmlSerializer tryFail = c.enterTryScope(origSer, true);
        tryFail.namespace("p", "urn:discard");
        tryFail.attribute("discarded", "no");
        XmlSerializer afterRollback = c.rollbackTryScope(new RuntimeException("fail"));
        assertThat(afterRollback).isSameAs(origSer);
        assertThat(origSer.isInsideTag()).isTrue();
        c.popScope();

        XmlSerializer tryOk = c.enterTryScope(origSer, true);
        tryOk.namespace("ok", "urn:ok");
        tryOk.attribute("kept", "yes");
        tryOk.startElement("", "child", "");
        tryOk.characters("text", false);
        tryOk.endElement("", "child");
        XmlSerializer committed = c.commitTryScope();
        assertThat(committed).isSameAs(origSer);

        origSer.endElement("", "root");
        origSer.endDocument();
        assertThat(out.toString())
                .contains("xmlns:ok=\"urn:ok\"")
                .contains("kept=\"yes\"")
                .contains("<child>text</child>")
                .doesNotContain("discarded")
                .doesNotContain("urn:discard");
    }

    @Test
    @DisplayName("Scope frames inherit parent slots within the same template without leaking across template calls")
    void testScopeFrameSlotInheritanceAndCallIsolation() {
        Controller c = new Controller();
        c.globalFrame().setSlot(0, StringValue.of("global-slot-0"));

        // Template frame isolates slots from globalFrame
        c.pushTemplateFrame(16);
        assertThat(c.lookupVariable(0)).isNull();
        c.bindVariable(0, IntegerValue.of(42));
        c.bindVariable(1, StringValue.of("outer"));

        // Nested scope frame (e.g. for-each / try) sees parent template slots and merges into snapshot
        c.pushScopeFrame(16);
        c.bindVariable(2, StringValue.of("inner"));
        assertThat(c.lookupVariable(0)).isEqualTo(IntegerValue.of(42));
        assertThat(c.lookupVariable(1)).isEqualTo(StringValue.of("outer"));
        assertThat(c.lookupVariable(2)).isEqualTo(StringValue.of("inner"));

        Sequence[] snap = c.currentFrame().slotsSnapshot();
        assertThat(snap).isNotNull();
        assertThat(snap[0]).isEqualTo(IntegerValue.of(42));
        assertThat(snap[1]).isEqualTo(StringValue.of("outer"));
        assertThat(snap[2]).isEqualTo(StringValue.of("inner"));

        // Recursive / nested template invocation must not see outer template slots
        c.pushTemplateFrame(16);
        assertThat(c.lookupVariable(0)).isNull();
        assertThat(c.lookupVariable(1)).isNull();
        assertThat(c.lookupVariable(2)).isNull();
        c.popFrame();
        c.popFrame();
        c.popFrame();
    }
}
