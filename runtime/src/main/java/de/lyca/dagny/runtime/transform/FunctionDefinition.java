package de.lyca.dagny.runtime.transform;

/**
 * Common runtime interface for XSLT stylesheet function definitions.
 */
public interface FunctionDefinition {

    /**
     * The qualified or local name of the function.
     */
    String name();

    /**
     * The namespace URI of the function name.
     */
    String namespaceUri();

    /**
     * The arity (number of declared parameters).
     */
    int arity();
}
