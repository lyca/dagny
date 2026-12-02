// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages the expected pass baseline and regression gating for W3C / QT3 test suites.
 */
public final class ExpectedPassManager {

    private final String suiteName;
    private final String fileName;
    private final boolean updateMode;
    private final boolean strictMode;

    private final Set<String> expectedPasses = ConcurrentHashMap.newKeySet();
    private final Set<String> actualPasses = ConcurrentHashMap.newKeySet();
    private final List<String> regressions = Collections.synchronizedList(new ArrayList<>());
    private final List<String> progressions = Collections.synchronizedList(new ArrayList<>());

    private File targetFileOnDisk;
    private boolean baselineLoaded = false;

    public ExpectedPassManager(String suiteName, String fileName, boolean updateMode, boolean strictMode) {
        this.suiteName = suiteName != null && !suiteName.isBlank() ? suiteName : "W3C";
        this.fileName = fileName != null && !fileName.isBlank() ? fileName : "expected-pass.txt";
        this.updateMode = updateMode;
        this.strictMode = strictMode;
        loadBaseline();
    }

    private void loadBaseline() {
        // 1. Explicit path from system property
        String explicitPath = System.getProperty("dagny.w3c.expectedPassPath");
        if (explicitPath != null && !explicitPath.isBlank()) {
            File f = new File(explicitPath);
            if (f.exists() && f.isFile()) {
                targetFileOnDisk = f;
                loadFile(f);
                return;
            }
        }

        // 2. Resolve target directory on disk
        File resolvedDir = null;
        if (new File("src/test/resources").isDirectory()) {
            resolvedDir = new File("src/test/resources");
        } else if (new File("test-harness/src/test/resources").isDirectory()) {
            resolvedDir = new File("test-harness/src/test/resources");
        } else {
            File cand = new File("src/test/resources");
            if (cand.mkdirs()) {
                resolvedDir = cand;
            } else {
                File cand2 = new File("test-harness/src/test/resources");
                if (cand2.mkdirs()) {
                    resolvedDir = cand2;
                }
            }
        }

        if (resolvedDir != null) {
            targetFileOnDisk = new File(resolvedDir, fileName);
            if (targetFileOnDisk.exists() && targetFileOnDisk.isFile()) {
                loadFile(targetFileOnDisk);
                return;
            }
        }

        // 3. Candidate files relative to current working directory
        List<File> candidateFiles = List.of(
                new File("src/test/resources", fileName),
                new File("test-harness/src/test/resources", fileName),
                new File(fileName)
        );

        for (File candidate : candidateFiles) {
            if (candidate.exists() && candidate.isFile()) {
                targetFileOnDisk = candidate;
                loadFile(candidate);
                return;
            }
        }

        // 4. Try classpath resource
        try (InputStream is = getClass().getResourceAsStream("/" + fileName)) {
            if (is != null) {
                loadFromInputStream(is);
                baselineLoaded = true;
            }
        } catch (IOException e) {
            System.err.println("Warning: Failed to load " + fileName + " from classpath: " + e.getMessage());
        }

        if (targetFileOnDisk == null) {
            targetFileOnDisk = new File(fileName);
        }
    }

    private void loadFile(File file) {
        try (InputStream is = new FileInputStream(file)) {
            loadFromInputStream(is);
            baselineLoaded = true;
        } catch (IOException e) {
            System.err.println("Warning: Failed to read baseline file " + file.getAbsolutePath() + ": " + e.getMessage());
        }
    }

    private void loadFromInputStream(InputStream is) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                expectedPasses.add(line);
                if (line.contains("/")) {
                    expectedPasses.add(line.substring(line.indexOf('/') + 1));
                }
            }
        }
    }

    public boolean hasBaseline() {
        return baselineLoaded && !expectedPasses.isEmpty();
    }

    public boolean isUpdateMode() {
        return updateMode;
    }

    public boolean isStrictMode() {
        return strictMode;
    }

    public boolean isExpectedPass(String testSetName, String testCaseId) {
        if (!hasBaseline()) {
            return false;
        }
        return expectedPasses.contains(testCaseId) || expectedPasses.contains(testSetName + "/" + testCaseId);
    }

    public void recordActualPass(String testSetName, String testCaseId) {
        actualPasses.add(testCaseId);
    }

    public void recordRegression(String testSetName, String testCaseId, String reason) {
        regressions.add("[" + testSetName + "] " + testCaseId + ": " + (reason != null ? reason : "Unknown reason"));
    }

    public void recordProgression(String testSetName, String testCaseId) {
        progressions.add("[" + testSetName + "] " + testCaseId);
    }

    public List<String> getRegressions() {
        return regressions;
    }

    public List<String> getProgressions() {
        return progressions;
    }

    public int getExpectedCount() {
        return expectedPasses.size();
    }

    public int getActualPassedCount() {
        return actualPasses.size();
    }

    public void saveBaselineIfRequested() {
        if (!updateMode || targetFileOnDisk == null) {
            return;
        }

        File parent = targetFileOnDisk.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }

        List<String> sorted = new ArrayList<>(actualPasses);
        Collections.sort(sorted);

        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(targetFileOnDisk), StandardCharsets.UTF_8))) {
            writer.write("# Dágny " + suiteName + " Test Conformance - Expected Pass List\n");
            writer.write("# Generated: " + Instant.now().toString() + "\n");
            writer.write("# Total passing test cases: " + sorted.size() + "\n");
            writer.write("# ----------------------------------------------------------------------------------\n");
            for (String tcId : sorted) {
                writer.write(tcId);
                writer.newLine();
            }
            System.out.println("\n[ExpectedPassManager] Saved " + sorted.size() + " passing test cases to: "
                    + targetFileOnDisk.getAbsolutePath());
        } catch (IOException e) {
            System.err.println("Error saving baseline to " + targetFileOnDisk.getAbsolutePath() + ": " + e.getMessage());
        }
    }
}
