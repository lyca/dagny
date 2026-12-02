// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;

import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandles;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Compiles standalone XPath 3.1 AST expressions directly into JVM Hidden Classes
 * implementing {@link CompiledStylesheet} via the Java 25 Class-File API (JEP 484).
 */
public final class XPathExpressionCompiler {

    static {
        CompilerRuntimeBridge.initialize();
    }

    private static final AtomicLong CLASS_COUNTER = new AtomicLong(1);
    private static final ClassDesc CD_COMPILED_STYLESHEET =
            ClassDesc.of("de.lyca.dagny.runtime.transform.CompiledStylesheet");
    private static final MethodTypeDesc MTD_INVOKE_COMPILED_BODY = MethodTypeDesc.of(
            MethodDescriptors.CD_SEQUENCE,
            ConstantDescs.CD_int,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE,
            ConstantDescs.CD_int
    );

    private XPathExpressionCompiler() {}

    public static CompiledStylesheet compile(XPathNode analyzedAst) {
        String className = "de.lyca.dagny.runtime.transform.GeneratedXPath_" + CLASS_COUNTER.getAndIncrement();
        StylesheetConstantPool constantPool = new StylesheetConstantPool();
        ClassDesc thisClass = ClassDesc.of(className);
        constantPool.enableInlineFunctions(thisClass);

        byte[] bytes = ClassFile.of().build(thisClass, clb -> {
            clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
            clb.withSuperclass(ConstantDescs.CD_Object);
            clb.withInterfaceSymbols(CD_COMPILED_STYLESHEET);

            clb.withMethodBody(ConstantDescs.INIT_NAME, ConstantDescs.MTD_void, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.invokespecial(ConstantDescs.CD_Object, ConstantDescs.INIT_NAME, ConstantDescs.MTD_void);
                cob.return_();
            });

            clb.withMethodBody("invokeCompiledBody", MTD_INVOKE_COMPILED_BODY, ClassFile.ACC_PUBLIC, cob -> {
                XPathBytecodeCompiler.emitXPathEvaluation(cob, analyzedAst, constantPool, 2, 3, 4);
                cob.areturn();
            });

            int processedInline = 0;
            int processedXPathChunks = 0;
            while (processedInline < constantPool.inlineFunctionCount()
                    || processedXPathChunks < constantPool.xpathChunkCount()) {
                processedInline = FunctionBytecodeCompiler.emitPendingInlineFunctions(clb, constantPool, processedInline);
                processedXPathChunks = FunctionBytecodeCompiler.emitPendingXPathChunks(clb, constantPool, processedXPathChunks);
            }
            FunctionBytecodeCompiler.emitInvokeInlineFunctionMethod(clb, thisClass, constantPool);
        });

        try {
            List<Object> constants = constantPool.build();
            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(CompiledStylesheet.class, MethodHandles.lookup())
                    .defineHiddenClassWithClassData(bytes, constants, true, MethodHandles.Lookup.ClassOption.NESTMATE);
            return (CompiledStylesheet) lookup.lookupClass().getDeclaredConstructor().newInstance();
        } catch (Throwable e) {
            if (e instanceof RuntimeException re) {
                throw re;
            }
            throw new IllegalStateException("Failed to instantiate compiled XPath expression: " + className, e);
        }
    }
}
