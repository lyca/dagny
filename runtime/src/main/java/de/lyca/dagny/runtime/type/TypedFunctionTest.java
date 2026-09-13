package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Item;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * ItemType representing a typed function signature: {@code function(T1, T2) as R}.
 */
public record TypedFunctionTest(List<SequenceType> paramTypes, SequenceType returnType) implements ItemType {

    public TypedFunctionTest {
        paramTypes = paramTypes != null ? List.copyOf(paramTypes) : List.of();
        Objects.requireNonNull(returnType, "returnType must not be null");
    }

    @Override
    public boolean matches(Item item) {
        if (!(item instanceof FunctionItem fn)) {
            return false;
        }
        if (fn.arity() != -1 && fn.arity() != paramTypes.size()) {
            return false;
        }
        if (fn.parameterTypes() != null && fn.returnType() != null) {
            if (fn.parameterTypes().size() != paramTypes.size()) {
                return false;
            }
            for (int i = 0; i < paramTypes.size(); i++) {
                // Contravariant for arguments: targetParam must be a subtype of fn's param
                if (!paramTypes.get(i).isSubtypeOf(fn.parameterTypes().get(i))) {
                    return false;
                }
            }
            // Covariant for return type: fn's return type must be a subtype of target return type
            return fn.returnType().isSubtypeOf(returnType);
        }
        return true;
    }

    @Override
    public String typeName() {
        String params = paramTypes.stream().map(SequenceType::toString).collect(Collectors.joining(", "));
        return "function(" + params + ") as " + returnType;
    }

    @Override
    public String toString() {
        return typeName();
    }
}
