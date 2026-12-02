// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.SequenceTypeParser;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;
import java.util.Map;

record AssertTypeAssertion(String expectedType) implements ResultAssertion {
    @Override
    public boolean matchesSuccess(String actualOutput) {
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        Sequence target = rawResult != null ? rawResult : AssertEqAssertion.toDocumentSequence(actualOutput);
        if (target == null) return false;
        try {
            SequenceType st = SequenceTypeParser.parse(expectedType);
            return st.matches(target);
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "AssertType: " + expectedType;
    }
}
