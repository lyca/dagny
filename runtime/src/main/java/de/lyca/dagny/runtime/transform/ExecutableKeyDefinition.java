// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.Objects;

/**
 * Runtime wrapper binding a {@link KeyDefinition} with an {@code xsl:key} sequence constructor body
 * to its compiled JVM bytecode method on {@link CompiledStylesheet}.
 */
public final class ExecutableKeyDefinition implements KeyDefinition {

    private final int bodyIndex;
    private final KeyDefinition delegate;
    private volatile CompiledStylesheet compiled;

    public ExecutableKeyDefinition(int bodyIndex, KeyDefinition delegate) {
        this.bodyIndex = bodyIndex;
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
    }

    public int bodyIndex() {
        return bodyIndex;
    }

    public KeyDefinition delegate() {
        return delegate;
    }

    public void bind(CompiledStylesheet compiledStylesheet) {
        this.compiled = compiledStylesheet;
    }

    @Override
    public String name() {
        return delegate.name();
    }

    @Override
    public String match() {
        return delegate.match();
    }

    @Override
    public String use() {
        return delegate.use();
    }

    @Override
    public boolean composite() {
        return delegate.composite();
    }

    @Override
    public String collation() {
        return delegate.collation();
    }

    @Override
    public boolean hasSequenceConstructor() {
        return delegate.hasSequenceConstructor();
    }

    @Override
    public boolean matches(NodeStore store, int node, Controller ctrl) {
        return delegate.matches(store, node, ctrl);
    }

    @Override
    public boolean mayMatchNamespaceNode() {
        return delegate.mayMatchNamespaceNode();
    }

    @Override
    public byte targetNodeKind() {
        return delegate.targetNodeKind();
    }

    @Override
    public String targetNameUri() {
        return delegate.targetNameUri();
    }

    @Override
    public String targetLocalName() {
        return delegate.targetLocalName();
    }

    @Override
    public boolean isSimpleNameMatch() {
        return delegate.isSimpleNameMatch();
    }

    @Override
    public String simpleUseAttributeUri() {
        return bodyIndex >= 0 ? null : delegate.simpleUseAttributeUri();
    }

    @Override
    public String simpleUseAttributeLocalName() {
        return bodyIndex >= 0 ? null : delegate.simpleUseAttributeLocalName();
    }

    @Override
    public int resolveCompiledPatternIndex(CompiledStylesheet compiledStylesheet) {
        return delegate.resolveCompiledPatternIndex(compiledStylesheet);
    }

    @Override
    public int resolveCompiledUseXPathIndex(CompiledStylesheet compiledStylesheet) {
        return bodyIndex >= 0 ? -1 : delegate.resolveCompiledUseXPathIndex(compiledStylesheet);
    }

    @Override
    public int resolveCompiledUseBodyIndex(CompiledStylesheet compiledStylesheet) {
        if (bodyIndex >= 0 && compiledStylesheet != null
                && (this.compiled == null || this.compiled == compiledStylesheet)) {
            return bodyIndex;
        }
        return delegate.resolveCompiledUseBodyIndex(compiledStylesheet);
    }

    @Override
    public Sequence evaluateUse(NodeStore store, int node, Controller ctrl) {
        if (bodyIndex >= 0) {
            Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
            CompiledStylesheet target = this.compiled;
            if (target == null && effCtrl != null) {
                target = effCtrl.activeCompiledStylesheet();
            }
            if (target == null) {
                target = TransformRuntime.getActiveStylesheet();
            }
            if (target != null) {
                return target.invokeCompiledBody(bodyIndex, effCtrl, store, node);
            }
            return Sequence.empty();
        }
        return delegate.evaluateUse(store, node, ctrl);
    }
}
