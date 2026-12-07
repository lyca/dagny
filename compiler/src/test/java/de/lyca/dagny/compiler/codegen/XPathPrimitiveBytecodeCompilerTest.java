// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.analyzer.StaticNameResolver;
import de.lyca.dagny.compiler.xpath.analyzer.StaticVariableScope;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryOp;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.Occurrence;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.OperatorInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XPathPrimitiveBytecodeCompilerTest {

    private record CompiledExpr(byte[] bytecode, MethodHandle evalHandle) {
        Sequence eval(Controller ctrl, NodeStore store, int contextNode) throws Throwable {
            return (Sequence) evalHandle.invokeExact(ctrl, store, contextNode);
        }
    }

    private CompiledExpr compileDirectExpr(XPathNode expr) throws Throwable {
        MethodTypeDesc mtd = MethodTypeDesc.of(
                XPathBytecodeCompiler.CD_SEQUENCE,
                XPathBytecodeCompiler.CD_CONTROLLER,
                XPathBytecodeCompiler.CD_NODE_STORE,
                ConstantDescs.CD_int);
        byte[] bytes = ClassFile.of().build(
                ClassDesc.of("de.lyca.dagny.compiler.codegen.GeneratedPrimitiveExprTest"),
                clb -> clb.withMethod("eval", mtd, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, mb ->
                        mb.withCode(cob -> {
                            assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, expr, 0, 1, 2)).isTrue();
                            cob.areturn();
                        })));
        MethodHandles.Lookup lookup = MethodHandles.lookup().defineHiddenClass(bytes, true);
        MethodHandle mh = lookup.findStatic(lookup.lookupClass(), "eval",
                MethodType.methodType(Sequence.class, Controller.class, NodeStore.class, int.class));
        return new CompiledExpr(bytes, mh);
    }

    private record CompiledTest(byte[] bytecode, MethodHandle testHandle) {
        boolean eval(Controller ctrl, NodeStore store, int contextNode) throws Throwable {
            return (boolean) testHandle.invokeExact(ctrl, store, contextNode);
        }
    }

    private CompiledTest compileTestExpr(XPathNode expr) throws Throwable {
        MethodTypeDesc mtd = MethodTypeDesc.of(
                ConstantDescs.CD_boolean,
                XPathBytecodeCompiler.CD_CONTROLLER,
                XPathBytecodeCompiler.CD_NODE_STORE,
                ConstantDescs.CD_int);
        byte[] bytes = ClassFile.of().build(
                ClassDesc.of("de.lyca.dagny.compiler.codegen.GeneratedPrimitiveTestExpr"),
                clb -> clb.withMethod("test", mtd, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, mb ->
                        mb.withCode(cob -> {
                            XPathBytecodeCompiler.emitTest(cob, expr, null, 0, 1, 2);
                            cob.ireturn();
                        })));
        MethodHandles.Lookup lookup = MethodHandles.lookup().defineHiddenClass(bytes, true);
        MethodHandle mh = lookup.findStatic(lookup.lookupClass(), "test",
                MethodType.methodType(boolean.class, Controller.class, NodeStore.class, int.class));
        return new CompiledTest(bytes, mh);
    }

    private boolean containsOpcode(byte[] bytes, Opcode opcode) {
        ClassModel cm = ClassFile.of().parse(bytes);
        return cm.methods().stream().anyMatch(m -> m.code().map(c -> c.elementStream().anyMatch(ce -> {
            if (ce instanceof OperatorInstruction oi && oi.opcode() == opcode) {
                return true;
            }
            if (ce instanceof java.lang.classfile.instruction.TypeCheckInstruction) {
                return false;
            }
            return ce instanceof java.lang.classfile.instruction.ConvertInstruction ci && ci.opcode() == opcode;
        })).orElse(false));
    }

    private List<String> invokedMethods(byte[] bytes) {
        ClassModel cm = ClassFile.of().parse(bytes);
        List<String> calls = new ArrayList<>();
        cm.methods().forEach(m -> m.code().ifPresent(code ->
                code.forEach(ce -> {
                    if (ce instanceof InvokeInstruction inv) {
                        calls.add(inv.owner().asInternalName() + "#" + inv.name().stringValue());
                    }
                })));
        return calls;
    }

    private String runTransform(String xslt, String xml) throws Exception {
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        StylesheetConstantPool pool = new StylesheetConstantPool();
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet, pool);
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        compiled.transform(xmlStore, new XmlSerializer(writer));
        return writer.toString();
    }

    @Test
    @DisplayName("canEmitLong accepts integer arithmetic chains, position/last/count and rejects div, double, or overflowable ops")
    void testCanEmitLongClassification() {
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(XPathParser.parse("1 + 2 * 3 - 4 idiv 2 mod 3"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(XPathParser.parse("-(position() + last())"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(XPathParser.parse("count((1, 2, 3)) + 1"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(XPathParser.parse("9223372036854775807 + 1"), null)).isFalse();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(XPathParser.parse("10 div 3"), null)).isFalse();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(new LiteralExpr(DoubleValue.of(1.5)), null)).isFalse();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(new LiteralExpr(StringValue.of("1")), null)).isFalse();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(new LiteralExpr(DecimalValue.of("1.5")), null)).isFalse();
    }

    @Test
    @DisplayName("Nested integer arithmetic compiles to unboxed long helpers with single root IntegerValue.of boxing")
    void testUnboxedLongArithmeticAndZeroIntermediateBoxing() throws Throwable {
        XPathNode expr = XPathParser.parse("((10 + 20) * 3 - 6) idiv 4 + 17 mod 5");
        CompiledExpr compiled = compileDirectExpr(expr);

        Sequence result = compiled.eval(new Controller(), null, -1);
        assertThat(result).isEqualTo(IntegerValue.of(23L));

        List<String> calls = invokedMethods(compiled.bytecode());
        assertThat(calls).contains(
                "de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper#addLong",
                "de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper#mulLong",
                "de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper#subLong",
                "de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper#idivLong",
                "de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper#modLong");
        assertThat(calls).noneMatch(c -> c.startsWith("de/lyca/dagny/runtime/transform/TransformRuntime#"));
        assertThat(calls.stream().filter(c -> c.equals("de/lyca/dagny/runtime/xdm/IntegerValue#of")).count()).isEqualTo(1);
    }

    @Test
    @DisplayName("Long overflow promotes to BigIntegerValue while division by zero raises FOAR0001")
    void testLongOverflowPromotionAndDivisionByZeroErrors() throws Throwable {
        CompiledExpr addOverflow = compileDirectExpr(new BinaryExpr(
                BinaryOp.PLUS, new LiteralExpr(IntegerValue.of(Long.MAX_VALUE)), new LiteralExpr(IntegerValue.of(1L))));
        assertThat(addOverflow.eval(new Controller(), null, -1))
                .isEqualTo(BigIntegerValue.of(BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE)));
        assertThat(invokedMethods(addOverflow.bytecode()))
                .contains("de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper#addLongOrBig");

        CompiledExpr subOverflow = compileDirectExpr(new BinaryExpr(
                BinaryOp.MINUS, new LiteralExpr(IntegerValue.of(Long.MIN_VALUE)), new LiteralExpr(IntegerValue.of(1L))));
        assertThat(subOverflow.eval(new Controller(), null, -1))
                .isEqualTo(BigIntegerValue.of(BigInteger.valueOf(Long.MIN_VALUE).subtract(BigInteger.ONE)));
        assertThat(invokedMethods(subOverflow.bytecode()))
                .contains("de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper#subLongOrBig");

        CompiledExpr mulOverflow = compileDirectExpr(new BinaryExpr(
                BinaryOp.MULTIPLY, new LiteralExpr(IntegerValue.of(Long.MAX_VALUE)), new LiteralExpr(IntegerValue.of(2L))));
        assertThat(mulOverflow.eval(new Controller(), null, -1))
                .isEqualTo(BigIntegerValue.of(BigInteger.valueOf(Long.MAX_VALUE).multiply(BigInteger.TWO)));
        assertThat(invokedMethods(mulOverflow.bytecode()))
                .contains("de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper#mulLongOrBig");

        CompiledExpr negOverflow = compileDirectExpr(new UnaryExpr(
                UnaryOp.MINUS, new LiteralExpr(IntegerValue.of(Long.MIN_VALUE))));
        assertThat(negOverflow.eval(new Controller(), null, -1))
                .isEqualTo(BigIntegerValue.of(BigInteger.valueOf(Long.MIN_VALUE).negate()));
        assertThat(invokedMethods(negOverflow.bytecode()))
                .contains("de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper#negLongOrBig");

        CompiledExpr idivOverflow = compileDirectExpr(new BinaryExpr(
                BinaryOp.IDIV, new LiteralExpr(IntegerValue.of(Long.MIN_VALUE)), new LiteralExpr(IntegerValue.of(-1L))));
        assertThat(idivOverflow.eval(new Controller(), null, -1))
                .isEqualTo(BigIntegerValue.of(BigInteger.valueOf(Long.MIN_VALUE).negate()));
        assertThat(invokedMethods(idivOverflow.bytecode()))
                .contains("de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper#idivLongOrBig");

        CompiledTest overflowCmp = compileTestExpr(XPathParser.parse("9223372036854775807 + 1 = 9223372036854775808"));
        assertThat(overflowCmp.eval(new Controller(), null, -1)).isTrue();

        CompiledExpr modMinDivNegOne = compileDirectExpr(new BinaryExpr(
                BinaryOp.MOD, new LiteralExpr(IntegerValue.of(Long.MIN_VALUE)), new LiteralExpr(IntegerValue.of(-1L))));
        assertThat(modMinDivNegOne.eval(new Controller(), null, -1)).isEqualTo(IntegerValue.ZERO);

        CompiledExpr idivZero = compileDirectExpr(new BinaryExpr(
                BinaryOp.IDIV, new LiteralExpr(IntegerValue.of(10L)), new LiteralExpr(IntegerValue.of(0L))));
        assertThatThrownBy(() -> idivZero.eval(new Controller(), null, -1))
                .isInstanceOf(XsltDynamicError.class)
                .extracting(e -> ((XsltDynamicError) e).errorCode()).isEqualTo("FOAR0001");

        CompiledExpr modZero = compileDirectExpr(new BinaryExpr(
                BinaryOp.MOD, new LiteralExpr(IntegerValue.of(10L)), new LiteralExpr(IntegerValue.of(0L))));
        assertThatThrownBy(() -> modZero.eval(new Controller(), null, -1))
                .isInstanceOf(XsltDynamicError.class)
                .extracting(e -> ((XsltDynamicError) e).errorCode()).isEqualTo("FOAR0001");
    }

    @Test
    @DisplayName("position() and last() fast-paths use Controller focus and raise XPDY0002 when absent")
    void testPositionLastAndCountFastPaths() throws Throwable {
        CompiledExpr posPlusOne = compileDirectExpr(new BinaryExpr(
                BinaryOp.PLUS,
                new FunctionCallExpr(null, "position", List.of()),
                new LiteralExpr(IntegerValue.of(1L))));

        assertThatThrownBy(() -> posPlusOne.eval(new Controller(), null, -1))
                .isInstanceOf(XsltDynamicError.class)
                .extracting(e -> ((XsltDynamicError) e).errorCode()).isEqualTo("XPDY0002");

        Controller ctrl = new Controller();
        ctrl.pushIteration(3, 5, IntegerValue.ONE);
        try {
            assertThat(posPlusOne.eval(ctrl, null, -1)).isEqualTo(IntegerValue.of(4L));
        } finally {
            ctrl.popIteration();
        }

        CompiledExpr lastMinusPos = compileDirectExpr(XPathParser.parse("last() - position()"));
        ctrl.pushIteration(2, 5, IntegerValue.ONE);
        try {
            assertThat(lastMinusPos.eval(ctrl, null, -1)).isEqualTo(IntegerValue.of(3L));
        } finally {
            ctrl.popIteration();
        }

        CompiledExpr countMul = compileDirectExpr(XPathParser.parse("count((10, 20, 30)) * 2 + 1"));
        assertThat(countMul.eval(ctrl, null, -1)).isEqualTo(IntegerValue.of(7L));
    }

    @Test
    @DisplayName("Full XSLT stylesheet evaluates position()+1, count(), and keeps integer div as decimal")
    void testStylesheetExecutionWithUnboxedLongArithmetic() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/root">
                        <out count="{count(item) * 10 + 1}" div="{10 div 4}" rootPos="{position() + 10}" rootLast="{last() + 20}">
                            <xsl:for-each select="item">
                                <n pos="{position() + 1}" rem="{last() - position()}"/>
                            </xsl:for-each>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root><item/><item/><item/></root>";
        String out = runTransform(xslt, xml);
        assertThat(out).contains("count=\"31\"");
        assertThat(out).contains("div=\"2.5\"");
        assertThat(out).contains("rootPos=\"11\"");
        assertThat(out).contains("rootLast=\"21\"");
        assertThat(out).contains("<n pos=\"2\" rem=\"2\"></n>");
        assertThat(out).contains("<n pos=\"3\" rem=\"1\"></n>");
        assertThat(out).contains("<n pos=\"4\" rem=\"0\"></n>");
    }

    @Test
    @DisplayName("canEmitLongComparison matches all 12 integer comparison operators")
    void testCanEmitLongComparisonClassification() {
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLongComparison(
                (BinaryExpr) XPathParser.parse("position() = 1"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLongComparison(
                (BinaryExpr) XPathParser.parse("position() < last()"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLongComparison(
                (BinaryExpr) XPathParser.parse("count(item) > 0"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLongComparison(
                (BinaryExpr) XPathParser.parse("(1 + 2 * 3) eq 7"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLongComparison(
                (BinaryExpr) XPathParser.parse("count(current()) = 1"), null)).isFalse();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLongComparison(
                (BinaryExpr) XPathParser.parse("'a' = 'b'"), null)).isFalse();
    }

    @Test
    @DisplayName("emitTest emits direct lcmp bytecode with zero BooleanValue/IntegerValue boxing")
    void testDirectLcmpEmitTestAndValueComparison() throws Throwable {
        List<BinaryOp> ops = List.of(
                BinaryOp.EQ, BinaryOp.NE, BinaryOp.LT, BinaryOp.LE, BinaryOp.GT, BinaryOp.GE,
                BinaryOp.EQ_V, BinaryOp.NE_V, BinaryOp.LT_V, BinaryOp.LE_V, BinaryOp.GT_V, BinaryOp.GE_V);
        Controller ctrl = new Controller();
        for (BinaryOp op : ops) {
            BinaryExpr eqExpr = new BinaryExpr(op, new LiteralExpr(IntegerValue.of(5L)), new LiteralExpr(IntegerValue.of(5L)));
            BinaryExpr ltExpr = new BinaryExpr(op, new LiteralExpr(IntegerValue.of(3L)), new LiteralExpr(IntegerValue.of(5L)));
            BinaryExpr gtExpr = new BinaryExpr(op, new LiteralExpr(IntegerValue.of(7L)), new LiteralExpr(IntegerValue.of(5L)));
            CompiledTest ceq = compileTestExpr(eqExpr);
            CompiledTest clt = compileTestExpr(ltExpr);
            CompiledTest cgt = compileTestExpr(gtExpr);

            assertThat(containsOpcode(ceq.bytecode(), Opcode.LCMP)).isTrue();
            assertThat(invokedMethods(ceq.bytecode())).isEmpty();

            boolean expEq = op == BinaryOp.EQ || op == BinaryOp.EQ_V || op == BinaryOp.LE || op == BinaryOp.LE_V || op == BinaryOp.GE || op == BinaryOp.GE_V;
            boolean expLt = op == BinaryOp.NE || op == BinaryOp.NE_V || op == BinaryOp.LT || op == BinaryOp.LT_V || op == BinaryOp.LE || op == BinaryOp.LE_V;
            boolean expGt = op == BinaryOp.NE || op == BinaryOp.NE_V || op == BinaryOp.GT || op == BinaryOp.GT_V || op == BinaryOp.GE || op == BinaryOp.GE_V;
            assertThat(ceq.eval(ctrl, null, -1)).isEqualTo(expEq);
            assertThat(clt.eval(ctrl, null, -1)).isEqualTo(expLt);
            assertThat(cgt.eval(ctrl, null, -1)).isEqualTo(expGt);
        }

        // Verify position() < last() in emitTest and (1 + 2 * 3) eq 7 as boxed BooleanValue
        CompiledTest posLtLast = compileTestExpr(XPathParser.parse("position() < last()"));
        assertThat(containsOpcode(posLtLast.bytecode(), Opcode.LCMP)).isTrue();
        assertThat(invokedMethods(posLtLast.bytecode())).noneMatch(c -> c.contains("TransformRuntime") || c.contains("BooleanValue") || c.contains("IntegerValue"));
        ctrl.pushIteration(1, 3, IntegerValue.ONE);
        try {
            assertThat(posLtLast.eval(ctrl, null, -1)).isTrue();
        } finally {
            ctrl.popIteration();
        }

        CompiledExpr boxedCmp = compileDirectExpr(XPathParser.parse("(1 + 2 * 3) eq 7"));
        assertThat(boxedCmp.eval(ctrl, null, -1)).isEqualTo(BooleanValue.TRUE);
        assertThat(containsOpcode(boxedCmp.bytecode(), Opcode.LCMP)).isTrue();
        assertThat(invokedMethods(boxedCmp.bytecode())).noneMatch(c -> c.contains("IntegerValue") || c.contains("TransformRuntime"));
        assertThat(invokedMethods(boxedCmp.bytecode()).stream().filter(c -> c.equals("de/lyca/dagny/runtime/xdm/BooleanValue#of")).count()).isEqualTo(1);
    }

    @Test
    @DisplayName("Full XSLT stylesheet evaluates integer comparisons in xsl:if, predicates, and xsl:sequence")
    void testStylesheetExecutionWithLcmpComparisons() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/root">
                        <out>
                            <xsl:if test="count(item) > 0">
                                <hasItems/>
                            </xsl:if>
                            <xsl:if test="(1 + 2 * 3) eq 7">
                                <mathOk/>
                            </xsl:if>
                            <seq><xsl:sequence select="1 + 1 = 2"/></seq>
                            <xsl:for-each select="item">
                                <item first="{position() = 1}" notLast="{position() &lt; last()}"/>
                            </xsl:for-each>
                            <filtered><xsl:value-of select="count(item[position() &lt; last()])"/></filtered>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root><item/><item/><item/></root>";
        String out = runTransform(xslt, xml);
        assertThat(out).contains("<hasItems></hasItems>");
        assertThat(out).contains("<mathOk></mathOk>");
        assertThat(out).contains("<seq>true</seq>");
        assertThat(out).contains("<item first=\"true\" notLast=\"true\"></item>");
        assertThat(out).contains("<item first=\"false\" notLast=\"true\"></item>");
        assertThat(out).contains("<item first=\"false\" notLast=\"false\"></item>");
        assertThat(out).contains("<filtered>2</filtered>");
    }

    @Test
    @DisplayName("canEmitDouble and canEmitDoubleComparison support double arithmetic, promotion, and number()")
    void testCanEmitDoubleClassification() {
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitDouble(XPathParser.parse("1.5e0 + 2.5e0"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitDouble(XPathParser.parse("1.5e0 + 2"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitDouble(XPathParser.parse("2 * 1.5e0"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitDouble(XPathParser.parse("number('3.5') + 1"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitDouble(XPathParser.parse("-(1.5e0 div 2)"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitDouble(XPathParser.parse("1.5e0 idiv 2"), null)).isFalse();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitDoubleComparison(
                (BinaryExpr) XPathParser.parse("number('3.5') > 3"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitDoubleComparison(
                (BinaryExpr) XPathParser.parse("1 + 2 = 3"), null)).isFalse();
    }

    @Test
    @DisplayName("Double arithmetic emits dadd/dsub/dmul/ddiv/drem/dneg/l2d with single DoubleValue.of boxing")
    void testUnboxedDoubleArithmeticAndSpecialValues() throws Throwable {
        XPathNode expr = XPathParser.parse("((1.5e0 + 2) * 4.0e0 div 2.0e0) - (5.5e0 mod 2.0e0)");
        CompiledExpr compiled = compileDirectExpr(expr);
        Controller ctrl = new Controller();
        assertThat(compiled.eval(ctrl, null, -1)).isEqualTo(DoubleValue.of(5.5));
        assertThat(containsOpcode(compiled.bytecode(), Opcode.L2D)).isTrue();
        assertThat(containsOpcode(compiled.bytecode(), Opcode.DADD)).isTrue();
        assertThat(containsOpcode(compiled.bytecode(), Opcode.DMUL)).isTrue();
        assertThat(containsOpcode(compiled.bytecode(), Opcode.DDIV)).isTrue();
        assertThat(containsOpcode(compiled.bytecode(), Opcode.DREM)).isTrue();
        assertThat(containsOpcode(compiled.bytecode(), Opcode.DSUB)).isTrue();
        assertThat(invokedMethods(compiled.bytecode())).containsExactly("de/lyca/dagny/runtime/xdm/DoubleValue#of");

        // number(arg) + negative zero + division by zero IEEE-754
        CompiledExpr numAdd = compileDirectExpr(XPathParser.parse("number('4.5') + 1.5e0"));
        assertThat(numAdd.eval(ctrl, null, -1)).isEqualTo(DoubleValue.of(6.0));

        CompiledExpr posInf = compileDirectExpr(new BinaryExpr(
                BinaryOp.DIV, new LiteralExpr(DoubleValue.of(1.0)), new LiteralExpr(DoubleValue.of(0.0))));
        assertThat(posInf.eval(ctrl, null, -1)).isEqualTo(DoubleValue.of(Double.POSITIVE_INFINITY));

        CompiledExpr negZero = compileDirectExpr(new UnaryExpr(UnaryOp.MINUS, new LiteralExpr(DoubleValue.of(0.0))));
        DoubleValue negZeroRes = (DoubleValue) negZero.eval(ctrl, null, -1);
        assertThat(Double.doubleToRawLongBits(negZeroRes.asDouble()))
                .isEqualTo(Double.doubleToRawLongBits(-0.0));

        CompiledExpr nanDiv = compileDirectExpr(new BinaryExpr(
                BinaryOp.DIV, new LiteralExpr(DoubleValue.of(0.0)), new LiteralExpr(DoubleValue.of(0.0))));
        assertThat(((DoubleValue) nanDiv.eval(ctrl, null, -1)).asDouble()).isNaN();
    }

    @Test
    @DisplayName("Double comparisons preserve IEEE-754 NaN, INF, and -0.0 semantics via dcmpg/dcmpl")
    void testDoubleComparisonsNaNInfAndNegativeZero() throws Throwable {
        Controller ctrl = new Controller();
        List<BinaryOp> ops = List.of(
                BinaryOp.EQ, BinaryOp.NE, BinaryOp.LT, BinaryOp.LE, BinaryOp.GT, BinaryOp.GE,
                BinaryOp.EQ_V, BinaryOp.NE_V, BinaryOp.LT_V, BinaryOp.LE_V, BinaryOp.GT_V, BinaryOp.GE_V);
        LiteralExpr nanLit = new LiteralExpr(DoubleValue.NaN);
        LiteralExpr oneLit = new LiteralExpr(DoubleValue.of(1.0));
        LiteralExpr negZeroLit = new LiteralExpr(DoubleValue.of(-0.0));
        LiteralExpr posZeroLit = new LiteralExpr(DoubleValue.of(0.0));
        LiteralExpr negInfLit = new LiteralExpr(DoubleValue.of(Double.NEGATIVE_INFINITY));
        LiteralExpr posInfLit = new LiteralExpr(DoubleValue.of(Double.POSITIVE_INFINITY));

        for (BinaryOp op : ops) {
            boolean expectedOnNaN = (op == BinaryOp.NE || op == BinaryOp.NE_V);
            assertThat(compileTestExpr(new BinaryExpr(op, nanLit, nanLit)).eval(ctrl, null, -1)).isEqualTo(expectedOnNaN);
            assertThat(compileTestExpr(new BinaryExpr(op, nanLit, oneLit)).eval(ctrl, null, -1)).isEqualTo(expectedOnNaN);
            assertThat(compileTestExpr(new BinaryExpr(op, oneLit, nanLit)).eval(ctrl, null, -1)).isEqualTo(expectedOnNaN);

            boolean expectedOnEqualZero = (op == BinaryOp.EQ || op == BinaryOp.EQ_V
                    || op == BinaryOp.LE || op == BinaryOp.LE_V
                    || op == BinaryOp.GE || op == BinaryOp.GE_V);
            assertThat(compileTestExpr(new BinaryExpr(op, negZeroLit, posZeroLit)).eval(ctrl, null, -1))
                    .isEqualTo(expectedOnEqualZero);

            boolean expectedNegInfVsPosInf = (op == BinaryOp.NE || op == BinaryOp.NE_V
                    || op == BinaryOp.LT || op == BinaryOp.LT_V
                    || op == BinaryOp.LE || op == BinaryOp.LE_V);
            assertThat(compileTestExpr(new BinaryExpr(op, negInfLit, posInfLit)).eval(ctrl, null, -1))
                    .isEqualTo(expectedNegInfVsPosInf);
        }

        CompiledTest mixedTest = compileTestExpr(XPathParser.parse("number('2.5') > 2"));
        assertThat(mixedTest.eval(ctrl, null, -1)).isTrue();
        assertThat(containsOpcode(mixedTest.bytecode(), Opcode.DCMPL)).isTrue();
        assertThat(containsOpcode(mixedTest.bytecode(), Opcode.L2D)).isTrue();

        CompiledTest ltTest = compileTestExpr(new BinaryExpr(BinaryOp.LT, nanLit, oneLit));
        assertThat(containsOpcode(ltTest.bytecode(), Opcode.DCMPG)).isTrue();
        assertThat(invokedMethods(ltTest.bytecode())).isEmpty();

        CompiledExpr boxedDoubleCmp = compileDirectExpr(XPathParser.parse("(1.5e0 + 2.5e0) eq 4"));
        assertThat(boxedDoubleCmp.eval(ctrl, null, -1)).isEqualTo(BooleanValue.TRUE);
        assertThat(invokedMethods(boxedDoubleCmp.bytecode())).containsExactly("de/lyca/dagny/runtime/xdm/BooleanValue#of");
    }

    @Test
    @DisplayName("Full XSLT stylesheet evaluates unboxed double arithmetic and NaN/INF/-0.0 comparisons")
    void testStylesheetExecutionWithDoubleFastPath() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/root">
                        <out sum="{number(a) + number(b) * 2.0e0}"
                             nanEq="{number('NaN') = number('NaN')}"
                             nanNe="{number('NaN') != 1.0e0}"
                             nanLt="{number('NaN') &lt; 1.0e0}"
                             nanGt="{number('NaN') &gt; 1.0e0}"
                             zeroEq="{number('-0') = 0.0e0}"
                             infOrd="{number('-INF') &lt; number('INF')}">
                            <xsl:if test="number(a) + 0.5e0 eq 4">
                                <ok/>
                            </xsl:if>
                            <xsl:if test="number('NaN') &lt;= 1.0e0">
                                <bad/>
                            </xsl:if>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root><a>3.5</a><b>2.25</b></root>";
        String out = runTransform(xslt, xml);
        assertThat(out).contains("sum=\"8\"");
        assertThat(out).contains("nanEq=\"false\"");
        assertThat(out).contains("nanNe=\"true\"");
        assertThat(out).contains("nanLt=\"false\"");
        assertThat(out).contains("nanGt=\"false\"");
        assertThat(out).contains("zeroEq=\"true\"");
        assertThat(out).contains("infOrd=\"true\"");
        assertThat(out).contains("<ok></ok>");
        assertThat(out).doesNotContain("<bad>");
    }

    @Test
    @DisplayName("FLWOR for/let/some/every unboxes bounded VariableRefExpr in JVM registers without RangeSequence or Controller slot churn")
    void testUnboxedFlworVariableRefExprLoopsAndQuantified() throws Throwable {
        Controller ctrl = new Controller();
        StaticNameResolver resolver = new StaticNameResolver(StaticContext.empty());

        XPathNode forExpr = resolver.resolve(XPathParser.parse("for $i in 1 to 5 return $i * 2 + 1"), new StaticVariableScope());
        CompiledExpr compiledFor = compileDirectExpr(forExpr);
        Sequence resFor = compiledFor.eval(ctrl, null, -1);
        assertThat(resFor.size()).isEqualTo(5);
        assertThat(resFor.itemAt(0)).isEqualTo(IntegerValue.of(3L));
        assertThat(resFor.itemAt(4)).isEqualTo(IntegerValue.of(11L));

        List<String> forCalls = invokedMethods(compiledFor.bytecode());
        assertThat(forCalls).noneMatch(c -> c.contains("RangeSequence")
                || c.contains("SequenceIterator")
                || c.contains("Controller#bindVariable")
                || c.contains("Controller#getLocalVariable"));
        assertThat(forCalls).contains("de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper#mulLong");
        assertThat(forCalls).contains("de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper#addLong");

        CompiledExpr compiledLet = compileDirectExpr(resolver.resolve(XPathParser.parse("let $x := 10, $y := $x + 5 return $x * $y"), new StaticVariableScope()));
        assertThat(compiledLet.eval(ctrl, null, -1)).isEqualTo(IntegerValue.of(150L));
        assertThat(invokedMethods(compiledLet.bytecode())).noneMatch(c ->
                c.contains("Controller#bindVariable") || c.contains("Controller#getLocalVariable"));

        CompiledExpr compiledDoubleLet = compileDirectExpr(resolver.resolve(XPathParser.parse("let $d := 2.5e0 return $d * 4.0e0"), new StaticVariableScope()));
        assertThat(compiledDoubleLet.eval(ctrl, null, -1)).isEqualTo(DoubleValue.of(10.0));
        assertThat(containsOpcode(compiledDoubleLet.bytecode(), Opcode.DMUL)).isTrue();
        assertThat(invokedMethods(compiledDoubleLet.bytecode())).noneMatch(c ->
                c.contains("Controller#bindVariable") || c.contains("Controller#getLocalVariable"));

        CompiledTest someTest = compileTestExpr(resolver.resolve(XPathParser.parse("some $i in 1 to 20 satisfies $i * $i = 49"), new StaticVariableScope()));
        assertThat(someTest.eval(ctrl, null, -1)).isTrue();
        assertThat(invokedMethods(someTest.bytecode())).noneMatch(c ->
                c.contains("RangeSequence") || c.contains("Controller#bindVariable"));

        CompiledTest everyTest = compileTestExpr(resolver.resolve(XPathParser.parse("every $i in 1 to 10 satisfies $i > 0 and $i <= 10"), new StaticVariableScope()));
        assertThat(everyTest.eval(ctrl, null, -1)).isTrue();
        assertThat(invokedMethods(everyTest.bytecode())).noneMatch(c ->
                c.contains("RangeSequence") || c.contains("Controller#bindVariable"));

        CompiledExpr nestedFor = compileDirectExpr(resolver.resolve(XPathParser.parse("for $i in 1 to 2, $j in 3 to 4 return $i * 10 + $j"), new StaticVariableScope()));
        Sequence nestedRes = nestedFor.eval(ctrl, null, -1);
        assertThat(nestedRes.size()).isEqualTo(4);
        assertThat(nestedRes.itemAt(0)).isEqualTo(IntegerValue.of(13L));
        assertThat(nestedRes.itemAt(3)).isEqualTo(IntegerValue.of(24L));

        // Long.MAX_VALUE inclusive upper bound must terminate without long wraparound
        CompiledExpr maxLongRange = compileDirectExpr(resolver.resolve(XPathParser.parse("for $i in 9223372036854775806 to 9223372036854775807 return $i"), new StaticVariableScope()));
        Sequence maxRes = maxLongRange.eval(ctrl, null, -1);
        assertThat(maxRes.size()).isEqualTo(2);
        assertThat(maxRes.itemAt(0)).isEqualTo(IntegerValue.of(9223372036854775806L));
        assertThat(maxRes.itemAt(1)).isEqualTo(IntegerValue.of(Long.MAX_VALUE));

        // Shadowed variable binding clears primitive register slot
        CompiledExpr shadowed = compileDirectExpr(resolver.resolve(XPathParser.parse("for $x in 1 to 2 return let $x := 'ok' return $x"), new StaticVariableScope()));
        Sequence shadowedRes = shadowed.eval(ctrl, null, -1);
        assertThat(shadowedRes.size()).isEqualTo(2);
        assertThat(shadowedRes.itemAt(0)).isEqualTo(StringValue.of("ok"));
    }

    @Test
    @DisplayName("canEmitLong/Double accept safe static VariableRefExpr subtypes and reject unbounded integer/unsignedLong")
    void testStaticVariableRefTypeEligibility() {
        StructuredQName qn = StructuredQName.of("", "", "v");
        VariableRefExpr intRef = new VariableRefExpr(qn, 0, SourceLocation.UNKNOWN, new SequenceType(AtomicItemType.INT, Occurrence.EXACTLY_ONE));
        VariableRefExpr unsignedIntRef = new VariableRefExpr(qn, 0, SourceLocation.UNKNOWN, new SequenceType(AtomicItemType.UNSIGNED_INT, Occurrence.EXACTLY_ONE));
        VariableRefExpr integerRef = new VariableRefExpr(qn, 0, SourceLocation.UNKNOWN, new SequenceType(AtomicItemType.INTEGER, Occurrence.EXACTLY_ONE));
        VariableRefExpr unsignedLongRef = new VariableRefExpr(qn, 0, SourceLocation.UNKNOWN, new SequenceType(AtomicItemType.UNSIGNED_LONG, Occurrence.EXACTLY_ONE));
        VariableRefExpr doubleRef = new VariableRefExpr(qn, 0, SourceLocation.UNKNOWN, new SequenceType(AtomicItemType.DOUBLE, Occurrence.EXACTLY_ONE));

        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(intRef, null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(unsignedIntRef, null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(integerRef, null)).isFalse();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(unsignedLongRef, null)).isFalse();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitDouble(doubleRef, null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitDouble(intRef, null)).isFalse();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitDouble(
                new BinaryExpr(BinaryOp.PLUS, intRef, new LiteralExpr(DoubleValue.of(1.5))), null)).isTrue();
    }

    @Test
    @DisplayName("Stylesheet executes for-range loop arithmetic accurately")
    void testStylesheetForRangeArithmetic() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <sum><xsl:value-of select="sum(for $i in 1 to 100 return $i + 1)"/></sum>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(runTransform(xslt, "<dummy/>")).contains("<sum>5150</sum>");
    }
}
