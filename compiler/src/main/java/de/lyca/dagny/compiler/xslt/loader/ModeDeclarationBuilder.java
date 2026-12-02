// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parses and merges {@code xsl:mode} declarations across stylesheet modules and import precedences.
 */
final class ModeDeclarationBuilder {

    private ModeDeclarationBuilder() {}

    static RawModeDeclaration parseRawMode(FlatNodeStore store, int elemId, int importPrecedence, ParseContext context) {
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                throw new XsltStaticError("XTSE0010", "xsl:mode element must be empty, found: <" + store.getQName(c) + ">");
            }
        }

        for (LoaderUtils.NodeAttribute attr : LoaderUtils.getEffectiveAttributes(store, elemId, context.attributeOverrides())) {
            String aname = attr.qName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"name".equals(aname) && !"streamable".equals(aname) && !"on-no-match".equals(aname)
                        && !"on-multiple-match".equals(aname) && !"warning-on-no-match".equals(aname)
                        && !"warning-on-multiple-match".equals(aname) && !"typed".equals(aname)
                        && !"visibility".equals(aname) && !"use-accumulators".equals(aname) && !LoaderUtils.STANDARD_ATTRIBUTES.contains(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(store, elemId, context.version(), context.attributeOverrides())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:mode>");
                    }
                }
            }
        }

        String name = "#default";
        if (context.hasAttribute(store, elemId, "name")) {
            name = context.getAttribute(store, elemId, "name").trim();
            if (name.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "mode name on xsl:mode cannot be empty");
            }
            if ("#unnamed".equals(name)) {
                throw new XsltStaticError("XTSE0020", "#unnamed is not allowed as name on xsl:mode");
            } else if ("#default".equals(name)) {
                name = "#default";
            } else if ("#current".equals(name) || "#all".equals(name)) {
                throw new XsltStaticError("XTSE0550", "" + name + " cannot be used in xsl:mode name attribute");
            } else if (!LoaderUtils.isValidQName(name)) {
                throw new XsltStaticError("XTSE0550", "Invalid mode name: " + name);
            } else {
                name = LoaderUtils.resolveQName(store, elemId, name);
            }
        }

        String onNoMatch = null;
        if (context.hasAttribute(store, elemId, "on-no-match")) {
            onNoMatch = context.getAttribute(store, elemId, "on-no-match").trim();
            if (!LoaderUtils.VALID_ON_NO_MATCH.contains(onNoMatch)) {
                throw new XsltStaticError("XTSE0020", "invalid on-no-match value: " + onNoMatch);
            }
        }

        String onMultipleMatch = null;
        if (context.hasAttribute(store, elemId, "on-multiple-match")) {
            onMultipleMatch = context.getAttribute(store, elemId, "on-multiple-match").trim();
            if (!LoaderUtils.VALID_ON_MULTIPLE_MATCH.contains(onMultipleMatch)) {
                throw new XsltStaticError("XTSE0020", "invalid on-multiple-match value: " + onMultipleMatch);
            }
        }

        Boolean warningOnNoMatch = null;
        if (context.hasAttribute(store, elemId, "warning-on-no-match")) {
            String s = context.getAttribute(store, elemId, "warning-on-no-match").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid warning-on-no-match value: " + s);
            }
            warningOnNoMatch = "yes".equalsIgnoreCase(s) || "true".equalsIgnoreCase(s) || "1".equals(s);
        }

        Boolean warningOnMultipleMatch = null;
        if (context.hasAttribute(store, elemId, "warning-on-multiple-match")) {
            String s = context.getAttribute(store, elemId, "warning-on-multiple-match").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid warning-on-multiple-match value: " + s);
            }
            warningOnMultipleMatch = "yes".equalsIgnoreCase(s) || "true".equalsIgnoreCase(s) || "1".equals(s);
        }

        Boolean streamable = null;
        if (context.hasAttribute(store, elemId, "streamable")) {
            String s = context.getAttribute(store, elemId, "streamable").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid streamable value: " + s);
            }
            streamable = "yes".equalsIgnoreCase(s) || "true".equalsIgnoreCase(s) || "1".equals(s);
        }

        String visibility = null;
        if (context.hasAttribute(store, elemId, "visibility")) {
            visibility = context.getAttribute(store, elemId, "visibility").trim();
            if (!LoaderUtils.VALID_VISIBILITY.contains(visibility)) {
                throw new XsltStaticError("XTSE0020", "invalid visibility value: " + visibility);
            }
            if ("abstract".equals(visibility)) {
                throw new XsltStaticError("XTSE0020", "xsl:mode cannot have visibility='abstract'");
            }
            if ("#default".equals(name) && !"private".equals(visibility)) {
                throw new XsltStaticError("XTSE0020", "unnamed mode can only have visibility='private'");
            }
        }

        String typed = null;
        if (context.hasAttribute(store, elemId, "typed")) {
            typed = context.getAttribute(store, elemId, "typed").trim();
            if (!Set.of("yes", "no", "true", "false", "1", "0", "strict", "lax", "unspecified").contains(typed)) {
                throw new XsltStaticError("XTSE0020", "invalid typed value on xsl:mode: " + typed);
            }
        }

        String useAccumulators = context.hasAttribute(store, elemId, "use-accumulators") ? context.getAttribute(store, elemId, "use-accumulators").trim() : null;
        return new RawModeDeclaration(name, importPrecedence, onNoMatch, onMultipleMatch,
                warningOnNoMatch, warningOnMultipleMatch, streamable, visibility, useAccumulators, typed, store.getInScopeNamespaces(elemId));
    }

    static Set<String> resolveUseAccumulators(RawModeDeclaration r) {
        if (r.useAccumulators() == null) return null;
        String val = r.useAccumulators().trim();
        if (val.isEmpty()) return Set.of();
        if ("#all".equals(val)) return Set.of("#all");
        Set<String> set = new HashSet<>();
        for (String token : val.split("\s+")) {
            if (token.isEmpty()) continue;
            if ("#all".equals(token)) {
                set.add("#all");
            } else if (token.startsWith("Q{")) {
                set.add(token);
            } else if (token.contains(":")) {
                int colon = token.indexOf(':');
                String pfx = token.substring(0, colon);
                String loc = token.substring(colon + 1);
                String uri = r.inScopeNamespaces() != null ? r.inScopeNamespaces().get(pfx) : null;
                if (uri != null) {
                    set.add("Q{" + uri + "}" + loc);
                } else {
                    set.add(token);
                }
            } else {
                set.add(token);
            }
        }
        return set;
    }

    static List<ModeDeclaration> mergeModeDeclarations(List<RawModeDeclaration> rawModes, boolean isBc) {
        if (rawModes.isEmpty()) {
            return List.of();
        }

        Map<String, List<RawModeDeclaration>> grouped = new LinkedHashMap<>();
        for (RawModeDeclaration r : rawModes) {
            String norm = (r.name() == null || r.name().isEmpty() || "#unnamed".equals(r.name())) ? "#default" : r.name();
            grouped.computeIfAbsent(norm, k -> new ArrayList<>()).add(r);
        }

        List<ModeDeclaration> merged = new ArrayList<>();
        for (Map.Entry<String, List<RawModeDeclaration>> entry : grouped.entrySet()) {
            String modeName = entry.getKey();
            List<RawModeDeclaration> decls = entry.getValue();

            String effOnNoMatch = mergeProperty(
                    modeName, "on-no-match", decls,
                    RawModeDeclaration::onNoMatch, "text-only-copy"
            );

            String effOnMultipleMatch = mergeProperty(
                    modeName, "on-multiple-match", decls,
                    RawModeDeclaration::onMultipleMatch, null
            );
            if (effOnMultipleMatch == null) {
                effOnMultipleMatch = "use-last";
            }

            Boolean effWarningOnNoMatch = mergeProperty(
                    modeName, "warning-on-no-match", decls,
                    RawModeDeclaration::warningOnNoMatch, Boolean.FALSE
            );

            Boolean effWarningOnMultipleMatch = mergeProperty(
                    modeName, "warning-on-multiple-match", decls,
                    RawModeDeclaration::warningOnMultipleMatch, Boolean.TRUE
            );

            Boolean effStreamable = mergeProperty(
                    modeName, "streamable", decls,
                    RawModeDeclaration::streamable, Boolean.FALSE
            );

            String effVisibility = mergeProperty(
                    modeName, "visibility", decls,
                    RawModeDeclaration::visibility, "#default".equals(modeName) ? "private" : null
            );

            String effTyped = mergeProperty(
                    modeName, "typed", decls,
                    RawModeDeclaration::typed, "unspecified"
            );

            Set<String> effUseAccumulators = mergeProperty(
                    modeName, "use-accumulators", decls,
                    ModeDeclarationBuilder::resolveUseAccumulators, Set.of()
            );

            merged.add(new ModeDeclaration(
                    modeName, effOnNoMatch, effOnMultipleMatch,
                    effWarningOnNoMatch, effWarningOnMultipleMatch,
                    effStreamable, effVisibility,
                    effTyped, effUseAccumulators
            ));
        }

        return merged;
    }

    static <T> T mergeProperty(String modeName, String propertyName, List<RawModeDeclaration> decls, java.util.function.Function<RawModeDeclaration, T> getter, T defaultValue) {
        List<RawModeDeclaration> specified = decls.stream()
                .filter(d -> getter.apply(d) != null)
                .toList();
        if (specified.isEmpty()) {
            return defaultValue;
        }

        int maxPrec = specified.stream()
                .mapToInt(RawModeDeclaration::importPrecedence)
                .max()
                .orElse(0);

        List<T> atMaxPrec = specified.stream()
                .filter(d -> d.importPrecedence() == maxPrec)
                .map(getter)
                .distinct()
                .toList();

        if (atMaxPrec.size() > 1) {
            throw new XsltStaticError("XTSE0545",
                    "Conflicting values for '" + propertyName + "' attribute in xsl:mode declarations for mode '"
                            + modeName + "' at import precedence " + maxPrec + ": " + atMaxPrec);
        }

        return atMaxPrec.get(0);
    }

    static ModeDeclaration parseMode(FlatNodeStore store, int elemId, int importPrecedence, ParseContext context) {
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                throw new XsltStaticError("XTSE0010", "xsl:mode element must be empty, found: <" + store.getQName(c) + ">");
            }
        }
        String name = "#default";
        if (context.hasAttribute(store, elemId, "name")) {
            name = context.getAttribute(store, elemId, "name").trim();
            if (name.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "mode name on xsl:mode cannot be empty");
            }
            if ("#unnamed".equals(name) || "#default".equals(name)) {
                name = "#default";
            } else if ("#current".equals(name) || "#all".equals(name)) {
                throw new XsltStaticError("XTSE0550", "" + name + " cannot be used in xsl:mode name attribute");
            } else if (!LoaderUtils.isValidQName(name)) {
                throw new XsltStaticError("XTSE0550", "Invalid mode name: " + name);
            } else {
                name = LoaderUtils.resolveQName(store, elemId, name);
            }
        }

        String onNoMatch = "text-only-copy";
        if (context.hasAttribute(store, elemId, "on-no-match")) {
            onNoMatch = context.getAttribute(store, elemId, "on-no-match").trim();
            if (!LoaderUtils.VALID_ON_NO_MATCH.contains(onNoMatch)) {
                throw new XsltStaticError("XTSE0020", "invalid on-no-match value: " + onNoMatch);
            }
        }

        String onMultipleMatch = "use-last";
        if (context.hasAttribute(store, elemId, "on-multiple-match")) {
            onMultipleMatch = context.getAttribute(store, elemId, "on-multiple-match").trim();
            if (!LoaderUtils.VALID_ON_MULTIPLE_MATCH.contains(onMultipleMatch)) {
                throw new XsltStaticError("XTSE0020", "invalid on-multiple-match value: " + onMultipleMatch);
            }
        } else if (context.hasAttribute(store, elemId, "warning-on-multiple-match")) {
            onMultipleMatch = "use-last";
        }

        if (context.hasAttribute(store, elemId, "streamable")) {
            String s = context.getAttribute(store, elemId, "streamable").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid streamable value: " + s);
            }
        }
        if (context.hasAttribute(store, elemId, "warning-on-no-match")) {
            String s = context.getAttribute(store, elemId, "warning-on-no-match").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid warning-on-no-match value: " + s);
            }
        }
        if (context.hasAttribute(store, elemId, "warning-on-multiple-match")) {
            String s = context.getAttribute(store, elemId, "warning-on-multiple-match").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid warning-on-multiple-match value: " + s);
            }
        }

        boolean warningOnNoMatch = "yes".equalsIgnoreCase(context.getAttribute(store, elemId, "warning-on-no-match"));
        boolean warningOnMultipleMatch = !"no".equalsIgnoreCase(context.getAttribute(store, elemId, "warning-on-multiple-match"));
        boolean streamable = "yes".equalsIgnoreCase(context.getAttribute(store, elemId, "streamable"));

        String visibility = "private";
        if (context.hasAttribute(store, elemId, "visibility")) {
            visibility = context.getAttribute(store, elemId, "visibility").trim();
            if (!LoaderUtils.VALID_VISIBILITY.contains(visibility)) {
                throw new XsltStaticError("XTSE0020", "invalid visibility value: " + visibility);
            }
            if ("abstract".equals(visibility)) {
                throw new XsltStaticError("XTSE0020", "xsl:mode cannot have visibility='abstract'");
            }
            if ("#default".equals(name) && !"private".equals(visibility)) {
                throw new XsltStaticError("XTSE0020", "unnamed mode can only have visibility='private'");
            }
        }

        return new ModeDeclaration(name, onNoMatch, onMultipleMatch, warningOnNoMatch, warningOnMultipleMatch, streamable, visibility);
    }
}
