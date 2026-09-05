package de.lyca.dagny.runtime.error;

/**
 * Represents an XSLT or XPath static error (XTSE / XPST).
 */
public class XsltStaticError extends XsltException {

    public XsltStaticError(String errorCode, String message) {
        super(errorCode, message);
    }

    public XsltStaticError(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
