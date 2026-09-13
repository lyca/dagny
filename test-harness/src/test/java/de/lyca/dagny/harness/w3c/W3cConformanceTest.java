package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.compiler.codegen.BytecodeRuntimeHelper;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class W3cConformanceTest {

    record TestSetDescriptor(String name, String relFile) {}

    @Test
    void runW3cConformanceSuite() throws Exception {
        String testSuiteDirProp = System.getProperty("dagny.w3c.testSuiteDir");
        if (testSuiteDirProp == null || testSuiteDirProp.isBlank()) {
            System.out.println("W3C test suite directory not set. Skipping official W3C catalog run.");
            return;
        }

        File suiteDir = new File(testSuiteDirProp);
        if (!suiteDir.exists()) {
            System.out.println("W3C test suite directory does not exist: " + testSuiteDirProp + ". Skipping.");
            return;
        }

        File catalogFile = new File(suiteDir, "catalog.xml");
        if (!catalogFile.exists()) {
            System.out.println("Catalog file not found: " + catalogFile.getAbsolutePath());
            return;
        }

        String filter = System.getProperty("dagny.w3c.filter", "apply-templates");
        System.out.println("Running W3C Test Suite from: " + suiteDir.getAbsolutePath() + " with filter: " + filter);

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

        for (int i = 0; i < testSetNodes.getLength(); i++) {
            Element tsElem = (Element) testSetNodes.item(i);
            String name = tsElem.getAttribute("name");
            String relFile = tsElem.getAttribute("file");

            if (filter.isEmpty() || name.contains(filter) || relFile.contains(filter)) {
                matchingTestSets.add(new TestSetDescriptor(name, relFile));
            }
        }

        System.out.println("Discovered " + matchingTestSets.size() + " test sets matching filter '" + filter + "'.");
        if (matchingTestSets.isEmpty()) {
            System.out.println("No matching executable test cases found.");
            return;
        }

        int globalTotal = 0;
        int globalPassed = 0;
        int globalFailed = 0;

        Map<String, Integer> failureReasons = new LinkedHashMap<>();

        System.out.println("\n----------------------------------------------------------------------------------");
        System.out.printf("| %-25s | %-7s | %-7s | %-7s | %-8s |%n", "Test Set", "Total", "Passed", "Failed", "Pass %");
        System.out.println("----------------------------------------------------------------------------------");

        for (TestSetDescriptor ts : matchingTestSets) {
            File testSetFile = new File(suiteDir, ts.relFile());
            if (!testSetFile.exists()) {
                continue;
            }

            List<W3cTestCase> cases;
            try {
                cases = loader.load(testSetFile);
            } catch (Exception e) {
                System.err.println("Warning: Failed to load test set " + ts.relFile() + ": " + e.getMessage());
                continue;
            }

            if (cases.isEmpty()) {
                continue;
            }

            TestReport report = runner.run(cases);

            globalTotal += report.totalCount();
            globalPassed += report.passedCount();
            globalFailed += report.failedCount();

            double pct = (100.0 * report.passedCount()) / Math.max(1, report.totalCount());
            System.out.printf("| %-25s | %-7d | %-7d | %-7d | %6.1f%%  |%n",
                    ts.name(), report.totalCount(), report.passedCount(), report.failedCount(), pct);

            for (TestResult r : report.results()) {
                if (!r.success()) {
                    System.out.println("  FAIL [" + r.testId() + "]: " + r.errorMessage());
                    if (r.actualOutput() != null) {
                        String act = r.actualOutput().replace("\n", " ");
                        if (act.length() > 200) act = act.substring(0, 200) + "...";
                        System.out.println("    Actual:   " + act);
                        String exp = r.expectedOutput() != null ? r.expectedOutput().replace("\n", " ") : "";
                        if (exp.length() > 200) exp = exp.substring(0, 200) + "...";
                        System.out.println("    Expected: " + exp);
                    }
                    String reason = r.errorMessage();
                    if (reason == null) reason = "Unknown failure";
                    else if (reason.length() > 60) reason = reason.substring(0, 60) + "...";
                    failureReasons.put(reason, failureReasons.getOrDefault(reason, 0) + 1);
                }
            }

            BytecodeRuntimeHelper.clearAllStylesheetRegistrations();
        }

        System.out.println("----------------------------------------------------------------------------------");
        double totalPct = (100.0 * globalPassed) / Math.max(1, globalTotal);
        System.out.printf("| %-25s | %-7d | %-7d | %-7d | %6.1f%%  |%n",
                "TOTAL (" + filter + ")", globalTotal, globalPassed, globalFailed, totalPct);
        System.out.println("----------------------------------------------------------------------------------");

        System.out.println("\nTop failure reasons:");
        failureReasons.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .limit(10)
                .forEach(e -> System.out.printf("  - [%d cases] %s%n", e.getValue(), e.getKey()));

        assertThat(globalTotal).isGreaterThan(0);
    }
}
