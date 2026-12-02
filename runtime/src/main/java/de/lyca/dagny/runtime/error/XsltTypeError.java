// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.error;

import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Represents an XSLT or XPath type error (XTTE / XPTY).
 * Retained for backwards compatibility; prefer {@link TypeError}.
 */
public class XsltTypeError extends TypeError {

    public XsltTypeError(StructuredQName code, SourceLocation location, String message, Sequence errorObject, Throwable cause) {
        super(code, location, message, errorObject, cause);
    }

    public XsltTypeError(StructuredQName code, SourceLocation location, String message) {
        super(code, location, message);
    }

    public XsltTypeError(String errorCode, SourceLocation location, String message) {
        super(errorCode, location, message);
    }

    public XsltTypeError(String errorCode, String message) {
        super(errorCode, message);
    }

    public XsltTypeError(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
