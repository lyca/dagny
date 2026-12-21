// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MapHamtCollisionTest {

    // Known colliding Java 32-bit String hashes
    private static final String C2_A = "Aa";
    private static final String C2_B = "BB";
    private static final String C4_1 = "AaAa";
    private static final String C4_2 = "AaBB";
    private static final String C4_3 = "BBAa";
    private static final String C4_4 = "BBBB";

    @Test
    void collisionNodePutGetGetByStringUpdateAndPromoteToBitmap() {
        assertThat(C2_A.hashCode()).isEqualTo(C2_B.hashCode());
        assertThat(C4_1.hashCode())
                .isEqualTo(C4_2.hashCode())
                .isEqualTo(C4_3.hashCode())
                .isEqualTo(C4_4.hashCode());

        // Build a 2-element CollisionNode as root
        Sequence v1 = IntegerValue.of(1);
        Sequence v2 = IntegerValue.of(2);
        MapItem m2 = MapItem.EMPTY
                .put(StringValue.of(C4_1), v1)
                .put(StringValue.of(C4_2), v2);
        assertThat(m2.mapSize()).isEqualTo(2);

        // getByString hit & miss (same hash absent, different hash absent)
        assertThat(m2.getByString(C4_1)).isEqualTo(v1);
        assertThat(m2.getByString(C4_2)).isEqualTo(v2);
        assertThat(m2.getByString(C4_3).isEmpty()).isTrue();
        assertThat(m2.getByString("other-hash").isEmpty()).isTrue();

        // get(ItemKey) via UntypedAtomic (bypasses StringValue fast path)
        assertThat(m2.get(UntypedAtomic.of(C4_1))).isEqualTo(v1);
        assertThat(m2.get(UntypedAtomic.of(C4_2))).isEqualTo(v2);
        assertThat(m2.get(UntypedAtomic.of(C4_3)).isEmpty()).isTrue();
        assertThat(m2.get(UntypedAtomic.of("other-hash")).isEmpty()).isTrue();

        // Update existing key with identical value reference (returns same node) and new value
        MapItem sameVal = m2.put(StringValue.of(C4_1), v1);
        assertThat(sameVal.mapSize()).isEqualTo(2);
        assertThat(sameVal.getByString(C4_1)).isEqualTo(v1);

        MapItem updated = m2.put(StringValue.of(C4_1), IntegerValue.of(10));
        assertThat(updated.mapSize()).isEqualTo(2);
        assertThat(updated.getByString(C4_1)).isEqualTo(IntegerValue.of(10));
        assertThat(m2.getByString(C4_1)).isEqualTo(v1); // immutability preserved

        // Insert 3rd and 4th colliding keys
        MapItem m4 = updated
                .put(StringValue.of(C4_3), IntegerValue.of(3))
                .put(StringValue.of(C4_4), IntegerValue.of(4));
        assertThat(m4.mapSize()).isEqualTo(4);
        assertThat(m4.get(UntypedAtomic.of(C4_3))).isEqualTo(IntegerValue.of(3));
        assertThat(m4.getByString(C4_4)).isEqualTo(IntegerValue.of(4));

        // Promote root CollisionNode into a BitmapNode by inserting a different-hash key
        MapItem promoted = m4
                .put(StringValue.of("non-colliding"), StringValue.of("ok"))
                .put(StringValue.of(C2_A), StringValue.of("two-a"))
                .put(StringValue.of(C2_B), StringValue.of("two-b"));
        assertThat(promoted.mapSize()).isEqualTo(7);
        assertThat(promoted.getByString("non-colliding")).isEqualTo(StringValue.of("ok"));
        assertThat(promoted.getByString(C4_4)).isEqualTo(IntegerValue.of(4));
        assertThat(promoted.get(UntypedAtomic.of(C2_A))).isEqualTo(StringValue.of("two-a"));
        assertThat(promoted.get(UntypedAtomic.of(C2_B))).isEqualTo(StringValue.of("two-b"));
    }

    @Test
    void collisionNodeRemoveShrinkAndFallbackToLeaf() {
        MapItem m3 = MapItem.EMPTY
                .put(StringValue.of(C4_1), IntegerValue.of(1))
                .put(StringValue.of(C4_2), IntegerValue.of(2))
                .put(StringValue.of(C4_3), IntegerValue.of(3));

        // Removing non-existent key with different hash or same hash is a no-op
        assertThat(m3.remove(StringValue.of("diff-hash"))).isSameAs(m3);
        assertThat(m3.remove(StringValue.of(C4_4))).isSameAs(m3);

        // Remove middle key (3 -> 2 still CollisionNode)
        MapItem m2 = m3.remove(StringValue.of(C4_2));
        assertThat(m2.mapSize()).isEqualTo(2);
        assertThat(m2.contains(StringValue.of(C4_2))).isFalse();
        assertThat(m2.getByString(C4_1)).isEqualTo(IntegerValue.of(1));
        assertThat(m2.getByString(C4_3)).isEqualTo(IntegerValue.of(3));

        // Remove index 0 from 2-leaf CollisionNode -> collapses to LeafNode(C4_3)
        MapItem m1FromFirst = m2.remove(StringValue.of(C4_1));
        assertThat(m1FromFirst.mapSize()).isEqualTo(1);
        assertThat(m1FromFirst.getByString(C4_3)).isEqualTo(IntegerValue.of(3));
        assertThat(m1FromFirst.contains(StringValue.of(C4_1))).isFalse();

        // Remove index 1 from 2-leaf CollisionNode -> collapses to LeafNode(C4_1)
        MapItem m1FromSecond = m2.remove(StringValue.of(C4_3));
        assertThat(m1FromSecond.mapSize()).isEqualTo(1);
        assertThat(m1FromSecond.getByString(C4_1)).isEqualTo(IntegerValue.of(1));
        assertThat(m1FromSecond.contains(StringValue.of(C4_3))).isFalse();

        // Removing last remaining key yields empty map
        MapItem empty = m1FromSecond.remove(StringValue.of(C4_1));
        assertThat(empty.isEmptyMap()).isTrue();
    }

    @Test
    void collisionNodeCollectEntriesForEachEqualsAndHashCode() {
        MapItem a = MapItem.EMPTY
                .put(StringValue.of(C4_1), IntegerValue.of(1))
                .put(StringValue.of(C4_2), IntegerValue.of(2))
                .put(StringValue.of(C4_3), IntegerValue.of(3));

        // Same entries in reverse insertion order (uncached HAMT comparison)
        MapItem b = MapItem.EMPTY
                .put(StringValue.of(C4_3), IntegerValue.of(3))
                .put(StringValue.of(C4_2), IntegerValue.of(2))
                .put(StringValue.of(C4_1), IntegerValue.of(1));

        MapItem diffVal = b.put(StringValue.of(C4_2), IntegerValue.of(99));
        MapItem diffKey = MapItem.EMPTY
                .put(StringValue.of(C4_1), IntegerValue.of(1))
                .put(StringValue.of(C4_2), IntegerValue.of(2))
                .put(StringValue.of(C4_4), IntegerValue.of(3));

        // Uncached entriesMatch & entriesHashCode directly on CollisionNode
        assertThat(a.equals(b)).isTrue();
        assertThat(a.hashCode()).isEqualTo(b.hashCode());
        assertThat(a.equals(diffVal)).isFalse();
        assertThat(a.equals(diffKey)).isFalse();

        // forEachEntry traversal across CollisionNode
        Map<String, Sequence> visited = new LinkedHashMap<>();
        a.forEachEntry((k, v) -> visited.put(k.item().stringValue(), v));
        assertThat(visited).containsOnlyKeys(C4_1, C4_2, C4_3);

        // collectEntries materialization via getEntries() / asMap()
        assertThat(a.getEntries()).hasSize(3);
        assertThat(a.asMap()).containsEntry(StringValue.of(C4_1), IntegerValue.of(1))
                .containsEntry(StringValue.of(C4_2), IntegerValue.of(2))
                .containsEntry(StringValue.of(C4_3), IntegerValue.of(3));

        // Also verify CollisionNode nested inside BitmapNode
        MapItem nestedA = a.put(StringValue.of("extra"), StringValue.of("x"));
        MapItem nestedB = b.put(StringValue.of("extra"), StringValue.of("x"));
        MapItem nestedDiff = nestedB.put(StringValue.of(C4_3), IntegerValue.of(777));
        assertThat(nestedA.equals(nestedB)).isTrue();
        assertThat(nestedA.hashCode()).isEqualTo(nestedB.hashCode());
        assertThat(nestedA.equals(nestedDiff)).isFalse();
        assertThat(nestedA.remove(StringValue.of(C4_1)).mapSize()).isEqualTo(3);
    }
}
