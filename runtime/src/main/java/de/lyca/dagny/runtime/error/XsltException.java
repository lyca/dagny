package de.lyca.dagny.runtime.error;

/**
 * Base exception for all standard XSLT 3.0 and XPath 3.1 errors.
 */
public class XsltException extends IllegalArgumentException {

    private final String errorCode;

    public XsltException(String errorCode, String message) {
        super(formatMessage(errorCode, message));
        this.errorCode = errorCode;
    }

    public XsltException(String errorCode, String message, Throwable cause) {
        super(formatMessage(errorCode, message), cause);
        this.errorCode = errorCode;
    }

    private static String formatMessage(String errorCode, String message) {
        if (errorCode == null || errorCode.isEmpty()) {
            return message != null ? message : "";
        }
        if (message != null && (message.startsWith("[" + errorCode + "]") || message.startsWith(errorCode + ":"))) {
            return message;
        }
        return "[" + errorCode + "] " + (message != null ? message : "");
    }

    public String errorCode() {
        return errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
