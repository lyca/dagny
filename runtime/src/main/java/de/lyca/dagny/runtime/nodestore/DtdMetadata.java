// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import com.ctc.wstx.dtd.DTDElement;
import com.ctc.wstx.dtd.DTDSubset;
import com.ctc.wstx.ent.EntityDecl;
import com.ctc.wstx.util.PrefixedName;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import org.codehaus.stax2.DTDInfo;

import javax.xml.stream.XMLResolver;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.net.URI;
import java.util.BitSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Optional DTD metadata captured when an XML document contains a DOCTYPE/DTD:
 * attribute ID / IDREF(S) declarations and unparsed NDATA entities.
 * Left {@code null} on {@link FlatNodeStore} when no DTD metadata is present.
 */
public final class DtdMetadata {

    public record UnparsedEntity(String systemId, String publicId) {}

    private BitSet idAttributes;
    private BitSet idrefAttributes;
    private Map<String, UnparsedEntity> unparsedEntities;
    private Set<String> elementOnlyNames;

    public void markIdAttribute(int attrNodeId) {
        if (attrNodeId >= 0) {
            if (idAttributes == null) {
                idAttributes = new BitSet();
            }
            idAttributes.set(attrNodeId);
        }
    }

    public void markIdrefAttribute(int attrNodeId) {
        if (attrNodeId >= 0) {
            if (idrefAttributes == null) {
                idrefAttributes = new BitSet();
            }
            idrefAttributes.set(attrNodeId);
        }
    }

    public boolean isIdAttribute(int attrNodeId) {
        return idAttributes != null && attrNodeId >= 0 && idAttributes.get(attrNodeId);
    }

    public boolean isIdrefAttribute(int attrNodeId) {
        return idrefAttributes != null && attrNodeId >= 0 && idrefAttributes.get(attrNodeId);
    }

    public boolean hasAttributeTypes() {
        return (idAttributes != null && !idAttributes.isEmpty())
                || (idrefAttributes != null && !idrefAttributes.isEmpty());
    }

    public void addUnparsedEntity(String name, String systemId, String publicId) {
        if (name == null || name.isEmpty()) {
            return;
        }
        if (unparsedEntities == null) {
            unparsedEntities = new LinkedHashMap<>();
        }
        // XML 1.0 §4.2: First entity declaration wins when duplicate names appear.
        unparsedEntities.putIfAbsent(name, new UnparsedEntity(
                systemId != null ? systemId : "",
                publicId != null ? publicId : ""));
    }

    public UnparsedEntity getUnparsedEntity(String name) {
        return (unparsedEntities != null && name != null) ? unparsedEntities.get(name) : null;
    }

    public boolean hasUnparsedEntities() {
        return unparsedEntities != null && !unparsedEntities.isEmpty();
    }

    public void addElementOnlyName(String qname) {
        if (qname == null || qname.isEmpty()) return;
        if (elementOnlyNames == null) elementOnlyNames = new HashSet<>();
        elementOnlyNames.add(qname);
    }

    public boolean isElementOnly(String qname) {
        return elementOnlyNames != null && qname != null && elementOnlyNames.contains(qname);
    }

    public boolean hasElementOnlyNames() {
        return elementOnlyNames != null && !elementOnlyNames.isEmpty();
    }

    public boolean isEmpty() {
        return !hasAttributeTypes() && !hasUnparsedEntities();
    }

    /**
     * Returns a new {@link DtdMetadata} containing only unparsed entity declarations
     * (used when copying or snapshotting document trees under XDM/XSLT rules), or {@code null} if none exist.
     */
    public DtdMetadata copyEntitiesOnly() {
        if (!hasUnparsedEntities()) {
            return null;
        }
        DtdMetadata copy = new DtdMetadata();
        copy.unparsedEntities = new LinkedHashMap<>(this.unparsedEntities);
        return copy;
    }

    /**
     * Extracts unparsed entity declarations from a Woodstox StAX2 {@link DTDInfo} event.
     */
    public static DtdMetadata fromWoodstoxDtd(XMLStreamReader reader, String fallbackBaseUri) {
        if (!(reader instanceof DTDInfo dtdInfo)) {
            return null;
        }
        // Force Woodstox to finish parsing the lazy DTD token so mDTD and its entities are populated.
        try {
            reader.getProperty("javax.xml.stream.entities");
        } catch (IllegalArgumentException ignored) {
        }
        Object processed = dtdInfo.getProcessedDTD();
        if (!(processed instanceof DTDSubset subset)) {
            return null;
        }
        DtdMetadata dtd = new DtdMetadata();
        List<EntityDecl> entities = subset.getGeneralEntityList();
        if (entities != null) {
            for (EntityDecl ent : entities) {
                if (!ent.isParsed() || ent.getNotationName() != null) {
                    String base = ent.getBaseURI();
                    if (base == null || base.isEmpty()) {
                        base = fallbackBaseUri;
                    }
                    String resolvedSys = resolveEntitySystemId(ent.getSystemId(), base);
                    dtd.addUnparsedEntity(ent.getName(), resolvedSys, ent.getPublicId());
                }
            }
        }
        Map<PrefixedName, DTDElement> elemMap = subset.getElementMap();
        if (elemMap != null) {
            for (DTDElement elem : elemMap.values()) {
                if (elem != null && elem.isDefined() && (elem.getAllowedContent() == 0 || elem.getAllowedContent() == 1)) {
                    dtd.addElementOnlyName(elem.getDisplayName());
                }
            }
        }
        return dtd;
    }

    /**
     * Records DTD attribute type ({@code ID}, {@code IDREF}, {@code IDREFS}) for an attribute node.
     */
    public static DtdMetadata recordAttrType(DtdMetadata dtd, int attrId, String attrType) {
        if (attrId < 0 || attrType == null) {
            return dtd;
        }
        if ("ID".equals(attrType)) {
            if (dtd == null) dtd = new DtdMetadata();
            dtd.markIdAttribute(attrId);
        } else if ("IDREF".equals(attrType) || "IDREFS".equals(attrType)) {
            if (dtd == null) dtd = new DtdMetadata();
            dtd.markIdrefAttribute(attrId);
        }
        return dtd;
    }

    /**
     * Creates a fail-closed {@link XMLResolver} enforcing {@link XmlSecurityPolicy#allowedExternalDtdProtocols()}.
     * Disallowed or malformed external DTD/entity URIs deterministically throw {@link XMLStreamException};
     * only explicitly permitted schemes delegate to Woodstox's native resolver (returning {@code null}).
     */
    public static XMLResolver createDtdResolver(XmlSecurityPolicy policy) {
        Objects.requireNonNull(policy, "policy must not be null");
        return (publicID, systemID, baseURI, namespace) -> {
            if (!policy.allowsAnyExternalDtd()) {
                throw new XMLStreamException(
                        "External DTD/entity access is disallowed by XmlSecurityPolicy (systemId=" + systemID + ")");
            }
            if (systemID == null || systemID.isEmpty()) {
                throw new XMLStreamException(
                        "External DTD/entity with missing systemId is disallowed by XmlSecurityPolicy");
            }
            try {
                String cleanSys = systemID.replace('\\', '/').replace(" ", "%20");
                URI rawSys = new URI(cleanSys);
                URI target = (!rawSys.isAbsolute() && baseURI != null && !baseURI.isEmpty())
                        ? new URI(baseURI.replace('\\', '/').replace(" ", "%20")).resolve(rawSys)
                        : rawSys;
                String scheme = target.getScheme();
                String effectiveScheme = (scheme == null || scheme.isEmpty()) ? "file" : scheme;
                if (!policy.allowsExternalDtd(effectiveScheme)) {
                    throw new XMLStreamException(
                            "External DTD/entity protocol '" + effectiveScheme
                                    + "' is disallowed by XmlSecurityPolicy: " + target);
                }
                return null;
            } catch (XMLStreamException e) {
                throw e;
            } catch (Exception e) {
                throw new XMLStreamException(
                        "Invalid external DTD/entity URI rejected by XmlSecurityPolicy: " + systemID, e);
            }
        };
    }

    private static String resolveEntitySystemId(String systemId, String baseUri) {
        if (systemId == null || systemId.isEmpty()) {
            return "";
        }
        String cleanSys = systemId.replace('\\', '/').replace(" ", "%20");
        try {
            URI raw = new URI(cleanSys);
            if (raw.isAbsolute()) {
                return raw.toString();
            }
            if (baseUri != null && !baseUri.isEmpty()) {
                URI base = new URI(baseUri.replace('\\', '/').replace(" ", "%20"));
                return base.resolve(raw).toString();
            }
            return raw.toString();
        } catch (Exception e) {
            return systemId;
        }
    }
}
