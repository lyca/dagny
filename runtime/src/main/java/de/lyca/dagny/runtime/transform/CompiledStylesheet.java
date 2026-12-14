// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Interface implemented by byte-code compiled XSLT stylesheets.
 */
public interface CompiledStylesheet {

    void transform(Controller controller, NodeStore store, String initialMode,
                   ExecutionEntry entry, String initialTemplate, XmlSerializer serializer);

    default void transform(NodeStore store, XmlSerializer serializer) {
        transform(store, null, null, serializer);
    }

    default void transform(Controller controller, NodeStore store, XmlSerializer serializer) {
        transform(controller, store, null, ExecutionEntry.MATCH, null, serializer);
    }

    default void transform(NodeStore store, String initialMode, XmlSerializer serializer) {
        transform(store, initialMode, null, serializer);
    }

    default void transform(Controller controller, NodeStore store, String initialMode, XmlSerializer serializer) {
        transform(controller, store, initialMode, ExecutionEntry.MATCH, null, serializer);
    }

    default void transform(NodeStore store, String initialMode, String initialTemplate, XmlSerializer serializer) {
        ExecutionEntry entry = (initialTemplate != null && !initialTemplate.isEmpty())
                ? ExecutionEntry.NAMED_TEMPLATE : ExecutionEntry.MATCH;
        TransformDispatchSupport.runCompiledStylesheet(this, store, initialMode, entry, initialTemplate, serializer);
    }

    default void transform(Controller controller, NodeStore store, String initialMode, String initialTemplate, XmlSerializer serializer) {
        ExecutionEntry entry = (initialTemplate != null && !initialTemplate.isEmpty())
                ? ExecutionEntry.NAMED_TEMPLATE : ExecutionEntry.MATCH;
        transform(controller, store, initialMode, entry, initialTemplate, serializer);
    }

    default Executable getExecutable() {
        return null;
    }

    default WhitespaceFilter getWhitespaceFilter() {
        Executable exec = getExecutable();
        return exec != null ? exec.whitespaceFilter() : null;
    }

    default String baseUri() {
        Executable exec = getExecutable();
        return (exec != null && exec.staticContext() != null) ? exec.staticContext().baseUri() : null;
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

    default void applyTemplates(Controller controller, NodeStore store, int contextNode, String mode, XmlSerializer serializer) {
    }

    default void applyTemplates(NodeStore store, int contextNode, String mode, XmlSerializer serializer) {
        applyTemplates(null, store, contextNode, mode, serializer);
    }

    default void applyTemplatesWithSelect(Controller controller, NodeStore store, int contextNode, Object selectAst, String mode, XmlSerializer serializer) {
    }

    default boolean isModeStreamable(String mode) {
        return false;
    }

    default void invokeForEachBody(int index, Controller controller, NodeStore store, int contextNode, XmlSerializer serializer) {
    }

    default void invokeIterateBody(int index, Controller controller, NodeStore store, int contextNode, XmlSerializer serializer) {
    }

    default void invokeIterateOnCompletion(int index, Controller controller, NodeStore store, int contextNode, XmlSerializer serializer) {
    }

    default void invokeTemplate(int index, Controller controller, NodeStore store, int contextNode, XmlSerializer serializer) {
    }

    default Sequence invokeFunction(int index, Controller controller, Sequence[] args) {
        return Sequence.empty();
    }

    default Sequence invokeInlineFunction(int index, Controller controller) {
        return Sequence.empty();
    }

    default Sequence invokeCompiledBody(int index, Controller controller, NodeStore store, int contextNode) {
        return Sequence.empty();
    }

    default int compiledBodyIndex(Object key) {
        return -1;
    }

    default Sequence invokeCompiledXPath(int index, Controller controller, NodeStore store, int contextNode) {
        return Sequence.empty();
    }

    default int compiledXPathIndex(Object key, int slot) {
        return -1;
    }

    default boolean invokeCompiledPattern(int index, Controller controller, NodeStore store, int contextNode) {
        return false;
    }

    default int compiledPatternIndex(Object key) {
        return -1;
    }

    default String invokeCompiledAvt(int index, Controller controller, NodeStore store, int contextNode) {
        return "";
    }

    default int compiledAvtIndex(Object key, int slot) {
        return -1;
    }
}
