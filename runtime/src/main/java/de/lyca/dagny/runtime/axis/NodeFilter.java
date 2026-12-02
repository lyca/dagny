// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.axis;

import de.lyca.dagny.runtime.nodestore.NodeStore;

/**
 * High-performance primitive filter for node testing during axis evaluation.
 */
@FunctionalInterface
public interface NodeFilter {

    boolean test(NodeStore store, int nodeId);

    default NodeFilter and(NodeFilter other) {
        return (store, nodeId) -> this.test(store, nodeId) && other.test(store, nodeId);
    }
}
