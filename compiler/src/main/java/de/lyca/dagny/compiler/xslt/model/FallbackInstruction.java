// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

public record FallbackInstruction(List<XsltInstruction> instructions) implements XsltInstruction {
}
