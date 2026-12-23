// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.error;

import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Represents an XSLT or XPath static error (XTSE / XPST).
 */
public final class StaticError extends XPathException {

    public static final StructuredQName XPST0003 = StructuredQName.of(StructuredQName.ERR_PREFIX, StructuredQName.ERR_NAMESPACE, "XPST0003");
    public static final StructuredQName XPST0008 = StructuredQName.of(StructuredQName.ERR_PREFIX, StructuredQName.ERR_NAMESPACE, "XPST0008");
    public static final StructuredQName XPST0010 = StructuredQName.of(StructuredQName.ERR_PREFIX, StructuredQName.ERR_NAMESPACE, "XPST0010");
    public static final StructuredQName XPST0017 = StructuredQName.of(StructuredQName.ERR_PREFIX, StructuredQName.ERR_NAMESPACE, "XPST0017");
    public static final StructuredQName XPST0081 = StructuredQName.of(StructuredQName.ERR_PREFIX, StructuredQName.ERR_NAMESPACE, "XPST0081");

    public StaticError(StructuredQName code, SourceLocation location, String message, Sequence errorObject, Throwable cause) {
        super(code, location, message, errorObject, cause);
    }

    public StaticError(StructuredQName code, SourceLocation location, String message) {
        super(code, location, message);
    }

    public StaticError(String errorCode, SourceLocation location, String message) {
        super(errorCode, location, message);
    }

    public StaticError(String errorCode, SourceLocation location, String message, Throwable cause) {
        super(errorCode, location, message, cause);
    }

    public StaticError(String errorCode, String message) {
        super(errorCode, message);
    }

    public StaticError(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
