// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;
import java.util.Map;

record AssertMessageAssertion(ResultAssertion delegate) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments) {
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments, List<String> messages) {
        if (delegate == null) return true;
        if (messages != null && !messages.isEmpty()) {
            for (String msg : messages) {
                if (delegate.matchesSuccess(msg, secondaryDocuments, messages)) {
                    return true;
                }
            }
            String combined = String.join("\n", messages);
            if (delegate.matchesSuccess(combined, secondaryDocuments, messages)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        if (delegate == null) return true;
        if (messages != null && !messages.isEmpty()) {
            for (String msg : messages) {
                if (delegate.matchesSuccess(msg, rawResult, secondaryDocuments, messages)) {
                    return true;
                }
            }
            String combined = String.join("\n", messages);
            if (delegate.matchesSuccess(combined, rawResult, secondaryDocuments, messages)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return delegate != null && delegate.matchesError(errorCode, exception);
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception, List<String> messages) {
        if (delegate == null) return true;
        if (delegate.matchesError(errorCode, exception, messages)) {
            return true;
        }
        if (messages != null && !messages.isEmpty()) {
            for (String msg : messages) {
                if (delegate.matchesSuccess(msg, Map.of(), messages)) {
                    return true;
                }
            }
            String combined = String.join("\n", messages);
            return delegate.matchesSuccess(combined, Map.of(), messages);
        }
        return false;
    }

    @Override
    public String expectedDescription() {
        return "Message: " + (delegate != null ? delegate.expectedDescription() : "any");
    }
}
