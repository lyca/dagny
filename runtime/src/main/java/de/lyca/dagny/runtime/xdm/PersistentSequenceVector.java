// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.RandomAccess;

/**
 * Persistent 32-way bitmapped vector trie with a tail buffer (after Clojure's {@code PersistentVector})
 * backing {@link ArrayItem}. Provides O(1) amortized {@code append} and {@code popLast},
 * O(log32 N) {@code get} and {@code set}, and zero-copy {@link #asList()} views.
 */
final class PersistentSequenceVector implements Iterable<Sequence> {

    private static final int BRANCH_FACTOR = 32;
    private static final int BITS = 5;
    private static final int MASK = 0x1F;
    private static final Node EMPTY_NODE = new Node(null, new Object[BRANCH_FACTOR]);

    static final PersistentSequenceVector EMPTY =
            new PersistentSequenceVector(0, BITS, EMPTY_NODE, new Object[0]);

    private final int size;
    private final int shift;
    private final Node root;
    private final Object[] tail;

    private PersistentSequenceVector(int size, int shift, Node root, Object[] tail) {
        this.size = size;
        this.shift = shift;
        this.root = root;
        this.tail = tail;
    }

    static PersistentSequenceVector of(Sequence... elements) {
        if (elements == null || elements.length == 0) {
            return EMPTY;
        }
        if (elements.length <= BRANCH_FACTOR) {
            Object[] t = new Object[elements.length];
            for (int i = 0; i < elements.length; i++) {
                t[i] = normalize(elements[i]);
            }
            return new PersistentSequenceVector(elements.length, BITS, EMPTY_NODE, t);
        }
        Builder builder = new Builder();
        for (Sequence element : elements) {
            builder.add(element);
        }
        return builder.build();
    }

    static PersistentSequenceVector fromList(List<Sequence> list) {
        if (list == null || list.isEmpty()) {
            return EMPTY;
        }
        int n = list.size();
        if (n <= BRANCH_FACTOR) {
            Object[] t = new Object[n];
            for (int i = 0; i < n; i++) {
                t[i] = normalize(list.get(i));
            }
            return new PersistentSequenceVector(n, BITS, EMPTY_NODE, t);
        }
        Builder builder = new Builder();
        for (Sequence element : list) {
            builder.add(element);
        }
        return builder.build();
    }

    static PersistentSequenceVector ofItems(Sequence sequence) {
        if (sequence == null || sequence.isEmpty()) {
            return EMPTY;
        }
        Builder builder = new Builder();
        SequenceIterator it = sequence.iterate();
        while (it.hasNext()) {
            builder.add(it.next());
        }
        return builder.build();
    }

    int size() {
        return size;
    }

    boolean isEmpty() {
        return size == 0;
    }

    Sequence get(int index) {
        Objects.checkIndex(index, size);
        if (index >= tailOffset(size)) {
            return (Sequence) tail[index & MASK];
        }
        Node node = root;
        for (int level = shift; level > 0; level -= BITS) {
            node = (Node) node.array[(index >>> level) & MASK];
        }
        return (Sequence) node.array[index & MASK];
    }

    PersistentSequenceVector set(int index, Sequence elem) {
        Objects.checkIndex(index, size);
        Sequence val = normalize(elem);
        if (index >= tailOffset(size)) {
            Object[] newTail = tail.clone();
            newTail[index & MASK] = val;
            return new PersistentSequenceVector(size, shift, root, newTail);
        }
        Node newRoot = doAssoc(shift, root, index, val);
        return new PersistentSequenceVector(size, shift, newRoot, tail);
    }

    PersistentSequenceVector append(Sequence elem) {
        Sequence val = normalize(elem);
        int tailOff = tailOffset(size);
        if (size - tailOff < BRANCH_FACTOR) {
            Object[] newTail = new Object[tail.length + 1];
            System.arraycopy(tail, 0, newTail, 0, tail.length);
            newTail[tail.length] = val;
            return new PersistentSequenceVector(size + 1, shift, root, newTail);
        }
        Node tailNode = new Node(null, tail);
        int newShift = shift;
        Node newRoot;
        if ((size >>> BITS) > (1 << shift)) {
            Object[] arr = new Object[BRANCH_FACTOR];
            arr[0] = root;
            arr[1] = newPath(null, shift, tailNode);
            newRoot = new Node(null, arr);
            newShift += BITS;
        } else {
            newRoot = pushTail(null, shift, size, root, tailNode);
        }
        return new PersistentSequenceVector(size + 1, newShift, newRoot, new Object[]{val});
    }

    PersistentSequenceVector popLast() {
        if (size == 0) {
            throw new IllegalStateException("Cannot pop from empty vector");
        }
        if (size == 1) {
            return EMPTY;
        }
        if (size - tailOffset(size) > 1) {
            Object[] newTail = Arrays.copyOf(tail, tail.length - 1);
            return new PersistentSequenceVector(size - 1, shift, root, newTail);
        }
        Object[] newTail = arrayFor(size - 2);
        Node newRoot = popTail(shift, root);
        int newShift = shift;
        if (newRoot == null) {
            newRoot = EMPTY_NODE;
        }
        if (shift > BITS && newRoot.array[1] == null) {
            newRoot = (Node) newRoot.array[0];
            newShift -= BITS;
        }
        return new PersistentSequenceVector(size - 1, newShift, newRoot, newTail);
    }

    PersistentSequenceVector insertAt(int index, Sequence elem) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", size: " + size);
        }
        if (index == size) {
            return append(elem);
        }
        Builder builder = new Builder();
        Iterator<Sequence> it = iterator();
        for (int i = 0; i < index; i++) {
            builder.add(it.next());
        }
        builder.add(elem);
        while (it.hasNext()) {
            builder.add(it.next());
        }
        return builder.build();
    }

    PersistentSequenceVector removeAt(int index) {
        Objects.checkIndex(index, size);
        if (index == size - 1) {
            return popLast();
        }
        Builder builder = new Builder();
        Iterator<Sequence> it = iterator();
        for (int i = 0; i < index; i++) {
            builder.add(it.next());
        }
        it.next();
        while (it.hasNext()) {
            builder.add(it.next());
        }
        return builder.build();
    }

    PersistentSequenceVector subvector(int start, int end) {
        Objects.checkFromToIndex(start, end, size);
        if (start == end) {
            return EMPTY;
        }
        if (start == 0 && end == size) {
            return this;
        }
        Builder builder = new Builder();
        int i = start;
        while (i < end) {
            Object[] chunk = arrayFor(i);
            int offset = i & MASK;
            int take = Math.min(chunk.length - offset, end - i);
            for (int k = 0; k < take; k++) {
                builder.add((Sequence) chunk[offset + k]);
            }
            i += take;
        }
        return builder.build();
    }

    List<Sequence> asList() {
        if (size == 0) {
            return Collections.emptyList();
        }
        return new VectorListView(this);
    }

    @Override
    public Iterator<Sequence> iterator() {
        if (size == 0) {
            return Collections.emptyIterator();
        }
        return new Iterator<>() {
            private int index = 0;
            private Object[] currentArray = arrayFor(0);
            private int base = 0;

            @Override
            public boolean hasNext() {
                return index < size;
            }

            @Override
            public Sequence next() {
                if (index >= size) {
                    throw new NoSuchElementException();
                }
                if (index - base == BRANCH_FACTOR) {
                    currentArray = arrayFor(index);
                    base = index;
                }
                return (Sequence) currentArray[index++ & MASK];
            }
        };
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PersistentSequenceVector other)) return false;
        if (this.size != other.size) return false;
        if (this.size == 0) return true;
        Iterator<Sequence> it1 = this.iterator();
        Iterator<Sequence> it2 = other.iterator();
        while (it1.hasNext()) {
            if (!Objects.equals(it1.next(), it2.next())) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int hashCode() {
        int h = 1;
        for (Sequence s : this) {
            h = 31 * h + (s != null ? s.hashCode() : 0);
        }
        return h;
    }

    private Object[] arrayFor(int index) {
        if (index >= tailOffset(size)) {
            return tail;
        }
        Node node = root;
        for (int level = shift; level > 0; level -= BITS) {
            node = (Node) node.array[(index >>> level) & MASK];
        }
        return node.array;
    }

    private Node popTail(int level, Node node) {
        int subidx = ((size - 2) >>> level) & MASK;
        if (level > BITS) {
            Node newChild = popTail(level - BITS, (Node) node.array[subidx]);
            if (newChild == null && subidx == 0) {
                return null;
            }
            Object[] arr = node.array.clone();
            arr[subidx] = newChild;
            return new Node(null, arr);
        } else if (subidx == 0) {
            return null;
        } else {
            Object[] arr = node.array.clone();
            arr[subidx] = null;
            return new Node(null, arr);
        }
    }

    private static Sequence normalize(Sequence elem) {
        return elem != null ? elem : EmptySequence.INSTANCE;
    }

    private static int tailOffset(int size) {
        return size < BRANCH_FACTOR ? 0 : ((size - 1) >>> BITS) << BITS;
    }

    private static Node doAssoc(int level, Node node, int index, Sequence elem) {
        Object[] arr = node.array.clone();
        if (level == 0) {
            arr[index & MASK] = elem;
        } else {
            int subidx = (index >>> level) & MASK;
            arr[subidx] = doAssoc(level - BITS, (Node) arr[subidx], index, elem);
        }
        return new Node(null, arr);
    }

    private static Node pushTail(EditToken edit, int level, int size, Node parent, Node tailNode) {
        int subidx = ((size - 1) >>> level) & MASK;
        Node ret = ensureEditable(parent, edit);
        Object nodeToInsert;
        if (level == BITS) {
            nodeToInsert = tailNode;
        } else {
            Node child = (Node) parent.array[subidx];
            nodeToInsert = child != null
                    ? pushTail(edit, level - BITS, size, child, tailNode)
                    : newPath(edit, level - BITS, tailNode);
        }
        ret.array[subidx] = nodeToInsert;
        return ret;
    }

    private static Node newPath(EditToken edit, int level, Node node) {
        if (level == 0) {
            return node;
        }
        Object[] arr = new Object[BRANCH_FACTOR];
        arr[0] = newPath(edit, level - BITS, node);
        return new Node(edit, arr);
    }

    private static Node ensureEditable(Node node, EditToken edit) {
        if (edit != null && node.edit == edit) {
            return node;
        }
        return new Node(edit, node.array.clone());
    }

    private static final class EditToken {
        boolean active = true;
    }

    private static final class Node {
        final EditToken edit;
        final Object[] array;

        Node(EditToken edit, Object[] array) {
            this.edit = edit;
            this.array = array;
        }
    }

    private static final class VectorListView extends AbstractList<Sequence> implements RandomAccess {
        private final PersistentSequenceVector vec;

        VectorListView(PersistentSequenceVector vec) {
            this.vec = vec;
        }

        @Override
        public Sequence get(int index) {
            return vec.get(index);
        }

        @Override
        public int size() {
            return vec.size();
        }

        @Override
        public Iterator<Sequence> iterator() {
            return vec.iterator();
        }
    }

    static final class Builder {
        private final EditToken token = new EditToken();
        private int size = 0;
        private int shift = BITS;
        private Node root = EMPTY_NODE;
        private Object[] tail = new Object[BRANCH_FACTOR];
        private int tailLen = 0;

        void add(Sequence elem) {
            if (!token.active) {
                throw new IllegalStateException("Builder has already been built");
            }
            Sequence val = normalize(elem);
            if (tailLen < BRANCH_FACTOR) {
                tail[tailLen++] = val;
                size++;
                return;
            }
            Node tailNode = new Node(token, tail);
            tail = new Object[BRANCH_FACTOR];
            tail[0] = val;
            tailLen = 1;
            if ((size >>> BITS) > (1 << shift)) {
                Object[] arr = new Object[BRANCH_FACTOR];
                arr[0] = root;
                arr[1] = newPath(token, shift, tailNode);
                root = new Node(token, arr);
                shift += BITS;
            } else {
                root = pushTail(token, shift, size, root, tailNode);
            }
            size++;
        }

        PersistentSequenceVector build() {
            if (!token.active) {
                throw new IllegalStateException("Builder has already been built");
            }
            token.active = false;
            if (size == 0) {
                return EMPTY;
            }
            Object[] finalTail = tailLen == BRANCH_FACTOR ? tail : Arrays.copyOf(tail, tailLen);
            return new PersistentSequenceVector(size, shift, root, finalTail);
        }
    }
}
