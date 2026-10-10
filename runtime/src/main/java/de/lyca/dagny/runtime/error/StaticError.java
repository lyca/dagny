package de.lyca.dagny.runtime.error;

import de.lyca.dagny.runtime.xdm.EmptySequence;
import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Represents an XSLT or XPath static error (XTSE / XPST).
 */
public non-sealed class StaticError extends XPathException {

    public StaticError(StructuredQName code, SourceLocation location, String message, Sequence errorObject, Throwable cause) {
        super(code, location, message, errorObject, cause);
    }

    public StaticError(StructuredQName code, SourceLocation location, String message) {
        super(code, location, message);
    }

    public StaticError(String errorCode, SourceLocation location, String message) {
        super(errorCode, location, message);
    }

    public StaticError(String errorCode, String message) {
        super(errorCode, message);
    }

    public StaticError(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
