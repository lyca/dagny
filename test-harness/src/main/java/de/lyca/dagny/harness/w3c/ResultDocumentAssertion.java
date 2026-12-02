// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;
import java.util.Map;

record ResultDocumentAssertion(String uri, ResultAssertion subAssertion) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments) {
        if (secondaryDocuments == null || secondaryDocuments.isEmpty()) {
            return false;
        }
        String doc = secondaryDocuments.get(uri);
        if (doc == null) {
            for (var entry : secondaryDocuments.entrySet()) {
                String key = entry.getKey();
                if (key.equals(uri) || key.endsWith("/" + uri) || uri.endsWith("/" + key)
                        || (key.startsWith("file:") && key.endsWith(uri))) {
                    doc = entry.getValue();
                    break;
                }
            }
        }
        if (doc == null) {
            return false;
        }
        return subAssertion != null && subAssertion.matchesSuccess(doc, secondaryDocuments);
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments, List<String> messages) {
        if (secondaryDocuments == null || secondaryDocuments.isEmpty()) {
            return false;
        }
        String doc = secondaryDocuments.get(uri);
        if (doc == null) {
            for (var entry : secondaryDocuments.entrySet()) {
                String key = entry.getKey();
                if (key.equals(uri) || key.endsWith("/" + uri) || uri.endsWith("/" + key)
                        || (key.startsWith("file:") && key.endsWith(uri))) {
                    doc = entry.getValue();
                    break;
                }
            }
        }
        if (doc == null) {
            return false;
        }
        return subAssertion != null && subAssertion.matchesSuccess(doc, secondaryDocuments, messages);
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        if (secondaryDocuments == null || secondaryDocuments.isEmpty()) {
            return false;
        }
        String doc = secondaryDocuments.get(uri);
        if (doc == null) {
            for (var entry : secondaryDocuments.entrySet()) {
                String key = entry.getKey();
                if (key.equals(uri) || key.endsWith("/" + uri) || uri.endsWith("/" + key)
                        || (key.startsWith("file:") && key.endsWith(uri))) {
                    doc = entry.getValue();
                    break;
                }
            }
        }
        if (doc == null) {
            return false;
        }
        return subAssertion != null && subAssertion.matchesSuccess(doc, rawResult, secondaryDocuments, messages);
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return subAssertion != null && subAssertion.matchesError(errorCode, exception);
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception, List<String> messages) {
        return subAssertion != null && subAssertion.matchesError(errorCode, exception, messages);
    }

    @Override
    public String expectedDescription() {
        return "ResultDocument[" + uri + "]: " + (subAssertion != null ? subAssertion.expectedDescription() : "any");
    }
}
