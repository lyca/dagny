package de.lyca.dagny.harness.w3c;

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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class W3cConformanceTest {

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

        List<W3cTestCase> allCases = new ArrayList<>();

        for (int i = 0; i < testSetNodes.getLength(); i++) {
            Element tsElem = (Element) testSetNodes.item(i);
            String name = tsElem.getAttribute("name");
            String relFile = tsElem.getAttribute("file");

            if (filter.isEmpty() || name.contains(filter) || relFile.contains(filter)) {
                File testSetFile = new File(suiteDir, relFile);
                if (testSetFile.exists()) {
                    try {
                        List<W3cTestCase> cases = loader.load(testSetFile);
                        allCases.addAll(cases);
                    } catch (Exception e) {
                        System.err.println("Warning: Failed to load test set " + relFile + ": " + e.getMessage());
                    }
                }
            }
        }

        System.out.println("Discovered " + allCases.size() + " valid executable test cases for filter '" + filter + "'.");
        if (allCases.isEmpty()) {
            System.out.println("No matching executable test cases found.");
            return;
        }

        TestReport report = runner.run(allCases);
        System.out.println("--------------------------------------------------");
        System.out.printf("W3C Test Suite Run ('%s'):%n", filter);
        System.out.printf("  Total:  %d%n", report.totalCount());
        System.out.printf("  Passed: %d (%.1f%%)%n", report.passedCount(),
                (100.0 * report.passedCount()) / Math.max(1, report.totalCount()));
        System.out.printf("  Failed: %d%n", report.failedCount());
        System.out.println("--------------------------------------------------");

        assertThat(report.totalCount()).isGreaterThan(0);
    }
}
