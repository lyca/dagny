package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.Item;
import java.util.Objects;

/**
 * Common interface for XDM item types in SequenceType declarations.
 */
public interface ItemType {

    /**
     * Checks whether the given runtime {@link Item} matches this item type.
     */
    boolean matches(Item item);

    /**
     * Returns the normalized type name (e.g., "xs:string", "element()", "item()").
     */
    String typeName();

    /**
     * Checks whether this ItemType is a subtype of the specified target ItemType.
     */
    default boolean isSubtypeOf(ItemType other) {
        if (other == null || other instanceof AnyItemType) {
            return true;
        }
        if (this.equals(other)) {
            return true;
        }
        if (other instanceof FunctionTest) {
            return this instanceof FunctionTest || this instanceof TypedFunctionTest;
        }
        if (other instanceof TypedFunctionTest targetFn && this instanceof TypedFunctionTest srcFn) {
            if (srcFn.paramTypes().size() != targetFn.paramTypes().size()) {
                return false;
            }
            for (int i = 0; i < srcFn.paramTypes().size(); i++) {
                if (!targetFn.paramTypes().get(i).isSubtypeOf(srcFn.paramTypes().get(i))) {
                    return false;
                }
            }
            return srcFn.returnType().isSubtypeOf(targetFn.returnType());
        }
        if (other instanceof AtomicItemType targetAtomic && this instanceof AtomicItemType srcAtomic) {
            if (targetAtomic == AtomicItemType.ANY_ATOMIC_TYPE) {
                return true;
            }
            if (targetAtomic == AtomicItemType.NUMERIC) {
                return srcAtomic == AtomicItemType.INTEGER
                        || srcAtomic == AtomicItemType.DECIMAL
                        || srcAtomic == AtomicItemType.DOUBLE
                        || srcAtomic == AtomicItemType.FLOAT;
            }
            if (targetAtomic == AtomicItemType.DECIMAL) {
                return srcAtomic == AtomicItemType.INTEGER || srcAtomic == AtomicItemType.DECIMAL;
            }
            if (targetAtomic == AtomicItemType.DURATION) {
                return srcAtomic == AtomicItemType.DURATION
                        || srcAtomic == AtomicItemType.DAY_TIME_DURATION
                        || srcAtomic == AtomicItemType.YEAR_MONTH_DURATION;
            }
            return srcAtomic == targetAtomic;
        }
        if (other instanceof AnyNodeType) {
            return this instanceof AnyNodeType
                    || this instanceof ElementTest
                    || this instanceof AttributeTest
                    || this instanceof TextTest
                    || this instanceof CommentTest
                    || this instanceof PiTest
                    || this instanceof DocumentTest
                    || this instanceof NamespaceNodeTest;
        }
        if (other instanceof ElementTest targetElem && this instanceof ElementTest srcElem) {
            if (targetElem.schemaTypeName() != null) {
                return false;
            }
            if (targetElem.elementName() == null || "*".equals(targetElem.elementName())) {
                return true;
            }
            return Objects.equals(targetElem.elementName(), srcElem.elementName());
        }
        return false;
    }
}
