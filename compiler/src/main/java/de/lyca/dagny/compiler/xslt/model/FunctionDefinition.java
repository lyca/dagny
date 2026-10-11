package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.type.SequenceTypeParser;
import de.lyca.dagny.runtime.type.SequenceType;
import java.util.List;

/**
 * Represents an {@code <xsl:function>} declaration.
 *
 * @param name               The QName of the function (e.g. "f:double", "my:add").
 * @param namespaceUri       The namespace URI of the function name.
 * @param asType             Optional return type declaration (e.g. "xs:integer", "item()*").
 * @param visibility         Optional effective visibility (e.g. "public", "private", "final", "abstract").
 * @param params             The list of parameter declarations.
 * @param body               The body instructions of the function.
 * @param asSequenceType     Parsed SequenceType representation of asType, if present.
 * @param declaredVisibility The visibility attribute as explicitly declared on the function, or null if omitted.
 * @param cached             Whether results of this function should be cached (memoized).
 */
public record FunctionDefinition(
        String name,
        String namespaceUri,
        String asType,
        String visibility,
        List<ParamInstruction> params,
        List<XsltInstruction> body,
        SequenceType asSequenceType,
        String declaredVisibility,
        boolean cached,
        String newEachTime
) implements de.lyca.dagny.runtime.transform.FunctionDefinition {
    public FunctionDefinition(String name, String namespaceUri, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body, SequenceType asSequenceType, String declaredVisibility, boolean cached) {
        this(name, namespaceUri, asType, visibility, params, body, asSequenceType, declaredVisibility, cached, "maybe");
    }
    public FunctionDefinition(String name, String namespaceUri, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body, SequenceType asSequenceType, String declaredVisibility) {
        this(name, namespaceUri, asType, visibility, params, body, asSequenceType, declaredVisibility, false);
    }

    public FunctionDefinition(String name, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body, SequenceType asSequenceType, String declaredVisibility) {
        this(name, "", asType, visibility, params, body, asSequenceType, declaredVisibility, false);
    }

    public FunctionDefinition(String name, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body, SequenceType asSequenceType) {
        this(name, asType, visibility, params, body, asSequenceType, visibility);
    }

    public FunctionDefinition(String name, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body) {
        this(name, asType, visibility, params, body, (asType != null && !asType.isBlank()) ? SequenceTypeParser.parse(asType.trim()) : null, visibility);
    }

    @Override
    public int arity() {
        return params.size();
    }
}
