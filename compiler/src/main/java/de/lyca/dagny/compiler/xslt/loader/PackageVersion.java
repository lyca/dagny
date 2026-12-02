// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.runtime.error.XsltStaticError;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Represents an XSLT 3.0 package version according to §3.6.1.
 * Syntax: Integer ('.' Integer)* ('-' NamePart)?
 */
public final class PackageVersion implements Comparable<PackageVersion> {
    private final List<BigInteger> numbers;
    private final String namePart;

    public PackageVersion(List<BigInteger> numbers, String namePart) {
        this.numbers = List.copyOf(numbers);
        this.namePart = namePart;
    }

    public List<BigInteger> numbers() {
        return numbers;
    }

    public String namePart() {
        return namePart;
    }

    public static PackageVersion parseOrNull(String str) {
        if (str == null || str.isBlank()) return null;
        try {
            return parse(str.trim());
        } catch (Exception e) {
            return null;
        }
    }

    public static PackageVersion parse(String str) {
        if (str == null || str.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "Empty package version");
        }
        int dash = str.indexOf('-');
        String numPart = dash >= 0 ? str.substring(0, dash) : str;
        String namePart = dash >= 0 ? str.substring(dash + 1) : null;

        String[] parts = numPart.split("\\.", -1);
        List<BigInteger> numbers = new ArrayList<>(parts.length);
        for (String p : parts) {
            if (p.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "Invalid package version: " + str);
            }
            for (int i = 0; i < p.length(); i++) {
                char c = p.charAt(i);
                if (c < '0' || c > '9') {
                    throw new XsltStaticError("XTSE0020", "Invalid package version: " + str);
                }
            }
            numbers.add(new BigInteger(p));
        }

        if (namePart != null) {
            if (namePart.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "Empty name part in package version: " + str);
            }
            // Must be valid NCName: no colons
            if (namePart.contains(":")) {
                throw new XsltStaticError("XTSE0020", "Disallowed colon in package version name part: " + str);
            }
            for (int i = 0; i < namePart.length(); i++) {
                int cp = namePart.codePointAt(i);
                if (Character.isSupplementaryCodePoint(cp)) {
                    i++;
                }
                if ((cp >= 0xE000 && cp <= 0xF8FF) || (cp >= 0xF0000 && cp <= 0xFFFFD) || (cp >= 0x100000 && cp <= 0x10FFFD)) {
                    throw new XsltStaticError("XTSE0020", "Disallowed character in package-version name part: " + str);
                }
            }
        }

        return new PackageVersion(numbers, namePart);
    }

    @Override
    public int compareTo(PackageVersion o) {
        if (o == null) return 1;
        int maxLen = Math.max(this.numbers.size(), o.numbers.size());
        for (int i = 0; i < maxLen; i++) {
            BigInteger a = i < this.numbers.size() ? this.numbers.get(i) : BigInteger.ZERO;
            BigInteger b = i < o.numbers.size() ? o.numbers.get(i) : BigInteger.ZERO;
            int cmp = a.compareTo(b);
            if (cmp != 0) return cmp;
        }
        if (this.namePart == null && o.namePart == null) return 0;
        if (this.namePart != null && o.namePart == null) return -1;
        if (this.namePart == null && o.namePart != null) return 1;
        return this.namePart.compareTo(o.namePart);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof PackageVersion other)) return false;
        return compareTo(other) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(numbers, namePart);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < numbers.size(); i++) {
            if (i > 0) sb.append('.');
            sb.append(numbers.get(i));
        }
        if (namePart != null) {
            sb.append('-').append(namePart);
        }
        return sb.toString();
    }
}
