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
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Collects per-method JVM line-number mappings to exact {@link SourceLocation} entries
 * (module URI, line, column, including lines &gt; 65535) during stylesheet compilation
 * and emits a compact, lazy {@code public static String[] __locationTable()} accessor
 * only when needed.
 */
final class SourceLocationTableCompiler {

    private static final int MAX_JVM_LINE = 65535;
    private static final int MAX_CHUNK_CHARS = 16_000;
    private static final int INITIAL_CAPACITY = 8;
    private static final int HASH_THRESHOLD = 16;
    private static final int INSERTION_SORT_THRESHOLD = 32;

    private static final class MethodEntry {
        final String methodName;
        // Stride-4 packed entries: [jvmLine, modIdx, realLine, column]
        int[] data = new int[INITIAL_CAPACITY << 2];
        int count;
        boolean sorted = true;
        // Lazily allocated open-addressed primitive hash tables once count > HASH_THRESHOLD:
        // keyTable stores (entryIndex + 1), 0 = empty; lineTable stores jvmLine (>= 1), 0 = empty.
        int[] keyTable;
        int[] lineTable;
        int nextSyntheticLine = MAX_JVM_LINE;
        SourceLocation currentLocation;

        MethodEntry(String methodName) {
            this.methodName = methodName;
        }

        boolean isEmpty() {
            return count == 0;
        }

        int findJvmLine(int modIdx, int realLine, int column) {
            int[] d = this.data;
            int n = this.count;
            if (keyTable == null) {
                for (int i = 0; i < n; i++) {
                    int off = i << 2;
                    if (d[off + 2] == realLine && d[off + 3] == column && d[off + 1] == modIdx) {
                        return d[off];
                    }
                }
                return -1;
            }
            int[] kt = this.keyTable;
            int mask = kt.length - 1;
            int slot = mixKey(modIdx, realLine, column) & mask;
            while (true) {
                int entryPlusOne = kt[slot];
                if (entryPlusOne == 0) {
                    return -1;
                }
                int off = (entryPlusOne - 1) << 2;
                if (d[off + 2] == realLine && d[off + 3] == column && d[off + 1] == modIdx) {
                    return d[off];
                }
                slot = (slot + 1) & mask;
            }
        }

        boolean containsJvmLine(int jvmLine) {
            int n = this.count;
            if (n == 0) {
                return false;
            }
            int[] d = this.data;
            if (sorted && jvmLine > d[(n - 1) << 2]) {
                return false;
            }
            if (lineTable == null) {
                for (int i = 0; i < n; i++) {
                    if (d[i << 2] == jvmLine) {
                        return true;
                    }
                }
                return false;
            }
            int[] lt = this.lineTable;
            int mask = lt.length - 1;
            int slot = mixInt(jvmLine) & mask;
            while (true) {
                int existing = lt[slot];
                if (existing == 0) {
                    return false;
                }
                if (existing == jvmLine) {
                    return true;
                }
                slot = (slot + 1) & mask;
            }
        }

        void add(int jvmLine, int modIdx, int realLine, int column) {
            int idx = this.count;
            int off = idx << 2;
            if (off >= data.length) {
                data = Arrays.copyOf(data, data.length << 1);
            }
            if (idx > 0 && jvmLine <= data[(idx - 1) << 2]) {
                sorted = false;
            }
            data[off] = jvmLine;
            data[off + 1] = modIdx;
            data[off + 2] = realLine;
            data[off + 3] = column;
            this.count = idx + 1;

            if (keyTable != null) {
                if ((this.count << 1) > keyTable.length) {
                    rebuildHashTables(keyTable.length << 1);
                } else {
                    insertIntoKeyTable(keyTable, idx, modIdx, realLine, column);
                    insertIntoLineTable(lineTable, jvmLine);
                }
            } else if (this.count > HASH_THRESHOLD) {
                rebuildHashTables(HASH_THRESHOLD << 2);
            }
        }

        int allocateSyntheticLine() {
            while (nextSyntheticLine >= 1 && containsJvmLine(nextSyntheticLine)) {
                nextSyntheticLine--;
            }
            return nextSyntheticLine >= 1 ? nextSyntheticLine-- : -1;
        }

        void appendSortedEntries(StringBuilder sb) {
            int n = this.count;
            int[] d = this.data;
            if (sorted) {
                for (int i = 0; i < n; i++) {
                    appendEntry(sb, d, i << 2);
                }
                return;
            }
            if (n <= INSERTION_SORT_THRESHOLD) {
                for (int i = 1; i < n; i++) {
                    int off = i << 2;
                    int jl = d[off];
                    int m = d[off + 1];
                    int rl = d[off + 2];
                    int c = d[off + 3];
                    int j = i - 1;
                    while (j >= 0 && d[j << 2] > jl) {
                        int src = j << 2;
                        int dst = (j + 1) << 2;
                        d[dst] = d[src];
                        d[dst + 1] = d[src + 1];
                        d[dst + 2] = d[src + 2];
                        d[dst + 3] = d[src + 3];
                        j--;
                    }
                    int dst = (j + 1) << 2;
                    d[dst] = jl;
                    d[dst + 1] = m;
                    d[dst + 2] = rl;
                    d[dst + 3] = c;
                }
                sorted = true;
                for (int i = 0; i < n; i++) {
                    appendEntry(sb, d, i << 2);
                }
                return;
            }
            long[] order = new long[n];
            for (int i = 0; i < n; i++) {
                order[i] = (((long) d[i << 2]) << 32) | (i & 0xFFFF_FFFFL);
            }
            Arrays.sort(order);
            for (int i = 0; i < n; i++) {
                int idx = (int) order[i];
                appendEntry(sb, d, idx << 2);
            }
        }

        private static void appendEntry(StringBuilder sb, int[] d, int off) {
            sb.append(d[off])
                    .append('\t').append(d[off + 1])
                    .append('\t').append(d[off + 2])
                    .append('\t').append(d[off + 3])
                    .append('\n');
        }

        private void rebuildHashTables(int tableSize) {
            int[] kt = new int[tableSize];
            int[] lt = new int[tableSize];
            int[] d = this.data;
            for (int i = 0; i < count; i++) {
                int off = i << 2;
                insertIntoKeyTable(kt, i, d[off + 1], d[off + 2], d[off + 3]);
                insertIntoLineTable(lt, d[off]);
            }
            this.keyTable = kt;
            this.lineTable = lt;
        }

        private static void insertIntoKeyTable(int[] kt, int entryIndex, int modIdx, int realLine, int column) {
            int mask = kt.length - 1;
            int slot = mixKey(modIdx, realLine, column) & mask;
            while (kt[slot] != 0) {
                slot = (slot + 1) & mask;
            }
            kt[slot] = entryIndex + 1;
        }

        private static void insertIntoLineTable(int[] lt, int jvmLine) {
            int mask = lt.length - 1;
            int slot = mixInt(jvmLine) & mask;
            while (lt[slot] != 0) {
                slot = (slot + 1) & mask;
            }
            lt[slot] = jvmLine;
        }

        private static int mixKey(int modIdx, int realLine, int column) {
            int h = realLine * 31 + column;
            h = h * 31 + modIdx;
            return mixInt(h);
        }

        private static int mixInt(int x) {
            x ^= (x >>> 16);
            x *= 0x7feb352d;
            x ^= (x >>> 15);
            return x;
        }
    }

    private final List<String> modules = new ArrayList<>();
    private final Map<String, Integer> moduleIndices = new HashMap<>();
    private final Map<String, MethodEntry> methods = new LinkedHashMap<>();
    private final Deque<MethodEntry> activeMethods = new ArrayDeque<>();
    private String mainBaseUri;
    private String lastModuleUri;
    private int lastModuleIdx = -1;
    private boolean needsTable;
    private SourceLocation lastLocation;

    void reset(String mainBaseUri) {
        this.modules.clear();
        this.moduleIndices.clear();
        this.methods.clear();
        this.activeMethods.clear();
        this.mainBaseUri = mainBaseUri != null ? mainBaseUri : "";
        this.lastModuleUri = null;
        this.lastModuleIdx = -1;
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
        int existing = method.findJvmLine(modIdx, realLine, col);
        int jvmLine;
        if (existing >= 1) {
            jvmLine = existing;
        } else {
            if (realLine <= MAX_JVM_LINE && !method.containsJvmLine(realLine)) {
                jvmLine = realLine;
            } else {
                jvmLine = method.allocateSyntheticLine();
            }
            if (jvmLine < 1) {
                return;
            }
            method.add(jvmLine, modIdx, realLine, col);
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
            if (!entry.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    void emitLocationTableMethod(ClassBuilder clb) {
        if (!needsTable()) {
            return;
        }
        StringBuilder sb = new StringBuilder(Math.max(256, methods.size() * 64));
        for (String mod : modules) {
            sb.append("M\t").append(sanitize(mod)).append('\n');
        }
        for (MethodEntry entry : methods.values()) {
            if (entry.isEmpty()) {
                continue;
            }
            sb.append("F\t").append(sanitize(entry.methodName)).append('\n');
            entry.appendSortedEntries(sb);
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
        if (modUri.equals(lastModuleUri)) {
            return lastModuleIdx;
        }
        Integer existing = moduleIndices.get(modUri);
        int idx;
        if (existing != null) {
            idx = existing;
        } else {
            idx = modules.size();
            modules.add(modUri);
            moduleIndices.put(modUri, idx);
        }
        lastModuleUri = modUri;
        lastModuleIdx = idx;
        return idx;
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
