// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.error;

import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Represents an XSLT or XPath dynamic runtime error (XTDE / XPDY / FO..).
 * Retained for backwards compatibility; prefer {@link DynamicError}.
 */
public class XsltDynamicError extends DynamicError {

    public XsltDynamicError(StructuredQName code, SourceLocation location, String message, Sequence errorObject, Throwable cause) {
        super(code, location, message, errorObject, cause);
    }

    public XsltDynamicError(StructuredQName code, SourceLocation location, String message) {
        super(code, location, message);
    }

    public XsltDynamicError(String errorCode, SourceLocation location, String message) {
        super(errorCode, location, message);
    }

    public XsltDynamicError(String errorCode, String message) {
        super(errorCode, message);
    }

    public XsltDynamicError(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
