package de.lyca.dagny.runtime.error;

/**
 * Represents an XSLT or XPath type error (XTTE / XPTY).
 */
public class XsltTypeError extends XsltException {

    public XsltTypeError(String errorCode, String message) {
        super(errorCode, message);
    }

    public XsltTypeError(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
