// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import java.util.Arrays;

public record CollationKeyWrapper(Collation collation, String rawString, String normalizedKey) {
    public static CollationKeyWrapper of(String raw, Collation collation) {
        if (raw == null) {
            return new CollationKeyWrapper(collation, "", "");
        }
        if (collation instanceof HtmlAsciiCaseInsensitiveCollation) {
            return new CollationKeyWrapper(collation, raw, HtmlAsciiCaseInsensitiveCollation.foldAscii(raw));
        }
        return new CollationKeyWrapper(collation, raw, null);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CollationKeyWrapper other)) return false;
        if (normalizedKey != null && other.normalizedKey != null) {
            return normalizedKey.equals(other.normalizedKey);
        }
        return collation.compare(rawString, other.rawString) == 0;
    }

    @Override
    public int hashCode() {
        if (normalizedKey != null) {
            return normalizedKey.hashCode();
        }
        return Arrays.hashCode(collation.getCollationKey(rawString));
    }
}
