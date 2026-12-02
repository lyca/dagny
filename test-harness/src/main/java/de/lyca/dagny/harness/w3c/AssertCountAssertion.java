// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;
import java.util.Map;

record AssertCountAssertion(int expectedCount) implements ResultAssertion {
    @Override
    public boolean matchesSuccess(String actualOutput) {
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        if (rawResult == null) return false;
        return rawResult.size() == expectedCount;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "AssertCount: " + expectedCount;
    }
}
