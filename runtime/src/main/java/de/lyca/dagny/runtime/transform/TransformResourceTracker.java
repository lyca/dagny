// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.AbstractVariableSequence;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.ErrorSequence;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Tracks {@link AutoCloseable} resources (such as off-heap {@code MemorySegmentNodeStore} instances)
 * created during a single transformation and closes unretained ones deterministically when the
 * transformation finishes or resets.
 */
public final class TransformResourceTracker {

    private final List<AutoCloseable> resources = new ArrayList<>();

    public void track(Object resource) {
        if (!(resource instanceof AutoCloseable closeable)) {
            return;
        }
        for (int i = 0; i < resources.size(); i++) {
            if (resources.get(i) == closeable) {
                return;
            }
        }
        resources.add(closeable);
    }

    public boolean hasTrackedResources() {
        return !resources.isEmpty();
    }

    public void closeUnretained(Set<NodeStore> retained) {
        if (resources.isEmpty()) {
            return;
        }
        for (int i = resources.size() - 1; i >= 0; i--) {
            AutoCloseable res = resources.get(i);
            if (res instanceof NodeStore ns && retained != null && retained.contains(ns)) {
                continue;
            }
            try {
                res.close();
            } catch (Exception ignored) {
            }
        }
        resources.clear();
    }

    public void closeAll() {
        closeUnretained(Set.of());
    }

    public static Set<NodeStore> collectNodeStores(Sequence... sequences) {
        Set<NodeStore> stores = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        if (sequences != null) {
            for (Sequence seq : sequences) {
                collectFromSequence(seq, stores, visited);
            }
        }
        return stores;
    }

    public static void collectFromSequence(Sequence seq, Set<NodeStore> out, Set<Object> visited) {
        if (seq == null || out == null || visited == null
                || seq instanceof ErrorSequence || seq instanceof AbstractVariableSequence || seq.isEmpty()) {
            return;
        }
        if (seq instanceof NodeItem ni) {
            if (ni.nodeStore() != null) {
                out.add(ni.nodeStore());
            }
            return;
        }
        if (seq instanceof NodeSequence ns) {
            if (ns.nodeStore() != null) {
                out.add(ns.nodeStore());
            }
            return;
        }
        if (!visited.add(seq)) {
            return;
        }
        if (seq instanceof ArrayItem arr) {
            int len = arr.arrayLength();
            for (int i = 1; i <= len; i++) {
                collectFromSequence(arr.get(i), out, visited);
            }
            return;
        }
        if (seq instanceof MapItem map) {
            for (Sequence val : map.asMap().values()) {
                collectFromSequence(val, out, visited);
            }
            return;
        }
        if (seq instanceof FunctionItem fn) {
            fn.collectRetainedNodeStores(out, visited);
            return;
        }
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof NodeItem ni) {
                if (ni.nodeStore() != null) {
                    out.add(ni.nodeStore());
                }
            } else if (item instanceof ArrayItem || item instanceof MapItem || item instanceof FunctionItem) {
                collectFromSequence(item, out, visited);
            }
        }
    }
}
