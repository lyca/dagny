package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryOp;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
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
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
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
    @DisplayName("canEmitLong accepts integer arithmetic chains, position/last/count and rejects div or double")
    void testCanEmitLongClassification() {
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(XPathParser.parse("1 + 2 * 3 - 4 idiv 2 mod 3"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(XPathParser.parse("-(position() + last())"), null)).isTrue();
        assertThat(XPathPrimitiveBytecodeCompiler.canEmitLong(XPathParser.parse("count((1, 2, 3)) + 1"), null)).isTrue();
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
    @DisplayName("Unboxed long arithmetic throws FOAR0002 on overflow and FOAR0001 on division by zero")
    void testLongOverflowAndDivisionByZeroErrors() throws Throwable {
        CompiledExpr addOverflow = compileDirectExpr(new BinaryExpr(
                BinaryOp.PLUS, new LiteralExpr(IntegerValue.of(Long.MAX_VALUE)), new LiteralExpr(IntegerValue.of(1L))));
        assertThatThrownBy(() -> addOverflow.eval(new Controller(), null, -1))
                .isInstanceOf(XsltDynamicError.class)
                .extracting(e -> ((XsltDynamicError) e).errorCode()).isEqualTo("FOAR0002");

        CompiledExpr subOverflow = compileDirectExpr(new BinaryExpr(
                BinaryOp.MINUS, new LiteralExpr(IntegerValue.of(Long.MIN_VALUE)), new LiteralExpr(IntegerValue.of(1L))));
        assertThatThrownBy(() -> subOverflow.eval(new Controller(), null, -1))
                .isInstanceOf(XsltDynamicError.class)
                .extracting(e -> ((XsltDynamicError) e).errorCode()).isEqualTo("FOAR0002");

        CompiledExpr mulOverflow = compileDirectExpr(new BinaryExpr(
                BinaryOp.MULTIPLY, new LiteralExpr(IntegerValue.of(Long.MAX_VALUE)), new LiteralExpr(IntegerValue.of(2L))));
        assertThatThrownBy(() -> mulOverflow.eval(new Controller(), null, -1))
                .isInstanceOf(XsltDynamicError.class)
                .extracting(e -> ((XsltDynamicError) e).errorCode()).isEqualTo("FOAR0002");

        CompiledExpr negOverflow = compileDirectExpr(new UnaryExpr(
                UnaryOp.MINUS, new LiteralExpr(IntegerValue.of(Long.MIN_VALUE))));
        assertThatThrownBy(() -> negOverflow.eval(new Controller(), null, -1))
                .isInstanceOf(XsltDynamicError.class)
                .extracting(e -> ((XsltDynamicError) e).errorCode()).isEqualTo("FOAR0002");

        CompiledExpr idivOverflow = compileDirectExpr(new BinaryExpr(
                BinaryOp.IDIV, new LiteralExpr(IntegerValue.of(Long.MIN_VALUE)), new LiteralExpr(IntegerValue.of(-1L))));
        assertThatThrownBy(() -> idivOverflow.eval(new Controller(), null, -1))
                .isInstanceOf(XsltDynamicError.class)
                .extracting(e -> ((XsltDynamicError) e).errorCode()).isEqualTo("FOAR0002");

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
}
