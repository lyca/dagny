// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * Package-private persistent Hash Array Mapped Trie (HAMT) nodes backing {@link MapItem}.
 */
sealed interface MapHamtNode
        permits MapHamtNode.EmptyNode, MapHamtNode.LeafNode, MapHamtNode.BitmapNode, MapHamtNode.CollisionNode {

    Sequence get(MapItem.ItemKey key, int hash, int shift);

    Sequence getByString(String keyStr, int hash, int shift);

    MapHamtNode put(MapItem.ItemKey key, Sequence value, int hash, int shift, boolean[] added);

    MapHamtNode remove(MapItem.ItemKey key, int hash, int shift, boolean[] removed);

    void collectEntries(Map<MapItem.ItemKey, Sequence> map);

    void forEach(BiConsumer<MapItem.ItemKey, Sequence> consumer);

    boolean entriesMatch(MapHamtNode otherRoot);

    int entriesHashCode();

    final class EmptyNode implements MapHamtNode {
        static final EmptyNode INSTANCE = new EmptyNode();

        private EmptyNode() {}

        @Override
        public Sequence get(MapItem.ItemKey key, int hash, int shift) {
            return null;
        }

        @Override
        public Sequence getByString(String keyStr, int hash, int shift) {
            return null;
        }

        @Override
        public MapHamtNode put(MapItem.ItemKey key, Sequence value, int hash, int shift, boolean[] added) {
            added[0] = true;
            return new LeafNode(key, value, hash);
        }

        @Override
        public MapHamtNode remove(MapItem.ItemKey key, int hash, int shift, boolean[] removed) {
            removed[0] = false;
            return this;
        }

        @Override
        public void collectEntries(Map<MapItem.ItemKey, Sequence> map) {}

        @Override
        public void forEach(BiConsumer<MapItem.ItemKey, Sequence> consumer) {}

        @Override
        public boolean entriesMatch(MapHamtNode otherRoot) {
            return true;
        }

        @Override
        public int entriesHashCode() {
            return 0;
        }
    }

    final class LeafNode implements MapHamtNode {
        final MapItem.ItemKey key;
        final Sequence value;
        final int hash;

        LeafNode(MapItem.ItemKey key, Sequence value, int hash) {
            this.key = key;
            this.value = value;
            this.hash = hash;
        }

        @Override
        public Sequence get(MapItem.ItemKey key, int hash, int shift) {
            if (this.hash == hash && this.key.equals(key)) {
                return this.value;
            }
            return null;
        }

        @Override
        public Sequence getByString(String keyStr, int hash, int shift) {
            if (this.hash == hash && MapItem.ItemKey.matchesString(this.key.item(), keyStr)) {
                return this.value;
            }
            return null;
        }

        @Override
        public MapHamtNode put(MapItem.ItemKey newKey, Sequence newValue, int newHash, int shift, boolean[] added) {
            if (this.hash == newHash && this.key.equals(newKey)) {
                added[0] = false;
                if (this.value == newValue) return this;
                return new LeafNode(newKey, newValue, newHash);
            }
            if (this.hash == newHash) {
                added[0] = true;
                return new CollisionNode(newHash, new LeafNode[]{this, new LeafNode(newKey, newValue, newHash)});
            }
            int maskThis = 1 << ((this.hash >>> shift) & 0x1F);
            BitmapNode bn = new BitmapNode(maskThis, new MapHamtNode[]{this});
            return bn.put(newKey, newValue, newHash, shift, added);
        }

        @Override
        public MapHamtNode remove(MapItem.ItemKey key, int hash, int shift, boolean[] removed) {
            if (this.hash == hash && this.key.equals(key)) {
                removed[0] = true;
                return EmptyNode.INSTANCE;
            }
            removed[0] = false;
            return this;
        }

        @Override
        public void collectEntries(Map<MapItem.ItemKey, Sequence> map) {
            map.put(key, value);
        }

        @Override
        public void forEach(BiConsumer<MapItem.ItemKey, Sequence> consumer) {
            consumer.accept(key, value);
        }

        @Override
        public boolean entriesMatch(MapHamtNode otherRoot) {
            Sequence otherVal = otherRoot.get(key, hash, 0);
            return otherVal != null && Objects.equals(value, otherVal);
        }

        @Override
        public int entriesHashCode() {
            return hash ^ Objects.hashCode(value);
        }
    }

    final class CollisionNode implements MapHamtNode {
        final int hash;
        final LeafNode[] leaves;

        CollisionNode(int hash, LeafNode[] leaves) {
            this.hash = hash;
            this.leaves = leaves;
        }

        @Override
        public Sequence get(MapItem.ItemKey key, int hash, int shift) {
            if (this.hash != hash) return null;
            for (LeafNode leaf : leaves) {
                if (leaf.key.equals(key)) {
                    return leaf.value;
                }
            }
            return null;
        }

        @Override
        public Sequence getByString(String keyStr, int hash, int shift) {
            if (this.hash != hash) return null;
            for (LeafNode leaf : leaves) {
                if (MapItem.ItemKey.matchesString(leaf.key.item(), keyStr)) {
                    return leaf.value;
                }
            }
            return null;
        }

        @Override
        public MapHamtNode put(MapItem.ItemKey newKey, Sequence newValue, int newHash, int shift, boolean[] added) {
            if (this.hash == newHash) {
                for (int i = 0; i < leaves.length; i++) {
                    if (leaves[i].key.equals(newKey)) {
                        added[0] = false;
                        if (leaves[i].value == newValue) return this;
                        LeafNode[] copy = leaves.clone();
                        copy[i] = new LeafNode(newKey, newValue, newHash);
                        return new CollisionNode(hash, copy);
                    }
                }
                added[0] = true;
                LeafNode[] newLeaves = new LeafNode[leaves.length + 1];
                System.arraycopy(leaves, 0, newLeaves, 0, leaves.length);
                newLeaves[leaves.length] = new LeafNode(newKey, newValue, newHash);
                return new CollisionNode(hash, newLeaves);
            }
            int maskThis = 1 << ((this.hash >>> shift) & 0x1F);
            BitmapNode bn = new BitmapNode(maskThis, new MapHamtNode[]{this});
            return bn.put(newKey, newValue, newHash, shift, added);
        }

        @Override
        public MapHamtNode remove(MapItem.ItemKey key, int hash, int shift, boolean[] removed) {
            if (this.hash != hash) {
                removed[0] = false;
                return this;
            }
            for (int i = 0; i < leaves.length; i++) {
                if (leaves[i].key.equals(key)) {
                    removed[0] = true;
                    if (leaves.length == 2) {
                        return leaves[1 - i];
                    }
                    LeafNode[] newLeaves = new LeafNode[leaves.length - 1];
                    System.arraycopy(leaves, 0, newLeaves, 0, i);
                    System.arraycopy(leaves, i + 1, newLeaves, i, leaves.length - 1 - i);
                    return new CollisionNode(hash, newLeaves);
                }
            }
            removed[0] = false;
            return this;
        }

        @Override
        public void collectEntries(Map<MapItem.ItemKey, Sequence> map) {
            for (LeafNode leaf : leaves) {
                map.put(leaf.key, leaf.value);
            }
        }

        @Override
        public void forEach(BiConsumer<MapItem.ItemKey, Sequence> consumer) {
            for (LeafNode leaf : leaves) {
                consumer.accept(leaf.key, leaf.value);
            }
        }

        @Override
        public boolean entriesMatch(MapHamtNode otherRoot) {
            for (LeafNode leaf : leaves) {
                if (!leaf.entriesMatch(otherRoot)) return false;
            }
            return true;
        }

        @Override
        public int entriesHashCode() {
            int h = 0;
            for (LeafNode leaf : leaves) {
                h += leaf.entriesHashCode();
            }
            return h;
        }
    }

    final class BitmapNode implements MapHamtNode {
        final int bitmap;
        final MapHamtNode[] children;

        BitmapNode(int bitmap, MapHamtNode[] children) {
            this.bitmap = bitmap;
            this.children = children;
        }

        @Override
        public Sequence get(MapItem.ItemKey key, int hash, int shift) {
            int mask = 1 << ((hash >>> shift) & 0x1F);
            if ((bitmap & mask) == 0) return null;
            int index = Integer.bitCount(bitmap & (mask - 1));
            return children[index].get(key, hash, shift + 5);
        }

        @Override
        public Sequence getByString(String keyStr, int hash, int shift) {
            int mask = 1 << ((hash >>> shift) & 0x1F);
            if ((bitmap & mask) == 0) return null;
            int index = Integer.bitCount(bitmap & (mask - 1));
            return children[index].getByString(keyStr, hash, shift + 5);
        }

        @Override
        public MapHamtNode put(MapItem.ItemKey newKey, Sequence newValue, int newHash, int shift, boolean[] added) {
            int mask = 1 << ((newHash >>> shift) & 0x1F);
            int index = Integer.bitCount(bitmap & (mask - 1));
            if ((bitmap & mask) == 0) {
                added[0] = true;
                MapHamtNode[] newChildren = new MapHamtNode[children.length + 1];
                System.arraycopy(children, 0, newChildren, 0, index);
                newChildren[index] = new LeafNode(newKey, newValue, newHash);
                System.arraycopy(children, index, newChildren, index + 1, children.length - index);
                return new BitmapNode(bitmap | mask, newChildren);
            }
            MapHamtNode child = children[index];
            MapHamtNode updated = child.put(newKey, newValue, newHash, shift + 5, added);
            if (updated == child) return this;
            MapHamtNode[] newChildren = children.clone();
            newChildren[index] = updated;
            return new BitmapNode(bitmap, newChildren);
        }

        @Override
        public MapHamtNode remove(MapItem.ItemKey key, int hash, int shift, boolean[] removed) {
            int mask = 1 << ((hash >>> shift) & 0x1F);
            if ((bitmap & mask) == 0) {
                removed[0] = false;
                return this;
            }
            int index = Integer.bitCount(bitmap & (mask - 1));
            MapHamtNode child = children[index];
            MapHamtNode updated = child.remove(key, hash, shift + 5, removed);
            if (!removed[0]) return this;
            if (updated == EmptyNode.INSTANCE) {
                if (children.length == 1) {
                    return EmptyNode.INSTANCE;
                }
                if (children.length == 2 && shift > 0) {
                    MapHamtNode other = children[1 - index];
                    if (other instanceof LeafNode singleLeaf) {
                        return singleLeaf;
                    }
                }
                MapHamtNode[] newChildren = new MapHamtNode[children.length - 1];
                System.arraycopy(children, 0, newChildren, 0, index);
                System.arraycopy(children, index + 1, newChildren, index, children.length - index - 1);
                return new BitmapNode(bitmap & ~mask, newChildren);
            }
            MapHamtNode[] newChildren = children.clone();
            newChildren[index] = updated;
            return new BitmapNode(bitmap, newChildren);
        }

        @Override
        public void collectEntries(Map<MapItem.ItemKey, Sequence> map) {
            for (MapHamtNode child : children) {
                child.collectEntries(map);
            }
        }

        @Override
        public void forEach(BiConsumer<MapItem.ItemKey, Sequence> consumer) {
            for (MapHamtNode child : children) {
                child.forEach(consumer);
            }
        }

        @Override
        public boolean entriesMatch(MapHamtNode otherRoot) {
            for (MapHamtNode child : children) {
                if (!child.entriesMatch(otherRoot)) return false;
            }
            return true;
        }

        @Override
        public int entriesHashCode() {
            int h = 0;
            for (MapHamtNode child : children) {
                h += child.entriesHashCode();
            }
            return h;
        }
    }
}
