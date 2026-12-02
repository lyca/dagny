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
}
