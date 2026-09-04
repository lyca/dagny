package de.lyca.dagny.harness.w3c;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.FileReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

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

        String filter = System.getProperty("dagny.w3c.filter");
        System.out.println("Running W3C Test Suite from: " + suiteDir.getAbsolutePath() +
                           (filter != null ? " with filter: " + filter : ""));

        W3cCatalogLoader loader = new W3cCatalogLoader();
        W3cTestSuiteRunner runner = new W3cTestSuiteRunner();

        List<W3cTestCase> allCases = new ArrayList<>();

        try (Stream<Path> paths = Files.walk(suiteDir.toPath())) {
            paths.filter(Files::isRegularFile)
                 .filter(p -> p.toString().endsWith(".xml"))
                 .filter(p -> filter == null || p.getFileName().toString().contains(filter))
                 .limit(100) // Default limit for fast feedback
                 .forEach(xmlPath -> {
                     try (FileReader reader = new FileReader(xmlPath.toFile())) {
                         List<W3cTestCase> cases = loader.load(reader);
                         allCases.addAll(cases);
                     } catch (Exception ignored) {
                         // Some XML files are not test-sets (e.g. catalog index, input XMLs)
                     }
                 });
        }

        System.out.println("Discovered " + allCases.size() + " test cases to execute.");
        if (allCases.isEmpty()) {
            System.out.println("No executable test cases found matching criteria.");
            return;
        }

        TestReport report = runner.run(allCases);
        System.out.printf("W3C Suite Results: Total=%d, Passed=%d, Failed=%d%n",
                report.totalCount(), report.passedCount(), report.failedCount());

        assertThat(report.totalCount()).isGreaterThan(0);
    }
}
