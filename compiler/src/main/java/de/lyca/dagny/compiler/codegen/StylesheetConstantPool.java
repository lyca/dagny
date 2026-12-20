// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.InlineFunctionExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.transform.CompiledBodyIndexTable;
import de.lyca.dagny.runtime.transform.TransformFunctionHelper;

import java.lang.classfile.CodeBuilder;
import java.lang.constant.ClassDesc;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Constant pool managing pre-bound ASTs, patterns, types, and direct compiled function targets
 * for stylesheet bytecode generation.
 */
public final class StylesheetConstantPool {

    record CompiledFunctionTarget(ClassDesc ownerClass, String methodName, int index, boolean isAbstract) {}

    @FunctionalInterface
    interface XPathChunkEmitter {
        void emit(CodeBuilder cob, int controllerSlot, int storeSlot, int contextNodeSlot);
    }

    record XPathChunkMethod(String name, XPathChunkEmitter emitter, SourceLocation triggerLocation) {}

    private final List<Object> constants = new ArrayList<>();
    private final Map<Object, Integer> indexMap = new HashMap<>();
    private final Map<String, CompiledFunctionTarget> compiledFunctions = new HashMap<>();
    private final Set<String> ambiguousFunctionKeys = new HashSet<>();
    private Map<String, String> stylesheetNamespaces = Map.of();
    private IdentityHashMap<SortInstruction, Integer> sortBodyIndices;
    private AuxExprPatternBytecodeCompiler.AuxCollection auxExprPatterns;
    private CompiledBodyIndexTable unifiedIndexTable;
    private ClassDesc inlineOwnerClass;
    private NamePool namePool;
    private final SourceLocationTableCompiler locationTable = new SourceLocationTableCompiler();
    private CodegenPoolCache poolCache;
    private final IdentityHashMap<InlineFunctionExpr, Integer> inlineFunctionIndexMap = new IdentityHashMap<>(4);
    private final List<InlineFunctionExpr> inlineFunctions = new ArrayList<>();
    private final List<SourceLocation> inlineFunctionLocations = new ArrayList<>();
    private final List<XPathChunkMethod> xpathChunks = new ArrayList<>();

    public void setNamePool(NamePool namePool) {
        this.namePool = namePool;
    }

    public NamePool namePool() {
        return namePool;
    }

    SourceLocationTableCompiler locationTable() {
        return locationTable;
    }

    void setPoolCache(CodegenPoolCache poolCache) {
        this.poolCache = poolCache;
    }

    CodegenPoolCache poolCache() {
        return poolCache;
    }

    public int resolveFingerprint(String uri, String localName) {
        if (namePool == null || localName == null) {
            return -1;
        }
        String effUri = uri != null ? uri : "";
        return namePool.isFrozen()
                ? namePool.findFingerprint(effUri, localName)
                : namePool.getFingerprint(effUri, localName);
    }

    public void setSortBodyIndices(IdentityHashMap<SortInstruction, Integer> indices) {
        this.sortBodyIndices = indices;
    }

    public int sortBodyIndex(SortInstruction sort) {
        return sort != null && sortBodyIndices != null ? sortBodyIndices.getOrDefault(sort, -1) : -1;
    }

    void setAuxExprPatterns(AuxExprPatternBytecodeCompiler.AuxCollection auxExprPatterns) {
        this.auxExprPatterns = auxExprPatterns;
    }

    void setUnifiedIndexTable(CompiledBodyIndexTable unifiedIndexTable) {
        this.unifiedIndexTable = unifiedIndexTable;
    }

    int compiledBodyIndex(Object key) {
        return unifiedIndexTable != null && key != null ? unifiedIndexTable.indexOf(key) : -1;
    }

    int compiledXPathIndex(Object key, int slot) {
        return auxExprPatterns != null ? auxExprPatterns.xpathIndex(key, slot) : -1;
    }

    int compiledPatternIndex(Object key, int slot) {
        return auxExprPatterns != null ? auxExprPatterns.patternIndex(key, slot) : -1;
    }

    Map<String, String> stylesheetNamespaces() {
        return stylesheetNamespaces;
    }

    void enableInlineFunctions(ClassDesc ownerClass) {
        this.inlineOwnerClass = ownerClass;
        this.inlineFunctionIndexMap.clear();
        this.inlineFunctions.clear();
        this.inlineFunctionLocations.clear();
        this.xpathChunks.clear();
    }

    boolean hasInlineFunctionSupport() {
        return inlineOwnerClass != null;
    }

    boolean hasXPathOutliningSupport() {
        return inlineOwnerClass != null;
    }

    ClassDesc ownerClass() {
        return inlineOwnerClass;
    }

    String registerXPathChunk(XPathChunkEmitter emitter) {
        Objects.requireNonNull(emitter, "XPathChunkEmitter cannot be null");
        if (inlineOwnerClass == null) {
            throw new IllegalStateException("XPath chunk outlining is not enabled");
        }
        String name = "xpathChunk_" + xpathChunks.size();
        xpathChunks.add(new XPathChunkMethod(name, emitter, locationTable.currentLocation()));
        return name;
    }

    int xpathChunkCount() {
        return xpathChunks.size();
    }

    XPathChunkMethod xpathChunkAt(int index) {
        return xpathChunks.get(index);
    }

    int registerInlineFunction(InlineFunctionExpr expr) {
        Objects.requireNonNull(expr, "InlineFunctionExpr cannot be null");
        if (inlineOwnerClass == null) {
            throw new IllegalStateException("Inline function compilation is not enabled");
        }
        Integer existing = inlineFunctionIndexMap.get(expr);
        if (existing != null) {
            return existing;
        }
        int index = inlineFunctions.size();
        inlineFunctions.add(expr);
        inlineFunctionLocations.add(locationTable.currentLocation());
        inlineFunctionIndexMap.put(expr, index);
        return index;
    }

    int inlineFunctionCount() {
        return inlineFunctions.size();
    }

    InlineFunctionExpr inlineFunctionAt(int index) {
        return inlineFunctions.get(index);
    }

    SourceLocation inlineFunctionLocationAt(int index) {
        return index >= 0 && index < inlineFunctionLocations.size() ? inlineFunctionLocations.get(index) : null;
    }

    public void enableCompiledFunctions(ClassDesc ownerClass, List<FunctionDefinition> functions, Map<String, String> namespaces) {
        compiledFunctions.clear();
        ambiguousFunctionKeys.clear();
        this.stylesheetNamespaces = namespaces != null ? namespaces : Map.of();
        if (ownerClass == null || functions == null || functions.isEmpty()) {
            return;
        }
        for (int i = 0; i < functions.size(); i++) {
            FunctionDefinition fn = functions.get(i);
            String uri = fn.namespaceUri() != null ? fn.namespaceUri() : "";
            String local = TransformFunctionHelper.extractLocal(fn.name());
            String key = "Q{" + uri + "}" + local + "#" + fn.arity();
            if (compiledFunctions.containsKey(key)) {
                ambiguousFunctionKeys.add(key);
            } else {
                compiledFunctions.put(key, new CompiledFunctionTarget(
                        ownerClass, "function_" + i, i, "abstract".equals(fn.visibility())));
            }
        }
        for (String ambKey : ambiguousFunctionKeys) {
            compiledFunctions.remove(ambKey);
        }
    }

    CompiledFunctionTarget resolveCompiledFunction(FunctionCallExpr fn) {
        if (fn == null || compiledFunctions.isEmpty()) {
            return null;
        }
        String uri = fn.namespaceUri();
        if (uri == null || uri.isEmpty()) {
            String prefix = fn.prefix();
            if (prefix == null || prefix.isEmpty()) {
                return null;
            }
            if (fn.inScopeNamespaces() != null) {
                uri = fn.inScopeNamespaces().get(prefix);
            }
            if (uri == null || uri.isEmpty()) {
                uri = stylesheetNamespaces.get(prefix);
            }
        }
        if (uri == null || uri.isEmpty()) {
            return null;
        }
        int arity = fn.arguments() != null ? fn.arguments().size() : 0;
        return compiledFunctions.get("Q{" + uri + "}" + fn.localName() + "#" + arity);
    }

    public int registerXPath(XPathNode ast) {
        return register(ast);
    }

    public int registerPattern(XPathNode pattern) {
        return register(pattern);
    }

    public int registerAvt(AttributeValueTemplate avt) {
        return register(avt);
    }

    public int registerObject(Object obj) {
        return register(obj);
    }

    public int register(Object constant) {
        Objects.requireNonNull(constant, "Constant cannot be null");
        return indexMap.computeIfAbsent(constant, k -> {
            int index = constants.size();
            constants.add(k);
            return index;
        });
    }

    public List<Object> build() {
        return Collections.unmodifiableList(new ArrayList<>(constants));
    }

    public List<Object> getConstants() {
        return build();
    }

    public int size() {
        return constants.size();
    }

    public boolean isEmpty() {
        return constants.isEmpty();
    }
}
