package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Functional interface representing an invocable XPath 3.1 function.
 */
@FunctionalInterface
public interface XPathFunction {

    Sequence call(Sequence[] args);
}
