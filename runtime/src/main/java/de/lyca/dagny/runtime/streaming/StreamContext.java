package de.lyca.dagny.runtime.streaming;

import de.lyca.dagny.runtime.xdm.Sequence;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Thread-confined execution context for an active streaming XML input document.
 * Encapsulates the StAX cursor, element nesting depth, current streamed node item,
 * and synchronized accumulator values across stream traversal.
 */
public final class StreamContext implements AutoCloseable {

    private final StaxStreamCursor cursor;
    private StreamedNodeItem currentNode;

    // Accumulator stacks keyed by accumulator QName key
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
     * Looks up the active accumulator value for the given accumulator identifier.
     *
     * @param qnameKey accumulator QName key or local name
     * @param isAfter  true for accumulator-after(), false for accumulator-before()
     * @return current Sequence value, or EmptySequence if none registered
     */
    public Sequence getAccumulatorValue(String qnameKey, boolean isAfter) {
        if (qnameKey == null) {
            return Sequence.empty();
        }
        Deque<Sequence> stack = isAfter ? accumulatorAfterStacks.get(qnameKey) : accumulatorBeforeStacks.get(qnameKey);
        if (stack != null && !stack.isEmpty()) {
            Sequence top = stack.peek();
            return top != null ? top : Sequence.empty();
        }
        return Sequence.empty();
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
    public void close() throws Exception {
        cursor.close();
    }
}
