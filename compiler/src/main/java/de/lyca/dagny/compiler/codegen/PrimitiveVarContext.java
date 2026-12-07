// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import java.util.HashMap;
import java.util.Map;

/**
 * Lexical variable binding table for unboxed primitive code generation within
 * compiled FLWOR and quantified expressions.
 */
final class PrimitiveVarContext {

    enum Kind {
        LONG,
        DOUBLE
    }

    record VarBinding(Kind kind, XPathPrimitiveBytecodeCompiler.LongBounds longBounds, int jvmSlot) {}

    static final PrimitiveVarContext EMPTY = new PrimitiveVarContext(Map.of());

    private final Map<Integer, VarBinding> bindings;

    private PrimitiveVarContext(Map<Integer, VarBinding> bindings) {
        this.bindings = bindings;
    }

    static VarBinding get(PrimitiveVarContext ctx, int slotIndex) {
        return ctx == null || slotIndex < 0 ? null : ctx.bindings.get(slotIndex);
    }

    static PrimitiveVarContext bindLong(PrimitiveVarContext ctx, int slotIndex,
                                        XPathPrimitiveBytecodeCompiler.LongBounds bounds, int jvmSlot) {
        if (slotIndex < 0 || bounds == null) {
            return without(ctx, slotIndex);
        }
        Map<Integer, VarBinding> next = ctx != null && !ctx.bindings.isEmpty()
                ? new HashMap<>(ctx.bindings)
                : new HashMap<>(4);
        next.put(slotIndex, new VarBinding(Kind.LONG, bounds, jvmSlot));
        return new PrimitiveVarContext(next);
    }

    static PrimitiveVarContext bindDouble(PrimitiveVarContext ctx, int slotIndex, int jvmSlot) {
        if (slotIndex < 0) {
            return without(ctx, slotIndex);
        }
        Map<Integer, VarBinding> next = ctx != null && !ctx.bindings.isEmpty()
                ? new HashMap<>(ctx.bindings)
                : new HashMap<>(4);
        next.put(slotIndex, new VarBinding(Kind.DOUBLE, null, jvmSlot));
        return new PrimitiveVarContext(next);
    }

    static PrimitiveVarContext without(PrimitiveVarContext ctx, int slotIndex) {
        if (ctx == null || slotIndex < 0 || !ctx.bindings.containsKey(slotIndex)) {
            return ctx;
        }
        if (ctx.bindings.size() == 1) {
            return EMPTY;
        }
        Map<Integer, VarBinding> next = new HashMap<>(ctx.bindings);
        next.remove(slotIndex);
        return new PrimitiveVarContext(next);
    }
}
