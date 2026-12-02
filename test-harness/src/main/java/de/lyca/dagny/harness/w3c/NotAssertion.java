// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;
import java.util.Map;

record NotAssertion(ResultAssertion assertion) implements ResultAssertion {
    @Override
    public boolean matchesSuccess(String actualOutput) {
        return !assertion.matchesSuccess(actualOutput);
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments) {
        return !assertion.matchesSuccess(actualOutput, secondaryDocuments);
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments, List<String> messages) {
        return !assertion.matchesSuccess(actualOutput, secondaryDocuments, messages);
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        return !assertion.matchesSuccess(actualOutput, rawResult, secondaryDocuments, messages);
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return !assertion.matchesError(errorCode, exception);
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception, List<String> messages) {
        return !assertion.matchesError(errorCode, exception, messages);
    }

    @Override
    public String expectedDescription() {
        return "not(" + (assertion != null ? assertion.expectedDescription() : "null") + ")";
    }
}
