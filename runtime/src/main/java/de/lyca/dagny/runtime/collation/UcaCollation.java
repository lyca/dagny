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

    public UcaCollation(String uri) {
        this.uri = uri;
        UcaCollationParams params = UcaCollationParams.parse(uri);
        this.keyBuilder = new UcaCollationKeyBuilder(params);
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
        if (source.isEmpty()) return false;

        int len = source.length();
        for (int start = 0; start < len; ) {
            int startStep = Character.charCount(source.codePointAt(start));
            for (int end = start + startStep; end <= len; ) {
                String candidate = source.substring(start, end);
                if (compare(candidate, substring) == 0) {
                    return true;
                }
                if (end == len) break;
                end += Character.charCount(source.codePointAt(end));
            }
            start += startStep;
        }
        return false;
    }

    @Override
    public boolean startsWith(String source, String prefix) {
        if (source == null || prefix == null) return false;
        if (prefix.isEmpty()) return true;
        if (source.isEmpty()) return false;

        int len = source.length();
        for (int end = 0; end < len; ) {
            end += Character.charCount(source.codePointAt(end));
            String candidate = source.substring(0, end);
            if (compare(candidate, prefix) == 0) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean endsWith(String source, String suffix) {
        if (source == null || suffix == null) return false;
        if (suffix.isEmpty()) return true;
        if (source.isEmpty()) return false;

        int len = source.length();
        for (int start = 0; start < len; ) {
            String candidate = source.substring(start);
            if (compare(candidate, suffix) == 0) {
                return true;
            }
            start += Character.charCount(source.codePointAt(start));
        }
        return false;
    }

    @Override
    public String substringBefore(String source, String substring) {
        if (source == null || substring == null || substring.isEmpty() || source.isEmpty()) return "";

        int len = source.length();
        for (int start = 0; start < len; ) {
            int startStep = Character.charCount(source.codePointAt(start));
            for (int end = start + startStep; end <= len; ) {
                String candidate = source.substring(start, end);
                if (compare(candidate, substring) == 0) {
                    return source.substring(0, start);
                }
                if (end == len) break;
                end += Character.charCount(source.codePointAt(end));
            }
            start += startStep;
        }
        return "";
    }

    @Override
    public String substringAfter(String source, String substring) {
        if (source == null || substring == null || source.isEmpty()) return "";
        if (substring.isEmpty()) return source;

        int len = source.length();
        for (int start = 0; start < len; ) {
            int startStep = Character.charCount(source.codePointAt(start));
            for (int end = start + startStep; end <= len; ) {
                String candidate = source.substring(start, end);
                if (compare(candidate, substring) == 0) {
                    return source.substring(end);
                }
                if (end == len) break;
                end += Character.charCount(source.codePointAt(end));
            }
            start += startStep;
        }
        return "";
    }

    @Override
    public int indexOf(String source, String substring) {
        if (source == null || substring == null) return -1;
        if (substring.isEmpty()) return 0;
        if (source.isEmpty()) return -1;

        int len = source.length();
        for (int start = 0; start < len; ) {
            int startStep = Character.charCount(source.codePointAt(start));
            for (int end = start + startStep; end <= len; ) {
                String candidate = source.substring(start, end);
                if (compare(candidate, substring) == 0) {
                    return start;
                }
                if (end == len) break;
                end += Character.charCount(source.codePointAt(end));
            }
            start += startStep;
        }
        return -1;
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
