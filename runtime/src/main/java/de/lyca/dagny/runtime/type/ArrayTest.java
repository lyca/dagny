// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.Objects;

/**
 * ItemType representing {@code array(*)} or typed {@code array(T)}.
 */
public record ArrayTest(SequenceType memberType) implements ItemType {

    public static final ArrayTest ANY = new ArrayTest(SequenceType.ANY);

    public ArrayTest {
        Objects.requireNonNull(memberType, "memberType must not be null");
    }

    @Override
    public boolean matches(Item item) {
        if (!(item instanceof ArrayItem array)) {
            return false;
        }
        if (this.equals(ANY)) {
            return true;
        }
        for (Sequence member : array.members()) {
            if (!memberType.matches(member)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean isSubtypeOf(ItemType other) {
        if (other == null || other instanceof AnyItemType || other instanceof FunctionTest) {
            return true;
        }
        if (other instanceof ArrayTest targetArray) {
            return memberType.isSubtypeOf(targetArray.memberType);
        }
        if (other instanceof TypedFunctionTest targetFn) {
            if (targetFn.paramTypes().size() != 1) {
                return false;
            }
            return targetFn.paramTypes().get(0).isSubtypeOf(SequenceType.INTEGER)
                    && memberType.isSubtypeOf(targetFn.returnType());
        }
        return false;
    }

    @Override
    public String typeName() {
        if (this.equals(ANY)) {
            return "array(*)";
        }
        return "array(" + memberType + ")";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
