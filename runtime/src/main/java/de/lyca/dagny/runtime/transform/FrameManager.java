// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.AbstractVariableSequence;
import de.lyca.dagny.runtime.xdm.ErrorSequence;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;

/**
 * Manages execution frames, variable/parameter slots, tunnel parameters,
 * template frame stacks, and global variable cycle detection for a single {@link Controller}.
 */
public final class FrameManager {

    private static final int SCOPE_POOL_LIMIT = 8;

    private final Controller owner;
    private final Frame globalFrame;
    private final Deque<Frame> frames = new ArrayDeque<>();
    private final Frame[] scopePool = new Frame[SCOPE_POOL_LIMIT];
    private int scopePoolTop;
    private final Frame[] templatePool = new Frame[SCOPE_POOL_LIMIT];
    private int templatePoolTop;
    private final Deque<Map<String, Sequence>> pendingParamsStack = new ArrayDeque<>();
    private final Deque<Map<String, Sequence>> pendingTunnelParamsStack = new ArrayDeque<>();
    private final Map<String, Sequence> nextFrameParams = new HashMap<>();
    private final Map<String, Sequence> nextFrameTunnelParams = new HashMap<>();
    private final Deque<Map<String, Sequence>> tunnelStack = new ArrayDeque<>();
    private final LinkedHashSet<String> currentlyEvaluatingVariables = new LinkedHashSet<>();
    private final Deque<TemplateFrame> templateFrameStack = new ArrayDeque<>();
    private int capturingTemplateDepth;
    private int[] templateContextNodeStack = new int[16];
    private int templateContextNodeDepth;

    private Runnable onPushScope;
    private Runnable onPopScope;
    private final Controller.VariableBinder variableBinder;

    public FrameManager(Controller owner) {
        this(owner, ParamAndVariableHelper.VARIABLE_BINDER);
    }

    public FrameManager(Controller owner, Controller.VariableBinder defaultBinder) {
        this.owner = owner;
        this.variableBinder = defaultBinder != null ? defaultBinder : ParamAndVariableHelper.VARIABLE_BINDER;
        this.globalFrame = new Frame(null, 0);
        this.frames.push(this.globalFrame);
        this.tunnelStack.push(new HashMap<>());
        this.pendingParamsStack.push(new HashMap<>());
        this.pendingParamsStack.push(new HashMap<>());
    }

    public Frame globalFrame() { return globalFrame; }
    public Frame currentFrame() { return frames.peek(); }
    public int frameCount() { return frames.size(); }
    public Deque<Frame> frames() { return frames; }
    public Deque<Map<String, Sequence>> tunnelStack() { return tunnelStack; }
    public Deque<Map<String, Sequence>> pendingParamsStack() { return pendingParamsStack; }
    public Deque<Map<String, Sequence>> pendingTunnelParamsStack() { return pendingTunnelParamsStack; }
    public LinkedHashSet<String> currentlyEvaluatingVariables() { return currentlyEvaluatingVariables; }
    public Deque<TemplateFrame> templateFrameStack() { return templateFrameStack; }

    public void pushTemplateFrameEntry(TemplateFrame frame) {
        templateFrameStack.push(frame);
        if (frame != null && frame.outputItems() != null) {
            capturingTemplateDepth++;
        }
    }

    public TemplateFrame popTemplateFrameEntry() {
        if (templateFrameStack.isEmpty()) return null;
        TemplateFrame frame = templateFrameStack.pop();
        if (frame != null && frame.outputItems() != null && capturingTemplateDepth > 0) {
            capturingTemplateDepth--;
        }
        return frame;
    }

    public boolean hasCapturingTemplateFrame() {
        return capturingTemplateDepth > 0;
    }

    public void pushTemplateContextNode(int nodeId) {
        if (templateContextNodeDepth == templateContextNodeStack.length) {
            templateContextNodeStack = Arrays.copyOf(templateContextNodeStack, templateContextNodeDepth << 1);
        }
        templateContextNodeStack[templateContextNodeDepth++] = nodeId;
    }

    public void popTemplateContextNode() {
        if (templateContextNodeDepth > 0) templateContextNodeDepth--;
    }

    public int peekTemplateContextNode(int defaultVal) {
        return templateContextNodeDepth > 0 ? templateContextNodeStack[templateContextNodeDepth - 1] : defaultVal;
    }

    public int templateContextNodeDepth() { return templateContextNodeDepth; }

    public Map<String, Sequence> currentVariables() {
        Frame f = currentFrame();
        return f != null ? f.allVariables() : Collections.emptyMap();
    }

    public void setScopeHook(Runnable onPush, Runnable onPop) {
        this.onPushScope = onPush;
        this.onPopScope = onPop;
    }

    public Frame pushScopeFrame(int slotCapacity) {
        Frame parent = frames.peek();
        Frame frame;
        if (slotCapacity == 0 && scopePoolTop > 0) {
            frame = scopePool[--scopePoolTop];
            scopePool[scopePoolTop] = null;
            frame.resetScope(parent);
        } else {
            frame = new Frame(parent, slotCapacity, true);
        }
        frames.push(frame);
        return frame;
    }

    public Frame pushScopeFrame() { return pushScopeFrame(0); }

    public void pushScope() {
        pushScopeFrame();
        if (onPushScope != null) onPushScope.run();
    }

    public void popScope() {
        if (frames.size() > 1) {
            Frame popped = frames.pop();
            if (popped.isScopeFrame() && scopePoolTop < SCOPE_POOL_LIMIT) {
                popped.clear();
                popped.detachParent();
                scopePool[scopePoolTop++] = popped;
            }
        }
        if (onPopScope != null) onPopScope.run();
    }

    public Frame pushTemplateFrame(int slotCapacity) {
        boolean hasNextParams = !nextFrameParams.isEmpty();
        boolean hasNextTunnels = !nextFrameTunnelParams.isEmpty();
        if (slotCapacity == 0 && !hasNextParams && !hasNextTunnels && templatePoolTop > 0) {
            Frame frame = templatePool[--templatePoolTop];
            templatePool[templatePoolTop] = null;
            frame.resetScope(globalFrame);
            frames.push(frame);
            return frame;
        }
        Map<String, Sequence> initialParams = hasNextParams ? new HashMap<>(nextFrameParams) : null;
        if (hasNextParams) nextFrameParams.clear();
        Map<String, Sequence> tunnelParams = hasNextTunnels ? new HashMap<>(nextFrameTunnelParams) : null;
        if (hasNextTunnels) nextFrameTunnelParams.clear();
        Frame frame = new Frame(globalFrame, slotCapacity, initialParams, tunnelParams);
        frames.push(frame);
        return frame;
    }

    public Frame pushClosureFrame(Sequence[] capturedSlots, Map<String, Sequence> capturedVars, int minSlots) {
        if ((capturedVars == null || capturedVars.isEmpty()) && templatePoolTop > 0) {
            Frame frame = templatePool[--templatePoolTop];
            templatePool[templatePoolTop] = null;
            frame.resetScope(globalFrame);
            int cap = Math.max(minSlots, capturedSlots != null ? capturedSlots.length : 0);
            frame.ensureSlotCapacity(cap);
            if (capturedSlots != null && capturedSlots.length > 0) {
                frame.copySlotsFrom(capturedSlots);
            }
            frames.push(frame);
            return frame;
        }
        Frame frame = Frame.forClosure(globalFrame, capturedSlots, capturedVars, minSlots);
        frames.push(frame);
        return frame;
    }

    public void popTemplateFrame() {
        if (frames.size() > 1) {
            Frame popped = frames.pop();
            if (!popped.isScopeFrame() && popped != globalFrame && templatePoolTop < SCOPE_POOL_LIMIT) {
                popped.clear();
                popped.detachParent();
                templatePool[templatePoolTop++] = popped;
            }
        }
    }

    public Frame pushFrame(int slotCapacity) {
        Map<String, Sequence> initialParams = !nextFrameParams.isEmpty() ? new HashMap<>(nextFrameParams) : null;
        nextFrameParams.clear();
        Map<String, Sequence> tunnelParams = !nextFrameTunnelParams.isEmpty() ? new HashMap<>(nextFrameTunnelParams) : null;
        nextFrameTunnelParams.clear();
        Frame frame = new Frame(frames.peek(), slotCapacity, initialParams, tunnelParams);
        frames.push(frame);
        return frame;
    }

    public void pushExistingFrame(Frame frame) {
        if (frame != null) frames.push(frame);
    }

    public Frame popFrame() {
        return frames.size() > 1 ? frames.pop() : frames.peek();
    }

    public void bindVariable(int slot, Sequence value) { currentFrame().setSlot(slot, value); }

    public Sequence lookupVariable(int slot) {
        Frame f = currentFrame();
        return f != null ? f.getSlot(slot) : null;
    }

    public Sequence getLocalVariable(int slot) {
        Sequence val = lookupVariable(slot);
        if (val == null) return Sequence.empty();
        if (val instanceof ErrorSequence es) throw es.error();
        if (val instanceof AbstractVariableSequence avs) {
            throw new DynamicError("XTDE3052", "Cannot evaluate abstract variable: " + avs.name());
        }
        return val;
    }

    public void bindVariable(String name, Sequence value) { currentFrame().setVariable(name, value); }

    public Sequence lookupVariable(String name) {
        Frame f = currentFrame();
        return f != null ? f.getVariable(name) : null;
    }

    public void bindVariable(NodeStore store, int contextNode, String name, Object ast, SequenceType asType) {
        if (variableBinder != null) {
            variableBinder.bindVariable(owner, store, contextNode, name, ast, asType);
        }
    }

    public void bindVariableLiteral(String name, String text, SequenceType asType) {
        if (variableBinder != null) {
            variableBinder.bindVariableLiteral(owner, name, text, asType);
        }
    }

    public void bindVariableLiteral(int slotIndex, String name, String text, SequenceType asType) {
        if (variableBinder != null) {
            variableBinder.bindVariableLiteral(owner, slotIndex, name, text, asType);
        }
    }

    public void setParam(String name, Sequence value) { currentFrame().setParam(name, value); }
    public Sequence getParam(String name) { return currentFrame().getParam(name); }
    public void setTunnelParam(String name, Sequence value) { currentFrame().setTunnelParam(name, value); }
    public Sequence getTunnelParam(String name) { return currentFrame().getTunnelParam(name); }
    public void passParam(String name, Sequence value) { nextFrameParams.put(name, value); }
    public void passTunnelParam(String name, Sequence value) { nextFrameTunnelParams.put(name, value); }

    public void pushPendingParams() {
        pendingParamsStack.push(new HashMap<>());
        pendingTunnelParamsStack.push(new HashMap<>());
    }

    public void popPendingParams() {
        if (!pendingParamsStack.isEmpty()) pendingParamsStack.pop();
        if (!pendingTunnelParamsStack.isEmpty()) pendingTunnelParamsStack.pop();
    }

    public void rollbackTo(int frameDepth, int templateFrameDepth, int templateContextNodeDepth,
                           int tunnelDepth, int pendingParamsDepth, int pendingTunnelParamsDepth) {
        while (frames.size() > frameDepth && frames.size() > 1) popFrame();
        while (templateFrameStack.size() > templateFrameDepth) popTemplateFrameEntry();
        if (this.templateContextNodeDepth > templateContextNodeDepth) {
            this.templateContextNodeDepth = templateContextNodeDepth;
        }
        while (tunnelStack.size() > tunnelDepth) tunnelStack.pop();
        while (pendingParamsStack.size() > pendingParamsDepth) pendingParamsStack.pop();
        while (pendingTunnelParamsStack.size() > pendingTunnelParamsDepth) pendingTunnelParamsStack.pop();
    }

    public void reset() {
        while (frames.size() > 1) frames.pop();
        while (scopePoolTop > 0) {
            scopePool[--scopePoolTop] = null;
        }
        while (templatePoolTop > 0) {
            templatePool[--templatePoolTop] = null;
        }
        globalFrame.clear();
        pendingParamsStack.clear();
        pendingTunnelParamsStack.clear();
        nextFrameParams.clear();
        nextFrameTunnelParams.clear();
        tunnelStack.clear();
        tunnelStack.push(new HashMap<>());
        pendingParamsStack.push(new HashMap<>());
        currentlyEvaluatingVariables.clear();
        templateFrameStack.clear();
        capturingTemplateDepth = 0;
        templateContextNodeDepth = 0;
    }
}
