package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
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
        ClassDesc thisClass = ClassDesc.of(className);
        ClassDesc superClass = ConstantDescs.CD_Object;
        ClassDesc compiledStylesheetInterface = ClassDesc.of("de.lyca.dagny.runtime.transform.CompiledStylesheet");

        ClassDesc cdNodeStore = ClassDesc.of("de.lyca.dagny.runtime.nodestore.NodeStore");
        ClassDesc cdXmlSerializer = ClassDesc.of("de.lyca.dagny.runtime.serializer.XmlSerializer");
        ClassDesc cdCharSequence = ClassDesc.of("java.lang.CharSequence");
        ClassDesc cdHelper = ClassDesc.of("de.lyca.dagny.compiler.codegen.BytecodeRuntimeHelper");

        MethodTypeDesc templateType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer);
        MethodTypeDesc transformType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, cdXmlSerializer);
        MethodTypeDesc applyTemplatesType = MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer);
        MethodTypeDesc applyTemplatesSelectType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer
        );
        MethodTypeDesc forEachType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer
        );

        // Collect all for-each instructions
        List<ForEachInstruction> forEachList = new ArrayList<>();
        for (TemplateRule rule : stylesheet.templates()) {
            collectForEach(rule.body(), forEachList);
        }
        Map<ForEachInstruction, Integer> forEachIndexMap = new IdentityHashMap<>();
        for (int i = 0; i < forEachList.size(); i++) {
            forEachIndexMap.put(forEachList.get(i), i);
        }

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
                    emitInstructions(cob, thisClass, rule.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap);
                    cob.return_();
                });
            }

            // Synthesize methods for each ForEachInstruction: forEach_i and forEachBody_i
            for (int i = 0; i < forEachList.size(); i++) {
                ForEachInstruction fe = forEachList.get(i);
                final int feIdx = i;

                // forEach_i(NodeStore store, int contextNode, String select, XmlSerializer serializer)
                clb.withMethodBody("forEach_" + feIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.aload(3); // select
                    cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                    cob.astore(5); // nodes array in slot 5

                    // int j = 0 (slot 6)
                    cob.iconst_0();
                    cob.istore(6);

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();

                    cob.goto_(loopCheck);

                    cob.labelBinding(loopBody);
                    // this.forEachBody_i(store, nodes[j], serializer)
                    cob.aload(0); // this
                    cob.aload(1); // store
                    cob.aload(5); // nodes
                    cob.iload(6); // j
                    cob.iaload(); // nodes[j]
                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, "forEachBody_" + feIdx, templateType);

                    // j++
                    cob.iinc(6, 1);

                    cob.labelBinding(loopCheck);
                    cob.iload(6); // j
                    cob.aload(5); // nodes
                    cob.arraylength();
                    cob.if_icmplt(loopBody);

                    cob.return_();
                });

                // forEachBody_i(NodeStore store, int contextNode, XmlSerializer serializer)
                clb.withMethodBody("forEachBody_" + feIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    emitInstructions(cob, thisClass, fe.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap);
                    cob.return_();
                });
            }

            // Synthesize applyTemplatesWithSelect(NodeStore, int, String, XmlSerializer)V
            clb.withMethodBody("applyTemplatesWithSelect", applyTemplatesSelectType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.aload(3); // select
                cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                cob.astore(5); // nodes array in slot 5

                // int i = 0 (slot 6)
                cob.iconst_0();
                cob.istore(6);

                Label loopCheck = cob.newLabel();
                Label loopBody = cob.newLabel();

                cob.goto_(loopCheck);

                cob.labelBinding(loopBody);
                // this.applyTemplates(store, nodes[i], serializer)
                cob.aload(0); // this
                cob.aload(1); // store
                cob.aload(5); // nodes
                cob.iload(6); // i
                cob.iaload(); // nodes[i]
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "applyTemplates", applyTemplatesType);

                // i++
                cob.iinc(6, 1);

                cob.labelBinding(loopCheck);
                cob.iload(6); // i
                cob.aload(5); // nodes
                cob.arraylength();
                cob.if_icmplt(loopBody);

                cob.return_();
            });

            // Synthesize applyTemplates(NodeStore, int, XmlSerializer)V
            clb.withMethodBody("applyTemplates", applyTemplatesType, ClassFile.ACC_PUBLIC, cob -> {
                // byte kind = store.getNodeKind(contextNode);
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.invokeinterface(cdNodeStore, "getNodeKind", MethodTypeDesc.of(ConstantDescs.CD_byte, ConstantDescs.CD_int));
                cob.istore(4); // kind in slot 4

                Label notDocument = cob.newLabel();
                Label notElement = cob.newLabel();

                // If document node (kind == NodeKind.DOCUMENT = 0)
                cob.iload(4);
                cob.iconst_0();
                cob.if_icmpne(notDocument);

                // Find root template (match="/" or "/")
                boolean hasRootTemplate = false;
                for (int i = 0; i < stylesheet.templates().size(); i++) {
                    TemplateRule r = stylesheet.templates().get(i);
                    if (r.matchPattern() != null && (r.matchPattern().equals("/") || r.matchPattern().equals("root()"))) {
                        cob.aload(0);
                        cob.aload(1);
                        cob.iload(2);
                        cob.aload(3);
                        cob.invokevirtual(thisClass, "template_" + i, templateType);
                        cob.return_();
                        hasRootTemplate = true;
                        break;
                    }
                }
                if (!hasRootTemplate) {
                    // Default document rule: apply-templates on children
                    cob.aload(0);
                    cob.aload(1);
                    cob.iload(2);
                    cob.aconst_null();
                    cob.aload(3);
                    cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                    cob.return_();
                }

                cob.labelBinding(notDocument);
                // If element node (kind == NodeKind.ELEMENT = 1)
                cob.iload(4);
                cob.iconst_1();
                cob.if_icmpne(notElement);

                // Check template rules that match elements
                for (int i = 0; i < stylesheet.templates().size(); i++) {
                    TemplateRule r = stylesheet.templates().get(i);
                    String pattern = r.matchPattern();
                    if (pattern != null && !pattern.equals("/")) {
                        Label nextRule = cob.newLabel();
                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.loadConstant(pattern);
                        cob.invokestatic(cdHelper, "matchesElement", MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                        cob.ifeq(nextRule);

                        // Matched!
                        cob.aload(0);
                        cob.aload(1);
                        cob.iload(2);
                        cob.aload(3);
                        cob.invokevirtual(thisClass, "template_" + i, templateType);
                        cob.return_();

                        cob.labelBinding(nextRule);
                    }
                }

                // Default element rule: apply-templates on children
                cob.aload(0);
                cob.aload(1);
                cob.iload(2);
                cob.aconst_null();
                cob.aload(3);
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                cob.return_();

                cob.labelBinding(notElement);
                // Default text rule (kind == NodeKind.TEXT = 2): serializer.characters(store.getRawValue(contextNode), false)
                cob.aload(3); // serializer
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.invokeinterface(cdNodeStore, "getRawValue", MethodTypeDesc.of(cdCharSequence, ConstantDescs.CD_int));
                cob.iconst_0();
                cob.invokevirtual(cdXmlSerializer, "characters", MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));
                cob.return_();
            });

            // Entry point: transform(NodeStore, XmlSerializer)V
            clb.withMethodBody("transform", transformType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0); // this
                cob.aload(1); // store
                cob.aload(1); // store
                cob.invokeinterface(cdNodeStore, "getDocumentNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.aload(2); // serializer
                cob.invokevirtual(thisClass, "applyTemplates", applyTemplatesType);
                cob.return_();
            });
        });
    }

    private void collectForEach(List<XsltInstruction> instructions, List<ForEachInstruction> result) {
        for (XsltInstruction inst : instructions) {
            if (inst instanceof ForEachInstruction fe) {
                result.add(fe);
                collectForEach(fe.body(), result);
            } else if (inst instanceof LiteralResultElement elem) {
                collectForEach(elem.children(), result);
            } else if (inst instanceof ElementInstruction dynElem) {
                collectForEach(dynElem.children(), result);
            } else if (inst instanceof AttributeInstruction attr) {
                collectForEach(attr.children(), result);
            } else if (inst instanceof CopyInstruction copyInst) {
                collectForEach(copyInst.children(), result);
            } else if (inst instanceof IfInstruction ifInst) {
                collectForEach(ifInst.body(), result);
            } else if (inst instanceof ChooseInstruction chooseInst) {
                for (var whenClause : chooseInst.whenClauses()) {
                    collectForEach(whenClause.body(), result);
                }
                if (chooseInst.otherwise() != null) {
                    collectForEach(chooseInst.otherwise(), result);
                }
            }
        }
    }

    private void emitInstructions(CodeBuilder cob, ClassDesc thisClass, List<XsltInstruction> instructions,
                                  ClassDesc cdNodeStore, ClassDesc cdXmlSerializer,
                                  ClassDesc cdCharSequence, ClassDesc cdHelper,
                                  Map<ForEachInstruction, Integer> forEachIndexMap) {
        MethodTypeDesc applyTemplatesSelectType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer
        );
        MethodTypeDesc forEachType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer
        );

        for (XsltInstruction inst : instructions) {
            if (inst instanceof LiteralResultElement elem) {
                cob.aload(3);
                cob.loadConstant(elem.prefix() != null ? elem.prefix() : "");
                cob.loadConstant(elem.localName());
                cob.invokevirtual(cdXmlSerializer, "startElement",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));

                for (var attr : elem.attributes().entrySet()) {
                    AttributeValueTemplate avt = attr.getValue();
                    if (!avt.hasExpressions()) {
                        StringBuilder sb = new StringBuilder();
                        for (var part : avt.parts()) {
                            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                                sb.append(lit.text());
                            }
                        }
                        cob.aload(3);
                        cob.loadConstant(attr.getKey());
                        cob.loadConstant(sb.toString());
                        cob.invokevirtual(cdXmlSerializer, "attribute",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    } else {
                        cob.aload(3); // serializer
                        cob.loadConstant(attr.getKey());
                        cob.aload(1); // store
                        cob.iload(2); // contextNode
                        cob.loadConstant(avt.toPattern());
                        cob.invokestatic(cdHelper, "evaluateAvt",
                                MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                        cob.invokevirtual(cdXmlSerializer, "attribute",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    }
                }

                emitInstructions(cob, thisClass, elem.children(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap);

                cob.aload(3);
                cob.loadConstant(elem.prefix() != null ? elem.prefix() : "");
                cob.loadConstant(elem.localName());
                cob.invokevirtual(cdXmlSerializer, "endElement",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));

            } else if (inst instanceof LiteralText text) {
                cob.aload(3);
                cob.loadConstant(text.text());
                cob.iconst_0();
                cob.invokevirtual(cdXmlSerializer, "characters",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));

            } else if (inst instanceof TextInstruction textInst) {
                cob.aload(3); // serializer
                cob.loadConstant(textInst.text());
                if (textInst.disableOutputEscaping()) {
                    cob.iconst_1();
                } else {
                    cob.iconst_0();
                }
                cob.invokevirtual(cdXmlSerializer, "characters",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));

            } else if (inst instanceof AttributeInstruction attr) {
                cob.aload(3); // serializer
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(attr.nameAvt());
                cob.invokestatic(cdHelper, "evaluateAvt",
                        MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));

                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(attr.select() != null ? attr.select() : ".");
                cob.invokestatic(cdHelper, "evaluateString",
                        MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));

                cob.invokevirtual(cdXmlSerializer, "attribute",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));

            } else if (inst instanceof ElementInstruction dynElem) {
                cob.aload(3); // serializer
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(dynElem.nameAvt());
                cob.invokestatic(cdHelper, "evaluateAvt",
                        MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                cob.invokestatic(cdHelper, "startElementDynamic",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, ConstantDescs.CD_String));

                emitInstructions(cob, thisClass, dynElem.children(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap);

                cob.aload(3); // serializer
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(dynElem.nameAvt());
                cob.invokestatic(cdHelper, "evaluateAvt",
                        MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                cob.invokestatic(cdHelper, "endElementDynamic",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, ConstantDescs.CD_String));

            } else if (inst instanceof CopyInstruction copyInst) {
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.aload(3); // serializer
                cob.invokestatic(cdHelper, "copyStart",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));

                emitInstructions(cob, thisClass, copyInst.children(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap);

                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.aload(3); // serializer
                cob.invokestatic(cdHelper, "copyEnd",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));

            } else if (inst instanceof CopyOfInstruction copyOfInst) {
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(copyOfInst.select());
                cob.aload(3); // serializer
                cob.invokestatic(cdHelper, "copyOf",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer));

            } else if (inst instanceof ValueOfInstruction val) {
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(val.select() != null ? val.select() : ".");
                cob.aload(3); // serializer
                cob.invokestatic(cdHelper, "valueOf",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer));

            } else if (inst instanceof ApplyTemplatesInstruction apply) {
                cob.aload(0); // this
                cob.aload(1); // store
                cob.iload(2); // contextNode
                if (apply.select() != null) {
                    cob.loadConstant(apply.select());
                } else {
                    cob.aconst_null();
                }
                cob.aload(3); // serializer
                cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);

            } else if (inst instanceof ForEachInstruction fe) {
                int feIdx = forEachIndexMap.get(fe);
                cob.aload(0); // this
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(fe.select());
                cob.aload(3); // serializer
                cob.invokevirtual(thisClass, "forEach_" + feIdx, forEachType);

            } else if (inst instanceof IfInstruction ifInst) {
                Label endIf = cob.newLabel();
                cob.aload(1); // store
                cob.iload(2); // contextNode
                cob.loadConstant(ifInst.test());
                cob.invokestatic(cdHelper, "test",
                        MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                cob.ifeq(endIf);

                emitInstructions(cob, thisClass, ifInst.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap);

                cob.labelBinding(endIf);

            } else if (inst instanceof ChooseInstruction chooseInst) {
                Label endChoose = cob.newLabel();

                for (ChooseInstruction.WhenClause whenClause : chooseInst.whenClauses()) {
                    Label nextClause = cob.newLabel();
                    cob.aload(1); // store
                    cob.iload(2); // contextNode
                    cob.loadConstant(whenClause.test());
                    cob.invokestatic(cdHelper, "test",
                            MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                    cob.ifeq(nextClause);

                    emitInstructions(cob, thisClass, whenClause.body(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap);
                    cob.goto_(endChoose);

                    cob.labelBinding(nextClause);
                }

                if (chooseInst.otherwise() != null && !chooseInst.otherwise().isEmpty()) {
                    emitInstructions(cob, thisClass, chooseInst.otherwise(), cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, forEachIndexMap);
                }

                cob.labelBinding(endChoose);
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
