// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

/**
 * Allocation-minimal stable primitive {@code int} index sorter avoiding {@link Integer} boxing.
 */
public final class StableIntSort {

    private static final int INSERTION_SORT_THRESHOLD = 24;

    @FunctionalInterface
    public interface IntComparator {
        int compare(int indexA, int indexB);
    }

    private StableIntSort() {}

    /**
     * Returns an array of indices {@code [0..n-1]} stably sorted according to {@code comparator}.
     */
    public static int[] sortedIndices(int n, IntComparator comparator) {
        int[] indices = new int[n];
        for (int i = 0; i < n; i++) {
            indices[i] = i;
        }
        if (n <= 1) {
            return indices;
        }
        if (n <= INSERTION_SORT_THRESHOLD) {
            insertionSort(indices, 0, n, comparator);
            return indices;
        }
        int[] aux = indices.clone();
        mergeSort(aux, indices, 0, n, comparator);
        return indices;
    }

    private static void mergeSort(int[] src, int[] dest, int low, int high, IntComparator comparator) {
        int length = high - low;
        if (length <= INSERTION_SORT_THRESHOLD) {
            insertionSort(dest, low, high, comparator);
            return;
        }
        int mid = (low + high) >>> 1;
        mergeSort(dest, src, low, mid, comparator);
        mergeSort(dest, src, mid, high, comparator);

        if (comparator.compare(src[mid - 1], src[mid]) <= 0) {
            System.arraycopy(src, low, dest, low, length);
            return;
        }

        for (int i = low, p = low, q = mid; i < high; i++) {
            if (q >= high || (p < mid && comparator.compare(src[p], src[q]) <= 0)) {
                dest[i] = src[p++];
            } else {
                dest[i] = src[q++];
            }
        }
    }

    private static void insertionSort(int[] a, int low, int high, IntComparator comparator) {
        for (int i = low + 1; i < high; i++) {
            int val = a[i];
            int j = i - 1;
            while (j >= low && comparator.compare(a[j], val) > 0) {
                a[j + 1] = a[j];
                j--;
            }
            a[j + 1] = val;
        }
    }
}
