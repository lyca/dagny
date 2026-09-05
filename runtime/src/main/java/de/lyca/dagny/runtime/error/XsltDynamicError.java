package de.lyca.dagny.runtime.error;

/**
 * Represents an XSLT or XPath dynamic runtime error (XTDE / XPDY / FO..).
 */
public class XsltDynamicError extends XsltException {

    public XsltDynamicError(String errorCode, String message) {
        super(errorCode, message);
    }

    public XsltDynamicError(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
