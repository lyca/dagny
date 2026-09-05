package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:function>} declaration.
 *
 * @param name       The QName of the function (e.g. "f:double", "my:add").
 * @param asType     Optional return type declaration (e.g. "xs:integer", "item()*").
 * @param visibility Optional visibility (e.g. "public", "private", "final", "abstract").
 * @param params     The list of parameter declarations.
 * @param body       The body instructions of the function.
 */
public record FunctionDefinition(
        String name,
        String asType,
        String visibility,
        List<ParamInstruction> params,
        List<XsltInstruction> body
) {
    public int arity() {
        return params.size();
    }
}
