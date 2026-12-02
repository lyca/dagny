// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.function.Function;

/**
 * Bytecode compiler for Attribute Value Templates (AVTs).
 * Emits direct JVM bytecode for static strings, single-expression AVTs (via {@code TransformRuntime.avtPartToString}
 * without StringBuilder allocation), and mixed literal/expression AVTs (via {@code StringBuilder} and
 * {@code TransformRuntime.appendAvtPart}).
 */
public final class AvtBytecodeCompiler {

    private static final ClassDesc CD_STRING_BUILDER = ClassDesc.of("java.lang.StringBuilder");
    private static final MethodTypeDesc MTD_AVT_PART_TO_STRING = MethodTypeDesc.of(
            ConstantDescs.CD_String,
            XPathBytecodeCompiler.CD_CONTROLLER,
            XPathBytecodeCompiler.CD_SEQUENCE
    );
    private static final MethodTypeDesc MTD_APPEND_AVT_PART = MethodTypeDesc.of(
            ConstantDescs.CD_void,
            XPathBytecodeCompiler.CD_CONTROLLER,
            CD_STRING_BUILDER,
            XPathBytecodeCompiler.CD_SEQUENCE
    );
    private static final MethodTypeDesc MTD_SB_APPEND_STRING = MethodTypeDesc.of(
            CD_STRING_BUILDER,
            ConstantDescs.CD_String
    );
    private static final MethodTypeDesc MTD_SB_TO_STRING = MethodTypeDesc.of(ConstantDescs.CD_String);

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
                cob.loadConstant("");
                return;
            }
            if (!rawFallback.contains("{") && !rawFallback.contains("}")) {
                cob.loadConstant(rawFallback);
                return;
            }
            resolved = AttributeValueTemplate.parse(rawFallback);
        }

        if (!resolved.hasExpressions()) {
            String literal = resolved.evaluateStatic();
            cob.loadConstant(literal != null ? literal : "");
            return;
        }

        if (resolved.parts().size() == 1
                && resolved.parts().get(0) instanceof AttributeValueTemplate.ExpressionPart ep) {
            if (ep.ast() == null) {
                cob.loadConstant("");
                return;
            }
            int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
            XPathBytecodeCompiler.emitXPathEvaluation(cob, ep.ast(), pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.astore(seqSlot);
            cob.aload(controllerSlot);
            cob.aload(seqSlot);
            cob.invokestatic(XPathBytecodeCompiler.CD_TRANSFORM_RUNTIME, "avtPartToString", MTD_AVT_PART_TO_STRING);
            return;
        }

        int sbSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.new_(CD_STRING_BUILDER);
        cob.dup();
        cob.invokespecial(CD_STRING_BUILDER, ConstantDescs.INIT_NAME, ConstantDescs.MTD_void);
        cob.astore(sbSlot);

        int seqSlot = -1;
        for (AttributeValueTemplate.AvtPart part : resolved.parts()) {
            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                if (!lit.text().isEmpty()) {
                    cob.aload(sbSlot);
                    cob.loadConstant(lit.text());
                    cob.invokevirtual(CD_STRING_BUILDER, "append", MTD_SB_APPEND_STRING);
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
                    cob.invokestatic(XPathBytecodeCompiler.CD_TRANSFORM_RUNTIME, "appendAvtPart", MTD_APPEND_AVT_PART);
                }
            }
        }

        cob.aload(sbSlot);
        cob.invokevirtual(CD_STRING_BUILDER, "toString", MTD_SB_TO_STRING);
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
