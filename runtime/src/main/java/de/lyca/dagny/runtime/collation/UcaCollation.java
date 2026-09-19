package de.lyca.dagny.runtime.collation;

import java.math.BigInteger;
import java.text.Collator;
import java.util.*;

public final class UcaCollation implements Collation {
    private final String uri;
    private final Collator collator;
    private final String caseFirst;
    private final boolean numeric;
    private final Collator secondaryCollator;

    public UcaCollation(String uri) {
        this.uri = uri;
        Map<String, String> params = parseQueryParams(uri);

        String lang = params.getOrDefault("lang", params.get("language"));
        Locale locale = (lang != null && !lang.isBlank()) ? Locale.forLanguageTag(lang) : Locale.ROOT;

        Collator base = Collator.getInstance(locale);
        String strengthStr = params.get("strength");
        int strength = Collator.TERTIARY;
        if (strengthStr != null) {
            switch (strengthStr.toLowerCase(Locale.ROOT)) {
                case "primary" -> strength = Collator.PRIMARY;
                case "secondary" -> strength = Collator.SECONDARY;
                case "tertiary" -> strength = Collator.TERTIARY;
                case "identical" -> strength = Collator.IDENTICAL;
            }
        }
        base.setStrength(strength);
        base.setDecomposition(Collator.CANONICAL_DECOMPOSITION);
        this.collator = base;

        Collator sec = (Collator) base.clone();
        sec.setStrength(Collator.SECONDARY);
        this.secondaryCollator = sec;

        this.caseFirst = params.get("caseFirst");
        String numStr = params.get("numeric");
        this.numeric = "yes".equalsIgnoreCase(numStr) || "true".equalsIgnoreCase(numStr) || "1".equals(numStr);
    }

    private static Map<String, String> parseQueryParams(String uri) {
        Map<String, String> map = new HashMap<>();
        if (uri == null) return map;
        int qIdx = uri.indexOf('?');
        if (qIdx < 0 || qIdx + 1 >= uri.length()) return map;

        String query = uri.substring(qIdx + 1);
        String[] pairs = query.split("[;&]");
        for (String pair : pairs) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = pair.substring(0, eq).trim();
                String v = pair.substring(eq + 1).trim();
                map.put(k, v);
            }
        }
        return map;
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

        if (numeric) {
            return compareNumeric(s1, s2);
        }

        int cmp = collator.compare(s1, s2);
        if (caseFirst != null && secondaryCollator.compare(s1, s2) == 0 && !s1.equals(s2)) {
            int caseCmp = compareCaseOnly(s1, s2);
            if (caseCmp != 0) {
                return ("upper".equalsIgnoreCase(caseFirst) || "upper-first".equalsIgnoreCase(caseFirst)) ? caseCmp : -caseCmp;
            }
        }
        return cmp;
    }

    private int compareCaseOnly(String s1, String s2) {
        int len = Math.min(s1.length(), s2.length());
        for (int i = 0; i < len; i++) {
            char c1 = s1.charAt(i);
            char c2 = s2.charAt(i);
            if (c1 != c2) {
                boolean u1 = Character.isUpperCase(c1);
                boolean u2 = Character.isUpperCase(c2);
                if (u1 != u2) {
                    return u1 ? -1 : 1;
                }
            }
        }
        return 0;
    }

    private int compareNumeric(String s1, String s2) {
        int i1 = 0, i2 = 0;
        int len1 = s1.length(), len2 = s2.length();
        while (i1 < len1 && i2 < len2) {
            char c1 = s1.charAt(i1);
            char c2 = s2.charAt(i2);
            if (Character.isDigit(c1) && Character.isDigit(c2)) {
                int start1 = i1;
                while (i1 < len1 && Character.isDigit(s1.charAt(i1))) i1++;
                int start2 = i2;
                while (i2 < len2 && Character.isDigit(s2.charAt(i2))) i2++;

                BigInteger n1 = new BigInteger(s1.substring(start1, i1));
                BigInteger n2 = new BigInteger(s2.substring(start2, i2));
                int numCmp = n1.compareTo(n2);
                if (numCmp != 0) return numCmp;
            } else {
                int start1 = i1;
                while (i1 < len1 && !Character.isDigit(s1.charAt(i1))) i1++;
                int start2 = i2;
                while (i2 < len2 && !Character.isDigit(s2.charAt(i2))) i2++;

                int cmp = collator.compare(s1.substring(start1, i1), s2.substring(start2, i2));
                if (cmp != 0) return cmp;
            }
        }
        return Integer.compare(len1 - i1, len2 - i2);
    }

    @Override
    public boolean contains(String source, String substring) {
        if (source == null || substring == null) return false;
        if (substring.isEmpty()) return true;
        if (source.isEmpty()) return false;

        for (int start = 0; start < source.length(); start++) {
            for (int end = start + 1; end <= source.length(); end++) {
                String candidate = source.substring(start, end);
                if (collator.compare(candidate, substring) == 0) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean startsWith(String source, String prefix) {
        if (source == null || prefix == null) return false;
        if (prefix.isEmpty()) return true;
        if (source.isEmpty()) return false;

        for (int len = 1; len <= source.length(); len++) {
            String candidate = source.substring(0, len);
            if (collator.compare(candidate, prefix) == 0) {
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

        for (int start = 0; start < source.length(); start++) {
            String candidate = source.substring(start);
            if (collator.compare(candidate, suffix) == 0) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String substringBefore(String source, String substring) {
        if (source == null || substring == null || substring.isEmpty() || source.isEmpty()) return "";

        for (int start = 0; start < source.length(); start++) {
            for (int end = start + 1; end <= source.length(); end++) {
                String candidate = source.substring(start, end);
                if (collator.compare(candidate, substring) == 0) {
                    return source.substring(0, start);
                }
            }
        }
        return "";
    }

    @Override
    public String substringAfter(String source, String substring) {
        if (source == null || substring == null || source.isEmpty()) return "";
        if (substring.isEmpty()) return source;

        for (int start = 0; start < source.length(); start++) {
            for (int end = start + 1; end <= source.length(); end++) {
                String candidate = source.substring(start, end);
                if (collator.compare(candidate, substring) == 0) {
                    return source.substring(end);
                }
            }
        }
        return "";
    }

    @Override
    public int indexOf(String source, String substring) {
        if (source == null || substring == null) return -1;
        if (substring.isEmpty()) return 0;
        if (source.isEmpty()) return -1;

        for (int start = 0; start < source.length(); start++) {
            for (int end = start + 1; end <= source.length(); end++) {
                String candidate = source.substring(start, end);
                if (collator.compare(candidate, substring) == 0) {
                    return start;
                }
            }
        }
        return -1;
    }

    @Override
    public byte[] getCollationKey(String s) {
        if (s == null) return new byte[0];
        return collator.getCollationKey(s).toByteArray();
    }
}
