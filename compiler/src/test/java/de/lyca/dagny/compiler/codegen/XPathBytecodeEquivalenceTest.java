package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.StringReader;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class XPathBytecodeEquivalenceTest {

    private static final AtomicInteger CLASS_COUNTER = new AtomicInteger();
    private Controller controller;
    private FlatNodeStore store;
    private int rootElem;

    @BeforeEach
    void setUp() throws Exception {
        controller = new Controller();
        String xml = """
                <order id="ord-42" category="books" status="active">
                    <item id="i1">Item One</item>
                    <item id="i2">Item Two</item>
                    <total>100</total>
                    <discount>15</discount>
                </order>
                """;
        store = new XmlTreeLoader().load(new StringReader(xml));
        rootElem = store.getDocumentElement();
    }

    private Sequence evalInterpreter(XPathNode ast, NodeStore s, int ctxNode) {
        XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(
                controller, s, ctxNode, 1, 1, java.util.Collections.emptyMap()
        );
        return XPathEvaluator.eval(ast, ctx);
    }

    private Sequence evalBytecode(XPathNode ast, NodeStore s, int ctxNode) throws Throwable {
        String simpleName = "GeneratedBytecodeTest_" + CLASS_COUNTER.incrementAndGet();
        String className = "de.lyca.dagny.compiler.codegen." + simpleName;
        ClassDesc cdTest = ClassDesc.of("de.lyca.dagny.compiler.codegen", simpleName);

        ClassFile cf = ClassFile.of();
        byte[] bytes = cf.build(cdTest, clb -> {
            clb.withMethod("eval", MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE,
                    XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int),
                    java.lang.reflect.Modifier.PUBLIC | java.lang.reflect.Modifier.STATIC, mb -> {
                        mb.withCode(cob -> {
                            boolean emitted = XPathBytecodeCompiler.tryEmitDirect(cob, ast, 0, 1, 2);
                            assertThat(emitted).as("Expression should be directly compilable: " + ast).isTrue();
                            cob.areturn();
                        });
                    });
        });

        MethodHandles.Lookup lookup = MethodHandles.lookup();
        Class<?> clazz = lookup.defineClass(bytes);
        var handle = lookup.findStatic(clazz, "eval",
                MethodType.methodType(Sequence.class, Controller.class, NodeStore.class, int.class));
        return (Sequence) handle.invokeExact(controller, s, ctxNode);
    }

    private void assertEquivalent(String xpathExpr) throws Throwable {
        XPathNode ast = XPathParser.parse(xpathExpr);

        Sequence expected = evalInterpreter(ast, store, rootElem);
        Sequence actual = evalBytecode(ast, store, rootElem);

        assertSequencesEqual(expected, actual, xpathExpr);
    }

    private void assertSequencesEqual(Sequence expected, Sequence actual, String expr) {
        if (expected == null || expected.isEmpty()) {
            assertThat(actual == null || actual.isEmpty())
                    .as("Expected empty sequence for [" + expr + "] but got: " + actual).isTrue();
            return;
        }

        assertThat(actual).as("Actual sequence should not be null for [" + expr + "]").isNotNull();
        assertThat(actual.isEmpty()).as("Actual sequence should not be empty for [" + expr + "]").isFalse();
        assertThat(actual.size()).as("Sequence sizes should match for [" + expr + "]").isEqualTo(expected.size());

        List<Item> expList = toList(expected);
        List<Item> actList = toList(actual);

        for (int i = 0; i < expList.size(); i++) {
            Item expItem = expList.get(i);
            Item actItem = actList.get(i);

            if (expItem instanceof NodeItem expNode && actItem instanceof NodeItem actNode) {
                assertThat(actNode.nodeId()).as("Node ID at index " + i + " for [" + expr + "]").isEqualTo(expNode.nodeId());
                assertThat(actNode.nodeStore()).as("NodeStore at index " + i + " for [" + expr + "]").isSameAs(expNode.nodeStore());
            } else if (expItem instanceof AtomicItem expAtomic && actItem instanceof AtomicItem actAtomic) {
                assertThat(actAtomic.stringValue()).as("Atomic stringValue at index " + i + " for [" + expr + "]").isEqualTo(expAtomic.stringValue());
                assertThat(actAtomic.atomicType()).as("AtomicType at index " + i + " for [" + expr + "]").isEqualTo(expAtomic.atomicType());
            } else {
                assertThat(actItem).as("Item at index " + i + " for [" + expr + "]").isEqualTo(expItem);
            }
        }
    }

    private static List<Item> toList(Sequence seq) {
        List<Item> list = new ArrayList<>();
        if (seq == null) return list;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            list.add(it.next());
        }
        return list;
    }

    // --- Arithmetic Equivalence Tests ---

    @ParameterizedTest
    @ValueSource(strings = {
            "1 + 2",
            "100 - 37",
            "6 * 7",
            "20 div 4",
            "1 + 2 + 3 + 4",
            "100 - 50 - 25",
            "2 * 3 * 4",
            "100 div 2 div 2",
            "10 + 5 * 2",
            "20 - 4 div 2",
            "2.5 + 3.5",
            "10.5 - 2.5",
            "1.5 * 4.0",
            "15.0 div 2.0",
            "0 + 0",
            "0 * 100",
            "100 - 0"
    })
    @DisplayName("Arithmetic expressions produce identical results between bytecode and interpreter")
    void testArithmeticEquivalence(String expr) throws Throwable {
        assertEquivalent(expr);
    }

    // --- Comparison Equivalence Tests ---

    @ParameterizedTest
    @ValueSource(strings = {
            // General equality (=)
            "1 = 1",
            "1 = 2",
            "42 = 42",
            "'apple' = 'apple'",
            "'apple' = 'banana'",
            "true() = true()",
            "true() = false()",
            "false() = false()",

            // General inequality (!=)
            "1 != 2",
            "1 != 1",
            "'apple' != 'banana'",
            "'apple' != 'apple'",
            "true() != false()",
            "true() != true()",

            // Value comparison (eq)
            "1 eq 1",
            "1 eq 2",
            "42 eq 42",
            "'hello' eq 'hello'",
            "'hello' eq 'world'",
            "true() eq true()",
            "true() eq false()",

            // Value comparison (ne)
            "1 ne 2",
            "1 ne 1",
            "'hello' ne 'world'",
            "'hello' ne 'hello'",
            "true() ne false()",
            "true() ne true()",

            // Numeric comparisons with different numeric types
            "1 = 1.0",
            "1.0 = 1",
            "1 eq 1.0",
            "2 != 2.5",
            "2 ne 2.5"
    })
    @DisplayName("Comparison expressions produce identical results between bytecode and interpreter")
    void testComparisonEquivalence(String expr) throws Throwable {
        assertEquivalent(expr);
    }

    // --- Path Step Equivalence Tests ---

    @ParameterizedTest
    @ValueSource(strings = {
            "child::*",
            "child::item",
            "child::total",
            "child::discount",
            "child::nonexistent",
            "item",
            "total",
            "discount",
            "@id",
            "@category",
            "@status",
            "@nonexistent",
            "@*",
            "./item",
            "./total",
            "./@id",
            "./@category"
    })
    @DisplayName("Path step expressions produce identical results between bytecode and interpreter")
    void testPathStepEquivalence(String expr) throws Throwable {
        assertEquivalent(expr);
    }

    // --- Compound Expressions (Path Steps + Arithmetic + Comparisons) ---

    @ParameterizedTest
    @ValueSource(strings = {
            "@id = 'ord-42'",
            "@id != 'wrong'",
            "@id eq 'ord-42'",
            "@id ne 'wrong'",
            "@category = 'books'",
            "@category eq 'books'",
            "@status = 'active'",
            "@status eq 'active'",
            "1 + 1 = 2",
            "2 * 3 = 6",
            "10 - 5 eq 5",
            "20 div 4 eq 5"
    })
    @DisplayName("Compound expressions produce identical results between bytecode and interpreter")
    void testCompoundEquivalence(String expr) throws Throwable {
        assertEquivalent(expr);
    }
}
