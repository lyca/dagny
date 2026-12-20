// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.util.List;
import java.util.function.Function;

/**
 * Bytecode compiler for Attribute Value Templates (AVTs).
 * Emits direct JVM bytecode for static strings, single-expression AVTs (via {@code TransformRuntime.avtPartToString}
 * without StringBuilder allocation), and mixed literal/expression AVTs (via {@code StringBuilder} and
 * {@code TransformRuntime.appendAvtPart}).
 */
public final class AvtBytecodeCompiler {

    private static final ClassDesc CD_STRING_BUILDER = CodegenPoolCache.CD_STRING_BUILDER;

    private AvtBytecodeCompiler() {}

    /**
     * Emits bytecode that evaluates {@code avt} (or {@code rawFallback} if {@code avt} is null)
     * and pushes the resulting {@link String} onto the operand stack.
     * Callers should ensure no unrelated values remain on the operand stack if the AVT contains expressions
     * that may emit exception handlers (such as {@code current()} pinning).
     */
    public static void emitAvtEvaluation(CodeBuilder cob, AttributeValueTemplate avt, String rawFallback,
                                         StylesheetConstantPool pool, int controllerSlot, int storeSlot, int contextNodeSlot) {
        AttributeValueTemplate resolved = avt;
        if (resolved == null) {
            if (rawFallback == null) {
                CodegenPoolCache.loadString(cob, pool, "");
                return;
            }
            if (!rawFallback.contains("{") && !rawFallback.contains("}")) {
                CodegenPoolCache.loadString(cob, pool, rawFallback);
                return;
            }
            resolved = AttributeValueTemplate.parse(rawFallback);
        }

        if (!resolved.hasExpressions()) {
            String literal = resolved.evaluateStatic();
            CodegenPoolCache.loadString(cob, pool, literal != null ? literal : "");
            return;
        }

        if (resolved.parts().size() == 1
                && resolved.parts().get(0) instanceof AttributeValueTemplate.ExpressionPart ep) {
            if (ep.ast() == null) {
                CodegenPoolCache.loadString(cob, pool, "");
                return;
            }
            int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
            XPathBytecodeCompiler.emitXPathEvaluation(cob, ep.ast(), pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.astore(seqSlot);
            cob.aload(controllerSlot);
            cob.aload(seqSlot);
            CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_AVT_PART_TO_STRING);
            return;
        }

        int sbSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.new_(CD_STRING_BUILDER);
        cob.dup();
        CodegenPoolCache.invokeSpecial(cob, pool, CodegenPoolCache.SB_INIT);
        cob.astore(sbSlot);

        int seqSlot = -1;
        for (AttributeValueTemplate.AvtPart part : resolved.parts()) {
            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                if (!lit.text().isEmpty()) {
                    cob.aload(sbSlot);
                    CodegenPoolCache.loadString(cob, pool, lit.text());
                    CodegenPoolCache.invokeVirtual(cob, pool, CodegenPoolCache.SB_APPEND_STR);
                    cob.pop();
                }
            } else if (part instanceof AttributeValueTemplate.ExpressionPart ep) {
                if (ep.ast() != null) {
                    if (seqSlot < 0) {
                        seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    }
                    XPathBytecodeCompiler.emitXPathEvaluation(cob, ep.ast(), pool, controllerSlot, storeSlot, contextNodeSlot);
                    cob.astore(seqSlot);
                    cob.aload(controllerSlot);
                    cob.aload(sbSlot);
                    cob.aload(seqSlot);
                    CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_APPEND_AVT_PART);
                }
            }
        }

        cob.aload(sbSlot);
        CodegenPoolCache.invokeVirtual(cob, pool, CodegenPoolCache.SB_TO_STRING);
    }

    /**
     * Emits bytecode that pushes {@code null} when both {@code avt} and {@code rawFallback} are {@code null},
     * otherwise delegates to {@link #emitAvtEvaluation}.
     */
    public static void emitNullableAvtEvaluation(CodeBuilder cob, AttributeValueTemplate avt, String rawFallback,
                                                 StylesheetConstantPool pool, int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (avt == null && rawFallback == null) {
            cob.aconst_null();
            return;
        }
        emitAvtEvaluation(cob, avt, rawFallback, pool, controllerSlot, storeSlot, contextNodeSlot);
    }

    /**
     * Emits bytecode that constructs a {@code String[]} by evaluating an AVT for each item in {@code items},
     * and pushes the resulting {@code String[]} onto the operand stack.
     * Operand stack must be empty if any element contains dynamic expressions.
     */
    public static <T> void emitAvtArray(
            CodeBuilder cob,
            List<T> items,
            Function<T, AttributeValueTemplate> templateFn,
            Function<T, String> rawFn,
            String defaultIfBothNull,
            boolean emptyAsNull,
            StylesheetConstantPool pool,
            int controllerSlot,
            int storeSlot,
            int contextNodeSlot
    ) {
        int arrSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.loadConstant(items.size());
        cob.anewarray(ConstantDescs.CD_String);
        cob.astore(arrSlot);
        for (int i = 0; i < items.size(); i++) {
            T item = items.get(i);
            AttributeValueTemplate tpl = templateFn.apply(item);
            String raw = rawFn.apply(item);
            if (tpl == null && raw == null) {
                if (defaultIfBothNull != null) {
                    cob.aload(arrSlot);
                    cob.loadConstant(i);
                    cob.loadConstant(defaultIfBothNull);
                    cob.aastore();
                }
            } else if ((tpl != null && !tpl.hasExpressions()) || (tpl == null && !raw.contains("{") && !raw.contains("}"))) {
                String literal = tpl != null ? tpl.evaluateStatic() : raw;
                String eff = (literal == null || (emptyAsNull && literal.isEmpty())) ? defaultIfBothNull : literal;
                if (eff != null) {
                    cob.aload(arrSlot);
                    cob.loadConstant(i);
                    cob.loadConstant(eff);
                    cob.aastore();
                }
            } else {
                int valSlot = cob.allocateLocal(TypeKind.REFERENCE);
                emitAvtEvaluation(cob, tpl, raw, pool, controllerSlot, storeSlot, contextNodeSlot);
                cob.astore(valSlot);
                cob.aload(arrSlot);
                cob.loadConstant(i);
                cob.aload(valSlot);
                cob.aastore();
            }
        }
        cob.aload(arrSlot);
    }
}
