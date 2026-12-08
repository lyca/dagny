// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.SourceLocation;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Collects per-method JVM line-number mappings to exact {@link SourceLocation} entries
 * (module URI, line, column, including lines &gt; 65535) during stylesheet compilation
 * and emits a compact, lazy {@code public static String[] __locationTable()} accessor
 * only when needed.
 */
final class SourceLocationTableCompiler {

    private static final int MAX_JVM_LINE = 65535;
    private static final int MAX_CHUNK_CHARS = 16_000;

    private record LocationKey(int modIdx, int realLine, int column) {}

    private static final class MethodEntry {
        final String methodName;
        final Map<LocationKey, Integer> entryToJvmLine = new HashMap<>();
        final TreeMap<Integer, LocationKey> jvmLineToEntry = new TreeMap<>();
        int nextSyntheticLine = MAX_JVM_LINE;
        SourceLocation currentLocation;

        MethodEntry(String methodName) {
            this.methodName = methodName;
        }

        int allocateSyntheticLine() {
            while (nextSyntheticLine >= 1 && jvmLineToEntry.containsKey(nextSyntheticLine)) {
                nextSyntheticLine--;
            }
            return nextSyntheticLine >= 1 ? nextSyntheticLine-- : -1;
        }
    }

    private final List<String> modules = new ArrayList<>();
    private final Map<String, Integer> moduleIndices = new HashMap<>();
    private final Map<String, MethodEntry> methods = new LinkedHashMap<>();
    private final Deque<MethodEntry> activeMethods = new ArrayDeque<>();
    private String mainBaseUri;
    private boolean needsTable;
    private SourceLocation lastLocation;

    void reset(String mainBaseUri) {
        this.modules.clear();
        this.moduleIndices.clear();
        this.methods.clear();
        this.activeMethods.clear();
        this.mainBaseUri = mainBaseUri != null ? mainBaseUri : "";
        this.needsTable = false;
        this.lastLocation = null;
    }

    void enterMethod(String methodName) {
        if (methodName == null || methodName.isEmpty()) {
            return;
        }
        MethodEntry entry = methods.computeIfAbsent(methodName, MethodEntry::new);
        activeMethods.push(entry);
    }

    void exitMethod() {
        if (!activeMethods.isEmpty()) {
            activeMethods.pop();
        }
    }

    SourceLocation currentLocation() {
        MethodEntry current = activeMethods.peek();
        if (current != null && current.currentLocation != null) {
            return current.currentLocation;
        }
        return lastLocation;
    }

    void emit(CodeBuilder cob, Object node, Stylesheet stylesheet) {
        if (cob == null || node == null) {
            return;
        }
        SourceLocation loc = stylesheet != null ? stylesheet.sourceLocationOf(node) : null;
        if ((loc == null || !loc.isKnown()) && node instanceof XsltInstruction xi) {
            loc = xi.location();
        }
        emitLocation(cob, loc);
    }

    void emitLocation(CodeBuilder cob, SourceLocation loc) {
        if (cob == null || loc == null || loc.line() <= 0) {
            return;
        }
        lastLocation = loc;
        String modUri = loc.moduleUri() != null ? loc.moduleUri() : "";
        int realLine = loc.line();
        int col = loc.column();

        MethodEntry method = activeMethods.peek();
        if (method == null) {
            if (realLine <= MAX_JVM_LINE) {
                cob.lineNumber(realLine);
            }
            return;
        }

        method.currentLocation = loc;
        int modIdx = registerModule(modUri);
        LocationKey key = new LocationKey(modIdx, realLine, col);
        Integer existing = method.entryToJvmLine.get(key);
        int jvmLine;
        if (existing != null) {
            jvmLine = existing;
        } else {
            if (realLine <= MAX_JVM_LINE && !method.jvmLineToEntry.containsKey(realLine)) {
                jvmLine = realLine;
            } else {
                jvmLine = method.allocateSyntheticLine();
            }
            if (jvmLine < 1) {
                return;
            }
            method.entryToJvmLine.put(key, jvmLine);
            method.jvmLineToEntry.put(jvmLine, key);
        }
        cob.lineNumber(jvmLine);

        if (col >= 0 || realLine > MAX_JVM_LINE || jvmLine != realLine || isNonMainModule(modUri)) {
            needsTable = true;
        }
    }

    boolean needsTable() {
        if (!needsTable) {
            return false;
        }
        for (MethodEntry entry : methods.values()) {
            if (!entry.jvmLineToEntry.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    void emitLocationTableMethod(ClassBuilder clb) {
        if (!needsTable()) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (String mod : modules) {
            sb.append("M\t").append(sanitize(mod)).append('\n');
        }
        for (MethodEntry entry : methods.values()) {
            if (entry.jvmLineToEntry.isEmpty()) {
                continue;
            }
            sb.append("F\t").append(sanitize(entry.methodName)).append('\n');
            for (var e : entry.jvmLineToEntry.entrySet()) {
                LocationKey k = e.getValue();
                sb.append(e.getKey())
                        .append('\t').append(k.modIdx())
                        .append('\t').append(k.realLine())
                        .append('\t').append(k.column())
                        .append('\n');
            }
        }
        List<String> chunks = chunkString(sb.toString());
        clb.withMethodBody(
                "__locationTable",
                MethodTypeDesc.of(ConstantDescs.CD_String.arrayType()),
                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                cob -> {
                    cob.loadConstant(chunks.size());
                    cob.anewarray(ConstantDescs.CD_String);
                    for (int i = 0; i < chunks.size(); i++) {
                        cob.dup();
                        cob.loadConstant(i);
                        cob.loadConstant(chunks.get(i));
                        cob.aastore();
                    }
                    cob.areturn();
                }
        );
    }

    private int registerModule(String modUri) {
        return moduleIndices.computeIfAbsent(modUri, uri -> {
            int idx = modules.size();
            modules.add(uri);
            return idx;
        });
    }

    private boolean isNonMainModule(String modUri) {
        if (modUri == null || modUri.isEmpty()) {
            return false;
        }
        return mainBaseUri == null || mainBaseUri.isEmpty() || !mainBaseUri.equals(modUri);
    }

    private static String sanitize(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        if (s.indexOf('\t') < 0 && s.indexOf('\n') < 0 && s.indexOf('\r') < 0) {
            return s;
        }
        return s.replace("\t", "%09").replace("\n", "%0A").replace("\r", "%0D");
    }

    private static List<String> chunkString(String s) {
        int len = s.length();
        if (len <= MAX_CHUNK_CHARS) {
            return List.of(s);
        }
        List<String> chunks = new ArrayList<>((len + MAX_CHUNK_CHARS - 1) / MAX_CHUNK_CHARS);
        for (int start = 0; start < len; start += MAX_CHUNK_CHARS) {
            chunks.add(s.substring(start, Math.min(len, start + MAX_CHUNK_CHARS)));
        }
        return chunks;
    }
}
