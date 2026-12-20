// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;

import java.util.List;

/**
 * Serializes statically evaluable text instructions ({@link LiteralText} and {@link TextInstruction})
 * into a single compile-time constant string.
 */
final class StaticContentSerializer {
    private StaticContentSerializer() {}

    static String serializeStaticText(List<XsltInstruction> body) {
        if (body == null || body.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (XsltInstruction child : body) {
            serializeStaticContent(child, sb);
        }
        return sb.toString();
    }

    static void serializeStaticContent(XsltInstruction inst, StringBuilder sb) {
        if (inst instanceof LiteralText lt) {
            sb.append(lt.text());
        } else if (inst instanceof TextInstruction ti) {
            sb.append(ti.text());
        }
    }
}
