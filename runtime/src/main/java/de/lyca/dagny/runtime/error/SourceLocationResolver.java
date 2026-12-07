// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.error;

import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;

import java.lang.StackWalker.StackFrame;
import java.util.Set;

/**
 * Resolves stylesheet {@link SourceLocation} on error paths via {@link StackWalker}
 * from JVM {@code LineNumberTable} and {@code SourceFile} attributes on compiled
 * {@code GeneratedStylesheet_*} hidden class frames.
 */
public final class SourceLocationResolver {
    private static final String GENERATED_STYLESHEET_PREFIX = "de.lyca.dagny.runtime.transform.GeneratedStylesheet_";
    private static final StackWalker STACK_WALKER = StackWalker.getInstance(Set.of(
            StackWalker.Option.RETAIN_CLASS_REFERENCE,
            StackWalker.Option.SHOW_HIDDEN_FRAMES
    ));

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
                return SourceLocation.of(mod, fromStack.line(), explicit.column());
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
                    String mod = resolveModuleUri(frame.getFileName());
                    if (line > 0) {
                        return SourceLocation.of(mod, line, -1);
                    }
                    if (fallback == null && mod != null && !mod.isEmpty()) {
                        fallback = SourceLocation.of(mod, -1, -1);
                    }
                }
            }
            return fallback != null ? fallback : SourceLocation.UNKNOWN;
        });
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
}
