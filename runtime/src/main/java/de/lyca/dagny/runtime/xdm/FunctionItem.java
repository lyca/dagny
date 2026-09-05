package de.lyca.dagny.runtime.xdm;

import java.util.List;

/**
 * Represents a Function Item in XPath 3.0/3.1 XDM.
 * A function item is an Item that can be invoked dynamically with a sequence of argument values.
 */
@FunctionalInterface
public interface FunctionItem extends Item {

    /**
     * Invokes this function item with the supplied argument sequences.
     *
     * @param args the argument sequences
     * @return the result sequence
     */
    Sequence invoke(List<Sequence> args);

    @Override
    default String stringValue() {
        throw new UnsupportedOperationException("FOTY0014: Function item does not have a string value");
    }

    /**
     * Returns the arity of this function item (-1 if variadic/unknown).
     */
    default int arity() {
        return -1;
    }
}
