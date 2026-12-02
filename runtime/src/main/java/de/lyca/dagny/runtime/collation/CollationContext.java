// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import de.lyca.dagny.runtime.transform.Controller;

public final class CollationContext {
    private CollationContext() {}

    public static String getDefaultCollation() {
        Controller ctrl = Controller.current();
        if (ctrl != null) {
            String coll = ctrl.currentDefaultCollation();
            if (coll != null && !coll.isBlank()) {
                return coll;
            }
        }
        return CollationRegistry.CODEPOINT_URI;
    }

    public static String currentDefaultCollation() {
        return getDefaultCollation();
    }

    public static void pushDefaultCollation(String uri) {
        Controller ctrl = Controller.current();
        if (ctrl != null) {
            ctrl.pushDefaultCollation(uri);
        }
    }

    public static void popDefaultCollation() {
        Controller ctrl = Controller.current();
        if (ctrl != null) {
            ctrl.popDefaultCollation();
        }
    }

    public static void setDefaultCollation(String uri) {
        Controller ctrl = Controller.current();
        if (ctrl != null) {
            ctrl.setDefaultCollation((uri == null || uri.isBlank()) ? null : uri);
        }
    }

    public static void clear() {
        Controller ctrl = Controller.current();
        if (ctrl != null) {
            ctrl.defaultCollationStack().clear();
            ctrl.setDefaultCollation(null);
        }
    }
}
