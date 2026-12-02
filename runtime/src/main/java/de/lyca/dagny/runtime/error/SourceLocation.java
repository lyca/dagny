// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.error;

import java.io.Serializable;
import javax.xml.stream.Location;
import org.w3c.dom.Node;
import org.xml.sax.Locator;

/**
 * Represents a source code location (module URI, line number, column number).
 */
public record SourceLocation(String moduleUri, int line, int column) implements Serializable {

    public static final String USER_DATA_KEY = "location";
    public static final SourceLocation UNKNOWN = new SourceLocation(null, -1, -1);

    public static SourceLocation of(String moduleUri, int line, int column) {
        return new SourceLocation(moduleUri, line, column);
    }

    public static SourceLocation fromNode(Node node) {
        if (node != null) {
            Object data = node.getUserData(USER_DATA_KEY);
            if (data instanceof SourceLocation loc) {
                return loc;
            }
        }
        return UNKNOWN;
    }

    public static SourceLocation fromStax(Location loc, String defaultSystemId) {
        if (loc == null) return UNKNOWN;
        String sysId = loc.getSystemId() != null ? loc.getSystemId() : defaultSystemId;
        return new SourceLocation(sysId, loc.getLineNumber(), loc.getColumnNumber());
    }

    public static SourceLocation fromSax(Locator locator, String defaultSystemId) {
        if (locator == null) return UNKNOWN;
        String sysId = locator.getSystemId() != null ? locator.getSystemId() : defaultSystemId;
        return new SourceLocation(sysId, locator.getLineNumber(), locator.getColumnNumber());
    }

    public boolean isKnown() {
        return line >= 0 || (moduleUri != null && !moduleUri.isEmpty());
    }

    @Override
    public String toString() {
        if (!isKnown()) {
            return "unknown location";
        }
        StringBuilder sb = new StringBuilder();
        if (moduleUri != null && !moduleUri.isEmpty()) {
            sb.append(moduleUri).append(":");
        }
        if (line >= 0) {
            sb.append(line);
            if (column >= 0) {
                sb.append(":").append(column);
            }
        }
        return sb.toString();
    }
}
