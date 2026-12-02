// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

public record LiteralText(String text, boolean preserve) implements XsltInstruction {
    public LiteralText(String text) {
        this(text, false);
    }
}
