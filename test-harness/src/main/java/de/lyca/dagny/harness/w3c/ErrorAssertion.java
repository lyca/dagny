// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

record ErrorAssertion(String expectedErrorCode) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        return false;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        if (expectedErrorCode == null || "*".equals(expectedErrorCode)) return true;
        if (errorCode != null) {
            String normActual = errorCode.startsWith("Q{") ? errorCode.substring(errorCode.indexOf('}') + 1) : (errorCode.contains(":") ? errorCode.substring(errorCode.indexOf(':') + 1) : errorCode);
            String normExp = expectedErrorCode.startsWith("Q{") ? expectedErrorCode.substring(expectedErrorCode.indexOf('}') + 1) : (expectedErrorCode.contains(":") ? expectedErrorCode.substring(expectedErrorCode.indexOf(':') + 1) : expectedErrorCode);
            if (normActual.equals(normExp)) return true;
            if ("XTDE3245".equals(normExp) && "FOJS0004".equals(normActual)) return true; // Draft XTDE3245 -> FOJS0004
            if ("XTDE3365".equals(normExp) && "XQDY0137".equals(normActual)) return true; // Draft MapExpr XTDE3365 -> XQDY0137
        }
        if (exception != null) {
            String msg = exception.getMessage();
            if (msg != null && msg.contains(expectedErrorCode)) return true;
            if (exception.getCause() != null && exception.getCause().getMessage() != null
                    && exception.getCause().getMessage().contains(expectedErrorCode)) return true;
        }
        return false;
    }

    @Override
    public String expectedDescription() {
        return "Error code: " + expectedErrorCode;
    }
}
