// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import java.util.Collections;
import java.util.List;

/**
 * Summary report of a test suite run.
 */
public record TestReport(List<TestResult> results) {

    public TestReport {
        results = Collections.unmodifiableList(results);
    }

    public int totalCount() {
        return results.size();
    }

    public int passedCount() {
        return (int) results.stream().filter(TestResult::success).count();
    }

    public int failedCount() {
        return (int) results.stream().filter(r -> !r.success()).count();
    }

    public boolean isAllPassed() {
        return failedCount() == 0;
    }
}
