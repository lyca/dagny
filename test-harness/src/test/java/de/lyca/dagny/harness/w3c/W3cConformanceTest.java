// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

class W3cConformanceTest {

    record TestSetDescriptor(String name, String relFile) {}

    static class StatsTracker {
        private final String filter;
        private final ExpectedPassManager passManager;
        private final AtomicInteger globalTotal = new AtomicInteger();
        private final AtomicInteger globalPassed = new AtomicInteger();
        private final AtomicInteger globalFailed = new AtomicInteger();
        private final Map<String, Integer> failureReasons = new ConcurrentHashMap<>();
        private final AtomicBoolean summaryPrinted = new AtomicBoolean(false);

        public StatsTracker(String filter, ExpectedPassManager passManager) {
            this.filter = filter;
            this.passManager = passManager;
        }

        public void record(String testSetName, TestResult result) {
            globalTotal.incrementAndGet();
            if (result.success()) {
                globalPassed.incrementAndGet();
            } else {
                globalFailed.incrementAndGet();
                String reason = result.errorMessage();
                if (reason == null) {
                    reason = "Unknown failure";
                } else if (reason.length() > 60) {
                    reason = reason.substring(0, 60) + "...";
                }
                failureReasons.merge(reason, 1, Integer::sum);
            }
        }

        public void printOverallSummary() {
            if (!summaryPrinted.compareAndSet(false, true)) {
                return;
            }
            int tot = globalTotal.get();
            int pas = globalPassed.get();
            int fai = globalFailed.get();
            double totalPct = (100.0 * pas) / Math.max(1, tot);
            System.out.println("----------------------------------------------------------------------------------");
            System.out.printf("| %-25s | %-7d | %-7d | %-7d | %6.1f%%  |%n",
                    "TOTAL (" + (filter.isBlank() ? "all" : filter) + ")", tot, pas, fai, totalPct);
            System.out.println("----------------------------------------------------------------------------------");

            if (passManager != null) {
                List<String> regressions = passManager.getRegressions();
                if (!regressions.isEmpty()) {
                    System.out.println("\nREGRESSIONS DETECTED (" + regressions.size() + " cases that previously passed failed):");
                    regressions.stream().limit(25).forEach(r -> System.out.println("  - " + r));
                    if (regressions.size() > 25) {
                        System.out.println("  ... and " + (regressions.size() - 25) + " more regressions.");
                    }
                }

                List<String> progressions = passManager.getProgressions();
                if (!progressions.isEmpty()) {
                    System.out.println("\nPROGRESSIONS DETECTED (" + progressions.size() + " cases newly passing):");
                    progressions.forEach(p -> System.out.println("  + " + p));
                    System.out.println("Run with -PupdateExpectedPass=true to update the baseline.");
                }

                passManager.saveBaselineIfRequested();
            }

            System.out.println("\nTop failure reasons:");
            failureReasons.entrySet().stream()
                    .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                    .limit(10)
                    .forEach(e -> System.out.printf("  - [%d cases] %s%n", e.getValue(), e.getKey()));
        }
    }

    @TestFactory
    Stream<DynamicNode> runW3cConformanceSuite() throws Exception {
        String testSuiteDirProp = System.getProperty("dagny.w3c.testSuiteDir");
        if (testSuiteDirProp == null || testSuiteDirProp.isBlank()) {
            System.out.println("W3C test suite directory not set. Skipping official W3C catalog run.");
            return Stream.empty();
        }

        File suiteDir = new File(testSuiteDirProp);
        if (!suiteDir.exists()) {
            System.out.println("W3C test suite directory does not exist: " + testSuiteDirProp + ". Skipping.");
            return Stream.empty();
        }

        File catalogFile = new File(suiteDir, "catalog.xml");
        if (!catalogFile.exists()) {
            System.out.println("Catalog file not found: " + catalogFile.getAbsolutePath());
            return Stream.empty();
        }

        String filter = System.getProperty("dagny.w3c.filter", "");
        String suiteName = System.getProperty("dagny.w3c.suiteName", "W3C");
        String expectedPassFile = System.getProperty("dagny.w3c.expectedPassFile", "expected-pass.txt");
        boolean updateMode = Boolean.getBoolean("dagny.w3c.recordPassed");
        boolean strictMode = Boolean.getBoolean("dagny.w3c.strict");

        ExpectedPassManager passManager = new ExpectedPassManager(suiteName, expectedPassFile, updateMode, strictMode);

        System.out.println("Running " + suiteName + " Test Suite from: " + suiteDir.getAbsolutePath()
                + " with filter: '" + filter + "'"
                + (passManager.hasBaseline() ? " [Baseline: " + passManager.getExpectedCount() + " expected passes]" : " [No baseline loaded]")
                + (updateMode ? " [UPDATE BASELINE MODE]" : ""));

        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document doc;
        try (InputStream is = new BufferedInputStream(new FileInputStream(catalogFile))) {
            doc = factory.newDocumentBuilder().parse(is);
        }

        NodeList testSetNodes = doc.getElementsByTagName("test-set");
        W3cCatalogLoader loader = new W3cCatalogLoader();
        W3cTestSuiteRunner runner = new W3cTestSuiteRunner();

        List<TestSetDescriptor> matchingTestSets = new ArrayList<>();

        java.util.regex.Pattern filterPattern = null;
        if (!filter.isEmpty() && (filter.startsWith("^") || filter.contains("|") || filter.endsWith("$"))) {
            try {
                filterPattern = java.util.regex.Pattern.compile(filter);
            } catch (java.util.regex.PatternSyntaxException ignored) {
            }
        }

        for (int i = 0; i < testSetNodes.getLength(); i++) {
            Element tsElem = (Element) testSetNodes.item(i);
            String name = tsElem.getAttribute("name");
            String relFile = tsElem.getAttribute("file");

            // Exclude unicode-90 by default because it contains 1,460 test cases iterating over 1M codepoints each (~40 min run).
            // Only include unicode-90 if explicitly requested by filter.
            boolean isUnicode90 = "unicode-90".equalsIgnoreCase(name) || relFile.contains("unicode-90");
            if (isUnicode90 && (filter.isBlank() || !filter.toLowerCase().contains("unicode-90"))) {
                continue;
            }

            boolean matches = (filterPattern != null)
                    ? filterPattern.matcher(name).find()
                    : (filter.isEmpty() || name.contains(filter) || relFile.contains(filter));
            if (matches) {
                matchingTestSets.add(new TestSetDescriptor(name, relFile));
            }
        }

        System.out.println("Discovered " + matchingTestSets.size() + " test sets matching filter '" + filter + "'.");
        if (matchingTestSets.isEmpty()) {
            System.out.println("No matching executable test cases found.");
            return Stream.of(DynamicTest.dynamicTest("no-matching-test-sets-found",
                    () -> System.out.println("No matching test sets found for filter: " + filter)));
        }

        StatsTracker statsTracker = new StatsTracker(filter, passManager);
        Runtime.getRuntime().addShutdownHook(new Thread(statsTracker::printOverallSummary));

        System.out.println("\n----------------------------------------------------------------------------------");
        System.out.printf("| %-25s | %-7s | %-7s | %-7s | %-8s |%n", "Test Set", "Total", "Passed", "Failed", "Pass %");
        System.out.println("----------------------------------------------------------------------------------");

        return matchingTestSets.stream()
                .map(ts -> createTestSetContainer(suiteDir, ts, loader, runner, statsTracker, passManager))
                .filter(Objects::nonNull)
                .onClose(statsTracker::printOverallSummary);
    }

    private DynamicNode createTestSetContainer(File suiteDir, TestSetDescriptor ts,
                                               W3cCatalogLoader loader, W3cTestSuiteRunner runner,
                                               StatsTracker statsTracker, ExpectedPassManager passManager) {
        File testSetFile = new File(suiteDir, ts.relFile());
        if (!testSetFile.exists()) {
            return null;
        }

        AtomicInteger setTotal = new AtomicInteger();
        AtomicInteger setPassed = new AtomicInteger();
        AtomicInteger setFailed = new AtomicInteger();

        Stream<DynamicTest> testStream = Stream.of(testSetFile).flatMap(file -> {
            List<W3cTestCase> cases;
            try {
                cases = loader.load(file);
            } catch (Exception e) {
                System.err.println("Warning: Failed to load test set " + ts.relFile() + ": " + e.getMessage());
                return Stream.empty();
            }

            if (cases.isEmpty()) {
                System.out.printf("| %-25s | %-7d | %-7d | %-7d | %6.1f%% (Skipped)%n",
                        ts.name(), 0, 0, 0, 100.0);
                return Stream.of(DynamicTest.dynamicTest(ts.name() + " [SKIPPED: spec dependency not met]", () -> {}));
            }

            String caseFilter = System.getProperty("dagny.w3c.caseFilter", "");
            List<String> caseFilters = caseFilter.isBlank() ? List.of()
                    : Arrays.stream(caseFilter.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
            return cases.stream()
                    .filter(tc -> caseFilters.isEmpty() || caseFilters.stream().anyMatch(f -> tc.id().contains(f)))
                    .map(tc -> DynamicTest.dynamicTest(tc.id(), () -> {
                TestResult result = runner.runTestCase(tc);
                setTotal.incrementAndGet();
                if (result.success()) {
                    setPassed.incrementAndGet();
                    passManager.recordActualPass(ts.name(), tc.id());
                    if (passManager.hasBaseline() && !passManager.isExpectedPass(ts.name(), tc.id())) {
                        passManager.recordProgression(ts.name(), tc.id());
                    }
                } else {
                    setFailed.incrementAndGet();
                }
                statsTracker.record(ts.name(), result);

                if (!result.success()) {
                    StringBuilder sb = new StringBuilder();
                    sb.append("[").append(tc.id()).append("] ");
                    if (result.errorMessage() != null) {
                        sb.append(result.errorMessage());
                    }
                    if (result.actualOutput() != null) {
                        String act = result.actualOutput().replace("\n", " ");
                        if (caseFilter.isBlank() && act.length() > 300) act = act.substring(0, 300) + "...";
                        sb.append("\n  Actual:   ").append(act);
                    }
                    if (result.expectedOutput() != null) {
                        String exp = result.expectedOutput().replace("\n", " ");
                        if (caseFilter.isBlank() && exp.length() > 300) exp = exp.substring(0, 300) + "...";
                        sb.append("\n  Expected: ").append(exp);
                    }

                    boolean isExpected = passManager.isExpectedPass(ts.name(), tc.id());
                    if (passManager.isUpdateMode()) {
                        Assumptions.assumeTrue(false, "Failed during baseline recording: " + sb.toString());
                    } else if (passManager.hasBaseline() && isExpected) {
                        passManager.recordRegression(ts.name(), tc.id(), result.errorMessage());
                        System.err.println("REGRESSION FAILURE DETAILS: " + sb.toString());
                        Assertions.fail("REGRESSION: " + sb.toString());
                    } else if (passManager.hasBaseline() && !passManager.isStrictMode()) {
                        Assumptions.assumeTrue(false, "Expected failure (known gap): " + sb.toString());
                    } else {
                        System.err.println("TEST FAILURE DETAILS: " + sb.toString());
                        Assertions.fail(sb.toString());
                    }
                }
            }));
        }).onClose(() -> {
            int tot = setTotal.get();
            int pas = setPassed.get();
            int fai = setFailed.get();
            if (tot > 0) {
                double pct = (100.0 * pas) / Math.max(1, tot);
                System.out.printf("| %-25s | %-7d | %-7d | %-7d | %6.1f%%  |%n",
                        ts.name(), tot, pas, fai, pct);
            }
            runner.clearCache();
        });

        return DynamicContainer.dynamicContainer(ts.name(), testStream);
    }
}
