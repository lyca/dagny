// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ApplyTemplatesInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.CallTemplateInstruction;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.ConditionalSequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyInstruction;
import de.lyca.dagny.compiler.xslt.model.DocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.ElementInstruction;
import de.lyca.dagny.compiler.xslt.model.FallbackInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.MapEntryInstruction;
import de.lyca.dagny.compiler.xslt.model.MapInstruction;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WherePopulatedInstruction;
import de.lyca.dagny.compiler.xslt.model.WhitespaceRule;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;

/**
 * Handles text node compilation and W3C stylesheet whitespace-stripping rules before compilation.
 */
public final class TextNodeCompiler {

    private static final ClassDesc cdCharSequence = ClassDesc.of("java.lang.CharSequence");
    private static final ClassDesc cdXmlSerializer = ClassDesc.of("de.lyca.dagny.runtime.serializer.XmlSerializer");
    private static final ClassDesc cdHelper = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformRuntime");

    private TextNodeCompiler() {
    }

    /**
     * Compiles a {@link LiteralText} instruction to bytecode.
     */
    public static void compileLiteralText(CodeBuilder cob, LiteralText text) {
        cob.aload(4);
        cob.loadConstant(text.text());
        cob.iconst_0();
        cob.invokestatic(cdHelper, "emitText",
                MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdCharSequence, ConstantDescs.CD_boolean));
    }

    /**
     * Compiles an {@code <xsl:text>} ({@link TextInstruction}) to bytecode.
     */
    public static void compileTextInstruction(CodeBuilder cob, TextInstruction textInst, StylesheetConstantPool constantPool, ClassDesc cdHelper, ClassDesc cdNodeStore, ClassDesc cdXmlSerializer, ClassDesc cdAvt, ClassDesc cdCharSequence) {
        if (textInst.avt() != null && textInst.avt().hasExpressions()) {
            int valSlot = cob.allocateLocal(TypeKind.REFERENCE);
            AvtBytecodeCompiler.emitAvtEvaluation(cob, textInst.avt(), null, constantPool, 1, 2, 3);
            cob.astore(valSlot);
            cob.aload(4); // serializer
            cob.aload(valSlot);
            if (textInst.disableOutputEscaping()) {
                cob.iconst_1();
            } else {
                cob.iconst_0();
            }
            cob.invokestatic(cdHelper, "emitText",
                    MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdCharSequence, ConstantDescs.CD_boolean));
        } else {
            cob.aload(4); // serializer
            if (textInst.avt() != null) {
                AvtBytecodeCompiler.emitAvtEvaluation(cob, textInst.avt(), null, constantPool, 1, 2, 3);
            } else {
                cob.loadConstant(textInst.text() != null ? textInst.text() : "");
            }
            if (textInst.disableOutputEscaping()) {
                cob.iconst_1();
            } else {
                cob.iconst_0();
            }
            cob.invokestatic(cdHelper, "emitText",
                    MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdCharSequence, ConstantDescs.CD_boolean));
        }
    }

    public static void compileTextInstruction(CodeBuilder cob, TextInstruction textInst) {
        cob.aload(4); // serializer
        cob.loadConstant(textInst.text() != null ? textInst.text() : "");
        if (textInst.disableOutputEscaping()) {
            cob.iconst_1();
        } else {
            cob.iconst_0();
        }
        cob.invokestatic(cdHelper, "emitText",
                MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdCharSequence, ConstantDescs.CD_boolean));
    }

    /**
     * Strips whitespace-only text nodes from the stylesheet AST according to W3C rules
     * before bytecode compilation.
     *
     * <p>W3C rule: If a text node consists entirely of whitespace and is a sibling of an XSLT instruction
     * (or child of an XSLT instruction container), it must be stripped from the AST before compilation,
     * UNLESS {@code xsl:preserve-space} (or {@code xml:space="preserve"}) specifies otherwise.</p>
     */
    public static Stylesheet stripWhitespace(Stylesheet stylesheet) {
        if (stylesheet == null) {
            return null;
        }

        if (stylesheet.templates() != null) {
            for (TemplateRule template : stylesheet.templates()) {
                stripWhitespaceList(template.body(), true, false, stylesheet);
            }
        }

        if (stylesheet.globalVariables() != null) {
            for (VariableInstruction var : stylesheet.globalVariables()) {
                stripWhitespaceList(var.body(), true, false, stylesheet);
            }
        }

        if (stylesheet.functions() != null) {
            for (FunctionDefinition func : stylesheet.functions()) {
                stripWhitespaceList(func.body(), true, false, stylesheet);
            }
        }

        if (stylesheet.attributeSets() != null) {
            for (AttributeSetDefinition attrSet : stylesheet.attributeSets()) {
                if (attrSet.attributes() != null) {
                    for (AttributeInstruction attrInst : attrSet.attributes()) {
                        stripWhitespaceList(attrInst.children(), true, false, stylesheet);
                    }
                }
            }
        }

        return stylesheet;
    }

    /**
     * Recursively strips whitespace-only text nodes from a list of sibling instructions.
     *
     * @param instructions the sibling instruction list
     * @param isXsltContainer true if the enclosing container is an XSLT element/instruction
     * @param preserveSpace true if whitespace preservation was specified by an ancestor or rule
     * @param stylesheet the stylesheet containing whitespace-rules
     * @return the list with whitespace text nodes stripped where applicable
     */
    public static List<XsltInstruction> stripWhitespaceList(
            List<XsltInstruction> instructions,
            boolean isXsltContainer,
            boolean preserveSpace,
            Stylesheet stylesheet
    ) {
        if (instructions == null || instructions.isEmpty()) {
            return instructions;
        }

        // 1. Recursively strip nested instruction lists
        for (XsltInstruction child : instructions) {
            stripNestedInstructions(child, preserveSpace, stylesheet);
        }

        // 2. W3C 4.3: Whitespace-only text nodes are stripped from XSLT-defined elements, not LREs
        boolean shouldStrip = isXsltContainer && !preserveSpace;

        if (!shouldStrip) {
            return instructions;
        }

        boolean hasWhitespaceText = instructions.stream().anyMatch(
                inst -> inst instanceof LiteralText lt && !lt.preserve() && isWhitespaceOnly(lt.text())
        );
        if (!hasWhitespaceText) {
            return instructions;
        }

        try {
            instructions.removeIf(inst -> inst instanceof LiteralText lt && !lt.preserve() && isWhitespaceOnly(lt.text()));
            return instructions;
        } catch (UnsupportedOperationException e) {
            List<XsltInstruction> filtered = new ArrayList<>(instructions.size());
            for (XsltInstruction inst : instructions) {
                if (!(inst instanceof LiteralText lt && !lt.preserve() && isWhitespaceOnly(lt.text()))) {
                    filtered.add(inst);
                }
            }
            return filtered;
        }
    }

    /**
     * Recursively processes any nested instruction bodies inside an instruction.
     */
    private static void stripNestedInstructions(
            XsltInstruction inst,
            boolean preserveSpace,
            Stylesheet stylesheet
    ) {
        if (inst == null) return;

        if (inst instanceof LiteralResultElement lre) {
            boolean childPreserve = preserveSpace;
            if (lre.attributes() != null) {
                AttributeValueTemplate avt = lre.attributes().get("xml:space");
                if (avt != null && !avt.hasExpressions() && !avt.parts().isEmpty()) {
                    if (avt.parts().get(0) instanceof AttributeValueTemplate.LiteralPart lit) {
                        if ("preserve".equals(lit.text())) {
                            childPreserve = true;
                        } else if ("default".equals(lit.text())) {
                            childPreserve = false;
                        }
                    }
                }
            }
            if (!childPreserve && isPreservedByStylesheetRule(lre.uri(), lre.localName(), stylesheet)) {
                childPreserve = true;
            }
            stripWhitespaceList(lre.children(), false, childPreserve, stylesheet);
        } else if (inst instanceof ElementInstruction elem) {
            stripWhitespaceList(elem.children(), false, preserveSpace, stylesheet);
        } else if (inst instanceof IfInstruction ifInst) {
            stripWhitespaceList(ifInst.body(), true, preserveSpace, stylesheet);
        } else if (inst instanceof ChooseInstruction choose) {
            if (choose.whenClauses() != null) {
                for (ChooseInstruction.WhenClause clause : choose.whenClauses()) {
                    stripWhitespaceList(clause.body(), true, preserveSpace, stylesheet);
                }
            }
            if (choose.otherwise() != null) {
                stripWhitespaceList(choose.otherwise(), true, preserveSpace, stylesheet);
            }
        } else if (inst instanceof ForEachInstruction forEach) {
            stripWhitespaceList(forEach.body(), true, preserveSpace, stylesheet);
        } else if (inst instanceof ForEachGroupInstruction forEachGroup) {
            stripWhitespaceList(forEachGroup.body(), true, preserveSpace, stylesheet);
        } else if (inst instanceof TryCatchInstruction tryCatch) {
            stripWhitespaceList(tryCatch.tryBody(), true, preserveSpace, stylesheet);
            if (tryCatch.catchClauses() != null) {
                for (TryCatchInstruction.CatchClause cc : tryCatch.catchClauses()) {
                    stripWhitespaceList(cc.body(), true, preserveSpace, stylesheet);
                }
            }
        } else if (inst instanceof WherePopulatedInstruction wp) {
            stripWhitespaceList(wp.children(), true, preserveSpace, stylesheet);
        } else if (inst instanceof ConditionalSequenceInstruction csi) {
            stripWhitespaceList(csi.instructions(), true, preserveSpace, stylesheet);
        } else if (inst instanceof CopyInstruction copy) {
            stripWhitespaceList(copy.children(), true, preserveSpace, stylesheet);
        } else if (inst instanceof SequenceInstruction seq) {
            stripWhitespaceList(seq.children(), true, preserveSpace, stylesheet);
        } else if (inst instanceof ValueOfInstruction voi) {
            stripWhitespaceList(voi.body(), true, preserveSpace, stylesheet);
        } else if (inst instanceof FallbackInstruction fb) {
            stripWhitespaceList(fb.instructions(), true, preserveSpace, stylesheet);
        } else if (inst instanceof IterateInstruction iter) {
            stripWhitespaceList(iter.body(), true, preserveSpace, stylesheet);
            if (iter.onCompletion() != null) {
                stripWhitespaceList(iter.onCompletion().body(), true, preserveSpace, stylesheet);
            }
        } else if (inst instanceof ForkInstruction fork) {
            stripWhitespaceList(fork.children(), true, preserveSpace, stylesheet);
            stripWhitespaceList(fork.fallbacks(), true, preserveSpace, stylesheet);
        } else if (inst instanceof DocumentInstruction doc) {
            stripWhitespaceList(doc.children(), true, preserveSpace, stylesheet);
        } else if (inst instanceof ResultDocumentInstruction rdoc) {
            stripWhitespaceList(rdoc.children(), true, preserveSpace, stylesheet);
        } else if (inst instanceof SourceDocumentInstruction sdoc) {
            stripWhitespaceList(sdoc.children(), true, preserveSpace, stylesheet);
            stripWhitespaceList(sdoc.fallbacks(), true, preserveSpace, stylesheet);
        } else if (inst instanceof AttributeInstruction attr) {
            stripWhitespaceList(attr.children(), true, preserveSpace, stylesheet);
        } else if (inst instanceof VariableInstruction var) {
            stripWhitespaceList(var.body(), true, preserveSpace, stylesheet);
        } else if (inst instanceof ParamInstruction param) {
            stripWhitespaceList(param.body(), true, preserveSpace, stylesheet);
        } else if (inst instanceof WithParamInstruction wp) {
            stripWhitespaceList(wp.body(), true, preserveSpace, stylesheet);
        } else if (inst instanceof CallTemplateInstruction call) {
            if (call.withParams() != null) {
                for (WithParamInstruction wp : call.withParams()) {
                    stripWhitespaceList(wp.body(), true, preserveSpace, stylesheet);
                }
            }
        } else if (inst instanceof ApplyTemplatesInstruction apply) {
            if (apply.withParams() != null) {
                for (WithParamInstruction wp : apply.withParams()) {
                    stripWhitespaceList(wp.body(), true, preserveSpace, stylesheet);
                }
            }
        } else if (inst instanceof MapInstruction map) {
            stripWhitespaceList(map.children(), true, preserveSpace, stylesheet);
        } else if (inst instanceof MapEntryInstruction mapEntry) {
            stripWhitespaceList(mapEntry.children(), true, preserveSpace, stylesheet);
        } else if (inst instanceof AnalyzeStringInstruction as) {
            stripWhitespaceList(as.matchingSubstring(), true, preserveSpace, stylesheet);
            stripWhitespaceList(as.nonMatchingSubstring(), true, preserveSpace, stylesheet);
            stripWhitespaceList(as.fallbacks(), true, preserveSpace, stylesheet);
        }
    }

    /**
     * Returns true if {@code inst} represents an XSLT instruction (not a literal text node or literal result element).
     */
    public static boolean isXsltInstruction(XsltInstruction inst) {
        if (inst == null) {
            return false;
        }
        if (inst instanceof LiteralText) {
            return false;
        }
        if (inst instanceof LiteralResultElement) {
            return false;
        }
        if (inst instanceof ConditionalSequenceInstruction csi) {
            return csi.instructions().stream().anyMatch(TextNodeCompiler::isXsltInstruction);
        }
        return true;
    }

    /**
     * Checks if the given string consists solely of XML whitespace (#x20, #x9, #xD, #xA).
     */
    public static boolean isWhitespaceOnly(String text) {
        if (text == null || text.isEmpty()) {
            return true;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != ' ' && c != '\t' && c != '\r' && c != '\n') {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks if {@code xsl:preserve-space} in the stylesheet explicitly preserves whitespace
     * for the given element QName.
     */
    public static boolean isPreservedByStylesheetRule(String uri, String localName, Stylesheet stylesheet) {
        if (stylesheet == null || stylesheet.whitespaceRules() == null || stylesheet.whitespaceRules().isEmpty()) {
            return false;
        }
        String elementUri = uri != null ? uri : "";
        WhitespaceRule bestRule = null;
        for (WhitespaceRule rule : stylesheet.whitespaceRules()) {
            if (rule.matches(elementUri, localName)) {
                if (bestRule == null) {
                    bestRule = rule;
                } else {
                    if (rule.importPrecedence() > bestRule.importPrecedence()) {
                        bestRule = rule;
                    } else if (rule.importPrecedence() == bestRule.importPrecedence()) {
                        if (rule.priority() > bestRule.priority()) {
                            bestRule = rule;
                        } else if (rule.priority() == bestRule.priority()) {
                            if (rule.declarationOrder() >= bestRule.declarationOrder()) {
                                bestRule = rule;
                            }
                        }
                    }
                }
            }
        }
        return bestRule != null && !bestRule.strip();
    }
}
