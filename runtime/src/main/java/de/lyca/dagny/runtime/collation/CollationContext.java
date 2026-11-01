package de.lyca.dagny.runtime.collation;

import de.lyca.dagny.runtime.transform.Controller;

public final class CollationContext {
    private static final ThreadLocal<String> DEFAULT_COLLATION = new ThreadLocal<>();

    private CollationContext() {}

    public static String getDefaultCollation() {
        Controller ctrl = Controller.current();
        if (ctrl != null && ctrl.defaultCollation() != null && !ctrl.defaultCollation().isBlank()) {
            return ctrl.defaultCollation();
        }
        String coll = DEFAULT_COLLATION.get();
        return (coll != null && !coll.isBlank()) ? coll : CollationRegistry.CODEPOINT_URI;
    }

    public static void setDefaultCollation(String uri) {
        if (uri == null || uri.isBlank()) {
            DEFAULT_COLLATION.remove();
        } else {
            DEFAULT_COLLATION.set(uri);
        }
    }

    public static void clear() {
        DEFAULT_COLLATION.remove();
    }
}
