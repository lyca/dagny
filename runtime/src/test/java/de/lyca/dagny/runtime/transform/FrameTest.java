// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FrameTest {

    @Test
    @DisplayName("Empty frame allocates zero slots and zero maps until written")
    void testEmptyFrameZeroAlloc() {
        Frame f = new Frame();
        assertThat(f.slotCapacity()).isZero();
        assertThat(f.hasAllocatedMaps()).isFalse();
        assertThat(f.getSlot(0)).isNull();
        assertThat(f.getSlot(-1)).isNull();
        assertThat(f.getVariable("x")).isNull();
        assertThat(f.hasVariable("x")).isFalse();
        assertThat(f.hasLocalVariable("x")).isFalse();
        assertThat(f.getParam("p")).isNull();
        assertThat(f.hasLocalParam("p")).isFalse();
        assertThat(f.getTunnelParam("t")).isNull();
        assertThat(f.getParameters()).isEmpty();
        assertThat(f.getNamedVariables()).isEmpty();
        assertThat(f.getTunnelParameters()).isEmpty();
        assertThat(f.allVariables()).isEmpty();
        assertThat(f.slotsSnapshot()).isEmpty();
        assertThat(f.hasAllocatedMaps()).isFalse();

        // clear() on empty frame is a no-op
        f.clear();
        assertThat(f.slotCapacity()).isZero();
        assertThat(f.hasAllocatedMaps()).isFalse();
    }

    @Test
    @DisplayName("Dynamic slot growth expands cleanly from empty slots")
    void testDynamicSlotGrowth() {
        Frame f = new Frame(null, 0);
        assertThat(f.slotCapacity()).isZero();

        f.setSlot(0, IntegerValue.of(10));
        assertThat(f.slotCapacity()).isEqualTo(4);
        assertThat(f.getSlot(0)).isEqualTo(IntegerValue.of(10));
        assertThat(f.hasAllocatedMaps()).isFalse();

        f.setSlot(3, IntegerValue.of(30));
        assertThat(f.slotCapacity()).isEqualTo(4);
        assertThat(f.getSlot(3)).isEqualTo(IntegerValue.of(30));

        // Doubles from 4 to 8
        f.setSlot(4, IntegerValue.of(40));
        assertThat(f.slotCapacity()).isEqualTo(8);
        assertThat(f.getSlot(0)).isEqualTo(IntegerValue.of(10));
        assertThat(f.getSlot(3)).isEqualTo(IntegerValue.of(30));
        assertThat(f.getSlot(4)).isEqualTo(IntegerValue.of(40));

        // Jump directly beyond 2x capacity
        f.setSlot(25, IntegerValue.of(250));
        assertThat(f.slotCapacity()).isEqualTo(26);
        assertThat(f.getSlot(25)).isEqualTo(IntegerValue.of(250));
        assertThat(f.getSlot(0)).isEqualTo(IntegerValue.of(10));

        // Direct jump from empty frame
        Frame f2 = new Frame();
        f2.setSlot(7, StringValue.of("seven"));
        assertThat(f2.slotCapacity()).isEqualTo(8);
        assertThat(f2.getSlot(7)).isEqualTo(StringValue.of("seven"));
    }

    @Test
    @DisplayName("Scope frames delegate slot reads to parent with zero local allocations")
    void testScopeFrameDelegationAndSnapshot() {
        Frame parent = new Frame(null, 2);
        parent.setSlot(0, StringValue.of("p0"));
        parent.setSlot(1, StringValue.of("p1"));

        Frame childScope = new Frame(parent, 0, true);
        assertThat(childScope.slotCapacity()).isZero();
        assertThat(childScope.hasAllocatedMaps()).isFalse();
        assertThat(childScope.getSlot(0)).isEqualTo(StringValue.of("p0"));
        assertThat(childScope.getSlot(1)).isEqualTo(StringValue.of("p1"));
        assertThat(childScope.getSlot(2)).isNull();

        Sequence[] snapEmptyChild = childScope.slotsSnapshot();
        assertThat(snapEmptyChild).containsExactly(StringValue.of("p0"), StringValue.of("p1"));

        // Write a local slot into child scope
        childScope.setSlot(1, StringValue.of("c1"));
        childScope.setSlot(2, StringValue.of("c2"));
        assertThat(childScope.getSlot(0)).isEqualTo(StringValue.of("p0"));
        assertThat(childScope.getSlot(1)).isEqualTo(StringValue.of("c1"));
        assertThat(childScope.getSlot(2)).isEqualTo(StringValue.of("c2"));
        assertThat(parent.getSlot(1)).isEqualTo(StringValue.of("p1"));

        Sequence[] snapMerged = childScope.slotsSnapshot();
        assertThat(snapMerged[0]).isEqualTo(StringValue.of("p0"));
        assertThat(snapMerged[1]).isEqualTo(StringValue.of("c1"));
        assertThat(snapMerged[2]).isEqualTo(StringValue.of("c2"));

        // Non-scope frame does NOT delegate slots to parent
        Frame callFrame = new Frame(parent, 0, false);
        assertThat(callFrame.getSlot(0)).isNull();
        assertThat(callFrame.slotsSnapshot()).isEmpty();
    }

    @Test
    @DisplayName("forClosure avoids over-allocation and preserves captured slots and variables")
    void testForClosure() {
        Frame emptyClosure = Frame.forClosure(null, new Sequence[0], Map.of(), 0);
        assertThat(emptyClosure.slotCapacity()).isZero();
        assertThat(emptyClosure.hasAllocatedMaps()).isFalse();

        Frame closure = Frame.forClosure(null, new Sequence[]{IntegerValue.of(1), IntegerValue.of(2)},
                Map.of("v", StringValue.of("captured")), 1);
        assertThat(closure.slotCapacity()).isEqualTo(2);
        assertThat(closure.getSlot(0)).isEqualTo(IntegerValue.of(1));
        assertThat(closure.getSlot(1)).isEqualTo(IntegerValue.of(2));
        assertThat(closure.getVariable("v")).isEqualTo(StringValue.of("captured"));
    }

    @Test
    @DisplayName("clear resets slots, named variables, and parameters")
    void testClear() {
        Frame f = new Frame(null, 2);
        f.setSlot(0, IntegerValue.of(1));
        f.setVariable("v", StringValue.of("val"));
        f.setParam("p", StringValue.of("pval"));

        f.clear();
        assertThat(f.getSlot(0)).isNull();
        assertThat(f.getVariable("v")).isNull();
        assertThat(f.getParam("p")).isNull();
        assertThat(f.getNamedVariables()).isEmpty();
        assertThat(f.getParameters()).isEmpty();
        assertThat(f.allVariables()).isEmpty();
    }

    @Test
    @DisplayName("allVariables merges parent and child chains lazily with shadowing")
    void testAllVariables() {
        Frame root = new Frame();
        Frame mid = new Frame(root);
        Frame leaf = new Frame(mid);
        assertThat(leaf.allVariables()).isEmpty();

        root.setVariable("a", StringValue.of("root-a"));
        root.setVariable("shared", StringValue.of("root-shared"));
        mid.setParam("p", IntegerValue.of(7));
        leaf.setVariable("shared", StringValue.of("leaf-shared"));

        Map<String, Sequence> all = leaf.allVariables();
        assertThat(all)
                .containsEntry("a", StringValue.of("root-a"))
                .containsEntry("p", IntegerValue.of(7))
                .containsEntry("shared", StringValue.of("leaf-shared"));
    }

    @Test
    @DisplayName("Tunnel parameters inherit lazily from parent and isolate on explicit map")
    void testTunnelParameterInheritance() {
        Frame root = new Frame();
        assertThat(root.hasAllocatedMaps()).isFalse();

        // Inheriting from null parent tunnel map keeps child zero-alloc
        Frame childNoTunnel = new Frame(root);
        assertThat(childNoTunnel.hasAllocatedMaps()).isFalse();
        assertThat(childNoTunnel.getTunnelParam("t")).isNull();

        // Setting tunnel on parent propagates to subsequent children
        root.setTunnelParam("t1", StringValue.of("v1"));
        Frame childInherits = new Frame(root);
        assertThat(childInherits.getTunnelParam("t1")).isEqualTo(StringValue.of("v1"));
        assertThat(childInherits.getTunnelParameters()).containsEntry("t1", StringValue.of("v1"));

        // Explicit empty tunnel map isolates child from parent tunnels
        Frame isolated = new Frame(root, 0, null, Map.of());
        assertThat(isolated.getTunnelParam("t1")).isNull();
        assertThat(isolated.getTunnelParameters()).isEmpty();
        assertThat(isolated.hasAllocatedMaps()).isFalse();
    }

    @Test
    @DisplayName("Controller default scope/template/frame pushes start with zero slots and zero maps")
    void testControllerDefaultFramePushesAreLazy() {
        Controller ctrl = new Controller();
        assertThat(ctrl.globalFrame().slotCapacity()).isZero();
        assertThat(ctrl.globalFrame().hasAllocatedMaps()).isFalse();

        Frame scope = ctrl.pushScopeFrame();
        assertThat(scope.slotCapacity()).isZero();
        assertThat(scope.hasAllocatedMaps()).isFalse();
        ctrl.popFrame();

        Frame tmpl = ctrl.pushTemplateFrame();
        assertThat(tmpl.slotCapacity()).isZero();
        assertThat(tmpl.hasAllocatedMaps()).isFalse();
        ctrl.popFrame();

        Frame plain = ctrl.pushFrame();
        assertThat(plain.slotCapacity()).isZero();
        assertThat(plain.hasAllocatedMaps()).isFalse();
        ctrl.popFrame();
    }

    @Test
    @DisplayName("IterateScope stores slot parameters unboxed without allocating named map")
    void testIterateScopeUnboxedSlots() {
        IterateRuntime.IterateScope scope = new IterateRuntime.IterateScope();
        assertThat(scope.slotCount()).isZero();
        assertThat(scope.hasNamedParamsMap()).isFalse();

        // Put more than initial capacity (4) slots and update existing slot in-place
        for (int i = 0; i < 6; i++) {
            scope.put(i * 2, "p" + i, IntegerValue.of(i));
        }
        assertThat(scope.slotCount()).isEqualTo(6);
        assertThat(scope.hasNamedParamsMap()).isFalse();

        // Update existing slot in-place (must not grow slotCount)
        scope.put(4, "p2", IntegerValue.of(42));
        assertThat(scope.slotCount()).isEqualTo(6);

        Frame frame = new Frame();
        scope.applyTo(frame);
        assertThat(frame.getSlot(0)).isEqualTo(IntegerValue.of(0));
        assertThat(frame.getSlot(2)).isEqualTo(IntegerValue.of(1));
        assertThat(frame.getSlot(4)).isEqualTo(IntegerValue.of(42));
        assertThat(frame.getSlot(10)).isEqualTo(IntegerValue.of(5));
        assertThat(frame.hasAllocatedMaps()).isFalse();

        // Named fallback lazily allocates map only when slotIndex < 0
        scope.put(-1, "dyn", StringValue.of("hello"));
        assertThat(scope.hasNamedParamsMap()).isTrue();
        scope.applyTo(frame);
        assertThat(frame.getVariable("dyn")).isEqualTo(StringValue.of("hello"));

        // reset clears slot count and named params
        scope.reset();
        assertThat(scope.slotCount()).isZero();
        Frame fresh = new Frame();
        scope.applyTo(fresh);
        assertThat(fresh.slotCapacity()).isZero();
        assertThat(fresh.hasAllocatedMaps()).isFalse();
    }

    @Test
    @DisplayName("Strict QName isolation for Frame parameters, local variables, and tunnel parameters")
    void testStrictQNameIsolation() {
        Frame f = new Frame();

        // Qualified param must never pollute unqualified local name or another namespace
        f.setParam("Q{urn:a}x", StringValue.of("from-a"));
        assertThat(f.getParam("Q{urn:a}x")).isEqualTo(StringValue.of("from-a"));
        assertThat(f.hasLocalParam("Q{urn:a}x")).isTrue();
        assertThat(f.getParam("x")).isNull();
        assertThat(f.hasLocalParam("x")).isFalse();
        assertThat(f.getParam("Q{}x")).isNull();
        assertThat(f.hasLocalParam("Q{}x")).isFalse();
        assertThat(f.getParam("Q{urn:b}x")).isNull();
        assertThat(f.hasLocalParam("Q{urn:b}x")).isFalse();

        // Unqualified param and Q{}x are equivalent, and isolated from qualified namespaces
        f.setParam("y", StringValue.of("plain-y"));
        assertThat(f.getParam("y")).isEqualTo(StringValue.of("plain-y"));
        assertThat(f.getParam("Q{}y")).isEqualTo(StringValue.of("plain-y"));
        assertThat(f.hasLocalParam("y")).isTrue();
        assertThat(f.hasLocalParam("Q{}y")).isTrue();
        assertThat(f.getParam("Q{urn:a}y")).isNull();
        assertThat(f.hasLocalParam("Q{urn:a}y")).isFalse();

        // Q{}z stored normalizes to unqualified z
        f.setParam("Q{}z", StringValue.of("empty-ns-z"));
        assertThat(f.getParam("z")).isEqualTo(StringValue.of("empty-ns-z"));
        assertThat(f.hasLocalParam("z")).isTrue();

        // Local variables: explicit EQName never falls back to unqualified local name or other namespace
        f.setVariable("x", StringValue.of("unqualified-var"));
        assertThat(f.hasLocalVariable("x")).isTrue();
        assertThat(f.hasLocalVariable("Q{}x")).isTrue();
        assertThat(f.hasLocalVariable("Q{urn:a}x")).isFalse();
        assertThat(f.hasLocalVariable("Q{urn:b}x")).isFalse();
        assertThat(f.getVariable("Q{urn:a}x")).isNull();

        f.setVariable("Q{urn:a}v", StringValue.of("ns-a-var"));
        assertThat(f.hasLocalVariable("Q{urn:a}v")).isTrue();
        assertThat(f.hasLocalVariable("Q{urn:b}v")).isFalse();
        assertThat(f.hasLocalVariable("v")).isFalse();
        assertThat(f.getVariable("Q{urn:b}v")).isNull();
        assertThat(f.getVariable("v")).isNull();

        // Tunnel parameters: strict QName isolation
        f.setTunnelParam("Q{urn:a}t", StringValue.of("tunnel-a"));
        assertThat(f.getTunnelParam("Q{urn:a}t")).isEqualTo(StringValue.of("tunnel-a"));
        assertThat(f.getTunnelParam("Q{urn:b}t")).isNull();
        assertThat(f.getTunnelParam("t")).isNull();
    }
}
