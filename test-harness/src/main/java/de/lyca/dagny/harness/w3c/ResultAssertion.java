// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;
import java.util.Map;

public sealed interface ResultAssertion
        permits XmlAssertion, ErrorAssertion, StringValueAssertion, SerializationMatchesAssertion, AnyOfAssertion, AllOfAssertion, XPathAssertAssertion, ResultDocumentAssertion, AssertMessageAssertion, NotAssertion, AssertTypeAssertion, AssertCountAssertion, AssertDeepEqAssertion, AssertEqAssertion {

    boolean matchesSuccess(String actualOutput);

    default boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments) {
        return matchesSuccess(actualOutput);
    }

    default boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments, List<String> messages) {
        return matchesSuccess(actualOutput, secondaryDocuments);
    }

    default boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        return matchesSuccess(actualOutput, secondaryDocuments, messages);
    }

    boolean matchesError(String errorCode, Throwable exception);

    default boolean matchesError(String errorCode, Throwable exception, List<String> messages) {
        return matchesError(errorCode, exception);
    }

    String expectedDescription();

    default boolean requiresXml() {
        return false;
    }
}
