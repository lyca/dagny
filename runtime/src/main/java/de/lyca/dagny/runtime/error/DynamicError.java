// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.error;

import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Represents an XSLT or XPath dynamic runtime error (XTDE / XPDY / FO..).
 */
public non-sealed class DynamicError extends XPathException {

    public DynamicError(StructuredQName code, SourceLocation location, String message, Sequence errorObject, Throwable cause) {
        super(code, location, message, errorObject, cause);
    }

    public DynamicError(StructuredQName code, SourceLocation location, String message) {
        super(code, location, message);
    }

    public DynamicError(String errorCode, SourceLocation location, String message) {
        super(errorCode, location, message);
    }

    public DynamicError(String errorCode, SourceLocation location, String message, Throwable cause) {
        super(errorCode, location, message, cause);
    }

    public DynamicError(String errorCode, String message) {
        super(errorCode, message);
    }

    public DynamicError(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
