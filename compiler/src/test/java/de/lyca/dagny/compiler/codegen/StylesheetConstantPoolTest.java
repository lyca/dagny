package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StylesheetConstantPoolTest {

    @Test
    void testConstantPoolDeduplicationAndOrder() {
        StylesheetConstantPool pool = new StylesheetConstantPool();
        assertThat(pool.isEmpty()).isTrue();
        assertThat(pool.size()).isEqualTo(0);

        XPathNode node1 = new LiteralExpr(StringValue.of("test"));
        XPathNode node2 = new LiteralExpr(StringValue.of("test"));
        XPathNode context = ContextItemExpr.INSTANCE;

        int idx0 = pool.registerXPath(node1);
        int idx1 = pool.registerXPath(context);
        int idx2 = pool.registerXPath(node2); // value-equal to node1

        assertThat(idx0).isEqualTo(0);
        assertThat(idx1).isEqualTo(1);
        assertThat(idx2).isEqualTo(0); // deduplicated
        assertThat(pool.size()).isEqualTo(2);

        int pIdx0 = pool.registerPattern(node1);
        assertThat(pIdx0).isEqualTo(0);

        int seqIdx = pool.register(SequenceType.ITEM);
        assertThat(seqIdx).isEqualTo(2);
        assertThat(pool.register(SequenceType.ITEM)).isEqualTo(2);

        List<Object> built = pool.build();
        assertThat(built).hasSize(3);
        assertThat(built.get(0)).isEqualTo(node1);
        assertThat(built.get(1)).isEqualTo(context);
        assertThat(built.get(2)).isEqualTo(SequenceType.ITEM);

        assertThatThrownBy(() -> built.add("forbidden"))
                .isInstanceOf(UnsupportedOperationException.class);

        assertThatThrownBy(() -> pool.register(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void testCompiledStylesheetIsHiddenClass() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>OK</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        assertThat(compiled).isNotNull();
        Class<?> clazz = compiled.getClass();
        assertThat(clazz.isHidden()).isTrue();
        assertThat(clazz.getPackageName()).isEqualTo(BytecodeCompiler.class.getPackageName());
    }

    @Test
    void testEmitLoadConstantCondyResolution() throws Exception {
        StylesheetConstantPool pool = new StylesheetConstantPool();
        XPathNode ast = new LiteralExpr(StringValue.of("condy-test"));
        int astIdx = pool.registerXPath(ast);
        int strIdx = pool.register("resolved-string");

        ClassDesc testClassDesc = ClassDesc.of(BytecodeCompiler.class.getPackageName() + ".CondyTestClass");
        byte[] bytes = ClassFile.of().build(testClassDesc, clb -> {
            clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
            clb.withSuperclass(ConstantDescs.CD_Object);

            clb.withMethodBody(ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void), ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.invokespecial(ConstantDescs.CD_Object, ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.return_();
            });

            clb.withMethodBody("getAst", MethodTypeDesc.of(ClassDesc.of("de.lyca.dagny.compiler.xpath.ast.XPathNode")),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, cob -> {
                        BytecodeCompiler.emitLoadConstant(cob, astIdx, ClassDesc.of("de.lyca.dagny.compiler.xpath.ast.XPathNode"));
                        cob.areturn();
                    });

            clb.withMethodBody("getString", MethodTypeDesc.of(ConstantDescs.CD_String),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, cob -> {
                        BytecodeCompiler.emitLoadConstant(cob, strIdx, ConstantDescs.CD_String);
                        cob.areturn();
                    });
        });

        List<Object> constants = pool.build();
        MethodHandles.Lookup lookup = MethodHandles.lookup().defineHiddenClassWithClassData(
                bytes, constants, true, MethodHandles.Lookup.ClassOption.NESTMATE
        );

        Class<?> clazz = lookup.lookupClass();
        assertThat(clazz.isHidden()).isTrue();

        Method getAstMethod = clazz.getMethod("getAst");
        Object resolvedAst = getAstMethod.invoke(null);
        assertThat(resolvedAst).isEqualTo(ast);

        Method getStringMethod = clazz.getMethod("getString");
        Object resolvedString = getStringMethod.invoke(null);
        assertThat(resolvedString).isEqualTo("resolved-string");
    }
}
