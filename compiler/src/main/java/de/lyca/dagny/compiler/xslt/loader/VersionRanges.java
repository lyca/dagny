// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.runtime.error.XsltStaticError;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * Evaluates version ranges on xsl:use-package according to XSLT 3.0 §3.6.1.
 */
public final class VersionRanges {

    public sealed interface Range permits AnyRange, PrefixRange, GreaterOrEqualRange, IntervalRange, ExactRange {}

    public record AnyRange() implements Range {}

    public record PrefixRange(List<BigInteger> prefix) implements Range {}

    public record GreaterOrEqualRange(PackageVersion minVersion) implements Range {}

    public record IntervalRange(PackageVersion minVersion, PackageVersion maxVersion) implements Range {}

    public record ExactRange(PackageVersion version) implements Range {}

    private final List<Range> ranges;

    public VersionRanges(List<Range> ranges) {
        this.ranges = ranges;
    }

    public static VersionRanges parse(String expr) {
        if (expr == null || expr.isBlank()) {
            return new VersionRanges(List.of(new AnyRange()));
        }
        try {
            String[] parts = expr.split(",");
            List<Range> list = new ArrayList<>(parts.length);
            for (String part : parts) {
                String p = part.trim();
                if (p.isEmpty()) {
                    throw new XsltStaticError("XTSE3000", "Empty version range component: " + expr);
                }
                list.add(parseSingleRange(p));
            }
            return new VersionRanges(list);
        } catch (XsltStaticError e) {
            throw new XsltStaticError("XTSE3000", e.getMessage());
        }
    }

    private static Range parseSingleRange(String str) {
        if ("*".equals(str)) {
            return new AnyRange();
        }
        if (str.endsWith(".*")) {
            // Prefix: e.g. "1.*" or "0.1.*"
            String prefixStr = str.substring(0, str.length() - 2);
            PackageVersion pv = PackageVersion.parse(prefixStr);
            if (pv.namePart() != null) {
                throw new XsltStaticError("XTSE3000", "Prefix range cannot have name part: " + str);
            }
            return new PrefixRange(pv.numbers());
        }
        if (str.endsWith("+")) {
            String baseStr = str.substring(0, str.length() - 1);
            PackageVersion pv = PackageVersion.parse(baseStr);
            return new GreaterOrEqualRange(pv);
        }
        if (str.contains(" to ")) {
            int idx = str.indexOf(" to ");
            String v1Str = str.substring(0, idx).trim();
            String v2Str = str.substring(idx + 4).trim();
            PackageVersion v1 = v1Str.isEmpty() ? null : PackageVersion.parse(v1Str);
            PackageVersion v2 = v2Str.isEmpty() ? null : PackageVersion.parse(v2Str);
            if (v1 == null && v2 == null) {
                throw new XsltStaticError("XTSE3000", "Invalid interval: " + str);
            }
            return new IntervalRange(v1, v2);
        }
        if (str.startsWith("to ")) {
            String v2Str = str.substring(3).trim();
            PackageVersion v2 = PackageVersion.parse(v2Str);
            return new IntervalRange(null, v2);
        }
        if (str.endsWith(" to")) {
            String v1Str = str.substring(0, str.length() - 3).trim();
            PackageVersion v1 = PackageVersion.parse(v1Str);
            return new IntervalRange(v1, null);
        }

        // Exact version
        PackageVersion pv = PackageVersion.parse(str);
        return new ExactRange(pv);
    }

    public boolean matches(PackageVersion version) {
        if (version == null) {
            version = PackageVersion.parse("1");
        }
        for (Range r : ranges) {
            if (r instanceof AnyRange) {
                return true;
            } else if (r instanceof PrefixRange pr) {
                if (version.numbers().size() >= pr.prefix().size()) {
                    boolean ok = true;
                    for (int i = 0; i < pr.prefix().size(); i++) {
                        if (!version.numbers().get(i).equals(pr.prefix().get(i))) {
                            ok = false;
                            break;
                        }
                    }
                    if (ok) return true;
                }
            } else if (r instanceof GreaterOrEqualRange g) {
                if (version.compareTo(g.minVersion()) >= 0) {
                    return true;
                }
            } else if (r instanceof IntervalRange ir) {
                boolean minOk = ir.minVersion() == null || version.compareTo(ir.minVersion()) >= 0;
                boolean maxOk = ir.maxVersion() == null || version.compareTo(ir.maxVersion()) <= 0;
                if (minOk && maxOk) return true;
            } else if (r instanceof ExactRange er) {
                if (version.compareTo(er.version()) == 0) {
                    return true;
                }
            }
        }
        return false;
    }
}
