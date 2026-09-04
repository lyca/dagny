package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;

import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.Constructor;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bytecode compiler synthesizing native JVM classes for XSLT stylesheets using the Java 25 Class-File API (JEP 484).
 */
public final class BytecodeCompiler {

    private static final AtomicLong CLASS_COUNTER = new AtomicLong(1);
    private final ByteArrayClassLoader classLoader;

    public BytecodeCompiler() {
        this(new ByteArrayClassLoader(BytecodeCompiler.class.getClassLoader()));
    }

    public BytecodeCompiler(ByteArrayClassLoader classLoader) {
        this.classLoader = classLoader;
    }

    public CompiledStylesheet compile(Stylesheet stylesheet) {
        String className = "de.lyca.dagny.generated.GeneratedStylesheet_" + CLASS_COUNTER.getAndIncrement();
        byte[] bytes = generateClassBytes(stylesheet, className);
        try {
            Class<?> clazz = classLoader.defineClass(className, bytes);
            Constructor<?> constructor = clazz.getDeclaredConstructor();
            return (CompiledStylesheet) constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to instantiate compiled stylesheet: " + className, e);
        }
    }

    public byte[] generateClassBytes(Stylesheet stylesheet, String className) {
        long stylesheetId = BytecodeTransformerBridge.register(stylesheet);

        ClassDesc thisClass = ClassDesc.of(className);
        ClassDesc superClass = ConstantDescs.CD_Object;
        ClassDesc compiledStylesheetInterface = ClassDesc.of("de.lyca.dagny.runtime.transform.CompiledStylesheet");

        ClassDesc cdNodeStore = ClassDesc.of("de.lyca.dagny.runtime.nodestore.NodeStore");
        ClassDesc cdXmlSerializer = ClassDesc.of("de.lyca.dagny.runtime.serializer.XmlSerializer");
        ClassDesc cdBridge = ClassDesc.of("de.lyca.dagny.compiler.codegen.BytecodeTransformerBridge");

        return ClassFile.of().build(thisClass, clb -> {
            clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
            clb.withSuperclass(superClass);
            clb.withInterfaceSymbols(compiledStylesheetInterface);

            // Default constructor <init>()V
            clb.withMethodBody(ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void), ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.invokespecial(superClass, ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.return_();
            });

            // transform(NodeStore, XmlSerializer)V
            MethodTypeDesc transformType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, cdXmlSerializer);
            MethodTypeDesc bridgeType = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_long, cdNodeStore, cdXmlSerializer);

            clb.withMethodBody("transform", transformType, ClassFile.ACC_PUBLIC, cob -> {
                cob.loadConstant(stylesheetId);
                cob.aload(1);
                cob.aload(2);
                cob.invokestatic(cdBridge, "execute", bridgeType);
                cob.return_();
            });
        });
    }

    public static final class ByteArrayClassLoader extends ClassLoader {
        public ByteArrayClassLoader(ClassLoader parent) {
            super(parent);
        }

        public Class<?> defineClass(String name, byte[] b) {
            return defineClass(name, b, 0, b.length);
        }
    }
}
