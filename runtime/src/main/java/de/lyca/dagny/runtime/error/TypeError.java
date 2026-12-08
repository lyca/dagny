// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.error;

import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Represents an XSLT or XPath type error (XTTE / XPTY).
 */
public final class TypeError extends XPathException {

    public static final StructuredQName XPTY0004 = StructuredQName.of(StructuredQName.ERR_PREFIX, StructuredQName.ERR_NAMESPACE, "XPTY0004");
    public static final StructuredQName XPTY0019 = StructuredQName.of(StructuredQName.ERR_PREFIX, StructuredQName.ERR_NAMESPACE, "XPTY0019");

    public TypeError(StructuredQName code, SourceLocation location, String message, Sequence errorObject, Throwable cause) {
        super(code, location, message, errorObject, cause);
    }

    public TypeError(StructuredQName code, SourceLocation location, String message) {
        super(code, location, message);
    }

    public TypeError(String errorCode, SourceLocation location, String message) {
        super(errorCode, location, message);
    }

    public TypeError(String errorCode, SourceLocation location, String message, Throwable cause) {
        super(errorCode, location, message, cause);
    }

    public TypeError(String errorCode, String message) {
        super(errorCode, message);
    }

    public TypeError(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
