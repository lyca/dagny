// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.error;

import de.lyca.dagny.runtime.xdm.EmptySequence;
import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Base exception for all standard XSLT 3.0 and XPath 3.1 errors.
 * Retained for backwards compatibility; prefer {@link XPathException}.
 */
public abstract class XsltException extends RuntimeException {

    protected final StructuredQName code;
    protected final SourceLocation location;
    protected final Sequence errorObject;
    private boolean catchable = true;

    public XsltException(StructuredQName code, SourceLocation location, String message, Sequence errorObject, Throwable cause) {
        this(code, SourceLocationResolver.resolveIfUnknown(location), message, errorObject, cause, true);
    }

    private XsltException(StructuredQName code, SourceLocation resolvedLocation, String message, Sequence errorObject, Throwable cause, boolean resolved) {
        super(formatMessage(resolveCode(code), resolvedLocation, message), cause);
        this.code = resolveCode(code);
        this.location = resolvedLocation;
        this.errorObject = errorObject != null ? errorObject : EmptySequence.INSTANCE;
    }

    public XsltException(String errorCode, String message) {
        this(StructuredQName.fromErrorCode(errorCode), SourceLocation.UNKNOWN, message, EmptySequence.INSTANCE, null);
    }

    public XsltException(String errorCode, String message, Throwable cause) {
        this(StructuredQName.fromErrorCode(errorCode), SourceLocation.UNKNOWN, message, EmptySequence.INSTANCE, cause);
    }

    public boolean isCatchable() {
        return catchable;
    }

    public XsltException setCatchable(boolean catchable) {
        this.catchable = catchable;
        return this;
    }

    private static StructuredQName resolveCode(StructuredQName code) {
        return (code != null && !code.localName().isEmpty()) ? code : StructuredQName.fromErrorCode("FOER0000");
    }

    public static String formatMessage(StructuredQName code, SourceLocation location, String message) {
        String errCode = code != null && !code.localName().isEmpty() ? code.localName() : (code != null ? code.eqName() : null);
        StringBuilder sb = new StringBuilder();
        if (location != null && location.isKnown()) {
            sb.append(location).append(": ");
        }
        if (errCode != null && !errCode.isEmpty()) {
            if (message != null && (message.startsWith("[" + errCode + "]") || message.startsWith(errCode + ":"))) {
                sb.append(message);
                return sb.toString();
            }
            sb.append("[").append(errCode).append("] ");
        }
        if (message != null) {
            sb.append(message);
        }
        return sb.toString();
    }

    public StructuredQName code() {
        return code;
    }

    public SourceLocation location() {
        return location;
    }

    public Sequence errorObject() {
        return errorObject;
    }

    public String errorCode() {
        if (code == null) return null;
        if (!code.localName().isEmpty()) return code.localName();
        return code.eqName();
    }

    public String getErrorCode() {
        return errorCode();
    }
}
