// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import java.nio.charset.StandardCharsets;

public final class CodepointCollation implements Collation {
    public static final String URI = "http://www.w3.org/2005/xpath-functions/collation/codepoint";
    public static final CodepointCollation INSTANCE = new CodepointCollation();

    private CodepointCollation() {}

    @Override
    public String uri() {
        return URI;
    }

    public static int compareCodepoints(String a, String b) {
        if (a == null && b == null) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        if (a.equals(b)) return 0;

        int len1 = a.length();
        int len2 = b.length();
        int i1 = 0, i2 = 0;
        while (i1 < len1 && i2 < len2) {
            int cp1 = a.codePointAt(i1);
            int cp2 = b.codePointAt(i2);
            if (cp1 != cp2) {
                return Integer.compare(cp1, cp2);
            }
            i1 += Character.charCount(cp1);
            i2 += Character.charCount(cp2);
        }
        return Integer.compare(len1 - i1, len2 - i2);
    }

    @Override
    public int compare(String s1, String s2) {
        return compareCodepoints(s1, s2);
    }

    @Override
    public boolean contains(String source, String substring) {
        if (source == null || substring == null) return false;
        return source.contains(substring);
    }

    @Override
    public boolean startsWith(String source, String prefix) {
        if (source == null || prefix == null) return false;
        return source.startsWith(prefix);
    }

    @Override
    public boolean endsWith(String source, String suffix) {
        if (source == null || suffix == null) return false;
        return source.endsWith(suffix);
    }

    @Override
    public String substringBefore(String source, String substring) {
        if (source == null || substring == null) return "";
        int idx = source.indexOf(substring);
        return idx >= 0 ? source.substring(0, idx) : "";
    }

    @Override
    public String substringAfter(String source, String substring) {
        if (source == null || substring == null) return "";
        int idx = source.indexOf(substring);
        return idx >= 0 ? source.substring(idx + substring.length()) : "";
    }

    @Override
    public int indexOf(String source, String substring) {
        if (source == null || substring == null) return -1;
        return source.indexOf(substring);
    }

    @Override
    public byte[] getCollationKey(String s) {
        return s != null ? s.getBytes(StandardCharsets.UTF_8) : new byte[0];
    }

    @Override
    public Object collationKey(String s) {
        return s != null ? s : "";
    }
}
