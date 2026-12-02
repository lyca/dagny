// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.streaming;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class StreamingLargeFileMemoryIntegrationTest {

    private static final int ITEM_COUNT = 600_000;

    @Test
    @DisplayName("AP 6.2: Streaming transformation of >100MB XML runs with O(1) heap on -Xmx64m without OutOfMemoryError")
    void testStreamingLargeXmlUnderStrictHeapLimit(@TempDir Path tempDir) throws Exception {
        Path inputXml = tempDir.resolve("large-input.xml");
        Path outputXml = tempDir.resolve("streaming-output.xml");

        // 1. Generate >100MB XML input file
        long startGen = System.currentTimeMillis();
        generateLargeCatalogXml(inputXml, ITEM_COUNT);
        long sizeBytes = Files.size(inputXml);
        double sizeMb = sizeBytes / (1024.0 * 1024.0);
        long genDuration = System.currentTimeMillis() - startGen;
        System.out.printf("Generated %.2f MB XML file (%d items) in %d ms%n", sizeMb, ITEM_COUNT, genDuration);

        assertThat(sizeMb).isGreaterThanOrEqualTo(100.0);

        // 2. Spawn child JVM with -Xmx64m executing streaming transformation
        List<String> jvmArgs = List.of(
                "-Xmx64m",
                "-XX:+ExitOnOutOfMemoryError"
        );
        ProcessResult streamingResult = runChildJvm(jvmArgs, tempDir, inputXml, outputXml, "streaming");

        System.out.println("Streaming process output:\n" + streamingResult.output());
        assertThat(streamingResult.exitCode())
                .as("Streaming transformation must exit with 0 (no OutOfMemoryError)")
                .isEqualTo(0);
        assertThat(streamingResult.output()).contains("STREAMING_SUCCESS");

        // 3. Verify output correctness
        assertThat(outputXml).exists();
        String outputContent = Files.readString(outputXml);
        assertThat(outputContent)
                .contains("<total-items>" + ITEM_COUNT + "</total-items>")
                .contains("index=\"100000\" id=\"i100000\"")
                .contains("index=\"300000\" id=\"i300000\"")
                .contains("index=\"600000\" id=\"i600000\"");

        // 4. Negative control: Full-tree in-memory loading of the same >100MB file must fail under -Xmx64m
        Path dummyOutput = tempDir.resolve("dummy-output.xml");
        ProcessResult fullTreeResult = runChildJvm(jvmArgs, tempDir, inputXml, dummyOutput, "fulltree");
        System.out.println("Full-tree negative control process exit code: " + fullTreeResult.exitCode());
        assertThat(fullTreeResult.exitCode())
                .as("Full-tree loading of >100MB XML must fail with OutOfMemoryError under -Xmx64m")
                .isNotEqualTo(0);
    }

    private static void generateLargeCatalogXml(Path path, int items) throws Exception {
        try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(path.toFile()), 128 * 1024)) {
            bos.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<catalog>\n".getBytes(StandardCharsets.UTF_8));
            byte[] padding = "  <description>Standard descriptive catalog text for payload size testing</description>\n"
                    .getBytes(StandardCharsets.UTF_8);

            for (int i = 1; i <= items; i++) {
                String itemHeader = "  <item id=\"i" + i + "\">\n    <name>Item-" + i + "</name>\n    <sku>SKU-" + i + "</sku>\n";
                bos.write(itemHeader.getBytes(StandardCharsets.UTF_8));
                bos.write(padding);
                String itemFooter = "    <price>19.99</price>\n  </item>\n";
                bos.write(itemFooter.getBytes(StandardCharsets.UTF_8));
            }
            bos.write("</catalog>\n".getBytes(StandardCharsets.UTF_8));
            bos.flush();
        }
    }

    private static ProcessResult runChildJvm(List<String> jvmArgs, Path workingDir, Path inputXml, Path outputXml, String mode) throws Exception {
        String javaHome = System.getProperty("java.home");
        String javaBin = Path.of(javaHome, "bin", "java").toString();
        String classpath = System.getProperty("java.class.path");

        List<String> command = new ArrayList<>();
        command.add(javaBin);
        command.addAll(jvmArgs);
        command.add("-cp");
        command.add(classpath);
        command.add(StreamingLargeFileRunner.class.getName());
        command.add(inputXml.toAbsolutePath().toString());
        command.add(outputXml.toAbsolutePath().toString());
        command.add(mode);

        Process process = new ProcessBuilder(command)
                .directory(workingDir.toFile())
                .redirectErrorStream(true)
                .start();

        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }

        boolean finished = process.waitFor(120, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            throw new IllegalStateException("Child JVM timed out after 120 seconds");
        }

        return new ProcessResult(process.exitValue(), sb.toString());
    }

    private record ProcessResult(int exitCode, String output) {}
}
