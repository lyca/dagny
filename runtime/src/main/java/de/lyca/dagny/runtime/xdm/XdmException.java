package de.lyca.dagny.runtime.xdm;

/**
 * Exception raised during XDM evaluation, coercion, or casting.
 */
public class XdmException extends RuntimeException {

    private final String errorCode;

    public XdmException(String errorCode, String message) {
        super("[" + errorCode + "] " + message);
        this.errorCode = errorCode;
    }

    public XdmException(String errorCode, String message, Throwable cause) {
        super("[" + errorCode + "] " + message, cause);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
