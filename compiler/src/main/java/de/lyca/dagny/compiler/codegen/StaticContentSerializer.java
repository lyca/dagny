// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.CommentInstruction;
import de.lyca.dagny.compiler.xslt.model.ElementInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.NamespaceInstruction;
import de.lyca.dagny.compiler.xslt.model.ProcessingInstructionInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;

final class StaticContentSerializer {
    private StaticContentSerializer() {}

        static String escapeXmlAttr(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("\"", "&quot;")
                .replace("<", "&lt;")
                .replace("\n", "&#xa;")
                .replace("\r", "&#xd;")
                .replace("\t", "&#x9;");
    }

    static String escapeXmlText(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case 13 -> sb.append("&#xd;");
                default -> {
                    if (c < 0x20 && c != 9 && c != 10) {
                        sb.append("&#").append((int) c).append(";");
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    static void serializeStaticContent(XsltInstruction inst, StringBuilder sb) {
        serializeStaticContent(inst, sb, false);
    }

    static void serializeStaticContent(XsltInstruction inst, StringBuilder sb, boolean insideElement) {
        if (inst instanceof LiteralText lt) {
            sb.append(insideElement ? escapeXmlText(lt.text()) : lt.text());
        } else if (inst instanceof TextInstruction ti) {
            sb.append(insideElement ? escapeXmlText(ti.text()) : ti.text());
        } else if (inst instanceof ElementInstruction el) {
            String name = el.nameAvt();
            if (name == null || name.contains("{")) {
                name = "elem";
            }
            sb.append("<").append(name);
            if (el.namespaceAvt() != null && !el.namespaceAvt().isEmpty() && !el.namespaceAvt().contains("{")) {
                sb.append(" xmlns=\"").append(el.namespaceAvt()).append("\"");
            }
            if (el.children() == null || el.children().isEmpty()) {
                sb.append("/>");
            } else {
                sb.append(">");
                for (XsltInstruction child : el.children()) {
                    serializeStaticContent(child, sb, true);
                }
                sb.append("</").append(name).append(">");
            }
        } else if (inst instanceof ProcessingInstructionInstruction pi) {
            sb.append("<?").append(pi.nameAvt()).append(" ");
            if (pi.select() != null) {
                String val = pi.select().trim();
                if ((val.startsWith("'") && val.endsWith("'")) || (val.startsWith("\"") && val.endsWith("\""))) {
                    sb.append(val.substring(1, val.length() - 1));
                } else {
                    sb.append(val);
                }
            }
            if (pi.children() != null) {
                for (XsltInstruction c : pi.children()) {
                    serializeStaticContent(c, sb, true);
                }
            }
            sb.append("?>");
        } else if (inst instanceof CommentInstruction ci) {
            sb.append("<!--");
            if (ci.select() != null) {
                String val = ci.select().trim();
                if ((val.startsWith("'") && val.endsWith("'")) || (val.startsWith("\"") && val.endsWith("\""))) {
                    sb.append(val.substring(1, val.length() - 1));
                } else {
                    sb.append(val);
                }
            }
            if (ci.children() != null) {
                for (XsltInstruction c : ci.children()) {
                    serializeStaticContent(c, sb, true);
                }
            }
            sb.append("-->");
        } else if (inst instanceof ValueOfInstruction vi) {
            if (vi.select() != null) {
                String val = vi.select().trim();
                if ((val.startsWith("'") && val.endsWith("'")) || (val.startsWith("\"") && val.endsWith("\""))) {
                    sb.append(val.substring(1, val.length() - 1));
                }
            }
        } else if (inst instanceof ForkInstruction fork) {
            if (fork.children() != null) {
                for (XsltInstruction child : fork.children()) {
                    serializeStaticContent(child, sb, true);
                }
            }
        } else if (inst instanceof SequenceInstruction si) {
            if (si.select() != null) {
                String val = si.select().trim();
                if ((val.startsWith("'") && val.endsWith("'")) || (val.startsWith("\"") && val.endsWith("\""))) {
                    sb.append(val.substring(1, val.length() - 1));
                }
            }
        } else if (inst instanceof LiteralResultElement lre) {
            sb.append("<");
            if (lre.prefix() != null && !lre.prefix().isEmpty()) {
                sb.append(lre.prefix()).append(":");
            }
            sb.append(lre.localName());
            java.util.Set<String> childNsPrefixes = new java.util.HashSet<>();
            if (lre.children() != null) {
                for (XsltInstruction child : lre.children()) {
                    if (child instanceof NamespaceInstruction ns) {
                        String prefix = ns.nameAvt() != null ? ns.nameAvt() : "";
                        childNsPrefixes.add(prefix);
                    }
                }
            }
            boolean elemPrefixEmitted = false;
            if (lre.inScopeNamespaces() != null && !lre.inScopeNamespaces().isEmpty()) {
                for (var entry : lre.inScopeNamespaces().entrySet()) {
                    String p = entry.getKey();
                    String u = entry.getValue();
                    if ("xml".equals(p) || "xmlns".equals(p)) continue;
                    if (childNsPrefixes.contains(p)) continue;
                    if (p.equals(lre.prefix() != null ? lre.prefix() : "")) elemPrefixEmitted = true;
                    if (p.isEmpty()) {
                        sb.append(" xmlns=\"").append(u).append("\"");
                    } else {
                        sb.append(" xmlns:").append(p).append("=\"").append(u).append("\"");
                    }
                }
            }
            if (!elemPrefixEmitted && lre.uri() != null && !lre.uri().isEmpty()) {
                if (lre.prefix() != null && !lre.prefix().isEmpty()) {
                    sb.append(" xmlns:").append(lre.prefix()).append("=\"").append(lre.uri()).append("\"");
                } else {
                    sb.append(" xmlns=\"").append(lre.uri()).append("\"");
                }
            }
            if (lre.attributes() != null) {
                for (var attr : lre.attributes().entrySet()) {
                    String val = attr.getValue().toPattern();
                    sb.append(" ").append(attr.getKey()).append("=\"").append(escapeXmlAttr(val)).append("\"");
                }
            }
            if (lre.children() != null) {
                for (XsltInstruction child : lre.children()) {
                    if (child instanceof NamespaceInstruction ns) {
                        String prefix = ns.nameAvt();
                        String uri = ns.select();
                        if (uri == null && ns.children() != null) {
                            for (XsltInstruction c : ns.children()) {
                                if (c instanceof LiteralText lt) uri = lt.text();
                                else if (c instanceof TextInstruction ti) uri = ti.text();
                            }
                        }
                        if (prefix == null || prefix.isEmpty()) {
                            sb.append(" xmlns=\"").append(uri != null ? uri : "").append("\"");
                        } else {
                            sb.append(" xmlns:").append(prefix).append("=\"").append(uri != null ? uri : "").append("\"");
                        }
                    }
                }
            }
            if (lre.children() == null || lre.children().isEmpty()) {
                sb.append("/>");
            } else {
                sb.append(">");
                for (XsltInstruction child : lre.children()) {
                    if (child instanceof NamespaceInstruction) continue;
                    serializeStaticContent(child, sb, true);
                }
                sb.append("</");
                if (lre.prefix() != null && !lre.prefix().isEmpty()) {
                    sb.append(lre.prefix()).append(":");
                }
                sb.append(lre.localName()).append(">");
            }
        }
    }


}
