// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves local and global {@code catalog.xml} {@code <environment>} definitions
 * including role-bound {@code <source role="$var"/>} document parameters, stylesheets,
 * secondary packages, collections, and environment parameters.
 */
public final class W3cEnvironmentResolver {

    public record SourceRef(File file, String content, String systemId, String select) {}
    public record StylesheetRef(File file, String content, String systemId) {}
    public record ResourceRef(String uri, Path filePath, String encoding, String mediaType) {}

    public record EnvironmentDef(
            SourceRef principalSource,
            Map<String, SourceRef> namedSources,
            StylesheetRef stylesheet,
            List<SecondaryPackageRef> secondaryPackages,
            Map<String, List<String>> collections,
            Map<String, ResourceRef> resources,
            Map<String, String> staticParams,
            Map<String, String> dynamicParams,
            boolean schemaAware
    ) {}

    private static final int MAX_CATALOG_SEARCH_DEPTH = 3;
    private static final Map<Path, Map<String, EnvironmentDef>> GLOBAL_CATALOG_CACHE = new ConcurrentHashMap<>();

    private W3cEnvironmentResolver() {}

    public static Map<String, EnvironmentDef> resolveAllEnvironments(Document testSetDoc, File testSetBaseDir, File testSetFile) {
        Map<String, EnvironmentDef> result = new HashMap<>();
        if (testSetBaseDir != null) {
            File catalogFile = findRootCatalog(testSetBaseDir);
            if (catalogFile != null) {
                Path catalogPath = catalogFile.toPath().toAbsolutePath().normalize();
                result.putAll(GLOBAL_CATALOG_CACHE.computeIfAbsent(catalogPath, p -> loadCatalogEnvironments(p.toFile())));
            }
        }
        result.putAll(parseEnvironments(testSetDoc, testSetBaseDir, testSetFile));
        return result;
    }

    static File findRootCatalog(File startDir) {
        File dir = startDir;
        for (int level = 0; level <= MAX_CATALOG_SEARCH_DEPTH && dir != null; level++, dir = dir.getParentFile()) {
            File candidate = new File(dir, "catalog.xml");
            if (candidate.isFile()) return candidate;
        }
        return null;
    }

    private static Map<String, EnvironmentDef> loadCatalogEnvironments(File catalogFile) {
        try (InputStream is = new BufferedInputStream(new FileInputStream(catalogFile))) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            Document doc = factory.newDocumentBuilder().parse(is);
            return Collections.unmodifiableMap(parseEnvironments(doc, catalogFile.getParentFile(), catalogFile));
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static Map<String, EnvironmentDef> parseEnvironments(Document doc, File baseDir, File xmlFile) {
        Map<String, EnvironmentDef> envs = new HashMap<>();
        if (doc == null) return envs;
        NodeList envNodes = doc.getElementsByTagName("environment");
        for (int i = 0; i < envNodes.getLength(); i++) {
            Element envElem = (Element) envNodes.item(i);
            String name = envElem.getAttribute("name");
            if (name.isEmpty()) continue;
            Map<String, String> staticParams = new HashMap<>();
            Map<String, String> dynamicParams = new HashMap<>();
            extractEnvironmentParams(envElem, staticParams, dynamicParams);
            Map<String, SourceRef> named = extractNamedSources(envElem, baseDir, xmlFile);
            List<SecondaryPackageRef> pkgs = extractSecondaryPackages(envElem, baseDir);
            Map<String, List<String>> cols = extractCollections(envElem, baseDir, null);
            Map<String, ResourceRef> res = extractResources(envElem, baseDir, null);
            envs.put(name, new EnvironmentDef(
                    extractPrincipalSource(envElem, baseDir, xmlFile),
                    named.isEmpty() ? Map.of() : Collections.unmodifiableMap(named),
                    extractStylesheetRef(envElem, Map.of(), baseDir, xmlFile),
                    pkgs.isEmpty() ? List.of() : List.copyOf(pkgs),
                    cols.isEmpty() ? Map.of() : Collections.unmodifiableMap(cols),
                    res.isEmpty() ? Map.of() : Collections.unmodifiableMap(res),
                    staticParams.isEmpty() ? Map.of() : Collections.unmodifiableMap(staticParams),
                    dynamicParams.isEmpty() ? Map.of() : Collections.unmodifiableMap(dynamicParams),
                    hasSchemaDependency(envElem)));
        }
        return envs;
    }

    private static boolean hasSchemaDependency(Element envElem) {
        if (envElem.getElementsByTagName("schema").getLength() > 0) return true;
        NodeList envFeats = envElem.getElementsByTagName("feature");
        for (int f = 0; f < envFeats.getLength(); f++) {
            Element fe = (Element) envFeats.item(f);
            if ("schema_aware".equals(fe.getAttribute("value").trim()) && !"false".equals(fe.getAttribute("satisfied"))) return true;
        }
        return false;
    }

    public static List<String> getReferencedEnvNames(Element tcElem) {
        NodeList envRefs = tcElem.getElementsByTagName("environment");
        if (envRefs.getLength() == 0) return List.of();
        List<String> refs = new ArrayList<>(envRefs.getLength());
        for (int i = 0; i < envRefs.getLength(); i++) {
            String ref = ((Element) envRefs.item(i)).getAttribute("ref");
            if (!ref.isEmpty()) refs.add(ref);
        }
        return refs;
    }

    public static boolean isAnyReferencedEnvSchemaAware(Element tcElem, Map<String, EnvironmentDef> envs) {
        for (String ref : getReferencedEnvNames(tcElem)) {
            EnvironmentDef env = envs.get(ref);
            if (env != null && env.schemaAware()) return true;
        }
        return false;
    }

    public static SourceRef extractPrincipalSource(Element parent, File baseDir, File sourceXmlFile) {
        NodeList sources = parent.getElementsByTagName("source");
        if (sources.getLength() == 0) return null;
        Element src = null;
        for (int i = 0; i < sources.getLength(); i++) {
            Element s = (Element) sources.item(i);
            if (isEnvironmentRefChild(s)) continue;
            if (".".equals(s.getAttribute("role"))) { src = s; break; }
        }
        if (src == null) {
            for (int i = 0; i < sources.getLength(); i++) {
                Element s = (Element) sources.item(i);
                if (isEnvironmentRefChild(s) || isCollectionChild(s) || s.hasAttribute("context")) continue;
                if (!s.getAttribute("role").startsWith("$")) { src = s; break; }
            }
        }
        return src != null ? toSourceRef(src, baseDir, sourceXmlFile) : null;
    }

    private static boolean isEnvironmentRefChild(Element s) {
        org.w3c.dom.Node p = s.getParentNode();
        return p instanceof Element pe
                && "environment".equals(pe.getLocalName() != null ? pe.getLocalName() : pe.getNodeName())
                && pe.hasAttribute("ref") && !pe.getAttribute("ref").isEmpty();
    }

    private static boolean isCollectionChild(Element s) {
        org.w3c.dom.Node p = s.getParentNode();
        return p instanceof Element pe
                && "collection".equals(pe.getLocalName() != null ? pe.getLocalName() : pe.getNodeName());
    }

    public static SourceRef extractPrincipalSource(
            Element tcElem, Map<String, EnvironmentDef> envs, File baseDir, File testSetFile, String directInput) {
        if (directInput != null && !directInput.isEmpty()) return new SourceRef(null, directInput, null, null);
        SourceRef inline = extractPrincipalSource(tcElem, baseDir, testSetFile);
        if (inline != null) return inline;
        for (String ref : getReferencedEnvNames(tcElem)) {
            EnvironmentDef env = envs.get(ref);
            if (env != null && env.principalSource() != null) return env.principalSource();
        }
        return null;
    }

    public static Map<String, SourceRef> extractNamedSources(Element parent, File baseDir, File sourceXmlFile) {
        Map<String, SourceRef> named = new LinkedHashMap<>();
        NodeList sources = parent.getElementsByTagName("source");
        for (int i = 0; i < sources.getLength(); i++) {
            Element s = (Element) sources.item(i);
            String role = s.getAttribute("role");
            if (role.startsWith("$") && role.length() > 1) {
                SourceRef ref = toSourceRef(s, baseDir, sourceXmlFile);
                if (ref != null) named.put(role.substring(1), ref);
            }
        }
        return named;
    }

    public static Map<String, SourceRef> extractNamedSources(
            Element tcElem, Map<String, EnvironmentDef> envs, File baseDir, File testSetFile) {
        Map<String, SourceRef> named = new LinkedHashMap<>();
        for (String ref : getReferencedEnvNames(tcElem)) {
            EnvironmentDef env = envs.get(ref);
            if (env != null && !env.namedSources().isEmpty()) named.putAll(env.namedSources());
        }
        named.putAll(extractNamedSources(tcElem, baseDir, testSetFile));
        return named.isEmpty() ? Map.of() : Collections.unmodifiableMap(named);
    }

    private static SourceRef toSourceRef(Element src, File baseDir, File sourceXmlFile) {
        String selectAttr = src.hasAttribute("select") ? src.getAttribute("select").trim() : null;
        if (selectAttr != null && selectAttr.isEmpty()) selectAttr = null;

        String fileAttr = src.getAttribute("file");
        if (!fileAttr.isEmpty() && baseDir != null) {
            File f = new File(baseDir, fileAttr);
            if (f.exists()) {
                String sysId = f.toURI().toASCIIString();
                String uriAttr = src.hasAttribute("uri") ? src.getAttribute("uri").trim() : "";
                if (!uriAttr.isEmpty()) {
                    try {
                        URI u = URI.create(uriAttr);
                        if (u.isAbsolute()) {
                            sysId = uriAttr;
                        } else if (sourceXmlFile != null) {
                            sysId = sourceXmlFile.toURI().resolve(u).toASCIIString();
                        } else {
                            sysId = baseDir.toURI().resolve(u).toASCIIString();
                        }
                    } catch (Exception ignored) {}
                }
                return new SourceRef(f, null, sysId, selectAttr);
            }
        }

        NodeList contents = src.getElementsByTagName("content");
        if (contents.getLength() > 0) {
            String systemId = sourceXmlFile != null ? sourceXmlFile.toURI().toASCIIString() : null;
            return new SourceRef(null, contents.item(0).getTextContent().trim(), systemId, selectAttr);
        }

        if (selectAttr != null) {
            if (selectAttr.contains("parse-xml(") && selectAttr.contains("'")) {
                int start = selectAttr.indexOf('\'');
                int end = selectAttr.lastIndexOf('\'');
                if (start >= 0 && end > start) return new SourceRef(null, selectAttr.substring(start + 1, end), null, null);
            }
            return new SourceRef(null, null, null, selectAttr);
        }
        return null;
    }

    public static StylesheetRef extractStylesheetRef(
            Element elem, Map<String, EnvironmentDef> envs, File baseDir, File testSetFile) {
        Element targetElem = findElementByRole(elem.getElementsByTagName("package"), true);
        if (targetElem == null) targetElem = findElementByRole(elem.getElementsByTagName("stylesheet"), true);
        if (targetElem == null) targetElem = findElementByRole(elem.getElementsByTagName("stylesheet"), false);
        if (targetElem == null) targetElem = findElementByRole(elem.getElementsByTagName("package"), false);

        if (targetElem != null) {
            String fileAttr = targetElem.getAttribute("file");
            if (!fileAttr.isEmpty() && baseDir != null) {
                File f = new File(baseDir, fileAttr);
                if (f.exists()) return new StylesheetRef(f, null, f.toURI().toASCIIString());
            }
            String content = targetElem.getTextContent().trim();
            if (!content.isEmpty()) {
                return new StylesheetRef(null, content, testSetFile != null ? testSetFile.toURI().toASCIIString() : null);
            }
        }

        for (String ref : getReferencedEnvNames(elem)) {
            EnvironmentDef env = envs.get(ref);
            if (env != null && env.stylesheet() != null) return env.stylesheet();
        }
        return null;
    }

    private static Element findElementByRole(NodeList nodes, boolean requirePrincipal) {
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            String role = el.getAttribute("role");
            if (requirePrincipal ? "principal".equals(role) : !"secondary".equals(role)) return el;
        }
        return null;
    }

    public static List<SecondaryPackageRef> extractSecondaryPackages(Element parent, File baseDir) {
        List<SecondaryPackageRef> list = new ArrayList<>();
        NodeList pkgNodes = parent.getElementsByTagName("package");
        for (int i = 0; i < pkgNodes.getLength(); i++) {
            Element pElem = (Element) pkgNodes.item(i);
            if ("secondary".equals(pElem.getAttribute("role"))) {
                String fileAttr = pElem.getAttribute("file");
                File f = !fileAttr.isEmpty() && baseDir != null ? new File(baseDir, fileAttr) : null;
                String content = pElem.getTextContent().trim();
                list.add(new SecondaryPackageRef(pElem.getAttribute("uri"), pElem.getAttribute("package-version"),
                        f, content.isEmpty() ? null : content, f != null ? f.toURI().toASCIIString() : null));
            }
        }
        return list;
    }

    public static List<SecondaryPackageRef> collectSecondaryPackages(
            Element tcElem, Map<String, EnvironmentDef> envs, File baseDir) {
        List<SecondaryPackageRef> list = new ArrayList<>();
        for (String ref : getReferencedEnvNames(tcElem)) {
            EnvironmentDef env = envs.get(ref);
            if (env != null && !env.secondaryPackages().isEmpty()) list.addAll(env.secondaryPackages());
        }
        list.addAll(extractSecondaryPackages(tcElem, baseDir));
        return list;
    }

    public static Map<String, List<String>> extractCollections(
            Element parent, File baseDir, Map<String, EnvironmentDef> envs) {
        Map<String, List<String>> result = new HashMap<>();
        if (envs != null) {
            for (String ref : getReferencedEnvNames(parent)) {
                EnvironmentDef env = envs.get(ref);
                if (env != null && !env.collections().isEmpty()) result.putAll(env.collections());
            }
        }
        NodeList collNodes = parent.getElementsByTagName("collection");
        for (int i = 0; i < collNodes.getLength(); i++) {
            Element cEl = (Element) collNodes.item(i);
            String uri = cEl.getAttribute("uri");
            List<String> docUris = new ArrayList<>();
            NodeList srcNodes = cEl.getElementsByTagName("source");
            if (srcNodes.getLength() > 0) {
                for (int s = 0; s < srcNodes.getLength(); s++) {
                    String file = ((Element) srcNodes.item(s)).getAttribute("file");
                    if (!file.isEmpty()) docUris.add(resolveCollectionSourceUri(baseDir, file));
                }
            } else {
                NodeList parentSrcNodes = parent.getElementsByTagName("source");
                for (int s = 0; s < parentSrcNodes.getLength(); s++) {
                    Element sEl = (Element) parentSrcNodes.item(s);
                    if (sEl.getParentNode() == parent) {
                        String file = sEl.getAttribute("file");
                        if (!file.isEmpty()) docUris.add(resolveCollectionSourceUri(baseDir, file));
                    }
                }
            }
            result.put(uri, docUris);
            if (!uri.isEmpty() && !uri.startsWith("file:") && !uri.startsWith("http:") && !uri.startsWith("https:")) {
                result.put(new File(baseDir, uri).toURI().toString(), docUris);
            }
        }
        return result;
    }

    private static String resolveCollectionSourceUri(File baseDir, String file) {
        int hashIdx = file.indexOf('#');
        String pathPart = hashIdx >= 0 ? file.substring(0, hashIdx) : file;
        String resolved = new File(baseDir, pathPart).toURI().toString();
        return hashIdx >= 0 ? resolved + file.substring(hashIdx) : resolved;
    }

    public static Map<String, ResourceRef> extractResources(
            Element parent, File baseDir, Map<String, EnvironmentDef> envs) {
        Map<String, ResourceRef> result = new HashMap<>();
        if (envs != null) {
            for (String ref : getReferencedEnvNames(parent)) {
                EnvironmentDef env = envs.get(ref);
                if (env != null && env.resources() != null && !env.resources().isEmpty()) {
                    result.putAll(env.resources());
                }
            }
        }
        NodeList resNodes = parent.getElementsByTagName("resource");
        for (int i = 0; i < resNodes.getLength(); i++) {
            Element rEl = (Element) resNodes.item(i);
            String uri = rEl.getAttribute("uri");
            String fileAttr = rEl.getAttribute("file");
            if (uri.isEmpty() || fileAttr.isEmpty()
                    || fileAttr.startsWith("http:") || fileAttr.startsWith("https:")) {
                continue;
            }
            Path filePath = baseDir != null
                    ? new File(baseDir, fileAttr).toPath().toAbsolutePath().normalize()
                    : Path.of(fileAttr).toAbsolutePath().normalize();
            String encoding = rEl.hasAttribute("encoding") ? rEl.getAttribute("encoding") : null;
            if (encoding != null && encoding.isEmpty()) encoding = null;
            String mediaType = rEl.hasAttribute("media-type") ? rEl.getAttribute("media-type") : null;
            if (mediaType != null && mediaType.isEmpty()) mediaType = null;
            ResourceRef ref = new ResourceRef(uri, filePath, encoding, mediaType);
            result.put(uri, ref);
            if (baseDir != null && !uri.startsWith("file:") && !uri.startsWith("http:") && !uri.startsWith("https:")) {
                try {
                    String resolved = baseDir.toPath().toAbsolutePath().normalize().toUri().resolve(uri).toString();
                    result.put(resolved, ref);
                } catch (Exception ignored) {}
            }
        }
        NodeList srcNodes = parent.getElementsByTagName("source");
        for (int i = 0; i < srcNodes.getLength(); i++) {
            Element sEl = (Element) srcNodes.item(i);
            String uri = sEl.getAttribute("uri");
            String fileAttr = sEl.getAttribute("file");
            if (uri.isEmpty() || fileAttr.isEmpty() || result.containsKey(uri)
                    || fileAttr.startsWith("http:") || fileAttr.startsWith("https:")) {
                continue;
            }
            Path filePath = baseDir != null
                    ? new File(baseDir, fileAttr).toPath().toAbsolutePath().normalize()
                    : Path.of(fileAttr).toAbsolutePath().normalize();
            ResourceRef ref = new ResourceRef(uri, filePath, null, null);
            result.put(uri, ref);
            if (baseDir != null && !uri.startsWith("file:") && !uri.startsWith("http:") && !uri.startsWith("https:")) {
                try {
                    result.putIfAbsent(baseDir.toPath().toAbsolutePath().normalize().toUri().resolve(uri).toString(), ref);
                } catch (Exception ignored) {}
            }
        }
        return result;
    }

    public static void extractEnvironmentParams(Element envElem, Map<String, String> staticParams, Map<String, String> dynamicParams) {
        NodeList paramNodes = envElem.getElementsByTagName("param");
        for (int p = 0; p < paramNodes.getLength(); p++) {
            Element pElem = (Element) paramNodes.item(p);
            String pName = resolveParamQName(pElem);
            if (pName == null) continue;
            String pSelect = pElem.getAttribute("select");
            String pStatic = pElem.getAttribute("static");
            if ("yes".equals(pStatic) || "true".equals(pStatic) || "1".equals(pStatic)) staticParams.put(pName, pSelect);
            else dynamicParams.put(pName, pSelect);
        }
    }

    public static void mergeReferencedEnvParams(
            Element tcElem, Map<String, EnvironmentDef> envs, Map<String, String> staticParams, Map<String, String> dynamicParams) {
        for (String ref : getReferencedEnvNames(tcElem)) {
            EnvironmentDef env = envs.get(ref);
            if (env != null) {
                staticParams.putAll(env.staticParams());
                dynamicParams.putAll(env.dynamicParams());
            }
        }
    }

    public static String resolveParamQName(Element pElem) {
        String pName = pElem.getAttribute("name");
        if (pName == null || pName.isEmpty()) return null;
        if (pName.contains(":") && !pName.startsWith("Q{")) {
            int colon = pName.indexOf(':');
            String uri = pElem.lookupNamespaceURI(pName.substring(0, colon));
            if (uri != null && !uri.isEmpty()) return "Q{" + uri + "}" + pName.substring(colon + 1);
        }
        return pName;
    }
}
