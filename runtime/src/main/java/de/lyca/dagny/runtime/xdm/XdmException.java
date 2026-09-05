package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;

/**
 * Exception raised during XDM evaluation, coercion, or casting.
 */
public class XdmException extends XsltDynamicError {

    public XdmException(String errorCode, String message) {
        super(errorCode, message);
    }

    public XdmException(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
