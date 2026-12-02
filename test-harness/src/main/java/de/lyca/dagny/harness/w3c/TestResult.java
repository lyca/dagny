// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

/**
 * Result of running an individual test case.
 */
public record TestResult(
        String testId,
        boolean success,
        String actualOutput,
        String expectedOutput,
        String errorMessage,
        long executionTimeNs
) {
    public static TestResult success(String testId, String actual, String expected, long timeNs) {
        return new TestResult(testId, true, actual, expected, null, timeNs);
    }

    public static TestResult failure(String testId, String actual, String expected, String error, long timeNs) {
        return new TestResult(testId, false, actual, expected, error, timeNs);
    }
}
