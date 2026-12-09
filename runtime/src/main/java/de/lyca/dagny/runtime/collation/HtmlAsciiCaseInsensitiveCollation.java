// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import java.nio.charset.StandardCharsets;

public final class HtmlAsciiCaseInsensitiveCollation implements Collation {
    public static final String URI = "http://www.w3.org/2005/xpath-functions/collation/html-ascii-case-insensitive";
    public static final HtmlAsciiCaseInsensitiveCollation INSTANCE = new HtmlAsciiCaseInsensitiveCollation();

    private HtmlAsciiCaseInsensitiveCollation() {}

    @Override
    public String uri() {
        return URI;
    }

    public static String foldAscii(String s) {
        if (s == null) return null;
        char[] chars = s.toCharArray();
        boolean changed = false;
        for (int i = 0; i < chars.length; i++) {
            char c = chars[i];
            if (c >= 'A' && c <= 'Z') {
                chars[i] = (char) (c + 32);
                changed = true;
            }
        }
        return changed ? new String(chars) : s;
    }

    @Override
    public int compare(String s1, String s2) {
        if (s1 == null && s2 == null) return 0;
        if (s1 == null) return -1;
        if (s2 == null) return 1;
        return CodepointCollation.compareCodepoints(foldAscii(s1), foldAscii(s2));
    }

    @Override
    public boolean contains(String source, String substring) {
        if (source == null || substring == null) return false;
        return foldAscii(source).contains(foldAscii(substring));
    }

    @Override
    public boolean startsWith(String source, String prefix) {
        if (source == null || prefix == null) return false;
        return foldAscii(source).startsWith(foldAscii(prefix));
    }

    @Override
    public boolean endsWith(String source, String suffix) {
        if (source == null || suffix == null) return false;
        return foldAscii(source).endsWith(foldAscii(suffix));
    }

    @Override
    public String substringBefore(String source, String substring) {
        if (source == null || substring == null) return "";
        String fs = foldAscii(source);
        String fsub = foldAscii(substring);
        int idx = fs.indexOf(fsub);
        return idx >= 0 ? source.substring(0, idx) : "";
    }

    @Override
    public String substringAfter(String source, String substring) {
        if (source == null || substring == null) return "";
        String fs = foldAscii(source);
        String fsub = foldAscii(substring);
        int idx = fs.indexOf(fsub);
        return idx >= 0 ? source.substring(idx + substring.length()) : "";
    }

    @Override
    public int indexOf(String source, String substring) {
        if (source == null || substring == null) return -1;
        return foldAscii(source).indexOf(foldAscii(substring));
    }

    @Override
    public byte[] getCollationKey(String s) {
        return s != null ? foldAscii(s).getBytes(StandardCharsets.UTF_8) : new byte[0];
    }

    @Override
    public Object collationKey(String s) {
        return s != null ? foldAscii(s) : "";
    }
}
