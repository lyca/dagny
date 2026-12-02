// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;
import java.util.Map;

record AnyOfAssertion(List<ResultAssertion> alternatives) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        for (ResultAssertion alt : alternatives) {
            if (alt.matchesSuccess(actualOutput)) return true;
        }
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments) {
        return matchesSuccess(actualOutput, secondaryDocuments, List.of());
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments, List<String> messages) {
        for (ResultAssertion alt : alternatives) {
            if (alt.matchesSuccess(actualOutput, secondaryDocuments, messages)) return true;
        }
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        for (ResultAssertion alt : alternatives) {
            if (alt.matchesSuccess(actualOutput, rawResult, secondaryDocuments, messages)) return true;
        }
        return false;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return matchesError(errorCode, exception, List.of());
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception, List<String> messages) {
        for (ResultAssertion alt : alternatives) {
            if (alt.matchesError(errorCode, exception, messages)) return true;
        }
        return false;
    }

    @Override
    public String expectedDescription() {
        return "AnyOf(" + alternatives.size() + " options)";
    }

    @Override
    public boolean requiresXml() {
        return alternatives.stream().anyMatch(ResultAssertion::requiresXml);
    }
}
