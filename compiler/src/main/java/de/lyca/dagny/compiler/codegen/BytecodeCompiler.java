package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.Constructor;
import java.util.List;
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
        ClassDesc cdCharSequence = ClassDesc.of("java.lang.CharSequence");
        ClassDesc cdBridge = ClassDesc.of("de.lyca.dagny.compiler.codegen.BytecodeTransformerBridge");

        MethodTypeDesc templateType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer);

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

            // Synthesize dedicated bytecode methods for each template rule: template_0, template_1, ...
            for (int i = 0; i < stylesheet.templates().size(); i++) {
                TemplateRule rule = stylesheet.templates().get(i);
                clb.withMethodBody("template_" + i, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    emitInstructions(cob, rule.body(), cdXmlSerializer, cdCharSequence);
                    cob.return_();
                });
            }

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

    private void emitInstructions(CodeBuilder cob, List<XsltInstruction> instructions,
                                  ClassDesc cdXmlSerializer, ClassDesc cdCharSequence) {
        for (XsltInstruction inst : instructions) {
            if (inst instanceof LiteralResultElement elem) {
                // serializer.startElement(prefix, localName)
                cob.aload(3);
                cob.loadConstant(elem.prefix() != null ? elem.prefix() : "");
                cob.loadConstant(elem.localName());
                cob.invokevirtual(cdXmlSerializer, "startElement",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));

                // Static attributes
                for (var attr : elem.attributes().entrySet()) {
                    if (!attr.getValue().hasExpressions()) {
                        StringBuilder sb = new StringBuilder();
                        for (var part : attr.getValue().parts()) {
                            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                                sb.append(lit.text());
                            }
                        }
                        cob.aload(3);
                        cob.loadConstant(attr.getKey());
                        cob.loadConstant(sb.toString());
                        cob.invokevirtual(cdXmlSerializer, "attribute",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    }
                }

                // Nested children
                emitInstructions(cob, elem.children(), cdXmlSerializer, cdCharSequence);

                // serializer.endElement(prefix, localName)
                cob.aload(3);
                cob.loadConstant(elem.prefix() != null ? elem.prefix() : "");
                cob.loadConstant(elem.localName());
                cob.invokevirtual(cdXmlSerializer, "endElement",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
            } else if (inst instanceof LiteralText text) {
                // serializer.characters(text, false)
                cob.aload(3);
                cob.loadConstant(text.text());
                cob.iconst_0();
                cob.invokevirtual(cdXmlSerializer, "characters",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));
            }
        }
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
