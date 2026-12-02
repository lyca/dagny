// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;
import java.util.Map;

record AllOfAssertion(List<ResultAssertion> all) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        for (ResultAssertion a : all) {
            if (!a.matchesSuccess(actualOutput)) return false;
        }
        return true;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments) {
        return matchesSuccess(actualOutput, secondaryDocuments, List.of());
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments, List<String> messages) {
        for (ResultAssertion a : all) {
            if (!a.matchesSuccess(actualOutput, secondaryDocuments, messages)) return false;
        }
        return true;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        for (ResultAssertion a : all) {
            if (!a.matchesSuccess(actualOutput, rawResult, secondaryDocuments, messages)) return false;
        }
        return true;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return matchesError(errorCode, exception, List.of());
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception, List<String> messages) {
        for (ResultAssertion a : all) {
            if (!a.matchesError(errorCode, exception, messages)) return false;
        }
        return true;
    }

    @Override
    public String expectedDescription() {
        return "AllOf(" + all.size() + " assertions)";
    }

    @Override
    public boolean requiresXml() {
        return all.stream().anyMatch(ResultAssertion::requiresXml);
    }
}
