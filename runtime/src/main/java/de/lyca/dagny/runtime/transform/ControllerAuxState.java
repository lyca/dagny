// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.FingerprintRemappingTable;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lazily allocated container for rarely used per-transformation state on {@link Controller}.
 * Each sub-structure inside this holder is itself allocated on demand so simple transforms
 * pay zero allocation cost for unused XSLT features.
 */
final class ControllerAuxState {

    AccumulatorStateManager accumulators;
    TransientNodeRegistry transientNodes;
    ResourceConflictTracker resourceConflicts;
    TransformResourceTracker resourceTracker;

    NamePool lastRemapSourcePool;
    NamePool lastRemapTargetPool;
    FingerprintRemappingTable lastRemapTable;
    IdentityHashMap<NamePool, FingerprintRemappingTable> remapTables;

    Map<String, NodeStore> documentCache;
    List<KeyDefinition> currentKeys;
    Set<String> currentlyEvaluatingKeys;
    IdentityHashMap<NodeStore, Map<Object, Object>> keyIndexCache;
    IdentityHashMap<NodeStore, Object> idIndexCache;

    Map<String, FunctionDefinition> activeFunctions;
    Map<Object, Sequence> functionCache;
    Map<String, Sequence> suppliedParameters;
    Map<String, List<String>> collections;
    Map<String, Controller.ResourceMapping> resources;
    Deque<TryScope> tryScopeStack;
    Map<Object, Object> attachments;

    AccumulatorStateManager ensureAccumulators() {
        return accumulators != null ? accumulators : (accumulators = new AccumulatorStateManager());
    }

    TransientNodeRegistry ensureTransientNodes() {
        return transientNodes != null ? transientNodes : (transientNodes = new TransientNodeRegistry());
    }

    ResourceConflictTracker ensureResourceConflicts() {
        return resourceConflicts != null ? resourceConflicts : (resourceConflicts = new ResourceConflictTracker());
    }

    TransformResourceTracker ensureResourceTracker() {
        return resourceTracker != null ? resourceTracker : (resourceTracker = new TransformResourceTracker());
    }

    Map<String, NodeStore> ensureDocumentCache() {
        return documentCache != null ? documentCache : (documentCache = new HashMap<>(4));
    }

    List<KeyDefinition> ensureCurrentKeys() {
        return currentKeys != null ? currentKeys : (currentKeys = new ArrayList<>(4));
    }

    Set<String> ensureCurrentlyEvaluatingKeys() {
        return currentlyEvaluatingKeys != null ? currentlyEvaluatingKeys : (currentlyEvaluatingKeys = new HashSet<>(4));
    }

    IdentityHashMap<NodeStore, Map<Object, Object>> ensureKeyIndexCache() {
        return keyIndexCache != null ? keyIndexCache : (keyIndexCache = new IdentityHashMap<>(4));
    }

    IdentityHashMap<NodeStore, Object> ensureIdIndexCache() {
        return idIndexCache != null ? idIndexCache : (idIndexCache = new IdentityHashMap<>(4));
    }

    Map<String, FunctionDefinition> ensureActiveFunctions() {
        return activeFunctions != null ? activeFunctions : (activeFunctions = new HashMap<>());
    }

    Map<Object, Sequence> ensureFunctionCache() {
        return functionCache != null ? functionCache : (functionCache = new HashMap<>());
    }

    Map<String, Sequence> ensureSuppliedParameters() {
        return suppliedParameters != null ? suppliedParameters : (suppliedParameters = new HashMap<>(4));
    }

    Map<String, List<String>> ensureCollections() {
        return collections != null ? collections : (collections = new HashMap<>(4));
    }

    Map<String, Controller.ResourceMapping> ensureResources() {
        return resources != null ? resources : (resources = new HashMap<>(4));
    }

    Deque<TryScope> ensureTryScopeStack() {
        return tryScopeStack != null ? tryScopeStack : (tryScopeStack = new ArrayDeque<>(4));
    }

    Map<Object, Object> ensureAttachments(Object stylesheetAttachment) {
        if (attachments == null) {
            attachments = new HashMap<>(4);
            if (stylesheetAttachment != null) {
                attachments.put("stylesheet", stylesheetAttachment);
            }
        }
        return attachments;
    }

    int remapFingerprint(NamePool sourcePool, NamePool targetPool, int fp) {
        FingerprintRemappingTable table = this.lastRemapTable;
        if (table == null || this.lastRemapSourcePool != sourcePool || this.lastRemapTargetPool != targetPool) {
            table = (this.remapTables != null && this.lastRemapTargetPool == targetPool) ? this.remapTables.get(sourcePool) : null;
            if (this.lastRemapTargetPool != targetPool && this.remapTables != null) {
                this.remapTables.clear();
            }
            if (table == null) {
                table = new FingerprintRemappingTable(sourcePool, targetPool);
                if (this.remapTables == null) {
                    this.remapTables = new IdentityHashMap<>(4);
                }
                this.remapTables.put(sourcePool, table);
            }
            this.lastRemapSourcePool = sourcePool;
            this.lastRemapTargetPool = targetPool;
            this.lastRemapTable = table;
        }
        return table.remap(fp);
    }

    void registerResource(String uri, Path filePath, String encoding, String mediaType) {
        if (uri != null) {
            ensureResources().put(uri, new Controller.ResourceMapping(filePath, encoding, mediaType));
        }
    }

    void reset() {
        if (accumulators != null) accumulators.reset();
        if (resourceConflicts != null) resourceConflicts.reset();
        if (resourceTracker != null) resourceTracker.closeAll();
        if (currentlyEvaluatingKeys != null) currentlyEvaluatingKeys.clear();
        if (keyIndexCache != null) keyIndexCache.clear();
        if (idIndexCache != null) idIndexCache.clear();
        if (documentCache != null) documentCache.clear();
        if (activeFunctions != null) activeFunctions.clear();
        if (functionCache != null) functionCache.clear();
        if (suppliedParameters != null) suppliedParameters.clear();
        if (tryScopeStack != null) tryScopeStack.clear();
        if (attachments != null) attachments.clear();
        lastRemapSourcePool = null;
        lastRemapTargetPool = null;
        lastRemapTable = null;
        if (remapTables != null) remapTables.clear();
    }
}
