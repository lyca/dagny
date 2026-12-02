// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.xdm.Sequence;
import java.util.HashMap;
import java.util.Map;

/**
 * Cached accumulator pre-descent ('before') and post-descent ('after') values
 * indexed by node ID for a given NodeStore.
 *
 * @param before values computed before traversing children of node
 * @param after  values computed after traversing children of node
 */
public record AccumulatorValues(Map<Integer, Sequence> before, Map<Integer, Sequence> after) {
    public AccumulatorValues() {
        this(new HashMap<>(), new HashMap<>());
    }
}
