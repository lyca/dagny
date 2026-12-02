// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Manages per-document accumulator caches, applicability sets, active accumulator definitions,
 * and cycle-detection state for a single {@link Controller}.
 */
public final class AccumulatorStateManager {

    private final IdentityHashMap<NodeStore, Map<String, AccumulatorValues>> accumulatorCache = new IdentityHashMap<>();
    private final IdentityHashMap<NodeStore, Set<String>> applicableAccumulators = new IdentityHashMap<>();
    private final List<AccumulatorDefinition> currentAccumulators = new ArrayList<>();
    private final Set<String> currentlyEvaluatingAccumulators = new HashSet<>();
    private String currentlyEvaluatingPostDescentAccumulator;

    public IdentityHashMap<NodeStore, Map<String, AccumulatorValues>> accumulatorCache() {
        return accumulatorCache;
    }

    public void setApplicableAccumulators(NodeStore store, Set<String> accNames) {
        if (store != null) {
            applicableAccumulators.put(store, accNames != null ? new HashSet<>(accNames) : Set.of());
        }
    }

    public Set<String> getApplicableAccumulators(NodeStore store) {
        return applicableAccumulators.get(store);
    }

    public boolean hasApplicableAccumulators(NodeStore store) {
        return applicableAccumulators.containsKey(store);
    }

    public AccumulatorValues getAccumulatorValues(NodeStore store, String qname) {
        Map<String, AccumulatorValues> storeMap = accumulatorCache.get(store);
        return storeMap != null ? storeMap.get(qname) : null;
    }

    public Map<String, AccumulatorValues> getAllAccumulatorValues(NodeStore store) {
        return accumulatorCache.get(store);
    }

    public void putAccumulatorValues(NodeStore store, String qname, AccumulatorValues values) {
        accumulatorCache.computeIfAbsent(store, k -> new HashMap<>()).put(qname, values);
    }

    public List<AccumulatorDefinition> currentAccumulators(Executable exec) {
        if (currentAccumulators.isEmpty() && exec != null && !exec.accumulators().isEmpty()) {
            currentAccumulators.addAll(exec.accumulators().values());
        }
        return currentAccumulators;
    }

    public void setCurrentAccumulators(List<? extends AccumulatorDefinition> accs) {
        this.currentAccumulators.clear();
        if (accs != null) {
            this.currentAccumulators.addAll(accs);
        }
    }

    public Set<String> currentlyEvaluatingAccumulators() {
        return currentlyEvaluatingAccumulators;
    }

    public String currentlyEvaluatingPostDescentAccumulator() {
        return currentlyEvaluatingPostDescentAccumulator;
    }

    public void setCurrentlyEvaluatingPostDescentAccumulator(String acc) {
        this.currentlyEvaluatingPostDescentAccumulator = acc;
    }

    public void reset() {
        currentAccumulators.clear();
        applicableAccumulators.clear();
        accumulatorCache.clear();
        currentlyEvaluatingAccumulators.clear();
        currentlyEvaluatingPostDescentAccumulator = null;
    }
}
