// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import java.util.regex.Pattern;

record SerializationMatchesAssertion(String regex, String flags) implements ResultAssertion {
    public SerializationMatchesAssertion(String regex) {
        this(regex, null);
    }

    @Override
    public boolean matchesSuccess(String actualOutput) {
        if (actualOutput == null) return false;
        int pFlags = 0;
        if (flags != null) {
            if (flags.contains("s")) pFlags |= Pattern.DOTALL;
            if (flags.contains("m")) pFlags |= Pattern.MULTILINE;
            if (flags.contains("i")) pFlags |= Pattern.CASE_INSENSITIVE;
            if (flags.contains("x")) pFlags |= Pattern.COMMENTS;
        }
        if (Pattern.compile(regex, pFlags).matcher(actualOutput).find()) {
            return true;
        }
        String normalized = actualOutput.replaceAll("<([a-zA-Z0-9_:-]+)([^>]*)></\\1>", "<$1$2/>");
        return Pattern.compile(regex, pFlags).matcher(normalized).find();
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "MatchesRegex: " + regex;
    }
}
