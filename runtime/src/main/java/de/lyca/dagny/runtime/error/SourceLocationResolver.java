// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.error;

import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;

import java.lang.StackWalker.StackFrame;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Resolves stylesheet {@link SourceLocation} on error paths via {@link StackWalker}
 * from JVM {@code LineNumberTable}, {@code SourceFile} attributes, and lazy per-class
 * {@code __locationTable()} metadata on compiled {@code GeneratedStylesheet_*} frames.
 */
public final class SourceLocationResolver {
    private static final String GENERATED_STYLESHEET_PREFIX = "de.lyca.dagny.runtime.transform.GeneratedStylesheet_";
    private static final StackWalker STACK_WALKER = StackWalker.getInstance(Set.of(
            StackWalker.Option.RETAIN_CLASS_REFERENCE,
            StackWalker.Option.SHOW_HIDDEN_FRAMES
    ));
    private static final ClassValue<ModuleLocationTable> LOCATION_TABLES = new ClassValue<>() {
        @Override
        protected ModuleLocationTable computeValue(Class<?> type) {
            return loadLocationTable(type);
        }
    };

    private SourceLocationResolver() {}

    public static SourceLocation resolveIfUnknown(SourceLocation explicit) {
        if (explicit != null && explicit.line() > 0) {
            return explicit;
        }
        SourceLocation fromStack = resolveFromStack();
        if (explicit != null && explicit.isKnown()) {
            if (fromStack.line() > 0) {
                String mod = (explicit.moduleUri() != null && !explicit.moduleUri().isEmpty())
                        ? explicit.moduleUri()
                        : fromStack.moduleUri();
                int col = explicit.column() >= 0 ? explicit.column() : fromStack.column();
                return SourceLocation.of(mod, fromStack.line(), col);
            }
            return explicit;
        }
        return fromStack;
    }

    public static SourceLocation resolveFromStack() {
        return STACK_WALKER.walk(stream -> {
            SourceLocation fallback = null;
            var it = stream.iterator();
            while (it.hasNext()) {
                StackFrame frame = it.next();
                if (isGeneratedStylesheetFrame(frame)) {
                    int line = frame.getLineNumber();
                    if (line > 0) {
                        SourceLocation mapped = resolveFromClass(frame.getDeclaringClass(), frame.getMethodName(), line);
                        if (mapped != null && mapped.isKnown()) {
                            String mod = (mapped.moduleUri() != null && !mapped.moduleUri().isEmpty())
                                    ? mapped.moduleUri()
                                    : resolveModuleUri(frame.getFileName());
                            return SourceLocation.of(mod, mapped.line(), mapped.column());
                        }
                        String mod = resolveModuleUri(frame.getFileName());
                        return SourceLocation.of(mod, line, -1);
                    }
                    String mod = resolveModuleUri(frame.getFileName());
                    if (fallback == null && mod != null && !mod.isEmpty()) {
                        fallback = SourceLocation.of(mod, -1, -1);
                    }
                }
            }
            return fallback != null ? fallback : SourceLocation.UNKNOWN;
        });
    }

    public static SourceLocation resolveFromClass(Class<?> declaringClass, String methodName, int jvmLine) {
        if (declaringClass == null || methodName == null || jvmLine <= 0) {
            return null;
        }
        return LOCATION_TABLES.get(declaringClass).lookup(methodName, jvmLine);
    }

    public static boolean isGeneratedStylesheetClassName(String className) {
        return className != null && className.startsWith(GENERATED_STYLESHEET_PREFIX);
    }

    private static boolean isGeneratedStylesheetFrame(StackFrame frame) {
        String className = frame.getClassName();
        if (isGeneratedStylesheetClassName(className)) {
            return true;
        }
        Class<?> declaring = frame.getDeclaringClass();
        return declaring != CompiledStylesheet.class && CompiledStylesheet.class.isAssignableFrom(declaring);
    }

    public static String resolveModuleUri(String frameFileName) {
        Controller ctrl = Controller.current();
        String baseUri = (ctrl != null && ctrl.activeCompiledStylesheet() != null)
                ? ctrl.activeCompiledStylesheet().baseUri()
                : null;
        if (frameFileName == null || frameFileName.isEmpty()) {
            return (baseUri != null && !baseUri.isEmpty()) ? baseUri : null;
        }
        if (baseUri != null && !baseUri.isEmpty()
                && (baseUri.equals(frameFileName) || baseUri.endsWith("/" + frameFileName) || baseUri.endsWith("\\" + frameFileName))) {
            return baseUri;
        }
        return frameFileName;
    }

    private static ModuleLocationTable loadLocationTable(Class<?> type) {
        if (!isGeneratedStylesheetClassName(type.getName()) && !CompiledStylesheet.class.isAssignableFrom(type)) {
            return ModuleLocationTable.EMPTY;
        }
        try {
            Method m = type.getDeclaredMethod("__locationTable");
            Object res = m.invoke(null);
            if (res instanceof String[] chunks && chunks.length > 0) {
                return ModuleLocationTable.parse(chunks);
            }
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            // No __locationTable on this class; single-module line-number fallback applies.
        }
        return ModuleLocationTable.EMPTY;
    }

    private record MethodLocations(int[] jvmLines, String[] modules, int[] realLines, int[] columns) {
        SourceLocation lookup(int jvmLine) {
            int idx = Arrays.binarySearch(jvmLines, jvmLine);
            if (idx < 0) {
                return null;
            }
            String mod = modules[idx];
            return SourceLocation.of(mod != null && !mod.isEmpty() ? mod : null, realLines[idx], columns[idx]);
        }
    }

    private static final class ModuleLocationTable {
        static final ModuleLocationTable EMPTY = new ModuleLocationTable(Map.of());
        private final Map<String, MethodLocations> methods;

        private ModuleLocationTable(Map<String, MethodLocations> methods) {
            this.methods = methods;
        }

        SourceLocation lookup(String methodName, int jvmLine) {
            MethodLocations ml = methods.get(methodName);
            return ml != null ? ml.lookup(jvmLine) : null;
        }

        static ModuleLocationTable parse(String[] chunks) {
            String data = chunks.length == 1 ? chunks[0] : String.join("", chunks);
            if (data.isEmpty()) {
                return EMPTY;
            }
            List<String> modules = new ArrayList<>();
            Map<String, MethodLocations> methods = new HashMap<>();
            String currentMethod = null;
            List<Integer> jvmLines = new ArrayList<>();
            List<String> entryMods = new ArrayList<>();
            List<Integer> realLines = new ArrayList<>();
            List<Integer> cols = new ArrayList<>();

            int start = 0;
            int len = data.length();
            while (start < len) {
                int nl = data.indexOf('\n', start);
                int end = nl >= 0 ? nl : len;
                if (end > start) {
                    if (data.startsWith("M\t", start)) {
                        modules.add(unsanitize(data.substring(start + 2, end)));
                    } else if (data.startsWith("F\t", start)) {
                        flushMethod(methods, currentMethod, jvmLines, entryMods, realLines, cols);
                        currentMethod = unsanitize(data.substring(start + 2, end));
                    } else if (currentMethod != null) {
                        parseEntry(data, start, end, modules, jvmLines, entryMods, realLines, cols);
                    }
                }
                start = end + 1;
            }
            flushMethod(methods, currentMethod, jvmLines, entryMods, realLines, cols);
            return methods.isEmpty() ? EMPTY : new ModuleLocationTable(methods);
        }

        private static void parseEntry(
                String data, int start, int end, List<String> modules,
                List<Integer> jvmLines, List<String> entryMods, List<Integer> realLines, List<Integer> cols) {
            int t1 = data.indexOf('\t', start);
            int t2 = t1 >= 0 ? data.indexOf('\t', t1 + 1) : -1;
            int t3 = t2 >= 0 ? data.indexOf('\t', t2 + 1) : -1;
            if (t1 < 0 || t2 < 0 || t3 < 0 || t3 >= end) {
                return;
            }
            int jvmLine = Integer.parseInt(data, start, t1, 10);
            int modIdx = Integer.parseInt(data, t1 + 1, t2, 10);
            int realLine = Integer.parseInt(data, t2 + 1, t3, 10);
            int col = Integer.parseInt(data, t3 + 1, end, 10);
            jvmLines.add(jvmLine);
            entryMods.add(modIdx >= 0 && modIdx < modules.size() ? modules.get(modIdx) : "");
            realLines.add(realLine);
            cols.add(col);
        }

        private static void flushMethod(
                Map<String, MethodLocations> methods, String methodName,
                List<Integer> jvmLines, List<String> entryMods, List<Integer> realLines, List<Integer> cols) {
            if (methodName == null || jvmLines.isEmpty()) {
                jvmLines.clear();
                entryMods.clear();
                realLines.clear();
                cols.clear();
                return;
            }
            int n = jvmLines.size();
            int[] jArr = new int[n];
            int[] rArr = new int[n];
            int[] cArr = new int[n];
            String[] mArr = entryMods.toArray(new String[0]);
            for (int i = 0; i < n; i++) {
                jArr[i] = jvmLines.get(i);
                rArr[i] = realLines.get(i);
                cArr[i] = cols.get(i);
            }
            methods.put(methodName, new MethodLocations(jArr, mArr, rArr, cArr));
            jvmLines.clear();
            entryMods.clear();
            realLines.clear();
            cols.clear();
        }

        private static String unsanitize(String s) {
            if (s.indexOf('%') < 0) {
                return s;
            }
            return s.replace("%09", "\t").replace("%0A", "\n").replace("%0D", "\r");
        }
    }
}
