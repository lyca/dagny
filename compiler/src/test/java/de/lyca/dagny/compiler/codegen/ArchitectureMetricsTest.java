// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ArchitectureMetricsTest {

    private static Path findProjectRoot() {
        Path current = Path.of("").toAbsolutePath();
        while (current != null) {
            if (Files.exists(current.resolve("settings.gradle.kts"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("Could not find project root containing settings.gradle.kts");
    }

    @Test
    @DisplayName("AP 5.1: No Java source file in the repository exceeds 2,000 LOC")
    void testNoJavaFileExceeds2000Loc() throws IOException {
        Path root = findProjectRoot();
        List<String> violations = new ArrayList<>();

        try (Stream<Path> stream = Files.walk(root)) {
            stream.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> !p.toString().contains("/build/") && !p.toString().contains("/.gradle/"))
                    .forEach(p -> {
                        try {
                            long lines = Files.lines(p).count();
                            if (lines > 2000) {
                                violations.add(root.relativize(p) + " (" + lines + " LOC)");
                            }
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    });
        }

        assertThat(violations)
                .as("All Java source files must be <= 2000 LOC, but found violations")
                .isEmpty();
    }

    @Test
    @DisplayName("AP 5.2: Runtime module has zero dependencies or imports of compiler and ANTLR")
    void testRuntimeHasNoCompilerOrAntlrDependencies() throws IOException {
        Path root = findProjectRoot();
        Path runtimeSourceDir = root.resolve("runtime/src/main/java");
        assertThat(Files.isDirectory(runtimeSourceDir))
                .as("runtime source directory must exist")
                .isTrue();

        List<String> violations = new ArrayList<>();

        try (Stream<Path> stream = Files.walk(runtimeSourceDir)) {
            stream.filter(p -> p.toString().endsWith(".java"))
                    .forEach(p -> {
                        try {
                            List<String> lines = Files.readAllLines(p);
                            for (int i = 0; i < lines.size(); i++) {
                                String line = lines.get(i).trim();
                                if (line.startsWith("import ") || line.startsWith("import static ")) {
                                    if (line.contains("de.lyca.dagny.compiler")) {
                                        violations.add(root.relativize(p) + ":" + (i + 1) + " imports compiler: " + line);
                                    }
                                    if (line.contains("org.antlr")) {
                                        violations.add(root.relativize(p) + ":" + (i + 1) + " imports ANTLR: " + line);
                                    }
                                }
                            }
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    });
        }

        assertThat(violations)
                .as("Runtime module source code must not reference compiler or ANTLR")
                .isEmpty();
    }

    @Test
    @DisplayName("MEDIUM-E3: No production source constructs DynamicError for XPTY/XTTE/XPST/XTSE error codes")
    void testNoDynamicErrorForTypeOrStaticCodes() throws IOException {
        Path root = findProjectRoot();
        Pattern pat = Pattern.compile("new\\s+DynamicError\\s*\\(\\s*\"(XPTY|XTTE|XPST|XTSE)\\d{4}\"");
        List<String> violations = new ArrayList<>();

        for (String sub : List.of("compiler/src/main/java", "runtime/src/main/java")) {
            Path srcDir = root.resolve(sub);
            assertThat(Files.isDirectory(srcDir)).isTrue();
            try (Stream<Path> stream = Files.walk(srcDir)) {
                stream.filter(p -> p.toString().endsWith(".java"))
                        .forEach(p -> {
                            try {
                                String content = Files.readString(p);
                                Matcher m = pat.matcher(content);
                                while (m.find()) {
                                    int line = content.substring(0, m.start()).split("\n", -1).length;
                                    violations.add(root.relativize(p) + ":" + line + " -> " + m.group(0));
                                }
                            } catch (IOException e) {
                                throw new RuntimeException(e);
                            }
                        });
            }
        }

        assertThat(violations)
                .as("XPTY/XTTE codes must throw TypeError and XPST/XTSE codes must throw StaticError")
                .isEmpty();
    }

    @Test
    @DisplayName("MEDIUM-CONC1: Production code must not use synchronized (Virtual Thread pinning guard)")
    void testNoSynchronizedInProductionCode() throws IOException {
        Path root = findProjectRoot();
        Pattern synchronizedPattern = Pattern.compile("\\bsynchronized\\b");
        List<String> violations = new ArrayList<>();

        for (String sub : List.of("compiler/src/main/java", "runtime/src/main/java")) {
            Path srcDir = root.resolve(sub);
            assertThat(Files.isDirectory(srcDir)).isTrue();
            try (Stream<Path> stream = Files.walk(srcDir)) {
                stream.filter(p -> p.toString().endsWith(".java"))
                        .forEach(p -> {
                            try {
                                String stripped = stripCommentsAndStringLiterals(Files.readString(p));
                                Matcher m = synchronizedPattern.matcher(stripped);
                                while (m.find()) {
                                    int line = stripped.substring(0, m.start()).split("\n", -1).length;
                                    violations.add(root.relativize(p) + ":" + line);
                                }
                            } catch (IOException e) {
                                throw new RuntimeException(e);
                            }
                        });
            }
        }

        assertThat(violations)
                .as("Production code must use lock-free snapshots or ReentrantLock instead of synchronized")
                .isEmpty();
    }

    private static String stripCommentsAndStringLiterals(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int len = source.length();
        int i = 0;
        while (i < len) {
            if (source.startsWith("//", i)) {
                i += 2;
                while (i < len && source.charAt(i) != '\n') {
                    i++;
                }
                out.append(' ');
            } else if (source.startsWith("/*", i)) {
                i += 2;
                while (i < len && !source.startsWith("*/", i)) {
                    if (source.charAt(i) == '\n') {
                        out.append('\n');
                    }
                    i++;
                }
                i = Math.min(len, i + 2);
                out.append(' ');
            } else if (source.startsWith("\"\"\"", i)) {
                i += 3;
                while (i < len) {
                    char c = source.charAt(i);
                    if (c == '\\') {
                        if (i + 1 < len && source.charAt(i + 1) == '\n') {
                            out.append('\n');
                        }
                        i = Math.min(len, i + 2);
                    } else if (source.startsWith("\"\"\"", i)) {
                        i += 3;
                        break;
                    } else {
                        if (c == '\n') {
                            out.append('\n');
                        }
                        i++;
                    }
                }
                out.append(' ');
            } else if (source.charAt(i) == '"') {
                i++;
                while (i < len) {
                    char c = source.charAt(i);
                    if (c == '\\') {
                        i = Math.min(len, i + 2);
                    } else if (c == '"') {
                        i++;
                        break;
                    } else if (c == '\n') {
                        out.append('\n');
                        i++;
                        break;
                    } else {
                        i++;
                    }
                }
                out.append(' ');
            } else if (source.charAt(i) == '\'') {
                i++;
                while (i < len) {
                    char c = source.charAt(i);
                    if (c == '\\') {
                        i = Math.min(len, i + 2);
                    } else if (c == '\'') {
                        i++;
                        break;
                    } else if (c == '\n') {
                        out.append('\n');
                        i++;
                        break;
                    } else {
                        i++;
                    }
                }
                out.append(' ');
            } else {
                out.append(source.charAt(i));
                i++;
            }
        }
        return out.toString();
    }
}
