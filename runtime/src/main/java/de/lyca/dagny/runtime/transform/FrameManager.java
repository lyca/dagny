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
    private final Deque<Frame> frames = new ArrayDeque<>(4);
    private Frame[] scopePool;
    private int scopePoolTop;
    private Frame[] templatePool;
    private int templatePoolTop;
    private Deque<Map<String, Sequence>> pendingParamsStack;
    private Deque<Map<String, Sequence>> pendingTunnelParamsStack;
    private Map<String, Sequence> nextFrameParams;
    private Map<String, Sequence> nextFrameTunnelParams;
    private Deque<Map<String, Sequence>> tunnelStack;
    private LinkedHashSet<String> currentlyEvaluatingVariables;
    private Deque<TemplateFrame> templateFrameStack;
    private int capturingTemplateDepth;
    private int[] templateContextNodeStack;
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
    }

    private Deque<Map<String, Sequence>> ensureTunnelStack() {
        if (tunnelStack == null) {
            tunnelStack = new ArrayDeque<>(4);
            tunnelStack.push(new HashMap<>(4));
        }
        return tunnelStack;
    }

    private Deque<Map<String, Sequence>> ensurePendingParamsStack() {
        if (pendingParamsStack == null) {
            pendingParamsStack = new ArrayDeque<>(4);
            pendingParamsStack.push(new HashMap<>(4));
        }
        return pendingParamsStack;
    }

    private Deque<Map<String, Sequence>> ensurePendingTunnelParamsStack() {
        if (pendingTunnelParamsStack == null) {
            pendingTunnelParamsStack = new ArrayDeque<>(4);
        }
        return pendingTunnelParamsStack;
    }

    private Deque<TemplateFrame> ensureTemplateFrameStack() {
        if (templateFrameStack == null) {
            templateFrameStack = new ArrayDeque<>(4);
        }
        return templateFrameStack;
    }

    public Frame globalFrame() { return globalFrame; }
    public Frame currentFrame() { return frames.peek(); }
    public int frameCount() { return frames.size(); }
    public Deque<Frame> frames() { return frames; }
    public Deque<Map<String, Sequence>> tunnelStack() { return ensureTunnelStack(); }
    public boolean hasTunnelStack() { return tunnelStack != null; }
    public int tunnelDepth() { return tunnelStack != null ? tunnelStack.size() : 1; }
    public Deque<Map<String, Sequence>> pendingParamsStack() { return ensurePendingParamsStack(); }
    public int pendingParamsDepth() { return pendingParamsStack != null ? pendingParamsStack.size() : 1; }
    public Deque<Map<String, Sequence>> pendingTunnelParamsStack() { return ensurePendingTunnelParamsStack(); }
    public int pendingTunnelParamsDepth() { return pendingTunnelParamsStack != null ? pendingTunnelParamsStack.size() : 0; }
    public LinkedHashSet<String> currentlyEvaluatingVariables() {
        if (currentlyEvaluatingVariables == null) currentlyEvaluatingVariables = new LinkedHashSet<>(4);
        return currentlyEvaluatingVariables;
    }
    public boolean isVariableEvaluating(String name) {
        return name != null && currentlyEvaluatingVariables != null && currentlyEvaluatingVariables.contains(name);
    }
    public void finishEvaluatingVariable(String name) {
        if (currentlyEvaluatingVariables != null) currentlyEvaluatingVariables.remove(name);
    }
    public String currentlyEvaluatingVariable() {
        return (currentlyEvaluatingVariables != null && !currentlyEvaluatingVariables.isEmpty())
                ? currentlyEvaluatingVariables.getLast() : null;
    }
    public Deque<TemplateFrame> templateFrameStack() { return ensureTemplateFrameStack(); }
    public boolean hasTemplateFrames() { return templateFrameStack != null && !templateFrameStack.isEmpty(); }
    public int templateFrameDepth() { return templateFrameStack != null ? templateFrameStack.size() : 0; }

    public void pushTemplateFrameEntry(TemplateFrame frame) {
        ensureTemplateFrameStack().push(frame);
        if (frame != null && frame.outputItems() != null) {
            capturingTemplateDepth++;
        }
    }

    public TemplateFrame popTemplateFrameEntry() {
        if (templateFrameStack == null || templateFrameStack.isEmpty()) return null;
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
        if (templateContextNodeStack == null) {
            templateContextNodeStack = new int[8];
        } else if (templateContextNodeDepth == templateContextNodeStack.length) {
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
                if (scopePool == null) scopePool = new Frame[SCOPE_POOL_LIMIT];
                scopePool[scopePoolTop++] = popped;
            }
        }
        if (onPopScope != null) onPopScope.run();
    }

    public Frame pushTemplateFrame(int slotCapacity) {
        boolean hasNextParams = nextFrameParams != null && !nextFrameParams.isEmpty();
        boolean hasNextTunnels = nextFrameTunnelParams != null && !nextFrameTunnelParams.isEmpty();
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
                if (templatePool == null) templatePool = new Frame[SCOPE_POOL_LIMIT];
                templatePool[templatePoolTop++] = popped;
            }
        }
    }

    public Frame pushFrame(int slotCapacity) {
        boolean hasNextParams = nextFrameParams != null && !nextFrameParams.isEmpty();
        Map<String, Sequence> initialParams = hasNextParams ? new HashMap<>(nextFrameParams) : null;
        if (hasNextParams) nextFrameParams.clear();
        boolean hasNextTunnels = nextFrameTunnelParams != null && !nextFrameTunnelParams.isEmpty();
        Map<String, Sequence> tunnelParams = hasNextTunnels ? new HashMap<>(nextFrameTunnelParams) : null;
        if (hasNextTunnels) nextFrameTunnelParams.clear();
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
    public void passParam(String name, Sequence value) {
        if (nextFrameParams == null) nextFrameParams = new HashMap<>(4);
        nextFrameParams.put(name, value);
    }
    public void passTunnelParam(String name, Sequence value) {
        if (nextFrameTunnelParams == null) nextFrameTunnelParams = new HashMap<>(4);
        nextFrameTunnelParams.put(name, value);
    }

    public void pushPendingParams() {
        ensurePendingParamsStack().push(new HashMap<>(4));
        ensurePendingTunnelParamsStack().push(new HashMap<>(4));
    }

    public void popPendingParams() {
        if (pendingParamsStack != null && !pendingParamsStack.isEmpty()) pendingParamsStack.pop();
        if (pendingTunnelParamsStack != null && !pendingTunnelParamsStack.isEmpty()) pendingTunnelParamsStack.pop();
    }

    public void rollbackTo(int frameDepth, int templateFrameDepth, int templateContextNodeDepth,
                           int tunnelDepth, int pendingParamsDepth, int pendingTunnelParamsDepth) {
        while (frames.size() > frameDepth && frames.size() > 1) popFrame();
        if (templateFrameStack != null) while (templateFrameStack.size() > templateFrameDepth) popTemplateFrameEntry();
        if (this.templateContextNodeDepth > templateContextNodeDepth) {
            this.templateContextNodeDepth = templateContextNodeDepth;
        }
        if (tunnelStack != null) while (tunnelStack.size() > tunnelDepth) tunnelStack.pop();
        if (pendingParamsStack != null) while (pendingParamsStack.size() > pendingParamsDepth) pendingParamsStack.pop();
        if (pendingTunnelParamsStack != null) while (pendingTunnelParamsStack.size() > pendingTunnelParamsDepth) pendingTunnelParamsStack.pop();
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
        if (pendingParamsStack != null) {
            pendingParamsStack.clear();
            pendingParamsStack.push(new HashMap<>(4));
        }
        if (pendingTunnelParamsStack != null) pendingTunnelParamsStack.clear();
        if (nextFrameParams != null) nextFrameParams.clear();
        if (nextFrameTunnelParams != null) nextFrameTunnelParams.clear();
        if (tunnelStack != null) {
            tunnelStack.clear();
            tunnelStack.push(new HashMap<>(4));
        }
        if (currentlyEvaluatingVariables != null) currentlyEvaluatingVariables.clear();
        if (templateFrameStack != null) templateFrameStack.clear();
        capturingTemplateDepth = 0;
        templateContextNodeDepth = 0;
    }
}
