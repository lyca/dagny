// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExpectedPassManagerTest {

    private static final String PATH_PROP = "dagny.w3c.expectedPassPath";
    private String previousPathProp;

    @BeforeEach
    void captureSystemProperty() {
        previousPathProp = System.getProperty(PATH_PROP);
        System.clearProperty(PATH_PROP);
    }

    @AfterEach
    void restoreSystemProperty() {
        if (previousPathProp == null) {
            System.clearProperty(PATH_PROP);
        } else {
            System.setProperty(PATH_PROP, previousPathProp);
        }
    }

    @Test
    void loadsExistingBaselineIgnoresCommentsAndMatchesQualifiedOrBareIds(@TempDir Path tempDir) throws Exception {
        Path baseline = tempDir.resolve("baseline.txt");
        Files.writeString(baseline,
                "# Comment header\n\nalpha-001\nmy-set/beta-002\n  gamma-003  \n",
                StandardCharsets.UTF_8);
        System.setProperty(PATH_PROP, baseline.toAbsolutePath().toString());

        ExpectedPassManager mgr = new ExpectedPassManager("W3C", "baseline.txt", false, false);

        assertThat(mgr.hasBaseline()).isTrue();
        assertThat(mgr.isUpdateMode()).isFalse();
        assertThat(mgr.isStrictMode()).isFalse();
        // alpha-001, my-set/beta-002, beta-002 (extracted), gamma-003 -> 4 entries
        assertThat(mgr.getExpectedCount()).isEqualTo(4);
        assertThat(mgr.isExpectedPass("any-set", "alpha-001")).isTrue();
        assertThat(mgr.isExpectedPass("my-set", "beta-002")).isTrue();
        assertThat(mgr.isExpectedPass("other-set", "beta-002")).isTrue();
        assertThat(mgr.isExpectedPass("any-set", "gamma-003")).isTrue();
        assertThat(mgr.isExpectedPass("any-set", "unknown-999")).isFalse();
    }

    @Test
    void missingBaselineReportsNoBaselineAndNeverMatches() {
        System.setProperty(PATH_PROP, "/nonexistent-dir-94/missing-baseline.txt");

        ExpectedPassManager mgr = new ExpectedPassManager(null, "nonexistent-baseline-phase94.txt", false, true);

        assertThat(mgr.hasBaseline()).isFalse();
        assertThat(mgr.isStrictMode()).isTrue();
        assertThat(mgr.isUpdateMode()).isFalse();
        assertThat(mgr.getExpectedCount()).isZero();
        assertThat(mgr.isExpectedPass("set-a", "case-1")).isFalse();
    }

    @Test
    void commentOnlyBaselineReportsHasBaselineFalse(@TempDir Path tempDir) throws Exception {
        Path baseline = tempDir.resolve("empty-baseline.txt");
        Files.writeString(baseline, "# only comments\n   \n# second comment\n", StandardCharsets.UTF_8);
        System.setProperty(PATH_PROP, baseline.toAbsolutePath().toString());

        ExpectedPassManager mgr = new ExpectedPassManager("   ", "   ", false, false);

        assertThat(mgr.hasBaseline()).isFalse();
        assertThat(mgr.getExpectedCount()).isZero();
        assertThat(mgr.isExpectedPass("set", "case-1")).isFalse();
    }

    @Test
    void recordsPassesRegressionsAndProgressions(@TempDir Path tempDir) throws Exception {
        Path baseline = tempDir.resolve("gate.txt");
        Files.writeString(baseline, "case-pass\ncase-regressed\n", StandardCharsets.UTF_8);
        System.setProperty(PATH_PROP, baseline.toAbsolutePath().toString());

        ExpectedPassManager mgr = new ExpectedPassManager("QT3", "gate.txt", false, true);

        assertThat(mgr.isExpectedPass("math", "case-regressed")).isTrue();
        assertThat(mgr.isExpectedPass("math", "case-new")).isFalse();

        mgr.recordActualPass("math", "case-pass");
        mgr.recordActualPass("math", "case-new");
        mgr.recordProgression("math", "case-new");
        mgr.recordRegression("math", "case-regressed", "Expected 42 but got 41");
        mgr.recordRegression("math", "case-null-reason", null);

        assertThat(mgr.getActualPassedCount()).isEqualTo(2);
        assertThat(mgr.getProgressions()).containsExactly("[math] case-new");
        assertThat(mgr.getRegressions()).containsExactly(
                "[math] case-regressed: Expected 42 but got 41",
                "[math] case-null-reason: Unknown reason"
        );
    }

    @Test
    void saveBaselineIfRequestedWritesSortedDeterministicFileAndRoundTrips(@TempDir Path tempDir) throws Exception {
        Path baseline = tempDir.resolve("sorted-baseline.txt");
        Files.writeString(baseline, "old-case\n", StandardCharsets.UTF_8);
        System.setProperty(PATH_PROP, baseline.toAbsolutePath().toString());

        ExpectedPassManager writerMgr = new ExpectedPassManager("QT3", "sorted-baseline.txt", true, false);
        assertThat(writerMgr.isUpdateMode()).isTrue();
        writerMgr.recordActualPass("s1", "zeta-003");
        writerMgr.recordActualPass("s1", "alpha-001");
        writerMgr.recordActualPass("s1", "middle-002");
        writerMgr.recordActualPass("s1", "alpha-001"); // duplicate deduplicated by set

        writerMgr.saveBaselineIfRequested();

        List<String> lines = Files.readAllLines(baseline, StandardCharsets.UTF_8);
        assertThat(lines.get(0)).isEqualTo("# Dágny QT3 Test Conformance - Expected Pass List");
        assertThat(lines.get(1)).startsWith("# Generated: ");
        assertThat(lines.get(2)).isEqualTo("# Total passing test cases: 3");
        assertThat(lines.subList(4, lines.size())).containsExactly("alpha-001", "middle-002", "zeta-003");

        ExpectedPassManager reloaded = new ExpectedPassManager("QT3", "sorted-baseline.txt", false, false);
        assertThat(reloaded.hasBaseline()).isTrue();
        assertThat(reloaded.getExpectedCount()).isEqualTo(3);
        assertThat(reloaded.isExpectedPass("s1", "alpha-001")).isTrue();
        assertThat(reloaded.isExpectedPass("s1", "middle-002")).isTrue();
        assertThat(reloaded.isExpectedPass("s1", "zeta-003")).isTrue();
        assertThat(reloaded.isExpectedPass("s1", "old-case")).isFalse();
    }

    @Test
    void saveBaselineIfRequestedDoesNothingWhenUpdateModeDisabled(@TempDir Path tempDir) throws Exception {
        Path baseline = tempDir.resolve("readonly-baseline.txt");
        String original = "original-case\n";
        Files.writeString(baseline, original, StandardCharsets.UTF_8);
        System.setProperty(PATH_PROP, baseline.toAbsolutePath().toString());

        ExpectedPassManager mgr = new ExpectedPassManager("W3C", "readonly-baseline.txt", false, false);
        mgr.recordActualPass("s1", "new-case");
        mgr.saveBaselineIfRequested();

        assertThat(Files.readString(baseline, StandardCharsets.UTF_8)).isEqualTo(original);
    }

    @Test
    void loadsClasspathFallbackBaselineWhenExplicitPathUnset() {
        ExpectedPassManager mgr = new ExpectedPassManager("W3C", "expected-pass.txt", false, false);

        assertThat(mgr.hasBaseline()).isTrue();
        assertThat(mgr.getExpectedCount()).isPositive();
    }
}
