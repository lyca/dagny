package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;

/**
 * Interface implemented by byte-code compiled XSLT stylesheets.
 */
public interface CompiledStylesheet {

    /**
     * Executes the compiled stylesheet transformation over the given XDM {@link NodeStore}.
     *
     * @param store the source document tree
     * @param serializer the destination XML serializer
     */
    void transform(NodeStore store, XmlSerializer serializer);

    default void transform(Controller controller, NodeStore store, XmlSerializer serializer) {
        transform(store, serializer);
    }

    default void transform(NodeStore store, String initialMode, XmlSerializer serializer) {
        transform(store, serializer);
    }

    default void transform(Controller controller, NodeStore store, String initialMode, XmlSerializer serializer) {
        transform(controller, store, serializer);
    }

    default void transform(NodeStore store, String initialMode, String initialTemplate, XmlSerializer serializer) {
        transform(store, initialMode, serializer);
    }

    default void transform(Controller controller, NodeStore store, String initialMode, String initialTemplate, XmlSerializer serializer) {
        transform(controller, store, initialMode, serializer);
    }

    default WhitespaceFilter getWhitespaceFilter() {
        return null;
    }

    default void nextMatch(NodeStore store, int contextNode, String mode, XmlSerializer serializer) {
    }

    default void nextMatch(Controller controller, NodeStore store, int contextNode, String mode, XmlSerializer serializer) {
        nextMatch(store, contextNode, mode, serializer);
    }

    default void applyImports(NodeStore store, int contextNode, String mode, XmlSerializer serializer) {
    }

    default void applyImports(Controller controller, NodeStore store, int contextNode, String mode, XmlSerializer serializer) {
        applyImports(store, contextNode, mode, serializer);
    }
}
