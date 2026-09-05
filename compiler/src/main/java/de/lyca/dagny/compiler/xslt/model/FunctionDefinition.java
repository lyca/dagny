package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.type.SequenceTypeParser;
import de.lyca.dagny.runtime.type.SequenceType;
import java.util.List;

/**
 * Represents an {@code <xsl:function>} declaration.
 *
 * @param name           The QName of the function (e.g. "f:double", "my:add").
 * @param asType         Optional return type declaration (e.g. "xs:integer", "item()*").
 * @param visibility     Optional visibility (e.g. "public", "private", "final", "abstract").
 * @param params         The list of parameter declarations.
 * @param body           The body instructions of the function.
 * @param asSequenceType Parsed SequenceType representation of asType, if present.
 */
public record FunctionDefinition(
        String name,
        String asType,
        String visibility,
        List<ParamInstruction> params,
        List<XsltInstruction> body,
        SequenceType asSequenceType
) {
    public FunctionDefinition(String name, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body) {
        this(name, asType, visibility, params, body, (asType != null && !asType.isBlank()) ? SequenceTypeParser.parse(asType.trim()) : null);
    }

    public int arity() {
        return params.size();
    }
}
