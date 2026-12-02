// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Functional interface representing an invocable XPath 3.1 function.
 */
@FunctionalInterface
public interface XPathFunction {

    Sequence call(Sequence[] args);
}
