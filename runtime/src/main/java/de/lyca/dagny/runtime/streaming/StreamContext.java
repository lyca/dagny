// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.streaming;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.transform.AccumulatorDefinition;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Thread-confined execution context for an active streaming XML input document.
 * Encapsulates the StAX cursor, element nesting depth, current streamed node item,
 * and synchronized accumulator values across stream traversal.
 */
public final class StreamContext implements AutoCloseable {

    public static final class StreamAccumulatorInstance {
        private final AccumulatorDefinition def;
        private Sequence runningValue;
        private final Deque<Sequence> beforeStack = new ArrayDeque<>();
        private Sequence lastEndTagValue;
        private Sequence finalAfterValue;
        boolean evaluatingStart;
        boolean evaluatingLeaf;
        boolean evaluatingEnd;
        boolean endEvaluatedForCurrentElement;

        public StreamAccumulatorInstance(AccumulatorDefinition def, Controller controller) {
            this.def = def;
            this.runningValue = def.evaluateInitialValue(controller);
            this.beforeStack.push(this.runningValue != null ? this.runningValue : Sequence.empty());
        }

        public AccumulatorDefinition definition() {
            return def;
        }

        public void onStartElement(StreamedNodeItem elem, Controller controller) {
            if (evaluatingStart) {
                throw new XsltDynamicError("XTDE3400", "Circular dependency in streamable accumulator: " + def.name());
            }
            evaluatingStart = true;
            try {
                Sequence val = def.evaluateStartTag(elem, runningValue, controller);
                this.runningValue = val != null ? val : Sequence.empty();
                this.beforeStack.push(this.runningValue);
            } finally {
                evaluatingStart = false;
            }
        }

        public void onLeaf(StreamedNodeItem leaf, Controller controller) {
            if (evaluatingLeaf) {
                throw new XsltDynamicError("XTDE3400", "Circular dependency in streamable accumulator: " + def.name());
            }
            evaluatingLeaf = true;
            try {
                Sequence val = def.evaluateLeaf(leaf, runningValue, controller);
                this.runningValue = val != null ? val : Sequence.empty();
            } finally {
                evaluatingLeaf = false;
            }
        }

        public void evaluateEndPhase(StreamedNodeItem elem, Controller controller) {
            if (endEvaluatedForCurrentElement) return;
            if (evaluatingEnd) {
                throw new XsltDynamicError("XTDE3400", "Circular dependency in streamable accumulator: " + def.name());
            }
            evaluatingEnd = true;
            try {
                Sequence val = def.evaluateEndTag(elem, runningValue, controller);
                this.runningValue = val != null ? val : Sequence.empty();
                this.lastEndTagValue = this.runningValue;
                this.endEvaluatedForCurrentElement = true;
            } finally {
                evaluatingEnd = false;
            }
        }

        public void finishEndElement() {
            if (!this.beforeStack.isEmpty()) {
                this.beforeStack.pop();
            }
            if (this.beforeStack.size() <= 1) {
                this.finalAfterValue = this.runningValue;
            }
        }

        public void onEndElement(StreamedNodeItem elem, Controller controller) {
            evaluateEndPhase(elem, controller);
            finishEndElement();
        }

        public Sequence getValue(boolean isAfter, StreamedNodeItem contextNode, int currentDepth) {
            if (isAfter) {
                if (currentDepth <= 0 || finalAfterValue != null) {
                    return finalAfterValue != null ? finalAfterValue : (runningValue != null ? runningValue : Sequence.empty());
                }
                if (contextNode != null && contextNode.nodeKind() != NodeKind.ELEMENT) {
                    return runningValue != null ? runningValue : Sequence.empty();
                }
                return lastEndTagValue != null ? lastEndTagValue : (runningValue != null ? runningValue : Sequence.empty());
            } else {
                if (!isAfter && finalAfterValue != null) {
                    throw new XsltDynamicError("XTDE3400", "accumulator-before cannot be called post-descent on a streamed document");
                }
                if (contextNode != null && contextNode.nodeKind() != NodeKind.ELEMENT) {
                    return runningValue != null ? runningValue : Sequence.empty();
                }
                return !beforeStack.isEmpty() ? beforeStack.peek() : (runningValue != null ? runningValue : Sequence.empty());
            }
        }
    }

    private final StaxStreamCursor cursor;
    private StreamedNodeItem currentNode;
    private NodeItem cachedDocumentNode;

    // Active synchronized stream accumulators
    private final List<StreamAccumulatorInstance> activeAccumulators = new ArrayList<>();
    private Controller boundController;
    private boolean inEndElementHook = false;

    // Legacy stacks for manual overrides if needed
    private final Map<String, Deque<Sequence>> accumulatorBeforeStacks = new HashMap<>();
    private final Map<String, Deque<Sequence>> accumulatorAfterStacks = new HashMap<>();

    public StreamContext(StaxStreamCursor cursor) {
        this.cursor = Objects.requireNonNull(cursor, "cursor must not be null");
        updateCurrentNode();
    }

    public StaxStreamCursor cursor() {
        return cursor;
    }

    public int depth() {
        return cursor.depth();
    }

    public StreamedNodeItem currentNode() {
        if (currentNode == null) {
            updateCurrentNode();
        }
        return currentNode;
    }

    public void setCurrentNode(StreamedNodeItem node) {
        this.currentNode = node;
    }

    public void updateCurrentNode() {
        this.currentNode = StreamedNodeItem.forCurrentEvent(this);
    }

    public int next() throws XMLStreamException {
        int event = cursor.next();
        updateCurrentNode();
        return event;
    }

    public boolean hasNext() throws XMLStreamException {
        return cursor.hasNext();
    }

    /**
     * Lazily materializes the streaming document into a shared memory-backed FlatNodeStore
     * so that upward axes (ancestor, ancestor-or-self, parent) and multi-operand expressions
     * share stable node identities and canonical document order.
     */
    public NodeItem getOrMaterializeDocument() {
        if (cachedDocumentNode != null) {
            return cachedDocumentNode;
        }
        try {
            if (cursor.depth() > 0 || cursor.getEventType() != XMLStreamConstants.START_DOCUMENT) {
                try {
                    cursor.reset();
                } catch (Exception ignored) {}
            }
            cachedDocumentNode = cursor.materializeDocument();
            try {
                cursor.reset();
            } catch (Exception ignored) {}
            return cachedDocumentNode;
        } catch (XMLStreamException e) {
            throw new RuntimeException("Failed to materialize streamed document", e);
        }
    }

    /**
     * Advances forward through the stream to the next child element at depth == parentDepth + 1.
     * Skips whitespace, comments, PIs and descendant element subtrees at greater depths.
     * Stops and returns false when the parent's END_ELEMENT is reached (depth &lt; parentDepth) or at EOF.
     */
    public boolean nextChildElement(int parentDepth) throws XMLStreamException {
        while (cursor.hasNext()) {
            int event = cursor.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                if (cursor.depth() == parentDepth + 1) {
                    updateCurrentNode();
                    return true;
                }
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                if (cursor.depth() < parentDepth) {
                    updateCurrentNode();
                    return false;
                }
            }
        }
        updateCurrentNode();
        return false;
    }

    /**
     * Advances forward through the stream to the next child node (element, text, comment, or PI)
     * at the given parent depth.
     * Stops and returns false when the parent's END_ELEMENT is reached (depth &lt; parentDepth) or at EOF.
     */
    public boolean nextChildNode(int parentDepth) throws XMLStreamException {
        while (cursor.hasNext()) {
            int event = cursor.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                if (cursor.depth() == parentDepth + 1) {
                    updateCurrentNode();
                    return true;
                }
            } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                if (cursor.depth() == parentDepth) {
                    updateCurrentNode();
                    return true;
                }
            } else if (event == XMLStreamConstants.COMMENT || event == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                if (cursor.depth() == parentDepth) {
                    updateCurrentNode();
                    return true;
                }
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                if (cursor.depth() < parentDepth) {
                    updateCurrentNode();
                    return false;
                }
            }
        }
        updateCurrentNode();
        return false;
    }

    // --- Accumulator Support ---

    /**
     * Initializes stream accumulators matching the specified use-accumulators token list
     * and attaches forward event hooks to the stream cursor.
     */
    public void initAccumulators(Controller controller, String useAccumulators) {
        if (controller == null) return;
        this.boundController = controller;
        List<AccumulatorDefinition> declared = controller.currentAccumulators();
        if (declared == null || declared.isEmpty()) return;

        Set<String> filter = null;
        if (useAccumulators != null && !useAccumulators.trim().isEmpty()) {
            String trimmed = useAccumulators.trim();
            if ("#none".equals(trimmed)) {
                return;
            }
            if (!"#all".equals(trimmed)) {
                filter = new HashSet<>(Arrays.asList(trimmed.split("\\s+")));
            }
        }

        for (AccumulatorDefinition ad : declared) {
            if (!ad.streamable()) {
                continue;
            }
            boolean included = true;
            if (filter != null) {
                included = matchesFilter(ad, filter);
            }
            if (included) {
                StreamAccumulatorInstance inst = new StreamAccumulatorInstance(ad, controller);
                activeAccumulators.add(inst);
            }
        }

        if (activeAccumulators.isEmpty()) return;

        cursor.addPreDescentHook((event, depth, reader) -> {
            updateCurrentNode();
            StreamedNodeItem node = currentNode();
            for (StreamAccumulatorInstance inst : activeAccumulators) {
                inst.onStartElement(node, controller);
            }
        });

        cursor.addLeafHook((event, depth, reader) -> {
            updateCurrentNode();
            StreamedNodeItem node = currentNode();
            for (StreamAccumulatorInstance inst : activeAccumulators) {
                inst.onLeaf(node, controller);
            }
        });

        cursor.addPostDescentHook((event, depth, reader) -> {
            StaxStreamCursor.AncestorElement curElem = cursor.getCurrentAncestorElement();
            StreamedNodeItem node = StreamedNodeItem.forEndElement(this, curElem, depth);
            setCurrentNode(node);
            for (StreamAccumulatorInstance inst : activeAccumulators) {
                inst.endEvaluatedForCurrentElement = false;
            }
            inEndElementHook = true;
            try {
                for (StreamAccumulatorInstance inst : activeAccumulators) {
                    inst.evaluateEndPhase(node, controller);
                }
            } finally {
                inEndElementHook = false;
                for (StreamAccumulatorInstance inst : activeAccumulators) {
                    inst.finishEndElement();
                }
            }
        });
    }

    private static boolean matchesFilter(AccumulatorDefinition ad, Set<String> filter) {
        if (filter.contains(ad.name()) || filter.contains(ad.qnameKey())) {
            return true;
        }
        for (String item : filter) {
            if (item.contains(":")) {
                String local = item.substring(item.indexOf(':') + 1);
                if (ad.name().equals(local) || ad.qnameKey().endsWith("}" + local)) {
                    return true;
                }
            } else if (ad.name().contains(":")) {
                String local = ad.name().substring(ad.name().indexOf(':') + 1);
                if (local.equals(item)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Looks up the active accumulator value for the given accumulator identifier.
     *
     * @param accName accumulator QName key or local name
     * @param isAfter true for accumulator-after(), false for accumulator-before()
     * @return current Sequence value, or EmptySequence if none registered
     */
    public Sequence getAccumulatorValue(String accName, boolean isAfter) {
        if (accName == null) {
            return Sequence.empty();
        }

        // 1. Search active stream accumulators
        StreamAccumulatorInstance best = null;
        for (StreamAccumulatorInstance inst : activeAccumulators) {
            AccumulatorDefinition ad = inst.definition();
            if (matchesAccName(ad, accName)) {
                if (best == null || ad.importPrecedence() > best.definition().importPrecedence()) {
                    best = inst;
                }
            }
        }
        if (best != null) {
            if (best.evaluatingStart || best.evaluatingLeaf || (isAfter && best.evaluatingEnd)) {
                throw new XsltDynamicError("XTDE3400", "Circular dependency in streamable accumulator: " + accName);
            }
            if (isAfter && inEndElementHook && !best.endEvaluatedForCurrentElement) {
                best.evaluateEndPhase(currentNode, boundController);
            }
            return best.getValue(isAfter, currentNode, depth());
        }

        // 2. Check legacy stacks if manually set
        Deque<Sequence> stack = isAfter ? accumulatorAfterStacks.get(accName) : accumulatorBeforeStacks.get(accName);
        if (stack != null && !stack.isEmpty()) {
            Sequence top = stack.peek();
            return top != null ? top : Sequence.empty();
        }

        // 3. Check if declared at all in stylesheet
        if (boundController != null) {
            boolean declared = false;
            for (AccumulatorDefinition ad : boundController.currentAccumulators()) {
                if (matchesAccName(ad, accName)) {
                    declared = true;
                    break;
                }
            }
            if (declared) {
                throw new XsltDynamicError("XTDE3362", "Accumulator '" + accName + "' is not applicable to streamed document");
            }
            throw new XsltDynamicError("XTDE3340", "Accumulator '" + accName + "' not found");
        }

        return Sequence.empty();
    }

    private static boolean matchesAccName(AccumulatorDefinition def, String accName) {
        if (def.name().equals(accName) || def.qnameKey().equals(accName)) {
            return true;
        }
        if (accName.contains(":")) {
            String local = accName.substring(accName.indexOf(':') + 1);
            if (def.name().equals(local) || def.qnameKey().endsWith("}" + local)) {
                return true;
            }
        } else if (def.name().contains(":")) {
            String local = def.name().substring(def.name().indexOf(':') + 1);
            if (local.equals(accName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Sets the active accumulator value at the current depth.
     */
    public void setAccumulatorValue(String qnameKey, boolean isAfter, Sequence value) {
        if (qnameKey == null) return;
        Sequence eff = value != null ? value : Sequence.empty();
        Deque<Sequence> stack = isAfter ?
                accumulatorAfterStacks.computeIfAbsent(qnameKey, k -> new ArrayDeque<>()) :
                accumulatorBeforeStacks.computeIfAbsent(qnameKey, k -> new ArrayDeque<>());
        if (!stack.isEmpty()) {
            stack.pop();
        }
        stack.push(eff);
    }

    /**
     * Pushes a new pre-descent accumulator value when entering a new element depth (START_ELEMENT).
     */
    public void pushAccumulatorDepth(String qnameKey, Sequence beforeVal) {
        if (qnameKey == null) return;
        Sequence eff = beforeVal != null ? beforeVal : Sequence.empty();
        accumulatorBeforeStacks.computeIfAbsent(qnameKey, k -> new ArrayDeque<>()).push(eff);
    }

    /**
     * Pops pre-descent value and registers post-descent value when exiting an element (END_ELEMENT).
     */
    public void popAccumulatorDepth(String qnameKey, Sequence afterVal) {
        if (qnameKey == null) return;
        Deque<Sequence> beforeStack = accumulatorBeforeStacks.get(qnameKey);
        if (beforeStack != null && !beforeStack.isEmpty()) {
            beforeStack.pop();
        }
        Sequence eff = afterVal != null ? afterVal : Sequence.empty();
        accumulatorAfterStacks.computeIfAbsent(qnameKey, k -> new ArrayDeque<>()).push(eff);
    }

    @Override
    public void close() throws XMLStreamException {
        cursor.close();
    }
}
