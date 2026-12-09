// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import java.util.Comparator;

public interface Collation extends Comparator<String> {
    String uri();

    @Override
    int compare(String s1, String s2);

    default boolean equals(String s1, String s2) {
        if (s1 == null && s2 == null) return true;
        if (s1 == null || s2 == null) return false;
        return compare(s1, s2) == 0;
    }

    boolean contains(String source, String substring);
    boolean startsWith(String source, String prefix);
    boolean endsWith(String source, String suffix);
    String substringBefore(String source, String substring);
    String substringAfter(String source, String substring);
    int indexOf(String source, String substring);
    byte[] getCollationKey(String s);

    /**
     * Returns a hashable canonical key object for {@code s} consistent with {@link #equals(String, String)},
     * or {@code null} if this collation does not provide a hashable key.
     */
    default Object collationKey(String s) {
        return null;
    }
}
