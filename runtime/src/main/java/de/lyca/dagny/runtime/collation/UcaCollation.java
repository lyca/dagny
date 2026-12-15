// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * W3C XPath 3.1 / XSLT 3.0 Unicode Collation Algorithm (UCA) collation implementation.
 */
public final class UcaCollation implements Collation {
    private final String uri;
    private final UcaCollationKeyBuilder keyBuilder;
    private final UcaSubstringMatcher substringMatcher;

    public UcaCollation(String uri) {
        this.uri = uri;
        UcaCollationParams params = UcaCollationParams.parse(uri);
        this.keyBuilder = new UcaCollationKeyBuilder(params);
        this.substringMatcher = new UcaSubstringMatcher(this.keyBuilder);
    }

    @Override
    public String uri() {
        return uri;
    }

    @Override
    public int compare(String s1, String s2) {
        if (s1 == null && s2 == null) return 0;
        if (s1 == null) return -1;
        if (s2 == null) return 1;
        if (s1.equals(s2)) return 0;
        byte[] k1 = keyBuilder.buildKey(s1);
        byte[] k2 = keyBuilder.buildKey(s2);
        return Integer.signum(Arrays.compareUnsigned(k1, k2));
    }

    @Override
    public boolean contains(String source, String substring) {
        if (source == null || substring == null) return false;
        if (substring.isEmpty()) return true;
        return substringMatcher.findMatch(source, substring) != null;
    }

    @Override
    public boolean startsWith(String source, String prefix) {
        return substringMatcher.startsWith(source, prefix);
    }

    @Override
    public boolean endsWith(String source, String suffix) {
        return substringMatcher.endsWith(source, suffix);
    }

    @Override
    public String substringBefore(String source, String substring) {
        if (source == null || substring == null || substring.isEmpty() || source.isEmpty()) return "";
        UcaSubstringMatcher.Match match = substringMatcher.findMatch(source, substring);
        return match != null ? source.substring(0, match.start()) : "";
    }

    @Override
    public String substringAfter(String source, String substring) {
        if (source == null || substring == null || source.isEmpty()) return "";
        if (substring.isEmpty()) return source;
        UcaSubstringMatcher.Match match = substringMatcher.findMatch(source, substring);
        return match != null ? source.substring(match.end()) : "";
    }

    @Override
    public int indexOf(String source, String substring) {
        if (source == null || substring == null) return -1;
        if (substring.isEmpty()) return 0;
        UcaSubstringMatcher.Match match = substringMatcher.findMatch(source, substring);
        return match != null ? match.start() : -1;
    }

    @Override
    public byte[] getCollationKey(String s) {
        return keyBuilder.buildKey(s);
    }

    @Override
    public Object collationKey(String s) {
        return ByteBuffer.wrap(keyBuilder.buildKey(s));
    }
}
